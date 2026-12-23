package build.servera.core.project

import build.servera.core.Format
import build.servera.core.Id
import build.servera.core.Time
import kotlinx.serialization.Serializable
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** One of your tokens, as GET /tokens lists it. */
@Serializable
data class ProjectToken(
    val id: Id, val name: String, val prefix: String = "", val role: String? = null, val projects: List<Id>? = null,
    val createdAt: Time, val lastUsedAt: Time? = null, val expiresAt: Time? = null,
    /** What would lose data or open it to strangers waits for a person's yes (ADR 0108). */
    val asks: Boolean? = null,
) {
    enum class State { Live, Soon, Expired }

    fun state(now: Instant = Instant.now()): State {
        val left = expiresAt?.let { Duration.between(now, it) } ?: return State.Live
        return if (left <= Duration.ZERO) State.Expired else if (left < Duration.ofDays(7)) State.Soon else State.Live
    }

    /**
     * It does what would lose data or open it to strangers without a yes. One that only reads has nothing to
     * ask, and an installation that does not know of it says nothing.
     */
    val doesNotAsk: Boolean get() = asks == false && role != "viewer"

    /** What is to be known of one without opening its menu; one that ended has nothing more to say. */
    fun note(now: Instant = Instant.now()): String? = state(now).takeIf { it != State.Expired }?.let { state ->
        listOfNotNull(if (state == State.Soon) "Stops working ${Format.ago(expiresAt, now)}" else null, if (doesNotAsk) "Does Not Ask" else null).joinToString(" · ").ifEmpty { null }
    }

    /** On a phone the room is for the names. */
    fun used(wide: Boolean, now: Instant = Instant.now()): String =
        if (state(now) == State.Expired) "Expired" else lastUsedAt?.let { "${if (wide) "Used " else ""}${Format.ago(it, now)}" } ?: "Not used yet"

    /** What tells one of a project's from the next, a line each. */
    fun facts(now: Instant = Instant.now()): List<String> = listOf(
        "$prefix…",
        when (role) { "member" -> "Deploy"; "viewer" -> "Read only"; else -> "Full" },
        "Created ${Format.ago(createdAt, now)}",
        expiresAt?.let { "${if (state(now) == State.Expired) "Expired" else "Expires"} ${Format.shortDate(it)}" } ?: "Never expires",
    )
}

/**
 * Those made for one project alone, the last used first; one that was not used yet stands where it was made,
 * and those that ended come last.
 */
fun List<ProjectToken>.of(project: UUID, now: Instant = Instant.now()): List<ProjectToken> =
    filter { it.projects == listOf(project) }.sortedWith(compareBy<ProjectToken> { it.state(now) == ProjectToken.State.Expired }.thenByDescending { it.lastUsedAt ?: it.createdAt })
