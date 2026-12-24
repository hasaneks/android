package build.servera.app.pages.code

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import build.servera.app.entrance.Field
import build.servera.app.pages.service.word
import build.servera.core.backups.at
import build.servera.core.code.CodeGrammar
import build.servera.core.code.CodeText
import build.servera.core.code.FnRules
import build.servera.core.service.word
import build.servera.core.word
import build.servera.design.Field
import build.servera.design.IconButton
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.Step
import build.servera.design.Text

/**
 * A function file's editor: line numbers, the dashboard's colours, no corrections, a new line keeps the indent
 * of the one before. Above the keyboard stand the variable names that complete what is typed, or else the
 * keys code needs that a phone's keyboard hides. `foot`: how much of its end something floats over.
 */
@Composable
fun FnEditor(path: String, text: String, onText: (String) -> Unit, readOnly: Boolean, variables: List<String>, handle: CodeHandle, finding: Boolean, stopFinding: () -> Unit, foot: Dp, modifier: Modifier = Modifier) {
    val indent = FnRules.indent(path)
    Column(modifier) {
        if (finding) CodeFind(text, handle, stopFinding)
        val keys = handle.focused && !readOnly && WindowInsets.ime.getBottom(LocalDensity.current) > 0
        CodeField(
            text, onText, remember(path) { CodeGrammar.file(path) }, path, Modifier.weight(1f).testTag("code-editor"), handle = handle, small = true, fills = true,
            inset = PaddingValues(top = 8.dp, end = 14.dp, bottom = if (keys) 24.dp else foot), lineNumbers = true, readOnly = readOnly, indent = indent,
            onKey = { if (it == CodeKey.Leave && finding) { stopFinding(); true } else false },
        )
        if (keys) KeyRow(handle::blur) {
            val caret = handle.caret
            val offers = remember(text, caret, variables) { if (caret == null || caret > text.length) null else CodeText.complete(text, caret, variables) }
            if (offers == null || offers.names.isEmpty()) {
                KeyCap("Tab") { handle.insert(indent) }
                for (key in KEYS) KeyCap(key) { handle.insert(key) }
            } else for (name in offers.names) KeyCap(name, Modifier.testTag("suggestion-$name"), mono = true) { handle.caret?.let { handle.replace(offers.from, it, name) } }
        }
    }
}

private val KEYS = listOf("{", "}", "(", ")", "[", "]", "=", ";", ":", "\"", "'", "`", "/", "<", ">", "$")

/** The search in a file: what to look for, which of how many, and on to the next. */
@Composable
private fun CodeFind(text: String, handle: CodeHandle, close: () -> Unit) {
    var word by remember { mutableStateOf("") }
    var at by remember(text, word) { mutableIntStateOf(0) }
    val found = remember(text, word) { if (word.isEmpty()) emptyList() else generateSequence(text.indexOf(word, ignoreCase = true)) { text.indexOf(word, it + word.length, ignoreCase = true) }.takeWhile { it >= 0 }.toList() }
    /** What is marked is seen where the editor has the keyboard; the search takes it back only when it is typed in. */
    fun show(i: Int) { found.getOrNull(i)?.let { at = i; handle.focus(); handle.select(it, it + word.length) } }
    fun next(by: Int) { if (found.isNotEmpty()) show(if (handle.selection.equals(word, ignoreCase = true)) (at + by).mod(found.size) else at) }
    BackHandler { close() }
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, bottom = 8.dp), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
        Field("Search", word, { word = it }, "Search", focusesFirst = true, action = ImeAction.Search, modifier = Modifier.weight(1f).testTag("code-find"), submit = { next(1) }, trail = if (word.isEmpty()) null else { {
            Text(if (found.isEmpty()) "None" else "${at + 1} of ${found.size}", Step.Caption, ink = Inks.FgMuted, tabular = true, modifier = Modifier.padding(horizontal = 6.dp))
        } })
        IconButton(Icons.ChevronUp, "Previous", 16.dp, enabled = found.size > 1) { next(-1) }
        IconButton(Icons.ChevronDown, "Next", 16.dp, enabled = found.size > 1) { next(1) }
        IconButton(Icons.X, "Close", 16.dp) { close() }
    }
}
