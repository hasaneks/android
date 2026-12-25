package build.servera.core.extensions

import build.servera.core.APIClient
import build.servera.core.APIError
import build.servera.core.JSONValue
import build.servera.core.Tone
import build.servera.core.instantOrNull
import build.servera.core.uuidOrNull
import java.time.Instant
import java.util.UUID

// Extensions as the server tells of them (its ADR 0129 and docs/architecture/extensions.md). What an extension puts
// on its page was written by somebody else and may come from a newer server: it is read block by block and row by
// row, and what this version does not know never costs the rest of the page.

/** An extension that is installed, ready to be drawn. */
data class InstalledExtension(
    val id: UUID, val name: String, val about: String, val standing: Standing, val tone: Tone, val busy: Boolean,
    /** How it is, in a word or two: "Running", "Starting", "Leaving". */
    val label: String,
    val heardAt: Instant?,
    /** Off when it has not been heard from: its pages stay, its buttons do nothing. */
    val answers: Boolean,
    /** Being removed: it takes back what it made, and nothing can be pressed on it any more. */
    val isLeaving: Boolean,
    val hasUpdate: Boolean,
) {
    /** Whether Servera read its code, and where it comes from: "github.com/someone/night-lamp". */
    data class Standing(val reviewed: Boolean, val from: String) {
        val words: String get() = if (reviewed) "Reviewed by Servera" else "Not reviewed"
        /** What that means. */
        val means: String get() = when {
            reviewed -> "We read the code of this version. A new version is reviewed again before you are offered it."
            // One in development comes from no address.
            from.isEmpty() -> "Nobody at Servera has read this code."
            else -> "Nobody at Servera has read this code. Install it only if you trust who made it: $from"
        }
    }

    companion object {
        fun of(v: JSONValue): InstalledExtension? {
            val standing = v["standing"]
            val reviewed = standing["reviewed"].bool
            val from = standing["from"].string
            return InstalledExtension(
                uuidOrNull(v["id"].string) ?: return null, v["name"].string ?: return null, v["about"].string.orEmpty(),
                // What does not say that it was reviewed was not.
                if (reviewed == null || from == null) Standing(false, "") else Standing(reviewed, from),
                toneNamed(v["tone"].string), v["busy"].bool == true, v["label"].string.orEmpty(), instantOrNull(v["heardAt"].string), v["answers"].bool == true,
                v["state"].string == "leaving", v["update"].obj != null,
            )
        }
    }
}

/** The tone of a newer server is drawn as neutral. */
internal fun toneNamed(raw: String?): Tone = Tone.entries.firstOrNull { it.name.lowercase() == raw } ?: Tone.Neutral

/** What became of a button of an extension. */
data class ExtensionPress(
    val id: String,
    /** waiting, taken, done, failed, not-taken or unknown. */
    val state: String,
    val say: String? = null,
    /** The page to go to. */
    val open: String? = null,
    /** What is wrong with an answer, by its field. */
    val fields: Map<String, String> = emptyMap(),
) {
    val isOver: Boolean get() = state != "waiting" && state != "taken"

    companion object {
        fun of(v: JSONValue): ExtensionPress? = ExtensionPress(v["id"].string ?: return null, v["state"].string ?: return null, v["say"].string, v["open"].string, wrong(v))
        /** What is wrong with which answer, as a press or a refusal says it. */
        internal fun wrong(v: JSONValue): Map<String, String> = v["fields"].obj.orEmpty().mapNotNull { (id, says) -> says.string?.let { id to it } }.toMap()
    }
}

private fun <T : Any> T?.read(): T = this ?: throw APIError(200, APIError.APART)

suspend fun APIClient.extensions(): List<InstalledExtension> = get<JSONValue>("/extensions").array.read().mapNotNull(InstalledExtension::of)
suspend fun APIClient.extension(id: UUID): InstalledExtension = InstalledExtension.of(get("/extensions/$id")).read()
suspend fun APIClient.extensionPage(id: UUID, page: String): ExtUI.Page = ExtUI.Page.of(get("/extensions/$id/pages/$page", mapOf("level" to "1"))).read()
suspend fun APIClient.press(id: UUID, body: PressBody): ExtensionPress = ExtensionPress.of(call<JSONValue, PressBody>("POST", "/extensions/$id/presses", body)).read()
/** How a press goes; it waits a while for news. */
suspend fun APIClient.pressed(id: UUID, press: String): ExtensionPress = ExtensionPress.of(get("/extensions/$id/presses/$press", mapOf("wait" to "25"))).read()
