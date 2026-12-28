package com.boomai.ipoedge

import com.boomai.ipoedge.data.remote.ApiException
import com.boomai.ipoedge.data.remote.DataMirror
import com.boomai.ipoedge.data.remote.IpoApi
import com.boomai.ipoedge.data.remote.IpoStatus
import com.boomai.ipoedge.util.GmpLogic
import com.boomai.ipoedge.util.GmpSort
import com.boomai.ipoedge.util.TypeFilter
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reads files exactly as the "IPO data" workflow published them on 28 Dec 2026, through the real client. */
class PublishedDataTest {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true; encodeDefaults = true }
    private val hits = mutableListOf<String>()

    private fun file(name: String) = javaClass.getResource("/published/$name")!!.readText()

    private fun api(answer: (String) -> Pair<Int, String>) = IpoApi(
        OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
            val url = chain.request().url.toString()
            hits += url
            val (code, body) = answer(url)
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("x")
                .body(body.toResponseBody("text/plain".toMediaType())).build()
        }).build(),
        json,
        listOf(DataMirror("https://one.test/"), DataMirror("https://two.test/")),
    )

    @Test
    fun readsTheListAndGmp() = runBlocking {
        val list = api { 200 to file("ipos.json") }.listIpos().ipos
        assertTrue(list.size > 30)
        assertTrue(list.none { it.status == IpoStatus.UNKNOWN })
        val gmp = GmpLogic.rows(list, TypeFilter.ALL, GmpSort.PERCENT)
        assertTrue(gmp.first().gmp!! > 0)
        assertNotNull(GmpLogic.profitPerLot(gmp.first()))
    }

    @Test
    fun readsDetailAndHistory() = runBlocking {
        val a = api { if ("history" in it) 200 to file("history.json") else 200 to file("detail.json") }
        val d = a.parseDetail(a.fetchDetailBody("oswal-cables-2026"))
        assertTrue(d.extras.subscription!!.categories.any { it.category == "SNII" && it.times != null })
        assertEquals(3, d.extras.lots.size)
        assertTrue(a.history(2026, "SME", null).ipos.size > 50)
    }

    @Test
    fun blockedMirrorFallsBackAndIsRemembered() = runBlocking {
        val a = api { if ("one.test" in it) 200 to "<html>blocked</html>" else 200 to file("ipos.json") }
        a.listIpos()
        a.listIpos()
        assertEquals(listOf("one", "two", "two"), hits.map { it.substringAfter("//").substringBefore(".") })
    }

    @Test
    fun missingEverywhereIsNotFound() = runBlocking {
        val e = runCatching { api { 404 to "404: Not Found" }.fetchDetailBody("nope") }.exceptionOrNull()
        assertEquals(404, (e as ApiException.Http).code)
    }
}
