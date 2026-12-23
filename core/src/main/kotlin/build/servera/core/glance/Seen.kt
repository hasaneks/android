package build.servera.core.glance

import kotlinx.serialization.Serializable
import java.time.Duration
import java.time.Instant

/** The widget's last look, kept with its time: the system may put the next one off for hours. */
@Serializable
data class Seen(val glance: Glance, private val millis: Long) {
    constructor(glance: Glance, at: Instant) : this(glance, at.toEpochMilli())

    val at: Instant get() = Instant.ofEpochMilli(millis)

    /** Older than this, or from a clock that was set back since: nobody can say that it still holds. */
    private fun old(now: Instant) = Duration.between(at, now).let { it >= HOLDS || it.isNegative }

    /** What may be said of it now. */
    fun shown(now: Instant): Glance = if (old(now)) glance.stale(at) else glance

    /** Whether to ask again: every time while something is wrong, every other time while all is fine. */
    fun due(now: Instant): Boolean = glance.state != Glance.State.Fine || old(now) || Duration.between(at, now) >= RESTS

    companion object {
        val HOLDS: Duration = Duration.ofHours(2)
        /** How often the phone is asked to wake the widget: the least Android allows. */
        val WAKES: Duration = Duration.ofMinutes(15)
        /** Half an hour, less what a wake may come early. */
        private val RESTS = Duration.ofMinutes(25)
    }
}
