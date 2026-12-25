package build.servera.app.pages.add

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import build.servera.app.frame.KeepsSmall
import build.servera.app.pages.project.FirstThatFits
import build.servera.app.pages.project.ProblemLines
import build.servera.core.add.MoveSource
import build.servera.design.Button
import build.servera.design.Corner
import build.servera.design.DrawnCheck
import build.servera.design.Field
import build.servera.design.IconButton
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LinkedText
import build.servera.design.LocalWide
import build.servera.design.Medium
import build.servera.design.MenuPopup
import build.servera.design.Scale
import build.servera.design.Size
import build.servera.design.Spinner
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.glass
import build.servera.design.largeType
import build.servera.design.pressRow
import build.servera.design.type

// What the pages that bring things in share: a row that is taken or left, the pill with the project's name and
// Import, and a phone page's head.

/** A line of a pane that is taken or left: the whole of it is the checkbox. What stays behind is faint. */
@Composable
fun TakeRow(
    title: String, on: Boolean,
    /** Some of what it stands for is taken. */
    mixed: Boolean = false, mono: Boolean = false,
    /** What a person has to see to, each a line of its own. */
    notes: List<String> = emptyList(), value: String? = null,
    /** The value says what is wrong. */
    warns: Boolean = false,
    /** It cannot be taken. Its value says why, and it keeps its look. */
    fixed: Boolean = false, lead: (@Composable () -> Unit)? = null, toggle: () -> Unit,
) {
    val wide = LocalWide.current
    val haptics = LocalHapticFeedback.current
    val faint = Modifier.alpha(if (on || mixed) 1f else 0.5f)
    @Composable fun name(modifier: Modifier = Modifier) =
        Text(title, if (mono) Step.Caption else Step.Body, Medium, Inks.Fg, modifier.then(faint), mono = mono, lines = if (mono) Int.MAX_VALUE else 1, overflow = if (mono) TextOverflow.Ellipsis else TextOverflow.MiddleEllipsis)
    @Composable fun said(lines: Int) { if (value != null) Text(value, if (wide) Step.Body else Step.Caption, ink = if (warns) Inks.Warning else Inks.FgMuted, lines = lines, modifier = if (warns) Modifier else faint) }
    Row(
        Modifier.fillMaxWidth().then(if (fixed) Modifier else Modifier.pressRow { haptics.performHapticFeedback(HapticFeedbackType.SegmentTick); toggle() }).semantics(mergeDescendants = true) {
            role = Role.Checkbox
            toggleableState = if (mixed) ToggleableState.Indeterminate else ToggleableState(on)
        }.heightIn(min = Size.Row).padding(horizontal = 20.dp, vertical = 10.dp),
        Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
    ) {
        TakeMark(on, mixed)
        if (lead != null) Box(faint) { lead() }
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            // A long value goes under the title where there is no room for both.
            if (value == null) name() else FirstThatFits(Modifier.fillMaxWidth(), {
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp)) { name(Modifier.weight(1f).alignByBaseline()); Box(Modifier.alignByBaseline()) { said(1) } }
            }, { Column(verticalArrangement = Arrangement.spacedBy(2.dp)) { name(); said(Int.MAX_VALUE) } })
            for (note in notes) Text(note, Step.Caption, ink = Inks.Warning, modifier = faint)
        }
    }
}

/** The round mark of something that is taken, or not. */
@Composable
fun TakeMark(on: Boolean, mixed: Boolean) =
    Box(Modifier.size(20.dp).clip(CircleShape).then(if (on || mixed) Modifier.background(Inks.Accent.color) else Modifier.border(1.5.dp, Inks.BorderStrong.color, CircleShape)), Alignment.Center) {
        if (mixed) Box(Modifier.size(9.dp, 2.dp).background(Inks.AccentFg.color, CircleShape)) else if (on) DrawnCheck(13.dp, Inks.AccentFg)
    }

/**
 * The foot of an import, as the pill of changes on the map: the project's name and the one thing to do.
 * `rename` changes the name, of a project that is not there yet; `project` is what it is called when nothing
 * else is typed, or the project the services join.
 */
@Composable
fun ImportPill(project: String, action: String, ready: Boolean, run: ImportRun, name: String = "", rename: ((String) -> Unit)? = null, allowed: Boolean = true, modifier: Modifier = Modifier, press: () -> Unit) =
    KeepsSmall(1.3f) {
        Row(
            modifier.padding(horizontal = 12.dp).glass(CircleShape).clickable(null, null) { }.padding(if (allowed) 6.dp else 0.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!allowed) { Box(Modifier.heightIn(min = Size.Target).padding(horizontal = 20.dp), Alignment.Center) { Text("Viewers cannot import", Step.Body, ink = Inks.FgMuted) }; return@Row }
            Row(Modifier.weight(1f, fill = false).padding(start = 14.dp, end = 12.dp), Arrangement.spacedBy(if (rename == null) 12.dp else 6.dp), Alignment.CenterVertically) {
                if (!largeType) Text("Project", Step.Body, ink = Inks.FgMuted, lines = 1)
                if (rename != null) NameField(name, project, rename, press) else Text(project, Step.Body, Medium, Inks.Fg, lines = 1)
            }
            Box(contentAlignment = Alignment.Center) {
                // Its words make room for the wait, so the pill keeps its width.
                Button(action, Kind.Primary, Scale.Small, enabled = ready && !run.working, modifier = Modifier.alpha(if (run.working) 0.35f else 1f).testTag("import"), onClick = press)
                if (run.working) Spinner(14.dp)
                MenuPopup(run.failure != null, { run.failure = null }) { ProblemLines(listOfNotNull(run.failure), Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) }
            }
        }
    }

/** As wide as the name in it; its ground shows when it is meant. */
@Composable
private fun NameField(text: String, called: String, write: (String) -> Unit, submit: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(Corner.Control.dp)
    BasicTextField(
        text, write,
        Modifier.width(IntrinsicSize.Min).widthIn(28.dp, 196.dp).onFocusChanged {
            // The name it has already is what is changed, not typed again.
            if (it.isFocused && !focused && text.isEmpty()) write(called) else if (!it.isFocused && focused && text == called) write("")
            focused = it.isFocused
        }.semantics { contentDescription = "Project" },
        textStyle = type(Step.Body, Medium, color = Inks.Fg.color), singleLine = true, cursorBrush = SolidColor(Inks.Fg.color),
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Go), keyboardActions = KeyboardActions(onGo = { submit() }),
        decorationBox = { inner ->
            Box(
                Modifier.height(Size.Small).clip(shape).then(if (focused) Modifier.background(Inks.Surface2.color).border(1.5.dp, Inks.Fg.color, shape) else Modifier).padding(horizontal = 8.dp),
                Alignment.CenterStart,
            ) {
                if (text.isEmpty()) Text(called, Step.Body, Medium, if (focused) Inks.FgSubtle else Inks.Fg, lines = 1)
                inner()
            }
        },
    )
}

/** The head of an import on a phone, where the page covers the bar: the way out, and what it is. */
@Composable
fun ImportHead(close: () -> Unit, middle: @Composable () -> Unit) = Box(Modifier.fillMaxWidth().height(60.dp).padding(horizontal = 10.dp), Alignment.Center) {
    middle()
    IconButton(Icons.X, "Close", 20.dp, modifier = Modifier.align(Alignment.CenterStart), onClick = close)
}

/** The token that reads a Railway account, with the place to make one, and what becomes of it. */
@Composable
fun MoveTokenField(token: String, note: String, error: String? = null, focusesFirst: Boolean = false, from: MoveSource = MoveSource.Railway, submit: (() -> Unit)? = null, write: (String) -> Unit) {
    val label = if (from == MoveSource.Dokploy) "API key" else "Railway token"
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            Text(label, Step.Body, Medium, Inks.Fg)
            if (from == MoveSource.Railway) LinkedText("[Create One](https://railway.com/account/tokens)", Step.Body, Inks.Fg)
        }
        Field(label, token, write, secure = true, wrong = error != null, focusesFirst = focusesFirst, submit = submit)
        Text(error ?: note, Step.Caption, ink = if (error == null) Inks.FgMuted else Inks.Danger)
    }
}
