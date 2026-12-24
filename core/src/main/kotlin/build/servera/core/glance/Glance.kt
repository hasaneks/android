package build.servera.core.glance

import build.servera.core.APIClient
import build.servera.core.APIError
import build.servera.core.Installation
import build.servera.core.NeedsList
import build.servera.core.ProjectSummary
import build.servera.core.Tone
import build.servera.core.Word
import build.servera.core.Words
import build.servera.core.attempt
import build.servera.core.isDemo
import build.servera.core.Id
import build.servera.core.Format
import java.io.IOException
import java.net.URLEncoder
import java.time.Instant
import kotlinx.serialization.Serializable
import java.util.UUID

/**
 * How everything is, for the status widget: the dashboard's one state and the first of what needs someone
 * (GET /needs, ADR 0101), of the installation the app shows.
 */
@Serializable
data class Glance(
    val state: State, val installation: Id? = null,
    /** The installation's address, only where the app knows more than one. */
    val name: String? = null,
    /** How many need someone, and the first of them. */
    val count: Int = 0, val needs: List<Need> = emptyList(),
    /** What makes "All fine" true, in the server's words. */
    val facts: List<String> = emptyList(),
    /** Why it cannot be told. */
    val why: String? = null,
) {
    enum class State { Fine, Needs, Unknown, NotConnected }

    /** `address`: where it is mended, as an address of the dashboard. */
    @Serializable
    data class Need(val title: String, val reason: String?, val place: String?, val broken: Boolean, val address: String) {
        val line: String? get() = listOfNotNull(reason, place).filter { it.isNotEmpty() }.joinToString(" · ").ifEmpty { null }
    }

    /** It got no answer, or none that could be read. */
    val silent: Boolean get() = state == State.Unknown && why == SILENT

    /** What was seen too long ago to be claimed any more. */
    fun stale(since: Instant): Glance =
        if (state != State.Fine && state != State.Needs) this
        else Glance(State.Unknown, installation, name, why = "Last seen at ${Format.time(since, false)}")

    /** The state in the words of the bar. */
    val word: Word
        get() = when (state) {
            State.Fine -> Words.needs("fine", 0, false)
            State.Needs -> Words.needs("needs", count, needs.any { it.broken })
            State.Unknown -> Words.needs("unknown", 0, false)
            State.NotConnected -> Word("Not connected", Tone.Neutral)
        }

    /** One thing alone is said itself, instead of being counted. */
    val headline: String get() = needs.firstOrNull()?.title?.takeIf { state == State.Needs && count == 1 } ?: word.label

    /** Under the headline, a line for each: why and where, or the first of several. */
    val lines: List<String>
        get() = when (state) {
            State.Fine -> emptyList()
            State.Needs -> if (count == 1) listOfNotNull(needs.firstOrNull()?.reason, needs.firstOrNull()?.place).filter { it.isNotEmpty() } else needs.take(2).map { it.title }
            State.Unknown, State.NotConnected -> listOfNotNull(why)
        }

    /** Opens what it speaks of: the one thing, or the list. */
    val link: String get() = needs.firstOrNull()?.takeIf { state == State.Needs && count == 1 }?.let(::link) ?: link(if (state == State.Needs) "&show=state" else "")
    fun link(to: Need): String = link("&at=" + URLEncoder.encode(to.address, "UTF-8").replace("+", "%20"))
    private fun link(more: String) = "servera://open" + (installation?.let { "?installation=$it$more" } ?: "")

    companion object {
        private const val SILENT = "Servera does not answer"
        val demo = listOf("All 9 services online", "All 4 addresses answer", "Newest backup 2 hr ago", "Every disk has room")

        fun of(list: NeedsList, installation: UUID?, name: String?) = Glance(
            when (list.state) { "fine" -> State.Fine; "needs" -> State.Needs; else -> State.Unknown }, installation, name, list.count,
            listOf("broken", "waiting").flatMap { rank -> list.rows.filter { it.rank == rank } }.map { Need(it.says, it.detail?.let(Words::brief), it.place, it.rank == "broken", it.action.url) },
            // How much traffic there is proves nothing; and a line has room for one thing each.
            list.facts.filter { it.fresh && it.id != "requests" }.map { it.text.substringBefore(';') },
            if (list.state != "fine" && list.state != "needs") "The last check is too old" else null,
        )

        /** Asks the installation the app shows, with this phone's token; `several`: the app knows more than one. */
        suspend fun load(shown: Installation?, several: Boolean, token: String?): Glance {
            shown ?: return Glance(State.NotConnected, why = "Open Servera to connect")
            // The demo answers inside the app only.
            if (shown.isDemo) return Glance(State.Fine, shown.id, facts = demo)
            val name = shown.title.takeIf { several }
            val signedOut = Glance(State.NotConnected, shown.id, name, why = "Open Servera to sign in again")
            val client = APIClient(shown.server, token ?: return signedOut)
            return try { of(client.get<NeedsList>("/needs"), shown.id, name) } catch (e: IOException) {
                val refused = (e as? APIError)?.status
                // An installation from before it kept the list: what its projects say of themselves.
                val projects = if (refused == 404) attempt { client.get<List<ProjectSummary>>("/projects") } else null
                val down = projects?.filter { it.failing > 0 }
                when {
                    refused == 401 -> signedOut
                    down != null -> Glance(if (down.isEmpty()) State.Fine else State.Needs, shown.id, name, down.size, down.map { Need("${it.name} is down", null, null, true, "/projects/${it.id}") })
                    else -> Glance(State.Unknown, shown.id, name, why = SILENT)
                }
            }
        }
    }
}
