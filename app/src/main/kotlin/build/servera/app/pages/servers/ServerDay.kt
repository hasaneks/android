package build.servera.app.pages.servers

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import build.servera.app.frame.WhileSeen
import build.servera.core.Format
import build.servera.core.charts.ChartUnit
import build.servera.core.servers.ServerCalls
import build.servera.core.servers.ServerMeasure
import build.servera.core.servers.ServerMetrics
import build.servera.core.servers.ServerNode
import build.servera.design.Inks
import build.servera.design.LocalWide
import build.servera.design.Segmented
import build.servera.design.Series
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.TimeChart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.time.Instant

/** How a measure went, in its own unit: vCPU, or bytes of memory and disk. */
@Composable
fun ServerDay(node: ServerNode, calls: ServerCalls, measure: ServerMeasure, answers: Boolean) {
    var hours by remember { mutableIntStateOf(24) }
    // What was measured, by the range it was asked for, and when that was.
    val read = remember { mutableStateMapOf<Int, Pair<ServerMetrics, Instant>>() }
    var failed by remember { mutableStateOf(false) }
    WhileSeen(node.id, hours) {
        while (true) {
            try { read[hours] = calls.metrics(node.id, hours) to Instant.now(); failed = false }
            catch (e: CancellationException) { throw e } catch (_: Exception) { failed = true }
            delay(60_000)
        }
    }
    val whole = node.whole(measure)
    val known = read[hours]
    val line = remember(known, measure, whole, hours) { (known?.first ?: ServerMetrics()).line(measure, whole ?: 0.0, hours, known?.second ?: Instant.now()) }
    // How much it is now, and of how much: "3.4 GB", "of 16 GB".
    fun written(value: Double) = if (measure == ServerMeasure.CPU) Format.cores(value) else Format.bytes(value)
    val percent = if (answers) node.usage(measure) else null
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp), Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 36.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            val wide = LocalWide.current
            val step = if (wide) Step.Body else Step.Caption
            @Composable fun now() {
                if (whole == null) return
                Text(if (percent == null) written(whole) else written(percent / 100 * whole).replace(" vCPU", ""), step, ink = Inks.Fg, tabular = true, lines = 1)
                if (percent != null) Text("of ${written(whole)}", step, ink = Inks.FgMuted, tabular = true, lines = 1)
            }
            if (wide) Row(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) { now() } else Column(Modifier.weight(1f)) { now() }
            Segmented("Time range", hours, listOf(1 to "1 hr", 24 to "24 hr", 168 to "7 days")) { hours = it }
        }
        TimeChart(
            measure.label, line.times, listOf(Series(measure.label, measure.label, values = line.values)), if (measure == ServerMeasure.CPU) ChartUnit.Cores else ChartUnit.Bytes,
            step = line.step, span = line.span, height = 200.dp, empty = if (failed) "Could not be read" else if (known == null) "" else "Nothing measured yet",
        )
    }
}
