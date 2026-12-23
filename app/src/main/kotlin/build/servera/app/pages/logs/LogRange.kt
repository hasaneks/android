package build.servera.app.pages.logs

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import build.servera.core.Format
import build.servera.core.logs.LogSpan
import build.servera.design.Button
import build.servera.design.Dialog
import build.servera.design.DialogFrame
import build.servera.design.DialogSize
import build.servera.design.Icon
import build.servera.design.IconButton
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalWide
import build.servera.design.Medium
import build.servera.design.MenuButton
import build.servera.design.MenuItem
import build.servera.design.MenuPopup
import build.servera.design.Regular
import build.servera.design.Scale
import build.servera.design.Semibold
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.fieldGround
import build.servera.design.type
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * What the lines cover, in words, and the way to change it: one of the usual spans back from now, or one set by
 * day and time. A chosen one can be left with one press.
 */
@Composable
fun LogRangeButton(span: LogSpan, chosen: Boolean, /** Nothing: as far back as it needs to go. */ change: (LogSpan?) -> Unit) {
    var custom by remember { mutableStateOf(false) }
    val wide = LocalWide.current
    Row(Modifier.clip(CircleShape).background(Inks.Surface2.color), verticalAlignment = Alignment.CenterVertically) {
        Box {
            MenuButton("Range, ${span.name()}", menu = {
                for ((preset, name) in span.offered) MenuItem(name, checked = preset.back == span.back) { change(preset) }
                // The one that is set can be set again.
                Toggled("Custom…", chosen && span.back == null) { custom = true }
            }) {
                Row(Modifier.heightIn(min = 36.dp).padding(start = 16.dp, end = if (chosen) 2.dp else 12.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                    Text(span.name(), Step.Body, Medium, Inks.Fg, tabular = true, lines = 1)
                    if (!chosen) Icon(Icons.ChevronDown, 16.dp, Inks.FgMuted)
                }
            }
            if (wide) MenuPopup(custom, { custom = false }) { Box(Modifier.width(296.dp).padding(16.dp)) { LogSpanForm(span) { custom = false; change(it) } } }
        }
        if (chosen) Box(
            Modifier.padding(end = 4.dp).clickable { change(null) }.size(30.dp, 36.dp).semantics { contentDescription = "Clear Range" }, Alignment.Center,
        ) { Icon(Icons.X, 16.dp, Inks.FgMuted) }
    }
    if (custom && !wide) Dialog({ custom = false }, DialogSize.Small) { DialogFrame("Range") { LogSpanForm(span) { custom = false; change(it) } } }
}

/** A line of a menu that is on or off, and can be pressed either way. */
@Composable
internal fun Toggled(title: String, on: Boolean, press: () -> Unit) = Box(Modifier.semantics(mergeDescendants = true) { selected = on }) { MenuItem(title, icon = if (on) Icons.Check else null, onClick = press) }

/**
 * Two times, each a day and a clock. The first day pressed is taken whole; a later one ends the span. One that
 * ends now goes on with the time.
 */
@Composable
fun LogSpanForm(span: LogSpan, done: (LogSpan) -> Unit) {
    val zone = ZoneId.systemDefault()
    fun day(at: Instant) = at.atZone(zone).toLocalDate()
    val now = remember { Instant.now() }
    var from by remember { mutableStateOf(span.back?.let { Instant.ofEpochSecond((now.epochSecond - it) / 60 * 60) } ?: span.start(now)) }
    var until by remember { mutableStateOf(span.end ?: now) }
    var month by remember { mutableStateOf(YearMonth.from(day(until))) }
    var first by remember { mutableStateOf(true) }
    val today = day(now)
    val start = day(from)
    // A span that ends at midnight ends with the day before.
    val last = day(until.minusMillis(1))

    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.UK).format(month), Step.Body, Semibold, Inks.Fg, Modifier.weight(1f))
            IconButton(Icons.ChevronLeft, "Previous Month") { month = month.minusMonths(1) }
            IconButton(Icons.ChevronRight, "Next Month", enabled = month < YearMonth.from(today)) { month = month.plusMonths(1) }
        }
        Row { for (name in listOf("Mo", "Tu", "We", "Th", "Fr", "Sa", "Su")) Text(name, Step.Micro, ink = Inks.FgSubtle, align = TextAlign.Center, lines = 1, modifier = Modifier.weight(1f).padding(vertical = 6.dp)) }
        val lead = month.atDay(1).dayOfWeek.value - 1
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            for (week in 0 until (lead + month.lengthOfMonth() + 6) / 7) Row {
                for (i in 0 until 7) {
                    val number = week * 7 + i - lead + 1
                    if (number in 1..month.lengthOfMonth()) {
                        val date = month.atDay(number)
                        Day(date, date == start, date == last, date in start..last && start != last, i, date <= today, Modifier.weight(1f)) {
                            if (first || date < start) { from = LogSpan.at(0, date); first = false } else first = true
                            until = minOf(LogSpan.at(1440, date), now)
                        }
                    } else Spacer(Modifier.weight(1f).height(40.dp))
                }
            }
        }
        Column(Modifier.padding(top = 12.dp), Arrangement.spacedBy(8.dp)) {
            Moment("From", start, from) { from = LogSpan.at(it, start) }
            Moment("Until", last, until) { until = LogSpan.at(it, last) }
        }
        Button("Show", Kind.Primary, Scale.Tall, fill = true, enabled = from < until, modifier = Modifier.padding(top = 16.dp)) {
            done(LogSpan(LogSpan.text(from), if (until == now) null else LogSpan.text(until)))
        }
    }
}

@Composable
private fun Day(date: LocalDate, isFirst: Boolean, isLast: Boolean, inside: Boolean, column: Int, enabled: Boolean, modifier: Modifier, press: () -> Unit) {
    val end = isFirst || isLast
    Box(
        modifier.height(40.dp).alpha(if (enabled) 1f else 0.3f).clickable(null, null, enabled, onClick = press)
            .semantics { contentDescription = Format.date(date.atStartOfDay(ZoneId.systemDefault()).toInstant()); selected = inside || end },
        Alignment.Center,
    ) {
        // The band runs from the middle of the first day to the middle of the last, under their discs.
        if (inside) Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = edge(column == 0), bottomStart = edge(column == 0), topEnd = edge(column == 6), bottomEnd = edge(column == 6)))) {
            val band = Inks.Surface3.color
            Box(Modifier.weight(1f).fillMaxHeight().background(if (isFirst) Color.Transparent else band))
            Box(Modifier.weight(1f).fillMaxHeight().background(if (isLast) Color.Transparent else band))
        }
        Box(Modifier.size(40.dp).then(if (end) Modifier.background(Inks.Accent.color, CircleShape) else Modifier), Alignment.Center) {
            Text("${date.dayOfMonth}", Step.Caption, if (end) Medium else Regular, if (end) Inks.AccentFg else Inks.Fg, tabular = true, lines = 1)
        }
    }
}

private fun edge(round: Boolean) = if (round) 20.dp else 0.dp

/** One end of the span: its day as chosen above, and its time as it is typed. */
@Composable
private fun Moment(label: String, day: LocalDate, at: Instant, change: (Int) -> Unit) {
    val said = if (at == LogSpan.at(1440, day)) "24:00" else Format.time(at, false)
    var text by remember { mutableStateOf(said) }
    var focused by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    Row(Modifier.padding(start = 4.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Text(label, Step.Body, ink = Inks.FgMuted, lines = 1, modifier = Modifier.width(56.dp))
        Text(Format.shortDate(day.atStartOfDay(ZoneId.systemDefault()).toInstant()), Step.Body, ink = Inks.Fg, modifier = Modifier.weight(1f))
        BasicTextField(
            if (focused) text else said, { text = it; LogSpan.clock(it)?.let(change) },
            Modifier.width(88.dp).fieldGround(focused, focused && LogSpan.clock(text) == null).heightIn(min = 40.dp).onFocusChanged { if (it.isFocused && !focused) text = said; focused = it.isFocused }
                .semantics { contentDescription = "$label, time" },
            singleLine = true, textStyle = type(Step.Body, color = Inks.Fg.color).copy(textAlign = TextAlign.Center), cursorBrush = SolidColor(Inks.Fg.color),
            // A phone's number pad has no colon everywhere: "0905" is read as well.
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
            decorationBox = { field -> Box(contentAlignment = Alignment.Center) { field() } },
        )
    }
}
