package build.servera.app.pages.service

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.min
import build.servera.core.Tone
import build.servera.design.Dot
import build.servera.design.Icon
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.Medium
import build.servera.design.MenuButton
import build.servera.design.Motion
import build.servera.design.Semibold
import build.servera.design.Size
import build.servera.design.Skeleton
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.largeType
import build.servera.design.pressRow

// What the pages of a service are made of, beyond the design's own parts.

/** The first of these that is not wider than its room; the last one whatever its width. */
@Composable
fun FirstFit(modifier: Modifier = Modifier, vararg ways: @Composable () -> Unit) = SubcomposeLayout(modifier) { room ->
    // A way is composed once: it is asked for its width, and measured only if it fits.
    val fitting = (0 until ways.lastIndex).firstNotNullOfOrNull { i ->
        subcompose(i, ways[i]).takeIf { way -> (way.maxOfOrNull { it.maxIntrinsicWidth(Constraints.Infinity) } ?: 0) <= room.maxWidth }
    }
    val parts = (fitting ?: subcompose(ways.lastIndex, ways.last())).map { it.measure(room.copy(minHeight = 0)) }
    layout(parts.maxOfOrNull { it.width } ?: 0, parts.maxOfOrNull { it.height } ?: 0) { parts.forEach { it.place(0, 0) } }
}

/**
 * How something is, large, what else there is to know about it, and what can be done: in one line where it
 * fits; on a phone what else there is goes under the word, and the buttons under both as a last way. Without a
 * `title` it is not known yet.
 */
@Composable
fun StateHead(tone: Tone, busy: Boolean = false, title: String?, aside: @Composable () -> Unit, actions: @Composable () -> Unit) {
    val height = if (largeType) Size.Button * 1.5f else Size.Button
    @Composable fun words(lines: Int, beside: Boolean) = Row(Modifier.semantics(mergeDescendants = true) { heading() }.testTag("service-state"), Arrangement.spacedBy(14.dp)) {
        // As high as the buttons, so that both stand in the middle of the word beside them.
        Box(Modifier.height(height), Alignment.Center) { Dot(tone, busy, 12.dp) }
        @Composable fun word() = Box(Modifier.heightIn(min = height), Alignment.CenterStart) { if (title == null) Skeleton(112.dp, 24.dp) else Text(title, Step.Heading, Semibold, Inks.Fg, lines = lines) }
        if (beside) Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) { word(); aside() }
        else Column(verticalArrangement = Arrangement.spacedBy(2.dp)) { word(); aside() }
    }
    @Composable fun line(beside: Boolean) = Row(Modifier.fillMaxWidth()) {
        words(1, beside)
        Spacer(Modifier.weight(1f).widthIn(min = 16.dp))
        actions()
    }
    FirstFit(Modifier.fillMaxWidth(), { line(true) }, { line(false) }, {
        Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp)) { words(Int.MAX_VALUE, false); actions() }
    })
}

/** The round ⋯ beside a title. */
@Composable
fun MoreButton(tag: String, menu: @Composable ColumnScope.() -> Unit) = MenuButton("More", Modifier.clip(CircleShape).testTag(tag), menu = menu) {
    Box(Modifier.size(Size.Target), Alignment.Center) {
        Box(Modifier.size(Size.Button).background(Inks.Surface2.color, CircleShape), Alignment.Center) { Icon(Icons.Ellipsis, ink = Inks.Fg) }
    }
}

/** The place of a dot in a row that has none, so the words stand in one line. */
@Composable
internal fun NoDot() = Spacer(Modifier.size(8.dp))

/** Shows the rest of a list whose words stand behind a dot's place. */
@Composable
internal fun OlderRow(title: String, enabled: Boolean = true, action: () -> Unit) = Row(
    Modifier.fillMaxWidth().pressRow(enabled, onClick = action).heightIn(min = Size.Row).padding(horizontal = 20.dp, vertical = 10.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
) {
    NoDot()
    Text(title, Step.Body, Medium, Inks.FgMuted)
}

/** A row that folds something out under itself. */
@Composable
internal fun RunFold(
    tone: Tone?, open: Boolean, busy: Boolean = false, note: String? = null, press: () -> Unit, title: @Composable () -> Unit, value: @Composable () -> Unit,
) {
    val under = largeType
    val turn by animateFloatAsState(if (open) 180f else 0f, Motion.surface(), label = "turn")
    Row(
        Modifier.fillMaxWidth().pressRow(onClick = press).semantics(mergeDescendants = true) { stateDescription = if (open) "Open" else "Closed" }
            .heightIn(min = Size.Row).padding(horizontal = 20.dp, vertical = 10.dp),
        Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
    ) {
        if (tone != null) Dot(tone, busy) else NoDot()
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            title()
            if (under) value()
            if (note != null) Text(note, Step.Caption, ink = if (tone == Tone.Danger) Inks.Danger else Inks.FgMuted, lines = 3)
        }
        if (!under) value()
        Icon(Icons.ChevronDown, 16.dp, Inks.FgSubtle, Modifier.offset(x = 4.dp).rotate(turn))
    }
}

/** What a row folds out: it opens and closes in place. */
@Composable
internal fun Folded(open: Boolean, content: @Composable () -> Unit) =
    AnimatedVisibility(open, enter = expandVertically(Motion.surface()) + fadeIn(Motion.surface()), exit = shrinkVertically(Motion.surface()) + fadeOut(Motion.leave())) { content() }

/** Printed lines in a row: as high as they are up to a third of a page, then they move, at their end first. */
@Composable
internal fun Printed(lines: Any?, content: @Composable ColumnScope.() -> Unit) {
    val scroll = rememberScrollState(Int.MAX_VALUE)
    // What is printed meanwhile is followed, unless someone has gone back in it.
    LaunchedEffect(lines) { if (scroll.maxValue - scroll.value < 200) scroll.scrollTo(Int.MAX_VALUE) }
    SelectionContainer { Column(Modifier.fillMaxWidth().heightIn(max = 320.dp).verticalScroll(scroll).padding(end = 8.dp), content = content) }
}
