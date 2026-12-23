package build.servera.core.backups

import build.servera.core.APIClient
import build.servera.core.APIError
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import kotlin.time.Duration

/** A backup's file is only kept when it is the one that was made. */
class BackupFileTest {
    private val abc = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    private val server = MockWebServer()
    private lateinit var client: APIClient
    @Before fun start() { server.start(); client = APIClient(server.url("/").toString(), "srv_test") }
    @After fun stop() = server.close()

    private fun answer(body: String, code: Int = 200, sum: String? = null, more: MockResponse.Builder.() -> Unit = {}) =
        server.enqueue(MockResponse.Builder().code(code).body(body).apply { sum?.let { addHeader("X-Content-SHA256", it) } }.apply(more).build())

    private fun download(): String = runBlocking {
        ByteArrayOutputStream().also { out -> BackupFile.download(client, "/backups/b/download", Duration.ZERO) { piece, n -> out.write(piece, 0, n) } }.toString()
    }
    private fun refusal(): String? = try { download(); null } catch (e: APIError) { e.message }

    @Test fun keepsTheOneThatWasMade() {
        answer("abc", sum = abc)
        assertEquals("abc", download())
        assertEquals("Bearer srv_test", server.takeRequest().headers["Authorization"])
        // An older installation does not say what it should be.
        answer("abc")
        assertEquals("abc", download())
    }

    @Test fun refusesAnotherOne() {
        answer("abc", sum = "0123")
        assertTrue("its checksum differs" in refusal().orEmpty())
        answer("""{"error":"its server does not answer"}""", 409)
        assertEquals("Its server does not answer", refusal())
    }

    /** A connection that breaks is taken up where it broke. */
    @Test fun goesOnWhereItBroke() {
        val whole = "a".repeat(3_000_000)
        val sum = "2a152c894398719c0570f83fac34ac03a0f6e8e474b995c2403aa5434f7b9dd4"
        server.dispatcher = object : mockwebserver3.Dispatcher() {
            private var asked = 0
            override fun dispatch(request: mockwebserver3.RecordedRequest): MockResponse {
                val from = request.headers["Range"]?.removePrefix("bytes=")?.removeSuffix("-")?.toInt()
                val answer = MockResponse.Builder().addHeader("X-Content-SHA256", sum).code(if (from == null) 200 else 206).body(whole.drop(from ?: 0))
                return (if (asked++ == 0) answer.onResponseBody(SocketEffect.CloseSocket()) else answer).build()
            }
        }
        assertEquals(whole, download())
        assertEquals(2, server.requestCount)
    }

    /** The device being full is no reason to ask the server again. */
    @Test fun aFullDeviceIsSaid() = runBlocking {
        answer("abc", sum = abc)
        val said = try { BackupFile.download(client, "/b") { _, _ -> throw IOException("ENOSPC") }; null } catch (e: IOException) { e.message }
        assertEquals("ENOSPC", said)
        assertEquals(1, server.requestCount)
    }

    @Test fun asksForItsNameAlone() = runBlocking {
        answer("a", 206) { addHeader("Content-Disposition", """attachment; filename="shop-20261222.dump"""") }
        assertEquals("shop-20261222.dump", BackupFile.name(client, "/backups/b/download"))
        assertEquals("bytes=0-0", server.takeRequest().headers["Range"])
        assertEquals("backup", BackupFile.named(null))
        assertEquals("passwd", BackupFile.named("""attachment; filename="../../etc/passwd""""))
        assertEquals("Lädchen 1.dump", BackupFile.named("attachment; filename*=UTF-8''L%C3%A4dchen%201.dump"))
    }

    @Test fun knowsAFileByItsChecksum() = runBlocking {
        val file = File.createTempFile("backup", null)
        try {
            file.writeText("abc")
            assertEquals(abc, BackupFile.checksum(file))
            // Longer than the piece that is read at a time.
            file.writeBytes(ByteArray(3_000_000) { 0x61 })
            assertEquals("2a152c894398719c0570f83fac34ac03a0f6e8e474b995c2403aa5434f7b9dd4", BackupFile.checksum(file))
        } finally { file.delete() }
        Unit
    }
}
