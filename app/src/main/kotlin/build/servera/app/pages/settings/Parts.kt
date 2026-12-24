package build.servera.app.pages.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size as Area
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import build.servera.core.said
import build.servera.core.settings.CheckResult
import build.servera.core.settings.Problem
import build.servera.core.settings.QRCode
import build.servera.design.Corner
import build.servera.design.DrawnCheck
import build.servera.design.Inks
import build.servera.design.LinkedText
import build.servera.design.LocalAsked
import build.servera.design.LocalDismiss
import build.servera.design.LocalWide
import build.servera.design.Medium
import build.servera.design.PickerButton
import build.servera.design.Size
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.TroubleNote
import build.servera.design.asSentence
import build.servera.design.fieldGround
import build.servera.design.largeType
import kotlinx.coroutines.CancellationException

/** A few facts, the names in one column and what they say in another. */
@Composable
fun FactList(facts: List<Pair<String, String>>) = Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    val large = largeType
    for ((name, says) in facts) if (says.isNotEmpty()) {
        @Composable fun words(modifier: Modifier) = SelectionContainer(modifier) { Text(says, Step.Body, ink = Inks.Fg) }
        if (large) Column { Text(name, Step.Body, ink = Inks.FgMuted); words(Modifier) }
        else Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) { Text(name, Step.Body, ink = Inks.FgMuted, modifier = Modifier.weight(0.32f)); words(Modifier.weight(0.68f)) }
    }
}

/** One of several things that can each be on: a box to tick, and what it is. */
@Composable
fun TickRow(title: String, on: Boolean, note: String? = null, lead: (@Composable () -> Unit)? = null, toggle: () -> Unit) = Row(
    Modifier.fillMaxWidth().toggleable(on, null, null, role = Role.Checkbox) { toggle() }.heightIn(min = Size.Target), Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
) {
    Box(Modifier.size(20.dp).clip(RoundedCornerShape(6.dp)).background(if (on) Inks.Accent.color else Inks.Surface3.color), Alignment.Center) { if (on) DrawnCheck(13.dp, Inks.AccentFg) }
    lead?.invoke()
    Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
        Text(title, Step.Body, ink = Inks.Fg, lines = if (note == null && !largeType) 1 else 3)
        if (note != null) Text(note, Step.Caption, ink = Inks.FgMuted)
    }
}

/** One thing to do elsewhere, in its order; what it needs or gives stands under it. */
@Composable
fun SetupStep(number: Int, text: String, content: (@Composable () -> Unit)? = null) = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
    Text("$number", Step.Body, Medium, Inks.FgSubtle, Modifier.widthIn(min = 14.dp), tabular = true)
    Column(Modifier.weight(1f), Arrangement.spacedBy(14.dp)) {
        LinkedText(text, Step.Body, Inks.Fg)
        content?.invoke()
    }
}

/** The roles that signing in can give; an owner is made by a person. */
@Composable
fun JoinRolePicker(role: String, modifier: Modifier = Modifier, change: (String) -> Unit) =
    PickerButton("Role", role, listOf("viewer" to "Viewer", "member" to "Member", "admin" to "Admin"), asField = true, modifier = modifier, onSelect = change)

/** Fields beside each other on a wide window, under each other on a phone. */
@Composable
fun SideBySide(spacing: Dp = 20.dp, first: @Composable () -> Unit, second: @Composable () -> Unit) =
    if (LocalWide.current && !largeType) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { Box(Modifier.weight(1f)) { first() }; Box(Modifier.weight(1f)) { second() } }
    else Column(verticalArrangement = Arrangement.spacedBy(spacing)) { first(); second() }

/** Ends a dialog that was locked while it showed something once: it is unlocked first, as a locked one does not close. */
@Composable
fun rememberUnlock(lock: (Boolean) -> Unit): () -> Unit {
    var over by remember { mutableStateOf(false) }
    val dismiss by rememberUpdatedState(LocalDismiss.current)
    LaunchedEffect(over) { if (over) dismiss() }
    return { lock(false); over = true }
}

private const val DIGITS = 6

/** Six digits, a box each. The sixth one sends them. */
@Composable
fun DigitsField(code: String, wrong: Boolean = false, focuses: Boolean = false, enabled: Boolean = true, change: (String) -> Unit, complete: (String) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val asked = LocalAsked.current
    LaunchedEffect(focuses, asked) { if (focuses || asked > 0) runCatching { focus.requestFocus() } }
    // What is typed in is one field under the boxes, so that a code can be pasted or filled in whole.
    BasicTextField(
        code, { typed ->
            val digits = typed.filter { it in '0'..'9' }.take(DIGITS)
            if (digits != code) { change(digits); if (digits.length == DIGITS && code.length < DIGITS) complete(digits) }
        },
        Modifier.widthIn(max = 336.dp).fillMaxWidth().focusRequester(focus).onFocusChanged { focused = it.isFocused }.semantics { contentDescription = "Six-digit code" },
        enabled = enabled, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        decorationBox = {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                for (i in 0 until DIGITS) Box(Modifier.weight(1f).fieldGround(focused && i == minOf(code.length, DIGITS - 1), wrong || asked > 0, enabled).heightIn(min = 52.dp), Alignment.Center) {
                    Text(code.getOrNull(i)?.toString().orEmpty(), Step.Title, Medium, Inks.Fg, mono = true)
                }
            }
        },
    )
}

/** A link as a square that a camera reads: always dark on white, with the quiet edge it needs. */
@Composable
fun QRImage(text: String, label: String, side: Dp = 196.dp, modifier: Modifier = Modifier) {
    val code = remember(text) { QRCode.of(text) } ?: return Text("This code could not be drawn.", Step.Body, ink = Inks.Danger)
    Box(modifier.size(side).clip(RoundedCornerShape(Corner.Card.dp)).background(Color.White).padding(12.dp).semantics { contentDescription = label }) {
        Canvas(Modifier.fillMaxSize()) {
            // Whole pixels, or lines would show between the squares.
            val step = (size.width / code.side).toInt().coerceAtLeast(1).toFloat()
            val start = (size.width - step * code.side) / 2
            for (y in 0 until code.side) for (x in 0 until code.side) if (code[x, y]) drawRect(Color.Black, Offset(start + x * step, start + y * step), Area(step, step))
        }
    }
}

/**
 * Saving that tries it first: a test goes out with the settings as typed, and they are kept once it arrived.
 * Why it did not is told in the form, where it can be overruled ("Save Anyway").
 */
@Stable
class Tried {
    var problem by mutableStateOf<Problem?>(null)
        private set
    /** The other side's own words. Without them nothing was tried, and there is nothing to overrule. */
    var answer by mutableStateOf("")
        private set

    fun clear() { problem = null }

    /** Runs the test, then keeps the settings; throws a cancellation when a problem is shown. */
    suspend fun run(test: (suspend () -> CheckResult)?, save: suspend () -> Unit) {
        clear()
        try {
            if (test != null) test().let { if (it.error.isNotEmpty()) stop(it.problem ?: Problem(it.error), it.error) }
            save()
        } catch (e: CancellationException) { throw e } catch (e: Exception) { stop(Problem(e.said), "") }
    }

    private fun stop(problem: Problem, answer: String): Nothing {
        this.problem = problem
        this.answer = answer
        throw CancellationException("told in the form")
    }

    @Composable
    fun Note() = problem?.let { TroubleNote(it.summary.asSentence, it.fix, answer.takeIf { said -> said != it.summary }) }

    companion object {
        /** How long a button says that the test arrived, before the dialog goes. */
        const val SEEN = 1100L
    }
}
