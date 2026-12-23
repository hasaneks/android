package build.servera.core

import java.io.IOException

/** Why something could not be read, in one line. */
object Unread {
    private const val AWAY = "Servera did not answer"
    private const val OFFLINE = "This device is offline"

    /** Whether the phone has a network at all; the app says so, the network library does not. */
    @Volatile var isOffline: () -> Boolean = { false }

    /** Nobody answered, or only what stands in front of Servera did. */
    fun isAway(error: Throwable): Boolean = if (error is APIError) error.status in setOf(0, 502, 503, 504) else error is IOException

    fun why(error: Throwable): String = if (!isAway(error)) error.words else if (error !is APIError && isOffline()) OFFLINE else AWAY

    /** A reason that says it all, whatever was asked. */
    fun saysAll(reason: String): Boolean = reason == AWAY || reason == OFFLINE
}

/** Why something that was asked for did not happen: the installation's own words, or that nobody answered. */
val Throwable.said: String
    get() = when {
        !Unread.isAway(this) || (this as? APIError)?.said?.isNotEmpty() == true -> words
        this !is APIError && Unread.isOffline() -> Unread.why(this)
        else -> "Cannot reach Servera. Try again in a moment."
    }
