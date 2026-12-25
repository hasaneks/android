package build.servera.app.pages.settings.extensions

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import build.servera.core.APIClient
import build.servera.core.APIError
import build.servera.core.JSONValue
import build.servera.core.Tone
import build.servera.core.Unread
import build.servera.core.extensions.ExtUI
import build.servera.core.extensions.ExtensionPressing
import build.servera.core.extensions.InstalledExtension
import build.servera.core.extensions.PressBody
import build.servera.core.extensions.extension
import build.servera.core.extensions.extensionPage
import build.servera.design.Toasts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.UUID

/** The pages of extensions that were read last, so that the way back finds them as they were, with what is under way on them. */
class ExtensionScreens {
    private val held = LinkedHashMap<String, ExtensionScreen>(16, 0.75f, true)
    fun of(id: UUID, page: String, make: () -> ExtensionScreen): ExtensionScreen {
        held["$id/$page"]?.let { return it }
        for ((name, old) in held.toList()) if (held.size >= MOST && !old.isInView && !old.isWorking) held.remove(name)
        return make().also { held["$id/$page"] = it }
    }
    private companion object { const val MOST = 12 }
}

/** One page of an extension: what it says, and what was pressed on it. */
@Stable
class ExtensionScreen(
    val id: UUID, val page: String, private val client: APIClient, private val pressing: ExtensionPressing = ExtensionPressing(client, id),
    /** After how long it says that it goes on, in milliseconds. */
    private val patience: Long = 5000,
) {
    /** Said where a button was pressed: why it failed, or that it goes on. `by` is the button it is about: others may stand in the same place. */
    data class Said(val by: String, val text: String, val tone: Tone? = null)

    var ext by mutableStateOf<InstalledExtension?>(null)
        private set
    var view by mutableStateOf<ExtUI.Page?>(null)
        private set
    var failure by mutableStateOf<String?>(null)
        private set
    /** It is no longer installed, or never was. */
    var isGone by mutableStateOf(false)
        private set
    /** The extension is there, this page of it is not: not sent yet, or taken away. */
    var isMissing by mutableStateOf(false)
        private set
    private var shown = 0
    /** Off once somebody has gone on to another page: what comes of a press is told there, and leads nowhere. */
    val isInView: Boolean get() = shown > 0
    /** Where a page is drawn anew the new one comes before the old one goes. */
    fun appears() {
        // It is read anew, so what was said of an old press goes. That one still works stays.
        if (shown++ == 0) told.values.removeAll { it.by !in working }
    }
    fun leaves() { shown--; if (!isInView) asking = null }

    /** The buttons at work, by their id. */
    private val working = mutableStateMapOf<String, Unit>()
    private val told = mutableStateMapOf<String, Said>()
    /** The button whose dialog is open. */
    var asking by mutableStateOf<ExtUI.Button?>(null)

    /** The press nobody took, with its key: the same one again is the same press. */
    private val unheard = HashMap<String, PressBody>()

    suspend fun load(): Unit = coroutineScope {
        val asked = async { try { Result.success(client.extensionPage(id, page)) } catch (e: CancellationException) { throw e } catch (e: Exception) { Result.failure(e) } }
        try { ext = client.extension(id); isGone = false } catch (e: CancellationException) { throw e } catch (e: Exception) {
            asked.cancel()
            if ((e as? APIError)?.status == 404) isGone = true else failure = Unread.why(e)
            return@coroutineScope
        }
        asked.await().onSuccess { view = it; failure = null; isMissing = false }.onFailure {
            if ((it as? APIError)?.status == 404) { view = null; failure = null; isMissing = true } else failure = Unread.why(it)
        }
    }

    val isWorking: Boolean get() = working.isNotEmpty()
    fun isWorking(button: ExtUI.Button): Boolean = button.id in working
    /** A menu shows nothing of what was chosen in it: the place it stands does. */
    fun isWorking(menu: List<ExtUI.Button>): Boolean = menu.any { it.id in working }
    fun said(spot: String): Said? = told[spot]

    /** Presses it and waits for what comes of it. What went wrong is said where it was pressed, by the page or by the dialog that asked. */
    suspend fun press(button: ExtUI.Button, input: Map<String, JSONValue>? = null): ExtensionPressing.End? {
        if (button.id in working) return null
        working[button.id] = Unit
        told.remove(button.spot)
        val fresh = PressBody(UUID.randomUUID().toString(), page, button.action, button.block, button.row, button.seen, input)
        val body = unheard[button.id]?.takeIf { it.seen == fresh.seen && it.input == fresh.input } ?: fresh
        val end = try {
            coroutineScope {
                val still = launch { delay(patience); told[button.spot] = Said(button.id, ExtensionPressing.STILL) }
                try { pressing.run(body) } finally { still.cancel() }
            }
        } finally { working.remove(button.id); told.remove(button.spot) }
        unheard.remove(button.id)
        when (end) {
            is ExtensionPressing.End.Done -> {}
            is ExtensionPressing.End.Failed -> {
                // An answer about something that is not asked, or no longer, has no field to stand at.
                val atFields = if (asking?.id == button.id) button.fields.map { it.id } else emptyList()
                val text = end.why.ifEmpty { end.fields.filterKeys { it !in atFields }.minByOrNull { it.key }?.value.orEmpty() }
                if (text.isNotEmpty()) told[button.spot] = Said(button.id, text, Tone.Danger)
            }
            ExtensionPressing.End.Changed -> told[button.spot] = Said(button.id, ExtensionPressing.MOVED, Tone.Warning)
            is ExtensionPressing.End.Unheard -> { unheard[button.id] = body; told[button.spot] = Said(button.id, end.why, Tone.Danger) }
        }
        load()
        return end
    }

    /** What was said of it was read. That another one in its place still works stays. */
    fun forget(button: ExtUI.Button) { if (told[button.spot]?.by?.let { it !in working } == true) told.remove(button.spot) }

    /** Presses it, says what it says when it is done, and goes where it leads. */
    suspend fun run(button: ExtUI.Button, toasts: Toasts, input: Map<String, JSONValue>? = null, follow: (ExtUI.Way) -> Unit): ExtensionPressing.End? {
        val end = press(button, input)
        if (end is ExtensionPressing.End.Done) {
            // Elsewhere, and never in a dialog of ours, it says whose words these are.
            end.say?.let { if (isInView) toasts.show(it) else toasts.show(listOfNotNull(ext?.name, it).joinToString(": "), news = true) }
            // Who has gone on, or closed what was asked, is not taken away from where they are.
            val open = end.open
            if (open != null && open != page && ExtUI.isPage(open) && isInView && (!button.asks || asking?.id == button.id)) follow(ExtUI.Way.Page(open))
        } else if (!isInView) told[button.spot]?.let { toasts.fail(listOfNotNull(ext?.name, it.text).joinToString(": ")) }
        return end
    }
}
