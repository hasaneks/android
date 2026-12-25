package build.servera.design

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** What the bar and the places at the foot take of a page, which scrolls under both. */
val LocalPageInsets = compositionLocalOf { PaddingValues(0.dp) }

/** The room a page's content keeps to its edges: what lies over it, and air. For lists that scroll by themselves. */
@Composable
fun pagePadding(top: Dp? = null, sides: Dp? = null): PaddingValues {
    val wide = LocalWide.current
    val insets = LocalPageInsets.current
    val way = LocalLayoutDirection.current
    val side = sides ?: if (wide) 32.dp else 20.dp
    return PaddingValues(
        start = insets.calculateStartPadding(way) + side, end = insets.calculateEndPadding(way) + side,
        top = insets.calculateTopPadding() + (top ?: if (wide) 40.dp else 16.dp),
        // Its end comes clear of the pill of changes.
        bottom = insets.calculateBottomPadding() + 48.dp + (LocalToasts.current?.above ?: 0.dp),
    )
}

/**
 * A page under the bar: it scrolls by itself, its content stands in one column in the middle, and both ends
 * clear the bar and the places at the foot.
 */
@Composable
fun Page(width: PageWidth = PageWidth.Column, scroll: ScrollState = rememberScrollState(), content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize().background(Inks.Bg.color).imePadding().verticalScroll(scroll), Alignment.TopCenter) {
        Column(Modifier.padding(pagePadding()).then(width.width?.let { Modifier.widthIn(max = it) } ?: Modifier).fillMaxWidth(), content = content)
    }
}

/** A step inside a page: its name, with the way back before it and a `mark` after it. On a phone the bar has them. */
@Composable
fun Closer(title: String, back: () -> Unit, mark: (@Composable () -> Unit)? = null, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp)) {
        if (LocalWide.current) Row(Modifier.offset(x = (-12).dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            IconButton(Icons.ChevronLeft, "Back", 20.dp, onClick = back)
            // The mark is measured first: no name is long enough to push it out.
            Text(title, Step.Subtitle, Semibold, Inks.Fg, modifier = Modifier.weight(1f, fill = false), header = true)
            mark?.invoke()
        }
        content()
    }
}

/**
 * Settings, at any distance: the words of its panes on the left, the chosen one beside them. A phone has no
 * room for both: its list of words is a page of its own, and each pane one after it. Something else to be
 * `showing` in the same pane is read from its top.
 */
@Composable
fun <T : Any> SettingsFrame(items: List<Pair<T, String>>, selection: T?, onSelect: (T) -> Unit, showing: Any? = null, content: @Composable (T) -> Unit) {
    val wide = LocalWide.current
    when {
        // The one pane there is needs no word.
        wide && items.size == 1 -> Page { content(items[0].first) }
        wide -> {
            val current = selection ?: items.firstOrNull()?.first
            Page(PageWidth.Frame, key(showing) { rememberScrollState() }) {
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(if (LocalTight.current) 40.dp else 56.dp)) {
                    Column(Modifier.width(176.dp), Arrangement.spacedBy(2.dp)) {
                        for ((id, label) in items) {
                            val on = id == current
                            Box(
                                Modifier.fillMaxWidth().clip(CircleShape).background(if (on) Inks.Surface2.color else androidx.compose.ui.graphics.Color.Transparent)
                                    .clickable { onSelect(id) }.heightIn(min = 40.dp).padding(horizontal = 14.dp),
                                Alignment.CenterStart,
                            ) { Text(label, Step.Body, Medium, if (on) Inks.Fg else Inks.FgMuted, lines = 1) }
                        }
                    }
                    if (current != null) Box(Modifier.weight(1f)) { key(current) { content(current) } }
                }
            }
        }
        selection != null -> Page { key(selection) { content(selection) } }
        else -> Page { Pane { for ((id, label) in items) PaneRow(label, onClick = { onSelect(id) }) } }
    }
}
