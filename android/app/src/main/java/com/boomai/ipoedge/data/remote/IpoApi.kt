package com.boomai.ipoedge.data.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Typed errors for the Worker API (contract rule 5). */
sealed class ApiException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class Network(cause: Throwable) : ApiException("Network error", cause)
    class Http(val code: Int, val serverMessage: String?) : ApiException("HTTP $code")
    class Parse(cause: Throwable) : ApiException("Unexpected response", cause)

    /** Short text safe to show in the UI. */
    fun userMessage(): String = when (this) {
        is Network -> "No connection to the server"
        is Http -> if (code == 404) "Not found" else "Server error ($code)"
        is Parse -> "Got an unexpected response"
    }
}

fun Throwable.toUserMessage(): String = (this as? ApiException)?.userMessage() ?: "Something went wrong"

class IpoApi(
    baseUrl: String,
    private val client: OkHttpClient,
    private val json: Json,
) {
    private val base: HttpUrl = baseUrl.toHttpUrl()

    suspend fun listIpos(): IpoListResponse {
        val url = base.newBuilder().addPathSegments("v1/ipos").build()
        val body = fetchBody(url)
        return decode(body) { json.decodeFromString(IpoListResponse.serializer(), it) }
    }

    /** GET /v1/history?year=&type=&q= (all parameters optional). */
    suspend fun history(year: Int?, type: String?, query: String?): HistoryResponse {
        val url = base.newBuilder().addPathSegments("v1/history").apply {
            if (year != null) addQueryParameter("year", year.toString())
            if (!type.isNullOrBlank()) addQueryParameter("type", type)
            if (!query.isNullOrBlank()) addQueryParameter("q", query.trim())
        }.build()
        val body = fetchBody(url)
        return decode(body) { json.decodeFromString(HistoryResponse.serializer(), it) }
    }

    /** Raw JSON body of /v1/ipos/{id} (stored verbatim in the cache after validation by [parseDetail]). */
    suspend fun fetchDetailBody(id: String): String {
        val url = base.newBuilder().addPathSegments("v1/ipos").addPathSegment(id).build()
        return fetchBody(url)
    }

    fun parseDetail(body: String): IpoDetail = decode(body) {
        IpoDetail(
            summary = json.decodeFromString(IpoSummary.serializer(), it),
            extras = json.decodeFromString(IpoExtras.serializer(), it),
        )
    }

    private fun <T> decode(body: String, block: (String) -> T): T = try {
        block(body)
    } catch (e: SerializationException) {
        throw ApiException.Parse(e)
    } catch (e: IllegalArgumentException) {
        throw ApiException.Parse(e)
    }

    /** Connect 10s / read 20s come from the shared client; 2 retries with exponential backoff on IO errors and 5xx. */
    private suspend fun fetchBody(url: HttpUrl): String = withContext(Dispatchers.IO) {
        var attempt = 0
        var last: ApiException? = null
        while (attempt <= MAX_RETRIES) {
            val request = Request.Builder().url(url).header("Accept", "application/json").build()
            try {
                client.newCall(request).execute().use { resp ->
                    val text = resp.body?.string().orEmpty()
                    if (resp.isSuccessful) return@withContext text
                    val err = ApiException.Http(resp.code, errorMessage(text))
                    if (resp.code < 500) throw err // 4xx: retrying will not help
                    last = err
                }
            } catch (e: IOException) {
                last = ApiException.Network(e)
            }
            attempt++
            if (attempt <= MAX_RETRIES) delay(BACKOFF_MS * (1L shl (attempt - 1)))
        }
        throw last ?: ApiException.Network(IOException("request failed"))
    }

    private fun errorMessage(body: String): String? = try {
        ((json.parseToJsonElement(body) as? JsonObject)?.get("error") as? JsonPrimitive)?.content
    } catch (e: Exception) {
        null
    }

    companion object {
        const val MAX_RETRIES = 2
        const val BACKOFF_MS = 500L

        fun buildClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
    }
}
