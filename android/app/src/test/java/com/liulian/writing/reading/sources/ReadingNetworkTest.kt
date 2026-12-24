package com.liulian.writing

import java.net.SocketTimeoutException
import javax.net.ssl.SSLException
import kotlinx.coroutines.*
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Test

class ReadingNetworkTest {
    private val get = Request.Builder().url("https://books.example/find?q=1").build()
    private val post =
        StudySource(url = "https://books.example", search = """/find,{"method":"POST","body":"q={{key}}"}""")
            .request("书")

    @Test
    fun sameSiteOnlyAndPostRedirectSemantics() {
        assertEquals("https://books.example/list/", readingRedirect(get, "list/", 302).url.toString())
        assertEquals("GET", readingRedirect(post, "/list", 303).method)
        assertEquals("POST", readingRedirect(post, "/list", 307).method)
        for (dest in
            listOf(
                "//other.example/",
                "http://books.example",
                "https://books.example:8080/",
                "https://name@books.example",
                "#section",
            )) {
            assertThrows(StudyError::class.java) { readingRedirect(get, dest, 302) }
        }
    }

    @Test
    fun transientFailureRetriesGetOnly() = runBlocking {
        var calls = 0
        val result =
            readingResponse(get, 500) { request, _ ->
                if (++calls == 1) throw SocketTimeoutException()
                ReadingResponse(request.url, "正文")
            }
        assertEquals("正文", result.text)
        assertEquals(2, calls)
        for ((request, error) in listOf(get to SSLException("certificate"), post to SocketTimeoutException())) {
            calls = 0
            try {
                readingResponse(request, 500) { _, _ ->
                    calls++
                    throw error
                }
                fail("failed request accepted")
            } catch (_: StudyError) {
                assertEquals(1, calls)
            }
        }
    }

    @Test
    fun cancellationStopsBackoff() = runBlocking {
        var calls = 0
        val job =
            launch(start = CoroutineStart.UNDISPATCHED) {
                readingResponse(get, 500) { _, _ ->
                    calls++
                    throw SocketTimeoutException()
                }
            }
        job.cancelAndJoin()
        assertEquals(1, calls)
    }

    @Test
    fun utfAndLegacyText() {
        val body = "<meta charset='gbk'>长夜"
        assertEquals(body, decodeReading(body.toByteArray(charset("GBK")), null, null))
        assertEquals("长夜", decodeReading("\uFEFF长夜".toByteArray(), null, null))
    }
}
