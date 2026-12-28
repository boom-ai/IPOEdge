package com.boomai.ipoedge.data.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Typed errors for the data source (contract rule 5). */
sealed class ApiException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class Network(cause: Throwable) : ApiException("Network error", cause)
    class Http(val code: Int) : ApiException("HTTP $code")
    class Parse(cause: Throwable) : ApiException("Unexpected response", cause)

    /** Short text safe to show in the UI. */
    fun userMessage(): String = when (this) {
        is Network -> "No connection to the server"
        is Http -> if (code == 404) "Not found" else "Server error ($code)"
        is Parse -> "Got an unexpected response"
    }
}

fun Throwable.toUserMessage(): String = (this as? ApiException)?.userMessage() ?: "Something went wrong"

/** One place the published JSON files can be read from. */
data class DataMirror(val prefix: String, val suffix: String = "", val accept: String = "application/json") {
    fun url(path: String): String = prefix + path + suffix
}

/**
 * Reads the static JSON that the repo's "IPO data" GitHub workflow publishes to the `data` branch.
 * Several mirrors serve the same files because some Indian networks block raw.githubusercontent.com.
 */
class IpoApi(
    private val client: OkHttpClient,
    private val json: Json,
    private val mirrors: List<DataMirror> = DEFAULT_MIRRORS,
) {
    /** Index of the mirror that answered last, tried first next time. */
    @Volatile
    private var preferred = 0

    suspend fun listIpos(): IpoListResponse =
        decode(fetchBody("v1/ipos.json")) { json.decodeFromString(IpoListResponse.serializer(), it) }

    /** Past IPOs of one year (null = all years), filtered on the device. */
    suspend fun history(year: Int?, type: String?, query: String?): HistoryResponse {
        val all = decode(fetchBody("v1/history/${year ?: "all"}.json")) { json.decodeFromString(HistoryResponse.serializer(), it) }
        return all.copy(ipos = filterHistory(all.ipos, type, query))
    }

    /** Raw JSON body of one IPO (stored verbatim in the cache after validation by [parseDetail]). */
    suspend fun fetchDetailBody(id: String): String {
        if (!SAFE_ID.matches(id)) throw ApiException.Http(404)
        return fetchBody("v1/ipos/$id.json")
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

    /** Tries every mirror, starting with the last good one, and goes round once more after a short pause. */
    private suspend fun fetchBody(path: String): String = withContext(Dispatchers.IO) {
        var last: ApiException? = null
        for (round in 0 until ROUNDS) {
            if (round > 0) delay(BACKOFF_MS)
            var notFound = 0
            val start = preferred
            for (k in mirrors.indices) {
                val index = (start + k) % mirrors.size
                val mirror = mirrors[index]
                try {
                    val request = Request.Builder().url(mirror.url(path)).header("Accept", mirror.accept).build()
                    client.newCall(request).execute().use { resp ->
                        val text = resp.body?.string().orEmpty()
                        // A blocked network can answer 200 with its own HTML page, so the body must look like our JSON.
                        if (resp.isSuccessful && looksLikeJson(text)) {
                            preferred = index
                            return@withContext text
                        }
                        if (resp.code == 404) notFound++
                        last = if (resp.isSuccessful) ApiException.Parse(IOException("not JSON")) else ApiException.Http(resp.code)
                    }
                } catch (e: IOException) {
                    last = ApiException.Network(e)
                }
            }
            if (notFound == mirrors.size) throw ApiException.Http(404)
        }
        throw last ?: ApiException.Network(IOException("request failed"))
    }

    companion object {
        private const val ROUNDS = 2
        private const val BACKOFF_MS = 700L
        private const val REPO = "boom-ai/IPOEdge"
        private const val BRANCH = "data"
        private val SAFE_ID = Regex("[A-Za-z0-9._-]+")

        val DEFAULT_MIRRORS = listOf(
            DataMirror("https://raw.githubusercontent.com/$REPO/$BRANCH/"),
            DataMirror("https://api.github.com/repos/$REPO/contents/", "?ref=$BRANCH", "application/vnd.github.raw+json"),
            DataMirror("https://cdn.jsdelivr.net/gh/$REPO@$BRANCH/"),
        )

        fun looksLikeJson(body: String): Boolean = body.trimStart().startsWith("{")

        fun filterHistory(ipos: List<HistoryIpo>, type: String?, query: String?): List<HistoryIpo> {
            val q = query?.trim().orEmpty()
            return ipos.filter { i ->
                (type.isNullOrBlank() || i.type.name == type) &&
                    (q.isEmpty() || i.name.contains(q, ignoreCase = true) || i.symbol.equals(q, ignoreCase = true))
            }
        }

        fun buildClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
    }
}
