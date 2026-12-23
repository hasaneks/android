package build.servera.core.terminal

import build.servera.core.APIClient
import build.servera.core.Demo
import build.servera.core.ErrorBody
import build.servera.core.Http
import build.servera.core.Json
import build.servera.core.service.upper
import kotlinx.serialization.Serializable
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.util.Base64
import java.util.UUID

/** Which program a terminal runs: a shell, or a database's own client (psql, mysql, valkey-cli, mongosh), which the server allows project admins only. */
enum class TermMode(val said: String) { Shell("shell"), Db("db") }

/** How a session came to its end. */
sealed interface TermEnd {
    data class Exit(val code: Int) : TermEnd
    /** The image has no shell to open. */
    data object NoShell : TermEnd
    /** The connection broke; the shell went with it. */
    data object Lost : TermEnd
    /** This person may not open one: another try is answered the same. */
    data class Refused(val message: String) : TermEnd
    data class Failed(val message: String) : TermEnd

    /** Nothing is won by another try. */
    val isFinal: Boolean get() = this is Refused || this == NoShell

    /** Why nothing runs in the terminal any more, in one line. */
    fun line(name: String, running: Boolean, replaced: Boolean): String = when {
        this == NoShell -> "This image has no shell"
        this is Refused -> upper(message)
        !running -> "$name is not running any more"
        this is Failed -> upper(message)
        replaced -> "A newer deployment took its place"
        this is Exit -> if (code == 0) "The session ended" else "The session ended with exit code $code"
        else -> "The connection was lost"
    }
}

/** Where a terminal session is: not on screen yet, on its way, open, or over. */
sealed interface TermState {
    data object Idle : TermState
    data object Connecting : TermState
    data object Open : TermState
    data class Over(val end: TermEnd) : TermState
}

/**
 * The exec WebSocket's messages (internal/server/exec.go): stdin, resize and eof go up; stdout, stderr, exit
 * and error come down, their bytes in base64.
 */
@Serializable
internal data class TermMessage(val type: String, val data: String? = null, val cols: Int? = null, val rows: Int? = null, val code: Int? = null, val message: String? = null)

/**
 * One session on GET /services/{id}/exec, the WebSocket `servera ssh` uses: the device's token on the upgrade,
 * JSON text frames both ways. A new session is a new connection; nothing is used again.
 *
 * `output` (bytes for the screen) and `onState` are called in order, from a thread of the network's.
 */
class TermConnection(
    private val client: APIClient, private val service: UUID, private val environment: UUID, private val mode: TermMode, private val replica: Int,
    private val output: (ByteArray) -> Unit, private val onState: (TermState) -> Unit, private val http: OkHttpClient = Http.client,
) {
    private val lock = Any()
    private var socket: WebSocket? = null
    private var demo: DemoShell? = null
    private var size = 0 to 0
    private var opened = false
    private var typed = false
    private var finished = false

    fun start(cols: Int, rows: Int) {
        size = cols to rows
        val url = client.url("/services/$service/exec", mapOf(
            "environment" to environment.toString(), "mode" to mode.said, "tty" to "1", "replica" to replica.toString(), "cols" to cols.toString(), "rows" to rows.toString(),
        ))
        if (url.host == Demo.HOST) {
            opened = true
            onState(TermState.Open)
            demo = DemoShell(output) { finish(TermEnd.Exit(0)) }.apply { start() }
            return
        }
        onState(TermState.Connecting)
        socket = http.newWebSocket(client.request(url).build(), Listener())
    }

    /** What the person typed or a key of the bar sent. */
    fun send(bytes: ByteArray) {
        if (!opened || finished) return
        demo?.let { return it.typed(bytes) }
        typed = true
        post(TermMessage("stdin", data = Base64.getEncoder().encodeToString(bytes)))
    }

    fun resize(cols: Int, rows: Int) {
        synchronized(lock) {
            if (cols <= 0 || rows <= 0 || size == cols to rows) return
            size = cols to rows
            // One that is not open yet is told as it opens.
            if (opened && !finished && demo == null) post(TermMessage("resize", cols = cols, rows = rows))
        }
    }

    /** Ends the session: an end of input for the program, then the socket closed. */
    fun close() {
        val over = synchronized(lock) { finished.also { finished = true } }
        if (opened && !over && demo == null) post(TermMessage("eof"))
        if (opened) socket?.close(1000, null) else socket?.cancel()
    }

    /** Frames go out in the order they were made. */
    private fun post(message: TermMessage) { socket?.send(Json.api.encodeToString(TermMessage.serializer(), message)) }

    private fun finish(end: TermEnd) {
        if (synchronized(lock) { finished.also { finished = true } }) return
        onState(TermState.Over(end))
    }

    private inner class Listener : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            synchronized(lock) {
                if (finished) return
                socket = webSocket
                post(TermMessage("resize", cols = size.first, rows = size.second))
                opened = true
            }
            onState(TermState.Open)
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) = onMessage(webSocket, bytes.utf8())

        override fun onMessage(webSocket: WebSocket, text: String) {
            if (finished) return
            val m = runCatching { Json.api.decodeFromString(TermMessage.serializer(), text) }.getOrNull() ?: return
            when (m.type) {
                "stdout", "stderr" -> m.data?.let { data -> runCatching { Base64.getDecoder().decode(data) }.getOrNull()?.let(output) }
                "exit" -> { val code = m.code ?: 0; finish(if (mode == TermMode.Shell && (code == 126 || code == 127) && !typed) TermEnd.NoShell else TermEnd.Exit(code)) }
                "error" -> finish(TermEnd.Failed(m.message?.ifEmpty { null } ?: "The terminal could not start"))
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null); finish(TermEnd.Lost) }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            if (finished) return
            if (opened) return finish(TermEnd.Lost)
            val said = response?.let { runCatching { Json.api.decodeFromString(ErrorBody.serializer(), it.body.string()).error }.getOrNull() }
            finish(when {
                response?.code == 426 -> TermEnd.Failed("A proxy in front of Servera does not let WebSockets through")
                said.isNullOrEmpty() -> TermEnd.Failed("Servera did not answer")
                response?.code == 403 -> TermEnd.Refused(said)
                else -> TermEnd.Failed(said)
            })
        }
    }
}

/** In the demo there is no container: a small shell answers a few commands, so the terminal can be tried. */
internal class DemoShell(private val output: (ByteArray) -> Unit, private val ended: () -> Unit) {
    private val line = ArrayList<Byte>()

    private fun say(text: String) = output(text.toByteArray())
    fun start() = say(PROMPT)

    fun typed(bytes: ByteArray) {
        for (byte in bytes) when (byte.toInt()) {
            13, 10 -> {
                val command = line.toByteArray().decodeToString().trim()
                line.clear()
                if (command == "exit") { say("\r\n"); return ended() }
                val answer = answer(command)
                say("\r\n$answer${if (answer.isEmpty()) "" else "\r\n"}$PROMPT")
            }
            127, 8 -> if (line.isNotEmpty()) { line.removeAt(line.lastIndex); say("\b \b") }
            3 -> { line.clear(); say("^C\r\n$PROMPT") }
            in 0..31 -> {}
            else -> { line += byte; output(byteArrayOf(byte)) }
        }
    }

    private fun answer(command: String): String = when (val program = command.substringBefore(' ')) {
        "" -> ""
        "ls" -> "Dockerfile  node_modules  package.json  public  server.js  src"
        "pwd" -> "/app"
        "whoami" -> "root"
        "hostname" -> "worker-7c9f6d"
        "uptime" -> " 11:42:07 up 3 days,  4:18,  load average: 0.08, 0.05, 0.01"
        "ps" -> "PID   USER     TIME  COMMAND\r\n    1 root      0:12 node server.js\r\n   42 root      0:00 sh"
        "env" -> "NODE_ENV=production\r\nPORT=8080\r\nSERVERA_PRIVATE_DOMAIN=worker.servera.internal"
        else -> "$program: this is the demo's shell (try ls, ps or env); your own installation opens a real one."
    }

    private companion object { const val PROMPT = "/app # " }
}

/** What a terminal is told before the next session writes to it: whatever the last program left on (its own screen, a hidden caret, colours) goes with it. */
val TERMINAL_AFRESH: ByteArray = "\u001b[?1049l\u001b[!p\u001b[?25h\u001b[0m\r\n".toByteArray()
