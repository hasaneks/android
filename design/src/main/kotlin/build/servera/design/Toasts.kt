package build.servera.design

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import build.servera.core.Tone
import build.servera.core.said
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Short notes that come and go by themselves: only for what is said nowhere else on the screen. */
@Stable
class Toasts(
    private val scope: CoroutineScope,
    /** Says what went wrong once these are gone with their page: work that changes something goes on after it. */
    private val after: (failure: String) -> Unit = {},
) {
    class Note(
        val text: String, val tone: Tone, val actionTitle: String?, val action: (() -> Unit)?,
        /** Nobody waits for it: it shows on the page, never over what a dialog asks. */
        val news: Boolean,
    )

    /** Where notes can show: the page, and the dialogs over it. Only the one in front does. */
    class Place

    private val notes = mutableStateListOf<Note>()
    private val places = mutableStateListOf<Place>()

    /** A dialog is open over the page. */
    val covered: Boolean get() = places.size > 1

    fun show(at: Place) { if (at !in places) places += at }
    fun leave(at: Place) { places -= at }
    /** The dialog in front starts to leave: what was read there is not said again under it. */
    fun closed() = forgetFailures()
    fun notes(at: Place, page: Boolean): List<Note> = notes.filter { if (it.news) page else places.lastOrNull() === at }

    /** Pills that float at the foot of a page: notes show above them, and its end comes clear of them. */
    private val pills = mutableStateListOf<Any>()
    val above: Dp get() = if (pills.isEmpty()) 0.dp else 56.dp
    fun pill(id: Any, shows: Boolean) { if (!shows) pills -= id else if (id !in pills) pills += id }

    fun show(text: String, tone: Tone = Tone.Success, stays: Boolean = false, lasts: Long? = null, news: Boolean = false, action: String? = null, perform: (() -> Unit)? = null): Note {
        val note = Note(text, tone, action, perform, news)
        if (!scope.isActive) { if (tone == Tone.Danger) after(text); return note }
        scope.launch {
            notes += note
            while (notes.size > 3) notes.removeAt(0)
            // An error stays until it is read, and so does what `stays`.
            if (tone == Tone.Danger || stays) return@launch
            delay(lasts ?: if (action == null) 3500 else 10_000)
            notes -= note
        }
        return note
    }

    fun fail(error: Throwable) { show(error.said, Tone.Danger) }
    fun fail(text: String) { show(text, Tone.Danger) }

    /** Its button was pressed. While it leaves it can still be pressed, and is not heard. */
    fun act(note: Note) { if (note in notes) { note.action?.invoke(); notes -= note } }
    fun remove(note: Note) { notes -= note }
    /** They were read, or what they are about is tried again. */
    fun forgetFailures() { notes.removeAll { it.tone == Tone.Danger && !it.news } }
}

val LocalToasts = staticCompositionLocalOf<Toasts?> { null }
/** Where the notes of the dialog this is in go. */
val LocalNotePlace = compositionLocalOf<Toasts.Place?> { null }

/** The notes of a dialog, as lines over its buttons: a toast would lie on them, or on the field one types in. */
@Composable
internal fun DialogNotes(modifier: Modifier = Modifier) {
    val toasts = LocalToasts.current ?: return
    val notes = LocalNotePlace.current?.let { toasts.notes(it, page = false) }.orEmpty()
    if (notes.isEmpty()) return
    Column(modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Assertive }, Arrangement.spacedBy(8.dp)) {
        for (note in notes) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(note.text, Step.Body, ink = if (note.tone == Tone.Danger) Inks.Danger else Inks.Fg, modifier = Modifier.weight(1f, fill = false))
            note.actionTitle?.let { Text(it, Step.Body, Semibold, Inks.Fg, Modifier.clickable { toasts.act(note) }) }
        }
    }
}

/** Where the page's toasts show: at its foot, on a wide window in its right corner. */
@Composable
fun ToastLayer(place: Toasts.Place, corner: Boolean, foot: Dp, modifier: Modifier = Modifier) {
    val toasts = LocalToasts.current ?: return
    val now = toasts.notes(place, page = true)
    // Those that leave are drawn until they are gone.
    val leaving = remember { mutableStateListOf<Pair<Toasts.Note, MutableTransitionState<Boolean>>>() }
    for (note in now) if (leaving.none { it.first === note }) leaving += note to MutableTransitionState(false).apply { targetState = true }
    for ((note, state) in leaving.toList()) { state.targetState = note in now; if (note !in now && state.isIdle && !state.currentState) leaving.removeAll { it.first === note } }
    Column(
        modifier.padding(horizontal = if (corner) 24.dp else 16.dp).padding(bottom = maxOf(if (corner) 24.dp else 20.dp, foot + 12.dp) + toasts.above).widthIn(max = 520.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        Arrangement.spacedBy(8.dp), if (corner) Alignment.End else Alignment.CenterHorizontally,
    ) {
        for ((note, state) in leaving) key(note) {
            AnimatedVisibility(state, enter = fadeIn(Motion.panelF()) + slideInVertically(Motion.panelI()) { it }, exit = fadeOut(Motion.leaveF())) { Bubble(note, toasts) }
        }
    }
}

@Composable
private fun Bubble(note: Toasts.Note, toasts: Toasts) = On(Ground.Over) {
    val shape = RoundedCornerShape(22.dp)
    val failed = note.tone == Tone.Danger
    Row(
        Modifier.depth(Depths.Float, shape).background(Inks.Surface.color, shape).clickable(null, null) { toasts.remove(note) }
            .padding(start = 18.dp, end = if (failed) 4.dp else 18.dp, top = if (failed) 2.dp else 12.dp, bottom = if (failed) 2.dp else 12.dp),
        Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
    ) {
        when (note.tone) {
            Tone.Success -> DrawnCheck(16.dp, Inks.Success)
            Tone.Danger -> Icon(Icons.CircleAlert, 16.dp, Inks.Danger)
            else -> Dot(note.tone)
        }
        Text(note.text, Step.Body, Medium, Inks.Fg, Modifier.weight(1f, fill = false).padding(vertical = if (failed) 10.dp else 0.dp))
        note.actionTitle?.let { Text(it, Step.Body, Semibold, Inks.Fg, Modifier.clickable { toasts.act(note) }.padding(start = 6.dp)) }
        if (failed) IconButton(Icons.X, "Dismiss", 16.dp) { toasts.remove(note) }
    }
}
