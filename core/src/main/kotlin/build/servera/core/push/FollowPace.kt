package build.servera.core.push

import java.time.Duration

/** How often a deploy begun on this phone is asked about: often at first, when most of them finish, then seldom. */
object FollowPace {
    /** After this the phone stops asking; the deploy itself goes on. */
    val LONGEST: Duration = Duration.ofHours(1)

    /** How long to wait before asking again; null when it was followed long enough. */
    fun wait(since: Duration): Duration? = when {
        since >= LONGEST -> null
        since < Duration.ofMinutes(2) -> Duration.ofSeconds(4)
        since < Duration.ofMinutes(10) -> Duration.ofSeconds(10)
        else -> Duration.ofSeconds(30)
    }
}
