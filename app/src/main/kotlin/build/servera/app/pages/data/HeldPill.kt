package build.servera.app.pages.data

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import build.servera.app.pages.service.FirstFit
import build.servera.core.Format
import build.servera.core.Tone
import build.servera.core.code.Refusal
import build.servera.core.data.TableEdits
import build.servera.design.Button
import build.servera.design.Corner
import build.servera.design.Depths
import build.servera.design.DrawnCheck
import build.servera.design.Ground
import build.servera.design.Icon
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalToasts
import build.servera.design.Motion
import build.servera.design.On
import build.servera.design.Scale
import build.servera.design.Semibold
import build.servera.design.Size
import build.servera.design.Spinner
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.depth
import build.servera.design.glass

/**
 * The changes that wait, where the map says the same of its own: how many, and to apply or drop them. Each
 * table's are one transaction: all of them, or none. It answers where Apply was pressed.
 */
@Composable
fun HeldPill(desk: DataDesk, modifier: Modifier = Modifier) {
    val toasts = LocalToasts.current
    val haptics = LocalHapticFeedback.current
    val count = desk.changes
    val applied = desk.applied
    val id = remember { Any() }
    DisposableEffect(count > 0) { toasts?.pill(id, count > 0); onDispose { toasts?.pill(id, false) } }
    LaunchedEffect(applied) { if (applied != null) haptics.performHapticFeedback(HapticFeedbackType.Confirm) }
    Column(modifier, Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
        val met = desk.met?.met
        val refused = desk.refused
        if (count > 0 && met != null) Over { Meanwhile(met, desk) }
        else if (count > 0 && refused != null) Over { Said(refused, Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) }
        if (count > 0) {
            val seen = remember { MutableTransitionState(false) }.apply { targetState = true }
            // It has one height, as its buttons, and all of it stays on the screen.
            val density = LocalDensity.current
            AnimatedVisibility(seen, enter = slideInVertically(Motion.panel()) { it / 4 } + fadeIn(Motion.panel()), exit = slideOutVertically(Motion.leave()) { it / 6 } + fadeOut(Motion.leave())) {
                CompositionLocalProvider(LocalDensity provides Density(density.density, minOf(density.fontScale, 1.3f))) { Waiting(desk, count) }
            }
        } else if (applied != null) Row(
            Modifier.glass(CircleShape).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }.height(Size.Target).padding(horizontal = 20.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
        ) {
            DrawnCheck(16.dp, Inks.Success)
            Text("${Format.plural(applied, "change")} applied", Step.Body, Semibold, Inks.Fg, tabular = true, lines = 1)
        }
    }
}

@Composable
private fun Waiting(desk: DataDesk, count: Int) {
    val toasts = LocalToasts.current
    val tables = desk.edits.size
    Row(Modifier.glass(CircleShape).clickable(null, null) { }.padding(start = 20.dp, end = 6.dp), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
        val words = buildAnnotatedString {
            withStyle(SpanStyle(Inks.Fg.color, fontWeight = Semibold)) { append(Format.plural(count, "change")) }
            if (tables > 1) append(" in $tables ${if (desk.sql) "tables" else "keys"}")
        }
        Text(words, Step.Body, ink = Inks.FgMuted, tabular = true, lines = 1, modifier = Modifier.weight(1f, fill = false).padding(end = 8.dp))
        Button("Discard", Kind.Ghost, Scale.Small, enabled = !desk.applying) {
            desk.discard()
            toasts?.show("Changes discarded", Tone.Neutral, action = "Put Back") { desk.undo() }
        }
        Box(Modifier.clickable(null, null, enabled = !desk.applying, role = Role.Button) { desk.apply() }.heightIn(min = Size.Target).alpha(if (desk.applying) 0.5f else 1f), Alignment.Center) {
            Row(Modifier.clip(CircleShape).background(Inks.Change.color).height(Size.Small).padding(horizontal = 14.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                if (desk.applying) Spinner(14.dp)
                Text("Apply", Step.Caption, Semibold, color = Color.White, lines = 1)
            }
        }
    }
}

@Composable
private fun Over(content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(Corner.Card.dp)
    On(Ground.Over) { Box(Modifier.padding(horizontal = 16.dp).widthIn(max = 560.dp).fillMaxWidth().depth(Depths.Float, shape).clip(shape).background(Inks.Surface.color).clickable(null, null) { }) { content() } }
}

/** What a database said when it refused. */
@Composable
fun Said(refusal: Refusal, modifier: Modifier = Modifier, more: String? = refusal.more) = SelectionContainer(modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(refusal.text, Step.Caption, ink = Inks.Danger)
        if (more != null) Text(more, Step.Caption, ink = Inks.FgMuted)
    }
}

/** As many values as are read at a glance; the rest is counted. */
private const val GLANCE = 4

/** Changes that would go over somebody else's: what stands there now, what would, and which it is to be. */
@Composable
private fun Meanwhile(met: List<TableEdits.Met>, desk: DataDesk) = Column(Modifier.padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(12.dp)) {
    val gone = met.count { it.gone }
    val values = met.flatMap { m -> m.values.map { (if (met.size > 1) "${m.key.values.joinToString(", ")} · ${it.column}" else it.column) to it } }
    Text(if (values.isNotEmpty()) "Changed meanwhile" else if (gone == 1) "This row was deleted meanwhile" else "${Format.plural(gone, "row")} were deleted meanwhile", Step.Body, Semibold, Inks.Fg)
    if (values.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((name, value) in values.take(GLANCE)) {
            // Where one line does not hold them, the values have a line of their own under the name.
            FirstFit(Modifier.semantics(mergeDescendants = true) { },
                { Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { Text(name, Step.Body, ink = Inks.FgMuted, lines = 1); Both(value) } },
                { Column(verticalArrangement = Arrangement.spacedBy(2.dp)) { Text(name, Step.Body, ink = Inks.FgMuted, lines = 1); Both(value) } })
        }
        if (values.size > GLANCE) Text("and ${values.size - GLANCE} more", Step.Body, ink = Inks.FgMuted)
        if (gone > 0) Text("${Format.plural(gone, "row")} deleted meanwhile", Step.Body, ink = Inks.FgMuted)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (values.isNotEmpty()) Button("Use Mine", scale = Scale.Small, enabled = !desk.applying) { desk.settle(mine = true) }
        Button(if (values.isEmpty()) "Discard My Change" else "Keep Theirs", scale = Scale.Small, enabled = !desk.applying) { desk.settle(mine = false) }
    }
}

@Composable
private fun Both(value: TableEdits.Met.Value) = Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
    @Composable fun One(text: String?, mine: Boolean, modifier: Modifier) =
        Text(text?.ifEmpty { "empty" } ?: "NULL", Step.Body, ink = if (text.isNullOrEmpty()) Inks.FgSubtle else if (mine) Inks.Change else Inks.Fg, modifier = modifier, lines = 1)
    One(value.theirs, false, Modifier.weight(1f, fill = false))
    Icon(Icons.ArrowRight, 14.dp, Inks.FgSubtle, Modifier.semantics { contentDescription = "to" })
    One(value.mine, true, Modifier.weight(1f, fill = false))
}
