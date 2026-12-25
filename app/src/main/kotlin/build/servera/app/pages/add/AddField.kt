package build.servera.app.pages.add

import android.content.ClipDescription
import android.content.ClipboardManager
import android.os.Build
import android.view.textclassifier.TextClassifier
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import build.servera.core.add.AddRequest
import build.servera.core.add.AddStep
import build.servera.design.Button
import build.servera.design.Clipboard
import build.servera.design.Icon
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalWide
import build.servera.design.Medium
import build.servera.design.MenuButton
import build.servera.design.MenuItem
import build.servera.design.Scale
import build.servera.design.Size
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.type

/** What was put in between two versions of a line, when it has lines of its own, and what stands around it. */
internal fun pasted(before: String, now: String): Triple<String, String, String>? {
    val start = before.commonPrefixWith(now).length
    val end = minOf(before.commonSuffixWith(now).length, before.length - start, now.length - start)
    val middle = now.substring(start, now.length - end)
    return if (middle.trim().any { it == '\n' || it == '\r' }) Triple(middle, now.take(start), now.takeLast(end)) else null
}

/**
 * The one field: a line of text without a box, with every key of a keyboard told apart. A paste of several
 * lines is handed over whole, since a line cannot hold it.
 */
@Composable
fun AddField(add: AddModel, view: AddView, leave: () -> Unit, modifier: Modifier = Modifier) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val step = if (LocalWide.current) Step.Title else Step.Subtitle
    // A file stands in the field as what it is.
    fun standing() = add.frame.file?.let { val lines = it.trim().lines().size; "A Compose file of $lines ${if (lines == 1) "line" else "lines"}" } ?: add.frame.text
    val shown = standing()
    var held by remember { mutableStateOf(TextFieldValue(shown, TextRange(shown.length))) }
    if (held.text != shown) held = TextFieldValue(shown, TextRange(shown.length))
    LaunchedEffect(add.focuses) { if (add.focuses > 0) { runCatching { focus.requestFocus() }; keyboard?.show() } }

    fun write(now: TextFieldValue) {
        // Two letters can come between two pictures: what stands there is asked for, not remembered.
        val shown = standing()
        val lines = pasted(shown, now.text)
        when {
            lines != null -> if (add.frame.file == null) add.paste(lines.first, lines.second, lines.third) else add.paste(lines.first)
            now.text == shown -> held = now
            // The first key over a file takes its place.
            add.frame.file != null -> add.write(if (now.text.startsWith(shown)) now.text.drop(shown.length) else "")
            else -> { held = now; add.write(now.text) }
        }
    }
    fun move(move: AddModel.Move): Boolean { add.move(move); return true }

    Box(modifier, Alignment.CenterStart) {
        if (add.isEmpty) Text(view.ask, step, ink = Inks.FgSubtle, lines = 1)
        BasicTextField(
            held, ::write,
            Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = view.ask }.onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.DirectionUp -> move(if (event.isCtrlPressed) AddModel.Move.First else AddModel.Move.Up)
                    Key.DirectionDown -> move(if (event.isCtrlPressed) AddModel.Move.Last else AddModel.Move.Down)
                    Key.PageUp -> move(AddModel.Move.PageUp)
                    Key.PageDown -> move(AddModel.Move.PageDown)
                    Key.Escape -> { if (!add.back()) leave(); true }
                    // Nothing to erase: one step back.
                    Key.Backspace -> event.nativeKeyEvent.repeatCount == 0 && !add.isFirst && add.isEmpty && add.back()
                    else -> false
                }
            },
            textStyle = type(step, color = Inks.Fg.color),
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = if (view.secret) KeyboardType.Password else KeyboardType.Text, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { add.enter() }), singleLine = true,
            visualTransformation = if (view.secret) PasswordVisualTransformation() else VisualTransformation.None, cursorBrush = SolidColor(Inks.Fg.color),
        )
    }
}

/**
 * Offers what was copied: it is read only when this is pressed. Shown when there is an address there, or where
 * nothing but a paste is asked for.
 */
@Composable
fun AddPaste(step: AddStep, take: (String) -> Unit) {
    val context = LocalContext.current
    val focused = LocalWindowInfo.current.isWindowFocused
    var changes by remember { mutableStateOf(0) }
    DisposableEffect(context) {
        val board = context.getSystemService(ClipboardManager::class.java)
        val listener = ClipboardManager.OnPrimaryClipChangedListener { changes++ }
        board.addPrimaryClipChangedListener(listener)
        onDispose { board.removePrimaryClipChangedListener(listener) }
    }
    // Only the app in front may look.
    val offers = remember(step, focused, changes) {
        val clip = context.getSystemService(ClipboardManager::class.java).primaryClipDescription
        focused && clip != null && clip.hasMimeType("text/*") && when {
            step is AddStep.Token || step == AddStep.Compose -> true
            step == AddStep.Start || step is AddStep.Git || step is AddStep.Unread || step == AddStep.Cron || step == AddStep.Url || step == AddStep.Image -> isAddress(clip) ?: Clipboard.text(context)?.trim()?.startsWith("http").let { it == true }
            else -> false
        }
    }
    if (offers) Button("Paste", Kind.Primary, Scale.Small) { Clipboard.text(context)?.let(take) }
}

/** What the phone says of a copied text without showing it; null on one that says nothing, where looking at it is no secret either. */
private fun isAddress(clip: ClipDescription): Boolean? = if (Build.VERSION.SDK_INT < 31) null
    else clip.classificationStatus == ClipDescription.CLASSIFICATION_COMPLETE && clip.getConfidenceScore(TextClassifier.TYPE_URL) > 0.5f

/** How the URL in the field is called, at the field's end. */
@Composable
fun MethodMenu(add: AddModel) = MenuButton("Method: ${add.method}", menu = {
    for (one in AddRequest.methods) MenuItem(one, checked = one == add.method) { add.method = one }
}) {
    Row(Modifier.heightIn(min = Size.Target).padding(horizontal = 8.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        Text(add.method, Step.Body, Medium, Inks.FgMuted)
        Icon(Icons.ChevronDown, 16.dp, Inks.FgSubtle)
    }
}
