package build.servera.core.backups

import build.servera.core.APIClient
import build.servera.core.APIError
import build.servera.core.Http
import build.servera.core.JSONValue
import build.servera.core.service.parts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URLDecoder
import java.security.MessageDigest
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** A backup's file on its way to this device: read a piece at a time, as it can be larger than the memory. */
object BackupFile {
    private const val PIECE = 1 shl 16

    private fun MessageDigest.take(input: InputStream, each: (ByteArray, Int) -> Unit = { _, _ -> }) {
        val piece = ByteArray(PIECE)
        while (true) {
            val n = input.read(piece)
            if (n < 0) return
            update(piece, 0, n)
            each(piece, n)
        }
    }

    private fun MessageDigest.hex() = digest().joinToString("") { "%02x".format(it) }

    suspend fun checksum(file: File): String = withContext(Dispatchers.IO) {
        MessageDigest.getInstance("SHA-256").also { sum -> file.inputStream().use { sum.take(it) } }.hex()
    }

    private fun open(client: APIClient, path: String, headers: Map<String, String>): Call {
        val request = client.request(client.url(path))
        for ((name, value) in headers) request.header(name, value)
        // As it was made: its checksum is that of the bytes themselves.
        return Http.client.newCall(request.header("Accept-Encoding", "identity").build())
    }

    private suspend fun <T> ask(client: APIClient, path: String, headers: Map<String, String> = emptyMap(), read: (Response) -> T): T {
        val call = open(client, path, headers)
        return withContext(Dispatchers.IO) {
            try {
                runInterruptible {
                    call.execute().use {
                        if (!it.isSuccessful) throw client.refused(it)
                        read(it)
                    }
                }
            } catch (e: IOException) {
                ensureActive()
                throw e
            }
        }
    }

    private fun APIClient.refused(response: Response): APIError {
        val said = runCatching { JSONValue.parse(response.peekBody(4096).string())["error"].string }.getOrNull()
        return APIError(response.code, said)
    }

    /** What a file is called, without fetching it: its first byte only. */
    suspend fun name(client: APIClient, path: String): String =
        ask(client, path, mapOf("Range" to "bytes=0-0")) { named(it.header("Content-Disposition")) }

    /** The name an answer gives its file; nothing of a path in it is followed. */
    internal fun named(disposition: String?): String {
        val said = disposition.orEmpty()
        val name = parts("""(?i)filename\*=utf-8''([^;]+)""", said)?.get(1)?.let { runCatching { URLDecoder.decode(it.replace("+", "%2B"), "UTF-8") }.getOrNull() }
            ?: parts("""(?i)filename="([^"]+)"""", said)?.get(1) ?: parts("""(?i)filename=([^;\s]+)""", said)?.get(1)
        return name?.substringAfterLast('/')?.substringAfterLast('\\')?.takeIf { it.isNotBlank() && it != "." && it != ".." && it != "download" } ?: "backup"
    }

    /**
     * The file, whole and as it was made, into `write`. A connection that breaks is taken up where it broke.
     * What was written of one that turns out to be another is for the caller to throw away.
     */
    suspend fun download(client: APIClient, path: String, pause: Duration = 2.seconds, progress: (Double) -> Unit = {}, write: (ByteArray, Int) -> Unit) {
        val sum = MessageDigest.getInstance("SHA-256")
        var done = 0L
        var known: String? = null
        var broken = 0
        while (true) {
            try {
                ask(client, path, if (done > 0) mapOf("Range" to "bytes=$done-") else emptyMap()) { response ->
                    val said = response.header("X-Content-SHA256")
                    if (done > 0 && (response.code != 206 || said != known)) throw Changed()
                    known = said
                    val length = response.body.contentLength()
                    val total = if (length > 0) done + length else 0
                    sum.take(response.body.byteStream()) { piece, n ->
                        try { write(piece, n) } catch (e: IOException) { throw NotKept(e) }
                        done += n
                        if (total > 0) progress(done.toDouble() / total)
                    }
                    if (total in (done + 1)..Long.MAX_VALUE) throw IOException("The answer ended early")
                }
                break
            } catch (e: NotKept) {
                throw e.why
            } catch (_: Changed) {
                throw APIError(0, DIFFERS)
            } catch (e: IOException) {
                if (e is APIError || done == 0L || broken++ >= 5) throw e
                delay(pause)
            }
        }
        if (known != null && sum.hex() != known) throw APIError(0, DIFFERS)
    }

    private const val DIFFERS = "The file is not the backup that was made: its checksum differs. Download it again."

    /** The device did not take it: asking the server again mends nothing. */
    private class NotKept(val why: IOException) : Exception(why)
    /** What there is to go on with is another file than the one that was begun. */
    private class Changed : Exception()
}
