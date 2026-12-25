package build.servera.core.approve

import build.servera.core.APIClient
import build.servera.core.Destination
import build.servera.core.Format
import build.servera.core.Id
import build.servera.core.NeedsList
import build.servera.core.Place
import build.servera.core.Time
import build.servera.core.Unread
import build.servera.core.uuidOrNull
import build.servera.core.words
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.Instant
import java.util.UUID

/**
 * What an agent or a script wants to do and waits for a person's yes to (ADR 0108 in servera-build/servera;
 * GET /approvals/{id}). What an installation does not say only leaves a line or a button away.
 */
@Serializable
data class Approval(
    val id: Id,
    /** One that a later installation says and this version does not know is [State.Unknown]. */
    val state: State = State.Unknown,
    /** What the agent says it is called; the token's name is certain. */
    val asker: String,
    val token: String = "",
    /** What it wants, as it reads after "wants to". */
    val what: String,
    val facts: List<String> = emptyList(),
    /** A yes is for this long instead of for once. */
    val forMinutes: Int? = null,
    val canAnswer: Boolean = false,
    val canTakeBack: Boolean = false,
    /** What was allowed has begun. */
    val used: Boolean = false,
    val createdAt: Time,
    val expiresAt: Time,
    val decidedAt: Time? = null,
    val decidedBy: String? = null,
    val decidedOn: String? = null,
) {
    @Serializable
    enum class State {
        @SerialName("waiting") Waiting,
        @SerialName("allowed") Allowed,
        @SerialName("refused") Refused,
        @SerialName("expired") Expired,
        /** Whatever became of it, nobody is asked any more. */
        Unknown,
    }

    // The page's words (web/src/features/approve/words.ts).

    val title: String
        get() = when (state) {
            State.Waiting -> "$asker wants to $what"
            State.Allowed -> "Allowed"
            State.Refused -> "Not Allowed"
            State.Expired -> "Nobody Answered"
            State.Unknown -> "No Longer Waiting"
        }

    private val forHours: Boolean get() = (forMinutes ?: 0) > 0
    /** The yes says how much it is for. */
    val allowLabel: String get() = if (forHours) "Allow for an Hour" else "Allow Once"

    /** What the owner of the device is asked for a yes. */
    val reason: String get() = "Allow $asker to $what"

    /** Under the buttons, a line each: who may not answer, which token asks, and until when. */
    fun askedLines(now: Instant = Instant.now()): List<String> = listOfNotNull(
        if (canAnswer) null else "Your role here cannot answer this",
        "${if (token.isEmpty()) "" else "Token “$token” · "}${Format.ago(createdAt, now)}",
        "Without an answer it is refused at ${clock(expiresAt)}",
    )

    /** What an answer means; `here` when it was given on this page a moment ago. */
    fun outcome(here: Boolean, now: Instant = Instant.now()): String {
        val wanted = "$asker wanted to $what."
        if (state == State.Unknown) return wanted
        if (state == State.Expired) return "$wanted It was refused, and nothing was changed."
        val on = decidedOn?.takeIf { it.isNotEmpty() }?.let { " on $it" }.orEmpty()
        val at = decidedAt?.let { ", ${Format.ago(it, now)}" }.orEmpty()
        val who = if (here) null else "$wanted ${decidedBy?.takeIf { it.isNotEmpty() } ?: "Someone"} answered$on$at."
        return listOfNotNull(who, follows(now)).joinToString(" ")
    }

    /** What stands since the answer, and until when. */
    private fun follows(now: Instant): String? {
        val until = if (expiresAt > now) clock(expiresAt) else null
        if (state == State.Refused) return until?.let { "The same is refused until $it." }
        if (used) return "It went ahead."
        if (until == null) return if (forHours) "The hour is over." else "It was not done in time."
        return if (forHours) "$asker can work in this database until $until." else "$asker can do this once, until $until."
    }

    companion object {
        /** Why it could not be read or answered (troubleOf in web/src/features/auth/words.ts). */
        fun trouble(error: Throwable): String {
            if (Unread.isAway(error)) return if (Unread.why(error) == "This device is offline") "This device is offline." else "Cannot reach Servera. Try again in a moment."
            val says = error.words
            return if (says.lastOrNull()?.let { it in ".!?…" } == true) says else "$says."
        }

        private fun clock(date: Instant) = Format.time(date, seconds = false)
    }
}

suspend fun APIClient.approval(id: UUID): Approval = get("/approvals/$id")

/** Those that wait for a person, the oldest first. */
suspend fun APIClient.approvals(): List<Approval> = get("/approvals")

/** A no also takes back a yes that was not used. */
suspend fun APIClient.answer(id: UUID, allow: Boolean): Approval = act("POST", "/approvals/$id/${if (allow) "allow" else "refuse"}")

/** The notifications that ask for a yes, which are taken away once nobody waits for the answer. */
object ApprovalNotices {
    /** The place a question's link leads to. */
    fun address(id: UUID): String = "/approve/$id"

    /** The questions in the list of what needs someone. */
    fun waiting(list: NeedsList?): Set<UUID> = list?.rows.orEmpty().mapNotNull { row -> row.id.takeIf { it.startsWith("approval:") }?.let { uuidOrNull(it.drop(9)) } }.toSet()

    /** The question a notification's link leads to, and the installation that asks. */
    fun question(link: String): Pair<UUID, UUID>? {
        val to = Destination.of(link) ?: return null
        return (to.address?.let(Place::of)?.question ?: return null) to to.installationID
    }
}
