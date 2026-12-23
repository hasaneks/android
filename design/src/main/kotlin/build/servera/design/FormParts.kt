package build.servera.design

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp

// What dialogs and panes with something to fill in are made of, beyond the fields themselves.

/** A row's name in full, and at its end what goes with it; that goes under the name when both do not fit. */
@Composable
fun NameLine(name: String, modifier: Modifier = Modifier, value: (@Composable () -> Unit)? = null) =
    Ends(16.dp, modifier.fillMaxWidth(), { Text(name.breaking, Step.Body, Medium, Inks.Fg) }, value)

/** A name of the net, or of an image, which breaks between its parts where it has to. One that `opens` elsewhere ends with an arrow. */
@Composable
fun HostName(name: String, opens: Boolean = false, step: Step = LocalStep.current.first, ink: Ink? = null, modifier: Modifier = Modifier) =
    Row(modifier.semantics(mergeDescendants = true) { contentDescription = name }, Arrangement.spacedBy(4.dp), Alignment.Bottom) {
        Text(name.breaking, step, ink = ink, modifier = Modifier.weight(1f, fill = false))
        if (opens) Icon(Icons.ArrowUpRight, 16.dp, Inks.FgSubtle, Modifier.padding(bottom = 2.dp))
    }

private val address = Regex("""https://[^\s()<>]*[^\s()<>.,;:]""")

/** What a check found, in words, what to do about it, and the other side's own answer folded away. */
@Composable
fun TroubleNote(summary: String, fix: String? = null, answer: String? = null, modifier: Modifier = Modifier) = Column(modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) {
    var open by remember { mutableStateOf(false) }
    Text(summary, Step.Body, Medium, Inks.Danger)
    if (fix != null) LinkedText(address.replace(fix) { "[${it.value}](${it.value})" }, Step.Body, Inks.Fg)
    if (!answer.isNullOrEmpty()) {
        val turn by animateFloatAsState(if (open) 90f else 0f, Motion.surface(), label = "turn")
        Row(Modifier.clickable { open = !open }.semantics { stateDescription = if (open) "Open" else "Closed" }.heightIn(min = Size.Target), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
            Text("What it answered", Step.Caption, ink = Inks.FgMuted)
            Icon(Icons.ChevronRight, 14.dp, Inks.FgMuted, Modifier.rotate(turn))
        }
        if (open) SelectionContainer { Text(answer, Step.Caption, ink = Inks.FgMuted, mono = true) }
    }
}

/** Lines to choose from on a dialog's own surface; a name over them where a dialog has two such lists. */
@Composable
fun PickList(title: String? = null, content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) {
    if (title != null) Text(title, Step.Caption, Medium, Inks.FgSubtle, header = true)
    // Its lines' ground reaches past the words above, so that all words start at one line.
    Column(Modifier.layoutWider(12.dp).fillMaxWidth(), content = content)
}

/** A line that leads on. */
@Composable
fun PickLine(title: String, note: String? = null, working: Boolean = false, enabled: Boolean = true, press: () -> Unit, mark: @Composable () -> Unit) = Line(enabled && !working, null, press) {
    Box(Modifier.size(20.dp), Alignment.Center) { mark() }
    Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
        Text(title, Step.Body, Medium, Inks.Fg)
        if (note != null) Text(note, Step.Caption, ink = Inks.FgMuted)
    }
    if (working) Tinted(Inks.FgMuted) { Spinner() } else Icon(Icons.ChevronRight, 16.dp, Inks.FgSubtle)
}

/** A line that is ticked, or with `one` chosen as the one of several. */
@Composable
fun TickLine(title: String, on: Boolean, note: String? = null, value: String? = null, one: Boolean = false, enabled: Boolean = true, press: () -> Unit) = Line(enabled, on, press) {
    TickMark(on, one)
    Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
        Text(title, Step.Body, Medium, Inks.Fg, lines = 2)
        if (note != null) Text(note, Step.Caption, ink = Inks.FgMuted)
    }
    if (value != null) Text(value, Step.Body, ink = Inks.FgMuted)
}

/** The box of a tick, or the ring of a choice. */
@Composable
fun TickMark(on: Boolean, one: Boolean = false) {
    val shape = if (one) CircleShape else RoundedCornerShape(5.dp)
    Box(Modifier.size(18.dp).clip(shape).then(if (on) Modifier.background(Inks.Accent.color) else Modifier.border(1.5.dp, Inks.BorderStrong.color, shape)), Alignment.Center) {
        if (on && one) Box(Modifier.size(6.dp).background(Inks.AccentFg.color, CircleShape))
        if (on && !one) DrawnCheck(13.dp, Inks.AccentFg)
    }
}

@Composable
private fun Line(enabled: Boolean, chosen: Boolean?, press: () -> Unit, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(Corner.Control.dp)).pressRow(enabled, onClick = press).semantics { if (chosen != null) selected = chosen }
        .heightIn(min = Size.Target).padding(horizontal = 12.dp, vertical = 8.dp),
    Arrangement.spacedBy(14.dp), Alignment.CenterVertically, content,
)

/** A row of a pane that opens under itself. */
@Composable
fun FoldRow(title: String, value: String? = null, quiet: Boolean = false, starts: Boolean = false, lead: (@Composable () -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxWidth()) {
    var open by remember { mutableStateOf(starts) }
    val turn by animateFloatAsState(if (open) 180f else 0f, Motion.surface(), label = "turn")
    Row(
        Modifier.fillMaxWidth().pressRow { open = !open }.semantics { stateDescription = if (open) "Open" else "Closed" }.heightIn(min = Size.Row).padding(horizontal = 20.dp, vertical = 10.dp),
        Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
    ) {
        lead?.invoke()
        Text(title, Step.Body, Medium, if (quiet) Inks.FgMuted else Inks.Fg, Modifier.weight(1f))
        if (value != null) Text(value, Step.Body, ink = Inks.FgMuted, tabular = true, lines = 1)
        Icon(Icons.ChevronDown, 16.dp, Inks.FgSubtle, Modifier.offset(x = 4.dp).rotate(turn))
    }
    AnimatedVisibility(open, enter = expandVertically(Motion.surface()) + fadeIn(Motion.surface()), exit = shrinkVertically(Motion.surface()) + fadeOut(Motion.leave())) {
        Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 2.dp, bottom = 18.dp), content = content)
    }
}

/** What went wrong with the whole form, over its buttons. */
@Composable
fun RedLine(text: String?) { if (text != null) Text(text, Step.Body, ink = Inks.Danger) }

private val word = Regex("""^[a-z]+(?=[\s,:]|$)""")
/** The server's words as a sentence. One that begins with an address keeps it as it is written. */
val String.asSentence: String get() = if (word.find(this) == null) this else replaceFirstChar { it.uppercase() }
