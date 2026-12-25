package build.servera.design

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import build.servera.core.code.Syntax
import kotlinx.coroutines.delay

object Clipboard {
    /** A `secret` does not show in the keyboard's strip of what was copied. */
    fun copy(context: Context, text: String, secret: Boolean = false) {
        val clip = ClipData.newPlainText("Servera", text)
        if (secret) clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
    }
    fun text(context: Context): String? =
        context.getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
}

/** Copies a value, and answers in place with a check. */
@Composable
fun CopyButton(value: String, label: String = "Copy", worded: Boolean = false, secret: Boolean = false) {
    var copied by remember { mutableIntStateOf(0) }
    var showing by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(copied) { if (copied > 0) { showing = true; delay(1600); showing = false } }
    Round(if (showing) "Copied" else label, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }, onClick = {
        Clipboard.copy(context, value, secret); copied++; haptics.performHapticFeedback(HapticFeedbackType.Confirm)
    }) {
        if (worded) Box(Modifier.heightIn(min = 32.dp).widthIn(min = 56.dp).padding(horizontal = 10.dp), Alignment.Center) {
            Text(if (showing) "Copied" else "Copy", Step.Caption, Medium, if (showing) Inks.FgMuted else Inks.Fg)
        } else Box(Modifier.size(Size.Target), Alignment.Center) {
            if (showing) DrawnCheck(16.dp, Inks.FgMuted) else Icon(Icons.Copy, 16.dp, Inks.FgMuted)
        }
    }
}

/** A value to take away, with its copy button built in; a secret stays masked until it is shown, unless it is `open`. */
@Composable
fun CopyField(value: String, secret: Boolean = false, copies: Boolean = true, open: Boolean = false) {
    var shown by remember { mutableStateOf(open) }
    Row(
        Modifier.fillMaxWidth().background(Inks.Field.color, RoundedCornerShape(Corner.Control.dp)).heightIn(min = Size.Field).padding(start = 14.dp, end = if (copies) 6.dp else 14.dp),
        Arrangement.spacedBy(4.dp), Alignment.CenterVertically,
    ) {
        val hidden = secret && !shown
        Box(Modifier.weight(1f)) {
            if (hidden) Text("•".repeat(minOf(value.length, 24)), Step.Body, mono = true, lines = 1, modifier = Modifier.semantics { contentDescription = "Hidden" })
            else SelectionContainer { Text(value, Step.Body, mono = true, lines = 1, overflow = TextOverflow.MiddleEllipsis) }
        }
        if (secret && !open) IconButton(if (shown) Icons.EyeOff else Icons.Eye, if (shown) "Hide" else "Show", 16.dp) { shown = !shown }
        if (copies) CopyButton(value, worded = true, secret = secret)
    }
}

/** Something to run or to paste elsewhere, whole, with one button to copy it. */
@Composable
fun CodeBlock(code: String, title: String? = null, copies: String? = null, secret: Boolean = false, lang: Syntax.Lang = Syntax.Lang.Shell) {
    Column(Modifier.fillMaxWidth().background(Inks.Field.color, RoundedCornerShape(Corner.Card.dp))) {
        if (title != null) Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp).heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Step.Caption, Medium, Inks.FgMuted, Modifier.weight(1f))
            CopyButton(copies ?: code, "Copy $title", worded = true, secret = secret)
        }
        Row(Modifier.padding(start = 16.dp, end = if (title == null) 6.dp else 16.dp, bottom = if (title == null) 0.dp else 14.dp), Arrangement.spacedBy(8.dp)) {
            SelectionContainer(Modifier.weight(1f).padding(vertical = if (title == null) 12.dp else 0.dp)) { Text(coloured(code, lang), Step.Caption, mono = true) }
            if (title == null) Box(Modifier.padding(top = 6.dp)) { CopyButton(copies ?: code, worded = true, secret = secret) }
        }
    }
}

/**
 * Steps in their order: what to do somewhere else, or what is about to happen. While it happens, the steps
 * behind are ticked and `busy` says that the next one is under way.
 */
@Composable
fun NumberedSteps(steps: List<String>, done: Int = 0, busy: Boolean = false) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        steps.forEachIndexed { i, step ->
            Row(Modifier.semantics(mergeDescendants = true) { if (i < done) contentDescription = "Done" }, Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(22.dp).background(Inks.Surface2.color, CircleShape), Alignment.Center) {
                    if (i < done) DrawnCheck(12.dp, Inks.Success) else if (busy && i == done) Spinner(12.dp) else Text("${i + 1}", Step.Caption, Medium, tabular = true)
                }
                LinkedText(step, Step.Body, Inks.FgMuted, Modifier.weight(1f))
            }
        }
    }
}
