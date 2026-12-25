package build.servera.app.pages.settings.extensions

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import build.servera.core.Tone
import build.servera.core.charts.ChartUnit
import build.servera.core.extensions.ExtUI
import build.servera.design.ActionRow
import build.servera.design.CopyButton
import build.servera.design.Dot
import build.servera.design.EmptyRow
import build.servera.design.IconButton
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalWide
import build.servera.design.Pane
import build.servera.design.PaneRow
import build.servera.design.Scale
import build.servera.design.Semibold
import build.servera.design.Series
import build.servera.design.Spinner
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.TimeChart
import build.servera.design.ink
import build.servera.design.largeType
import java.time.Instant

/** A block of an extension's page, in the shapes every page of Servera has. */
@Composable
fun ExtensionBlock(screen: ExtensionScreen, block: ExtUI.Block, now: Instant, follow: (ExtUI.Way) -> Unit) = key(block.id) {
    when (val part = block.part) {
        is ExtUI.Block.Part.Rows -> Rows(screen, block, part, now, follow)
        is ExtUI.Block.Part.Figures -> Pane(block.title) { Figures(part.figures, now) }
        is ExtUI.Block.Part.Chart -> Pane(block.title) { Chart(block, part.series) }
        is ExtUI.Block.Part.Log -> Pane(block.title, action = { CopyButton(part.lines.joinToString("\n"), "Copy ${block.title ?: "Log"}") }) { Log(part.lines) }
        ExtUI.Block.Part.Unknown -> Pane(block.title) { EmptyRow(ExtUI.NEWER) }
    }
}

private const val SHOWN = 10

@Composable
private fun Rows(screen: ExtensionScreen, block: ExtUI.Block, part: ExtUI.Block.Part.Rows, now: Instant, follow: (ExtUI.Way) -> Unit) {
    var all by remember { mutableStateOf(false) }
    // Words stand in one line under each other, whether or not a dot is before them.
    val marked = part.rows.any { it.state != null }
    val shown = if (all) part.rows else part.rows.take(SHOWN)
    Pane(block.title) {
        for (row in shown) key(row.id) { Line(screen, block.id, row, marked, now, follow) }
        part.empty?.takeIf { part.rows.isEmpty() }?.let { EmptyRow(it) }
        if (shown.size < part.rows.size) ActionRow("Show ${part.rows.size - shown.size} More", Icons.ChevronDown) { all = true }
        part.add?.let { Add(screen, it, follow) }
    }
}

/** What a name and its value may take together of a phone's line, in letters. */
private const val LINE = 30

@Composable
private fun Line(screen: ExtensionScreen, block: String, row: ExtUI.Row, marked: Boolean, now: Instant, follow: (ExtUI.Way) -> Unit) {
    val said = screen.said("$block/${row.id}").takeIf { screen.asking == null }
    val value = row.value?.says(now)
    // A phone has one quiet line for what it is and when, or over a button, and a long value goes under its name.
    val under = !LocalWide.current && value != null && (row.note != null && (row.value?.at != null || row.press != null) || value.length > 12 && value.length + row.title.length > LINE)
    val note = said?.text ?: if (under) listOfNotNull(row.note, value).joinToString(" · ") else row.note
    val way = row.open?.way
    val press = row.press
    PaneRow(
        row.title, note = note, tone = said?.tone, value = value.takeIf { !under }, whole = press != null, onClick = way?.let { { follow(it) } },
        lead = if (!marked) null else ({ Mark { row.state?.let { Dot(it.tone, it.busy, label = it.tone.words) } } }),
        trail = when {
            press != null || row.menu.isNotEmpty() -> ({
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (press != null) ExtensionButton(screen, press, Kind.Secondary, Scale.Small, follow)
                    if (row.menu.isNotEmpty()) ExtensionMenu(screen, row.menu, row.title, follow)
                }
            })
            way is ExtUI.Way.Link -> ({ IconButton(Icons.ArrowUpRight, "Open in the browser", 16.dp) { follow(way) } })
            else -> null
        },
    )
}

/** What the dot says to who cannot see it. */
private val Tone.words: String? get() = when (this) {
    Tone.Success -> "Fine"
    Tone.Warning -> "Needs a look"
    Tone.Danger -> "Broken"
    Tone.Change -> "New"
    Tone.Neutral -> null
}

/** What a list ends with: "Add Service…". */
@Composable
private fun Add(screen: ExtensionScreen, button: ExtUI.Button, follow: (ExtUI.Way) -> Unit) = Column(Modifier.fillMaxWidth()) {
    val said = screen.said(button.spot).takeIf { screen.asking == null }
    val begin = begins(screen, follow)
    ActionRow(button.label, Icons.Plus, button.danger, enabled = takesPresses(screen) && !screen.isWorking(button), end = if (screen.isWorking(button)) ({ Spinner(14.dp) }) else null) { begin(button) }
    if (said != null) Text(said.text, Step.Caption, ink = said.tone?.ink ?: Inks.FgMuted, modifier = Modifier.padding(start = 56.dp, end = 20.dp, bottom = 14.dp))
}

@Composable
private fun Figures(figures: List<ExtUI.Figure>, now: Instant) {
    val columns = if (largeType) 1 else if (LocalWide.current) figures.size.coerceIn(1, 4) else 2
    Column(Modifier.padding(20.dp), Arrangement.spacedBy(20.dp)) {
        for (line in figures.chunked(columns)) Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            for (figure in line) Column(Modifier.weight(1f).semantics(mergeDescendants = true) { }, Arrangement.spacedBy(2.dp)) {
                Text(figure.label, Step.Caption, ink = Inks.FgMuted)
                val says = figure.value.says(now)
                Text(says, if (says.length > 10) Step.Title else Step.Heading, Semibold, Inks.Fg, tabular = true, lines = if (largeType) 3 else 2)
            }
            repeat(columns - line.size) { Box(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun Chart(block: ExtUI.Block, series: List<ExtUI.Series>) {
    // Without a time of its own it begins when it was read.
    val from = remember(block) { block.from ?: Instant.now() }
    val step = maxOf(1.0, block.step ?: 60.0)
    val long = series.maxOfOrNull { it.values.size } ?: 0
    val scale = if (block.unit == "seconds") 1000 else 1
    Box(Modifier.padding(20.dp)) {
        TimeChart(
            block.title ?: "Chart", List(long) { from.plusMillis((it * step * 1000).toLong()) },
            series.mapIndexed { i, line -> Series("$i", line.name, slot = if (series.size == 1) null else i, values = List(long) { at -> line.values.getOrNull(at)?.let { it * scale } }) },
            when (block.unit) { "bytes" -> ChartUnit.Bytes; "percent" -> ChartUnit.Percent; "seconds" -> ChartUnit.Milliseconds; else -> ChartUnit.Count },
            step = step, empty = "Nothing measured yet",
        )
    }
}

/** Lines as they were written: none is broken, so a trace keeps its shape and is moved sideways. */
@Composable
private fun Log(lines: List<String>) = Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
    SelectionContainer(Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) { Text(lines.joinToString("\n"), Step.Caption, ink = Inks.Fg, mono = true) }
}
