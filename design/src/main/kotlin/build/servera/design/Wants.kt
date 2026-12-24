package build.servera.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableSharedFlow

/**
 * What the fields of a dialog still want. Its button can always be pressed: what is missing then says so at
 * its own place and gets the keyboard, the first of it only; until then nothing is sent.
 */
@Stable
class Wants {
    internal class Want(val field: String, val words: String) { var y = 0f }

    private val list = LinkedHashMap<Any, Want>()
    internal var asked by mutableStateOf<Want?>(null)
        private set
    /** The same field may have to be asked for twice. */
    internal var times by mutableIntStateOf(0)
        private set

    /** Whether something is missing, which is then said. */
    fun isMissing(): Boolean {
        asked = list.values.minByOrNull { it.y }
        if (asked == null) return false
        times++
        return true
    }

    /** Something was typed or chosen: nothing is wrong until the button is pressed again. */
    fun forget() { asked = null }

    internal fun put(key: Any, want: Want?) {
        val before = if (want == null) list.remove(key) else list.put(key, want)
        if (want != null && before != null) want.y = before.y
        if (before != null && asked === before) asked = null
    }
    internal fun place(key: Any, y: Float) { list[key]?.y = y }
}

val LocalWants = compositionLocalOf<Wants?> { null }
/** How often this field was asked for what it wants; none when nothing is missing in it. */
val LocalAsked = compositionLocalOf { 0 }

/** Something in a dialog that wants an answer, and the words for that once the button was pressed. */
@Composable
fun Wanting(field: String, words: String?, content: @Composable (said: String?) -> Unit) {
    val wants = LocalWants.current
    val key = remember { Any() }
    if (wants != null) {
        DisposableEffect(wants, field, words) {
            wants.put(key, words?.let { Wants.Want(field, it) })
            onDispose { }
        }
        DisposableEffect(wants) { onDispose { wants.put(key, null) } }
    }
    val said = words?.takeIf { wants?.asked?.field == field }
    Box(if (wants == null) Modifier else Modifier.onGloballyPositioned { wants.place(key, it.positionInWindow().y) }) {
        CompositionLocalProvider(LocalAsked provides if (said == null) 0 else wants?.times ?: 0) { content(said) }
    }
}

/** The same for what is not a field: the words stand under it. */
@Composable
fun WantsLine(field: String, words: String?, align: Alignment.Horizontal = Alignment.Start, content: @Composable () -> Unit) = Wanting(field, words) { said ->
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = align) {
        content()
        if (said != null) Text(said, Step.Caption, ink = Inks.Danger, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive })
    }
}

/** The keyboard's own "done" in any of a dialog's fields presses its main button. */
@Stable
class Returns { internal val pressed = MutableSharedFlow<Unit>(extraBufferCapacity = 1); fun press() { pressed.tryEmit(Unit) } }
val LocalReturns = compositionLocalOf<Returns?> { null }
