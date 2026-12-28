package com.liulian.writing

import android.net.Uri
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.runBlocking
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

class BackupDavTest {
    private val url = "https://dav.example.org/writing/"
    private val password = "test-only-secret"
    private val library = Library(listOf(Book(title = "旧时月")))

    @Test
    fun requiresHttpsAndRejectsEmbeddedSecretsAndAmbiguousUrls() {
        for (bad in listOf("http://example.org", "https://user:pass@example.org", "https://@example.org/",
            "file:///tmp", "$url?password=x", "$url#part", "${url}a\nb", "https://host\\@other.org/")) {
            assertNull(bad, backupDestination(bad))
        }
        assertEquals("${url}durian-writing.llbk", backupDestination(url.removeSuffix("/")).toString())
        assertEquals("${url}v1.llbk", backupDestination("${url}v1.llbk").toString())
        assertThrows(BackupError::class.java) { BackupDav(url, "user:other", password) }
        assertThrows(BackupError::class.java) { BackupDav(url, "user", "pw\nnext") }
    }

    private fun server(serve: (Request) -> Pair<Int, ByteArray>): OkHttpClient = OkHttpClient.Builder()
        .addInterceptor { chain ->
            val req = chain.request()
            val (code, bytes) = serve(req)
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).message("test").code(code)
                .body(bytes.toResponseBody()).build()
        }.build()

    @Test
    fun putAndGetShareAFileAndCredentialsStayOutOfSnapshots() = runBlocking {
        val requests = mutableListOf<Request>()
        var bytes = byteArrayOf()
        val dav = BackupDav(url, "writer", password, server { request ->
            requests += request
            if (request.method == "PUT") {
                val sink = Buffer()
                request.body!!.writeTo(sink)
                bytes = sink.readByteArray()
                201 to byteArrayOf()
            } else 200 to bytes
        })
        dav.upload(library)
        assertEquals(library, dav.download().library)
        assertEquals(listOf("PUT", "GET"), requests.map { it.method })
        val auth = Credentials.basic("writer", password)
        for (request in requests) {
            assertEquals("${url}durian-writing.llbk", request.url.toString())
            assertEquals(auth, request.header("Authorization"))
        }
        val text = bytes.decodeToString()
        assertFalse(password in text || auth in text || url in text)
    }

    @Test
    fun ignoresServerErrorBodiesAndRejectsPartialOrCorruptDownloads() = runBlocking {
        for (code in listOf(301, 401, 404, 409, 500, 507, 206, 200)) {
            val dav = BackupDav(url, "writer", password, server { code to password.toByteArray() })
            val error = runCatching { dav.download() }.exceptionOrNull()
            assertNotNull(error)
            assertFalse(error.toString().contains(password))
        }
        val dav = BackupDav(url, "writer", password, server { 207 to byteArrayOf() })
        assertTrue(runCatching { dav.upload(library) }.exceptionOrNull() is BackupError)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(application = IsolatedWritingApp::class, sdk = [35])
class BackupDocumentTest {
    @Test
    fun localRoundTripAndInvalidUris() {
        val resolver = RuntimeEnvironment.getApplication().contentResolver
        val file = Uri.parse("content://backup/snapshot.llbk")
        val data = ByteArrayOutputStream()
        val library = Library(listOf(Book(title = "梅子黄时")))
        shadowOf(resolver).registerOutputStream(file, data)
        resolver.writeBackup(file, library)
        shadowOf(resolver).registerInputStream(file, data.toByteArray().inputStream())
        assertEquals(library, resolver.readBackup(file).library)
        shadowOf(resolver).registerInputStream(file, byteArrayOf(0).inputStream())
        assertThrows(Exception::class.java) { resolver.readBackup(file) }
        val unsafe = Uri.parse("file:///data/data/library.json")
        assertThrows(IllegalArgumentException::class.java) { resolver.writeBackup(unsafe, library) }
        assertThrows(IllegalArgumentException::class.java) { resolver.readBackup(unsafe) }
    }
}
