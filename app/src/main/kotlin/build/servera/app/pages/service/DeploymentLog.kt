package build.servera.app.pages.service

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import build.servera.design.Inks
import build.servera.design.LocalPageInsets
import build.servera.design.Medium
import build.servera.design.Regular
import build.servera.design.Step
import build.servera.design.Text
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first

/** A line that was asked for: it comes to the top. The same one can be asked for twice. */
class LogJump(val seq: Int)

/**
 * The log of a deployment, at its end while it grows. `find` stands out where it is; `inset` is where its
 * words begin.
 */
@Composable
fun DeploymentLog(lines: List<LogLine>, find: String, inset: Dp, jump: LogJump?, modifier: Modifier = Modifier) {
    val list = rememberLazyListState()
    val held = remember { mutableStateOf(true) }
    LaunchedEffect(list) { snapshotFlow { list.isScrollInProgress to list.canScrollForward }.collect { (moving, more) -> if (moving) held.value = false else if (!more) held.value = true } }
    LaunchedEffect(lines.size) { if (held.value && lines.isNotEmpty()) list.scrollToItem(lines.lastIndex) }
    LaunchedEffect(jump) {
        val at = lines.indexOfFirst { it.seq == jump?.seq }
        if (at >= 0) { held.value = false; list.animateScrollToItem(at) }
    }
    val found = SpanStyle(background = Inks.WarningSoft.color)
    val foot = LocalPageInsets.current.calculateBottomPadding() + 24.dp
    SelectionContainer(modifier) {
        LazyColumn(Modifier.fillMaxSize(), list, PaddingValues(start = inset, end = 20.dp, top = 4.dp, bottom = foot)) {
            items(lines, key = { it.seq }) { line ->
                val text = remember(line, find, found) {
                    buildAnnotatedString {
                        append(line.text)
                        if (find.isNotEmpty()) Regex(Regex.escape(find), RegexOption.IGNORE_CASE).findAll(line.text).forEach { addStyle(found, it.range.first, it.range.last + 1) }
                    }
                }
                Text(text, Step.Caption, if (line.under || line.failed) Regular else Medium, if (line.failed) Inks.Danger else if (line.under) Inks.FgMuted else Inks.Fg, Modifier.fillMaxWidth().padding(vertical = 1.dp), mono = true)
            }
        }
    }
}
