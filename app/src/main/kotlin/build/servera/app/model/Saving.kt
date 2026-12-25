package build.servera.app.model

import androidx.compose.ui.focus.FocusManager
import kotlinx.coroutines.delay
import java.util.UUID

/**
 * What is being saved. A deploy takes what the server has, and a field saves when it is left, once the press
 * that left it is over. Where that press was on Deploy, the value would come after it. Each installation has
 * its own: one that does not answer holds up no deploy on another.
 */
object Saving {
    private val counts = HashMap<UUID, Int>()

    /** Lets a deploy wait for this, however it ends. */
    suspend fun <T> hold(on: UUID, save: suspend () -> T): T {
        counts.merge(on, 1, Int::plus)
        try { return save() } finally { counts.merge(on, -1, Int::plus) }
    }

    /** Returns once what was typed until now is saved. A button leaves the keyboard where it was, so the field is left first. */
    suspend fun done(on: UUID, focus: FocusManager) {
        focus.clearFocus()
        do delay(100) while ((counts[on] ?: 0) > 0)
    }
}
