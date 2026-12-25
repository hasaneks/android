package build.servera.core.extensions

import build.servera.core.APIClient
import build.servera.core.APIError
import build.servera.core.JSONValue
import build.servera.core.Unread
import build.servera.core.said
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable
import java.util.UUID

/** What is sent for a press. `key` stands for one press of a person: sent twice, it is done once. */
@Serializable
data class PressBody(val key: String, val page: String, val action: String, val block: String? = null, val row: String? = null, val seen: String, val input: Map<String, JSONValue>? = null)

/**
 * One press of an extension's button, from the finger to what came of it. The extension fetches it from the server
 * and answers when it is done, so this waits; nothing here ever presses a second time.
 */
class ExtensionPressing(
    private val send: suspend (PressBody) -> ExtensionPress,
    /** Asks how the press goes, and waits a while for news. */
    private val ask: suspend (String) -> ExtensionPress,
    private val pause: Long = 2000,
    /** How long nobody may answer before it is not known how it went, in milliseconds. */
    private val silence: Long = 600_000,
) {
    constructor(client: APIClient, id: UUID) : this({ client.press(id, it) }, { client.pressed(id, it) })

    sealed interface End {
        data class Done(val say: String?, val open: String?) : End
        /** Why, and what is wrong with which answer. */
        data class Failed(val why: String, val fields: Map<String, String> = emptyMap()) : End
        /** The page is no longer what was pressed. */
        data object Changed : End
        /** The server did not answer, so nobody can tell whether it has the press. Pressed again with the same key it is still done once. */
        data class Unheard(val why: String) : End
    }

    suspend fun run(body: PressBody): End {
        var press = try { send(body) } catch (e: CancellationException) { throw e } catch (e: Exception) {
            // An answer that cannot be read may be that of a press it took.
            if (e !is APIError || Unread.isAway(e) || e.status < 400) return End.Unheard((e as Throwable).said)
            if (e.code == "changed") return End.Changed
            return End.Failed(e.message, e.body?.let { text -> runCatching { ExtensionPress.wrong(JSONValue.parse(text)) }.getOrNull() }.orEmpty())
        }
        var heard = System.nanoTime()
        fun since() = (System.nanoTime() - heard) / 1_000_000
        while (!press.isOver) {
            val asked = System.nanoTime()
            try {
                val before = press
                press = ask(press.id)
                heard = System.nanoTime()
                // One that does not wait for news is not asked without a pause.
                if (press == before && heard - asked < 1_000_000_000) delay(pause)
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                // It goes on at the server whether or not this hears of it.
                if ((e as? APIError)?.status in setOf(401, 403, 404) || since() > silence) return end(ExtensionPress(press.id, "unknown"))
                delay(pause)
            }
        }
        return end(press)
    }

    companion object {
        const val STILL = "Still working on it"
        const val MOVED = "This changed in the meantime. Look at it again."

        fun end(press: ExtensionPress): End {
            val say = press.say?.ifEmpty { null }
            return when (press.state) {
                "done" -> End.Done(say, press.open)
                "failed" -> End.Failed(say ?: if (press.fields.isEmpty()) "It did not work, and did not say why." else "", press.fields)
                "not-taken" -> End.Failed("It is not answering. Nothing was done.")
                else -> End.Failed("It did not say whether it finished.")
            }
        }
    }
}
