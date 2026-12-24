package build.servera.core.push

import java.util.UUID

/** The number of the notification a piece of work stands in while it runs. Each has its own: two with one number would take turns in one notification. */
object WorkNote {
    /** Never 0, which Android refuses, and above the numbers used elsewhere in the app. */
    fun number(of: UUID): Int = 1000 + (of.hashCode() and 0x3FFFFFFF)
}
