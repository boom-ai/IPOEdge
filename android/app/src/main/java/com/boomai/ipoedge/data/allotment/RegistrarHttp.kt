package com.boomai.ipoedge.data.allotment

import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.FormBody
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal data class HttpResult(val code: Int, val body: String, val headers: Headers)

/** Shared OkHttp plumbing: CONTRACT timeouts (connect 10s, read 20s), 2 retries with backoff, no logging. */
internal object RegistrarHttp {
    const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/138.0.0.0 Safari/537.36"
    val JSON_MEDIA = "application/json; charset=UTF-8".toMediaType()

    private val RETRYABLE = setOf(429, 500, 502, 503, 504)
    private val BACKOFF_MS = longArrayOf(600, 1500)

    /** Stateless client (shared connection pool). */
    val base: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    /** Client with its own in-memory cookie jar for session-bound flows (MUFG token, CSRF forms). */
    fun session(followRedirects: Boolean = true): OkHttpClient =
        base.newBuilder().cookieJar(MemoryCookieJar()).followRedirects(followRedirects).followSslRedirects(followRedirects).build()

    /** Browser-like headers; [origin]/[referer] mimic what the registrar's own page sends. */
    fun Request.Builder.browser(origin: String? = null, referer: String? = null, ajax: Boolean = false, accept: String = "*/*"): Request.Builder {
        header("User-Agent", USER_AGENT)
        header("Accept", accept)
        header("Accept-Language", "en-IN,en;q=0.9")
        if (origin != null) header("Origin", origin)
        if (referer != null) header("Referer", referer)
        if (ajax) header("X-Requested-With", "XMLHttpRequest")
        return this
    }

    fun jsonBody(json: String) = json.toRequestBody(JSON_MEDIA)

    fun form(vararg pairs: Pair<String, String>): FormBody {
        val b = FormBody.Builder()
        for ((k, v) in pairs) b.add(k, v)
        return b.build()
    }

    /**
     * Executes [request], retrying IOExceptions and 429/5xx up to [retries] times. Returns the last HTTP response
     * (even if 5xx) so callers can map status codes; throws [RegistrarException] only for transport failures.
     * Exception messages never include URLs or headers (which may carry a PAN).
     */
    suspend fun execute(client: OkHttpClient, request: Request, retries: Int = 2): HttpResult {
        var attempt = 0
        while (true) {
            var result: HttpResult? = null
            var failure: IOException? = null
            try {
                client.newCall(request).await().use { resp ->
                    result = HttpResult(resp.code, resp.body?.string().orEmpty(), resp.headers)
                }
            } catch (e: IOException) {
                failure = e
            }
            val r = result
            if (r != null && (r.code !in RETRYABLE || attempt >= retries)) return r
            if (r == null && attempt >= retries) {
                throw RegistrarException("Network error (${failure?.javaClass?.simpleName ?: "unknown"})")
            }
            delay(BACKOFF_MS[minOf(attempt, BACKOFF_MS.size - 1)])
            attempt++
        }
    }

    private suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (!cont.isCancelled) cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                if (cont.isCancelled) response.close() else cont.resume(response)
            }
        })
    }
}

/** Minimal host-keyed in-memory cookie jar (lifetime = one check). */
internal class MemoryCookieJar : CookieJar {
    private val store = ConcurrentHashMap<String, CopyOnWriteArrayList<Cookie>>()

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        val list = store.getOrPut(url.host) { CopyOnWriteArrayList() }
        for (c in cookies) {
            list.removeAll { it.name == c.name }
            list.add(c)
        }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> =
        store[url.host]?.filter { it.matches(url) }.orEmpty()
}
