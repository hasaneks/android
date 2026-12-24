package build.servera.app.model

import androidx.compose.ui.focus.FocusManager
import kotlinx.coroutines.delay

/**
 * What is being saved. A deploy takes what the server has, and a field saves when it is left, once the press
 * that left it is over. Where that press was on Deploy, the value would come after it.
 */
object Saving {
    private var count = 0

    /** Lets a deploy wait for this, however it ends. */
    suspend fun <T> hold(save: suspend () -> T): T {
        count++
        try { return save() } finally { count-- }
    }

    /** Returns once what was typed until now is saved. A button leaves the keyboard where it was, so the field is left first. */
    suspend fun done(focus: FocusManager) {
        focus.clearFocus()
        do delay(100) while (count > 0)
    }
}
