package build.servera.app.pages.terminal

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.core.content.edit
import build.servera.app.model.Store
import build.servera.core.APIClient
import build.servera.core.service.settings
import build.servera.core.terminal.TERMINAL_AFRESH
import build.servera.core.terminal.TermConnection
import build.servera.core.terminal.TermEnd
import build.servera.core.terminal.TermMode
import build.servera.core.terminal.TermState
import build.servera.design.Clipboard
import java.util.UUID
import kotlin.math.roundToInt
import org.connectbot.terminal.ModifierManager
import org.connectbot.terminal.TerminalEmulator
import org.connectbot.terminal.TerminalEmulatorFactory

/**
 * The terminal sessions of the project in view, one per service: a session outlives the page that shows it, so
 * coming back to it finds the shell where it was. They end when the project closes, or when a session for
 * another program or replica takes a service's place.
 */
@Stable
internal class TermSessions : AutoCloseable {
    private val sessions = HashMap<UUID, TermSession>()
    /** What each service's terminal runs, and in which replica. */
    val modes = mutableStateMapOf<UUID, TermMode>()
    val replicas = mutableStateMapOf<UUID, Int>()

    /**
     * The service's session for this program and replica: the one there is, or a new one in its place. It stays
     * when a newer deployment comes, to say that its own is gone.
     */
    fun session(client: APIClient, key: TermSession.Key, deployment: UUID, context: Context): TermSession {
        sessions[key.service]?.let { if (it.key == key) return it else it.close() }
        return TermSession(client, key, deployment, context.applicationContext).also { sessions[key.service] = it }
    }

    /** What was opened in a service before, whatever runs now. */
    fun opened(service: UUID): TermSession? = sessions[service]

    override fun close() {
        sessions.values.forEach { it.close() }
        sessions.clear()
    }
}

/**
 * One terminal session: the emulator, and its connection. It connects the first time a page lays it out, and
 * tells the server whenever its size changes (a rotation, an unfolding, a pinch).
 */
@Stable
internal class TermSession(private val client: APIClient, val key: Key, deployment: UUID, private val context: Context) : ModifierManager {
    data class Key(val service: UUID, val environment: UUID, val mode: TermMode, val replica: Int)

    /** The deployment it runs in. */
    var deployment by mutableStateOf(deployment)
        private set
    var state by mutableStateOf<TermState>(TermState.Idle)
        private set
    /** Something is on its screen. */
    var printed by mutableStateOf(false)
        private set
    /** Why the last one ended: it stays while the next one is on its way. */
    var end by mutableStateOf<TermEnd?>(null)
        private set
    /** What Enter does once it is over. */
    var again: () -> Unit = {}
    /** Ctrl waits for its key. */
    var ctrl by mutableStateOf(false)
    /** The keyboard is wanted. */
    var typing by mutableStateOf(false)
    var fontSize by mutableIntStateOf(Store.settings.getInt(FONT_SIZE, 13).coerceIn(9, 24))
        private set

    private val main = Handler(Looper.getMainLooper())
    private var connection: TermConnection? = null
    private var closed = false

    val emulator: TerminalEmulator = TerminalEmulatorFactory.create(
        onKeyboardInput = ::typed, onResize = { laidOut() },
        onClipboardCopy = { text -> Clipboard.copy(context, text) }, autoDetectUrls = true, boldAsBright = false,
    )

    /** The emulator has its size: open the session with it, or tell the open one. */
    fun laidOut() {
        val size = emulator.dimensions
        if (closed || size.columns < 2 || size.rows < 2) return
        connection?.let { return it.resize(size.columns, size.rows) }
        lateinit var mine: TermConnection
        mine = TermConnection(client, key.service, key.environment, key.mode, key.replica, output = { bytes ->
            if (connection === mine) {
                emulator.writeInput(bytes)
                main.post { if (connection === mine) { printed = true; end = null } }
            }
        }, onState = { next -> main.post { if (connection === mine) { state = next; if (next is TermState.Over) end = next.end } } })
        connection = mine
        mine.start(size.columns, size.rows)
    }

    /** A new session in place of this one, under what is there. */
    fun restart(deployment: UUID) {
        connection?.close()
        connection = null
        this.deployment = deployment
        if (printed) emulator.writeInput(TERMINAL_AFRESH)
        state = TermState.Connecting
        laidOut()
    }

    /** What a keyboard or the row of keys wrote. */
    fun typed(bytes: ByteArray) {
        if (state is TermState.Over) { if (13.toByte() in bytes) again() } else connection?.send(bytes)
    }

    /** Larger or smaller type: the server hears of the new columns and rows. */
    fun setFontSize(size: Float) {
        val next = size.roundToInt().coerceIn(9, 24)
        if (next == fontSize) return
        fontSize = next
        Store.settings.edit { putInt(FONT_SIZE, next) }
    }

    fun close() {
        closed = true
        connection?.close()
        connection = null
        // Its screen may still be on the way out, and draws from it until then.
        main.postDelayed({ emulator.close() }, 2000)
    }

    override fun isCtrlActive(): Boolean = ctrl
    override fun isAltActive(): Boolean = false
    override fun isShiftActive(): Boolean = false
    override fun clearTransients() { ctrl = false }

    private companion object { const val FONT_SIZE = "terminal.fontSize" }
}
