package build.servera.design

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size as Area
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import build.servera.core.Tone
import build.servera.core.code.Syntax

// What pages are built from: a page is groups, a group is one grey pane of rows, a row is one line.
// Nothing else has a box.

/**
 * The small dot that says how something is; it breathes while work is under way. Give it a label where no
 * word beside it says the same.
 */
@Composable
fun Dot(tone: Tone, busy: Boolean = false, size: Dp = 8.dp, label: String? = null, modifier: Modifier = Modifier) {
    // What waits for a deploy waits all the same.
    val unsure = LocalAway.current && tone != Tone.Change
    Box(
        modifier.then(if (label != null) Modifier.semantics { contentDescription = label } else Modifier)
            .breathing(busy && !unsure).size(size).background((if (unsure) Tone.Neutral else tone).dot.color, CircleShape),
    )
}

/** The slow pulse of something under way. */
@Composable
fun Modifier.breathing(on: Boolean): Modifier {
    if (!on || stillMotion) return this
    val dim by rememberInfiniteTransition("breathing").animateFloat(0f, 1f, infiniteRepeatable(tween(700, easing = FastOutSlowInEasing), RepeatMode.Reverse), "dim")
    return scale(1f - 0.2f * dim).alpha(1f - 0.65f * dim)
}

/** The line between two rows. */
@Composable
fun Hairline(modifier: Modifier = Modifier) = Box(modifier.fillMaxWidth().height(1.dp).background(Inks.Border.color))

/** Groups below each other, with the space that tells them apart. */
@Composable
fun Groups(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth(), Arrangement.spacedBy(40.dp), content = content)

/**
 * One pane of rows, a hairline between them. A title only where a page has two groups to tell apart; an
 * action beside it belongs to the whole group.
 */
@Composable
fun Pane(title: String? = null, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null, content: @Composable () -> Unit) {
    Column(modifier.fillMaxWidth()) {
        if (title != null || action != null) {
            Row(Modifier.fillMaxWidth().heightIn(min = Size.Small).padding(horizontal = 4.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                if (title != null) Text(title, Step.Subtitle, Semibold, Inks.Fg, header = true, modifier = Modifier.weight(1f)) else Spacer(Modifier.weight(1f))
                action?.invoke()
            }
            Spacer(Modifier.height(10.dp))
        }
        PaneRows(content = content)
    }
}

/** Anything on a pane's ground that is not rows: what stands in it moves a step with it. */
@Composable
fun PaneColumn(modifier: Modifier = Modifier, arrangement: Arrangement.Vertical = Arrangement.Top, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.onPane(), arrangement) { On(LocalGround.current.withPane) { content() } }

/** The rows of a pane on its ground, without a title. With nothing in it, it takes no room. */
@Composable
fun PaneRows(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val line = Inks.Border.color
    val starts = remember { ArrayList<Int>() }
    Box(modifier.fillMaxWidth().onPane()) {
        On(LocalGround.current.withPane) {
            Layout(content, Modifier.drawWithContent {
                drawContent()
                for (y in starts) drawRect(line, Offset(0f, y.toFloat()), Area(size.width, 1.dp.toPx()))
            }) { parts, room ->
                val gap = 1.dp.roundToPx()
                val rows = parts.map { it.measure(Constraints(minWidth = room.maxWidth, maxWidth = room.maxWidth)) }.filter { it.height > 0 }
                val height = rows.sumOf { it.height } + gap * maxOf(0, rows.size - 1)
                layout(room.maxWidth, height) {
                    starts.clear()
                    var y = 0
                    rows.forEachIndexed { i, row ->
                        if (i > 0) { starts += y; y += gap }
                        row.placeRelative(0, y)
                        y += row.height
                    }
                }
            }
        }
    }
}

/** The ground a row takes under a finger. */
@Composable
fun Modifier.pressRow(enabled: Boolean = true, label: String? = null, onLong: (() -> Unit)? = null, onClick: () -> Unit): Modifier {
    val touch = remember { MutableInteractionSource() }
    val pressed by touch.collectIsPressedAsState()
    val hovered by touch.collectIsHoveredAsState()
    val strong = if (pressed) 1f else if (hovered) 0.7f else 0f
    val ground by animateColorAsState(Inks.Surface2.color.copy(alpha = strong), Motion.press(), label = "row")
    val press = if (onLong == null) Modifier.clickable(touch, null, enabled, label, Role.Button, onClick)
    else Modifier.combinedClickable(touch, null, enabled, label, Role.Button, onLongClick = onLong, onClick = onClick)
    return alpha(if (enabled) 1f else 0.5f).background(ground).then(press)
}

/**
 * One line of a pane: what it is, and at its end its value, its control or its menu. A second line is for a
 * problem, or for what tells two rows apart, never for an explanation. With `onClick` the whole row leads
 * somewhere, and a chevron says so.
 */
@Composable
fun PaneRow(
    title: String, note: String? = null, tone: Tone? = null, value: String? = null, valueTone: Tone? = null, chevron: Boolean = true,
    /** A field at its end goes under the title where there is no room for both. */
    stacks: Boolean = false,
    /** It is read to its end, as what is wrong is: on a phone its button goes under the words. */
    whole: Boolean = false,
    /** The value is code, and in what. */
    lang: Syntax.Lang? = null,
    enabled: Boolean = true, lead: (@Composable () -> Unit)? = null, onLong: (() -> Unit)? = null, onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier, trail: (@Composable () -> Unit)? = null,
) {
    val wide = LocalWide.current
    val large = largeType
    val under = large || whole && !wide
    @Composable fun line(modifier: Modifier, end: (@Composable () -> Unit)?) {
        // On a phone a note takes the width of title and value, not what the value leaves of it.
        val noteUnderBoth = !wide && note != null && value != null && !under
        val entire = whole || tone == Tone.Danger || tone == Tone.Warning
        @Composable fun worth(modifier: Modifier) {
            if (value != null && !under) Text(coloured(value, lang ?: Syntax.Lang.Text, flat = true), if (lang == null) Step.Body else Step.Caption, ink = valueTone?.ink ?: Inks.FgMuted, mono = lang != null, tabular = true, lines = 1, overflow = TextOverflow.MiddleEllipsis, align = TextAlign.End, modifier = modifier)
        }
        Row(modifier.heightIn(min = Size.Row).padding(horizontal = 20.dp, vertical = 10.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            lead?.invoke()
            Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                Ends(gap = 16.dp, first = {
                    Text(if (whole) title.breaking else title, Step.Body, Medium, Inks.Fg, lines = if (entire) Int.MAX_VALUE else if (large) 4 else if (note == null && wide) 1 else 2)
                }, second = if (noteUnderBoth) { { worth(Modifier) } } else null)
                if (value != null && under) Text(coloured(value, lang ?: Syntax.Lang.Text), if (large) Step.Body else Step.Caption, ink = valueTone?.ink ?: Inks.FgMuted, mono = lang != null, tabular = true, lines = 3)
                if (note != null) Text(note, Step.Caption, ink = tone?.ink ?: Inks.FgMuted)
            }
            // Name and value share the line: a value is never more than what the name can spare.
            if (!noteUnderBoth && value != null && !under) worth(Modifier.weight(1f))
            end?.invoke()
        }
    }
    when {
        onClick != null -> Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            line(Modifier.weight(1f).pressRow(enabled, onLong = onLong, onClick = onClick).semantics(mergeDescendants = true) {}, if (chevron && trail == null) { { Chevron() } } else null)
            if (trail != null) Box(Modifier.padding(end = 20.dp)) { trail() }
        }
        stacks && !wide && trail != null -> Column(modifier.fillMaxWidth().padding(top = 4.dp, bottom = 14.dp)) {
            line(Modifier.heightIn(min = 0.dp), null)
            Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) { trail() }
        }
        (whole && !wide || large) && trail != null -> Column(modifier.fillMaxWidth()) {
            line(Modifier, null)
            Row(Modifier.padding(start = if (lead == null) 20.dp else 44.dp, end = 20.dp, bottom = 10.dp), Arrangement.spacedBy(8.dp)) { trail() }
        }
        else -> line(modifier.fillMaxWidth(), trail)
    }
}

/** Two things on a line: the second at its end, as wide as it is, up to half of it. */
@Composable
fun Ends(gap: Dp, modifier: Modifier = Modifier, first: @Composable () -> Unit, second: (@Composable () -> Unit)?) {
    if (second == null) { Box(modifier) { first() }; return }
    Layout({ Box { first() }; Box { second() } }, modifier.fillMaxWidth()) { parts, room ->
        val space = gap.roundToPx()
        val wants = parts[0].maxIntrinsicWidth(Constraints.Infinity)
        val end = parts[1].measure(Constraints(maxWidth = maxOf(room.maxWidth / 2, room.maxWidth - space - wants).coerceAtLeast(0)))
        val start = parts[0].measure(Constraints(maxWidth = (room.maxWidth - end.width - space).coerceAtLeast(0)))
        layout(room.maxWidth, maxOf(start.height, end.height)) {
            start.placeRelative(0, 0)
            end.placeRelative(room.maxWidth - end.width, 0)
        }
    }
}

/** Says that pressing a row leads somewhere. */
@Composable
fun Chevron() = Icon(Icons.ChevronRight, 16.dp, Inks.FgSubtle, Modifier.offset(x = 4.dp))

/** A row that is a switch. */
@Composable
fun SwitchRow(title: String, on: Boolean, note: String? = null, enabled: Boolean = true, onChange: (Boolean) -> Unit) =
    PaneRow(title, note = note, chevron = false, trail = { Switch(on, title, enabled, onChange) })

/** A row that does something to the list it ends: "Add Variable", "Show 9 More". At its `end` is what can be done with the whole list. */
@Composable
fun ActionRow(title: String, icon: Icons? = null, danger: Boolean = false, enabled: Boolean = true, end: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Tinted(if (danger) Inks.Danger else Inks.FgMuted) {
            Row(
                Modifier.weight(1f).pressRow(enabled, onClick = onClick).heightIn(min = Size.Row).padding(horizontal = 20.dp, vertical = 10.dp),
                Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
            ) {
                // As wide as the marks of the rows over it, so that its words stand under their names.
                if (icon != null) Box(Modifier.width(20.dp), Alignment.Center) { Icon(icon) }
                Text(title, Step.Body, Medium)
            }
        }
        if (end != null) Box(Modifier.padding(end = 20.dp)) { end() }
    }
}

/** A pane with nothing in it yet: one line, and the first thing to do. */
@Composable
fun EmptyRow(text: String, note: String? = null, action: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().heightIn(min = Size.Row).padding(horizontal = 20.dp, vertical = 10.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            Text(text, Step.Body, ink = Inks.FgMuted)
            if (note != null) Text(note, Step.Caption, ink = Inks.FgMuted)
        }
        action?.invoke()
    }
}
