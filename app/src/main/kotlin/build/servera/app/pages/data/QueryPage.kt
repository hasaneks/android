package build.servera.app.pages.data

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import build.servera.app.pages.code.CodeField
import build.servera.app.pages.code.CodeKey
import build.servera.app.pages.logs.rememberHandedFile
import build.servera.core.Tone
import build.servera.core.code.Syntax
import build.servera.core.data.GridSpot
import build.servera.core.data.QueryAnswer
import build.servera.design.Button
import build.servera.design.Clipboard
import build.servera.design.Corner
import build.servera.design.Dialog
import build.servera.design.DialogFrame
import build.servera.design.DrawnCheck
import build.servera.design.EmptyState
import build.servera.design.IconButton
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalPageInsets
import build.servera.design.LocalToasts
import build.servera.design.LocalWide
import build.servera.design.Medium
import build.servera.design.MenuPopup
import build.servera.design.Motion
import build.servera.design.Pane
import build.servera.design.PickerButton
import build.servera.design.Spinner
import build.servera.design.Step
import build.servera.design.Switch
import build.servera.design.Text
import build.servera.design.Toasts
import build.servera.design.WorkButton
import build.servera.design.coloured
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Query: a statement, a mongosh expression or a Redis command, and what it answers. The database itself
 * refuses a change until Allow writes is on; then the editor is outlined in blue.
 */
@Composable
fun QueryPage(scene: DataScene) {
    val query = scene.desk.query
    val wide = LocalWide.current
    LaunchedEffect(query) { query.loadDatabases() }
    // Very large type has a few words in a line, and what is wrong stands among them.
    val heights = if (LocalDensity.current.fontScale > 1.5f) 72.dp..440.dp else if (scene.desk.engine == "redis") 24.dp..160.dp else if (wide) 96.dp..360.dp else 72.dp..220.dp
    Column(Modifier.fillMaxSize()) {
        val outlined by animateFloatAsState(if (query.write) 1f else 0f, Motion.surface(), label = "writes")
        Box(Modifier.padding(horizontal = 20.dp).border(1.5.dp, Inks.Change.color.copy(alpha = outlined), RoundedCornerShape(Corner.Card.dp))) {
            Pane {
                CodeField(
                    query.shown, { query.shown = it }, query.grammar, "Query", Modifier.fillMaxWidth().padding(horizontal = if (wide) 28.dp else 16.dp).padding(top = if (wide) 20.dp else 16.dp), prompt = query.hint, handle = query.editor,
                    refusal = query.problem?.said, heights = heights, onSelect = { query.selecting = it }, onKey = { key -> (key == CodeKey.Run).also { if (it) query.submit() } },
                )
                Tools(scene)
            }
        }
        // Where its place in the text is known, it stands there.
        var last by remember { mutableStateOf(query.problem) }
        query.problem?.let { last = it }
        AnimatedVisibility(query.problem.let { it != null && it.said.at == null }, enter = fadeIn(Motion.surface()), exit = fadeOut(Motion.leave())) {
            last?.let {
                Said(it.said, Modifier.padding(horizontal = if (wide) 48.dp else 36.dp).padding(top = 16.dp),
                    it.said.more ?: if (!it.writes) null else if (scene.admin) "Turn on Allow writes to run it." else "Only an admin of the project can change data.")
            }
        }
        val dim by animateFloatAsState(if (query.running) 0.5f else 1f, Motion.surface(), label = "running")
        Box(Modifier.weight(1f).fillMaxWidth().padding(top = 8.dp).alpha(dim)) { Answer(scene) }
    }
    if (!wide && query.reading != null) TallSheet({ query.reading = null }) { AnswerRow(query) }
}

@Composable
private fun Tools(scene: DataScene) {
    val query = scene.desk.query
    val wide = LocalWide.current
    // On a phone what is said about the answer has a line of its own.
    Column(Modifier.fillMaxWidth().padding(start = if (wide) 28.dp else 16.dp, end = 12.dp)) {
        val line = Arrangement.spacedBy(4.dp)
        if (wide) Row(Modifier.fillMaxWidth().heightIn(min = 60.dp), line, Alignment.CenterVertically) { Allowing(scene); Asking(scene) }
        else {
            if (query.answer != null && !query.running) Row(Modifier.fillMaxWidth().padding(top = 8.dp), line, Alignment.CenterVertically) { Afterwards(scene) }
            // Large type puts the switch over the buttons.
            if (scene.admin && LocalDensity.current.fontScale > 1.3f) {
                Row(Modifier.padding(top = 8.dp), line, Alignment.CenterVertically) { Allowing(scene) }
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), line, Alignment.CenterVertically) { Asking(scene) }
            } else Row(Modifier.fillMaxWidth().heightIn(min = 60.dp), line, Alignment.CenterVertically) { Allowing(scene); Asking(scene) }
            if (query.write) Box(Modifier.offset(x = (-16).dp).padding(bottom = 8.dp)) { BackUp(scene) }
        }
    }
}

@Composable
private fun Allowing(scene: DataScene) {
    if (!scene.admin) return
    val query = scene.desk.query
    Switch(query.write, "Allow writes") { query.write = it }
    Text("Allow writes", Step.Caption, Medium, Inks.Fg, Modifier.clickable(null, null) { query.write = !query.write }.clearAndSetSemantics { }.padding(start = 6.dp, end = 8.dp), lines = 1)
}

@Composable
private fun RowScope.Asking(scene: DataScene) {
    val query = scene.desk.query
    val wide = LocalWide.current
    var before by remember { mutableStateOf(false) }
    val database = query.database
    if (query.databases.size > 1 && database != null) PickerButton("Database", database, query.databases.map { it to it }, modifier = Modifier.weight(1f, fill = false).widthIn(max = 160.dp)) { query.choose(it) }
    if (query.write && wide) BackUp(scene)
    Spacer(Modifier.weight(0.001f))
    if (wide) Afterwards(scene)
    if (query.history.isNotEmpty()) Box {
        IconButton(Icons.History, "History") { before = true }
        val choose = { chosen: String -> before = false; query.shown = chosen; query.editor.focus() }
        if (wide) MenuPopup(before, { before = false }) { Box(Modifier.width(460.dp).padding(horizontal = 8.dp)) { HistoryList(query.history, query.lang, choose) } }
        else if (before) Dialog({ before = false }, scrolls = false) { DialogFrame("History") { HistoryList(query.history, query.lang, choose) } }
    }
    // It works whoever asked: Health runs a statement here too.
    Box(Modifier.padding(start = 4.dp), Alignment.Center) {
        val title = if (query.selecting) "Run Selection" else "Run"
        Button(if (query.running) "" else title, Kind.Primary, enabled = !query.running && query.shown.isNotBlank()) {
            // What it answers stands where the keyboard is.
            if (!wide) query.editor.blur()
            query.submit()
        }
        if (query.running) Spinner(14.dp)
    }
}

@Composable
private fun BackUp(scene: DataScene) = WorkButton("Back Up First", Kind.Ghost, done = "Backup Started") { scene.desk.backUp() }

@Composable
private fun Afterwards(scene: DataScene) {
    val query = scene.desk.query
    val wide = LocalWide.current
    val answer = query.answer
    if (answer == null || query.running) return
    val scope = rememberCoroutineScope()
    val file = rememberHandedFile()
    val toasts = LocalToasts.current
    if (answer is QueryAnswer.Done) androidx.compose.runtime.key(query.run) { DrawnCheck(14.dp, Inks.Success, Modifier.padding(start = if (wide) 8.dp else 0.dp)) }
    Text(query.words, Step.Caption, ink = Inks.FgMuted, tabular = true, lines = 1, modifier = Modifier.padding(horizontal = if (wide) 8.dp else 2.dp))
    if (answer is QueryAnswer.Documents) ShapeButton(scene.desk)
    if (answer is QueryAnswer.Rows && answer.rows.isNotEmpty()) IconButton(Icons.Download, "Download as CSV") {
        scope.launch { try { if (file.give(answer.csv, "result.csv") && answer.cutShort) toasts?.show("File downloaded: ${QueryAnswer.CUT}", Tone.Neutral) } catch (e: CancellationException) { throw e } catch (e: Exception) { toasts?.fail(e) } }
    }
}

/** What was asked here before, the latest first. */
@Composable
private fun HistoryList(history: List<String>, lang: Syntax.Lang, choose: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    val found = remember(history, text) { history.filter { it.contains(text, ignoreCase = true) } }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (history.size > 12) FindField("Search queries", text, { text = it })
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 400.dp)) {
            items(found, { it }) { query -> NameRow(false, { choose(query) }) { Text(coloured(query, lang, flat = true), Step.Caption, ink = Inks.Fg, mono = true, lines = 1) } }
        }
        if (found.isEmpty()) Text("No query matches", Step.Body, ink = Inks.FgMuted, modifier = Modifier.padding(8.dp))
    }
}

/** What a query answered. */
@Composable
private fun Answer(scene: DataScene) {
    val query = scene.desk.query
    val foot = LocalPageInsets.current.calculateBottomPadding()
    val toasts = LocalToasts.current
    val context = LocalContext.current
    @Composable fun Reading(content: @Composable () -> Unit) =
        Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = if (LocalWide.current) 48.dp else 36.dp).padding(top = 12.dp, bottom = foot + 12.dp)) { content() }
    when (val answer = query.answer) {
        is QueryAnswer.Rows -> {
            DataGrid(GridContent("Result", answer.look, answer.rows.size, answer.rows::getOrNull, top = query.run, menu = { answered(answer, it, query, toasts, context) }, onOpen = { query.reading = it }), query.handle, foot = foot + 60.dp)
            if (answer.rows.isEmpty()) EmptyState("No rows")
        }
        is QueryAnswer.Documents -> DocumentAnswer(scene, answer.docs)
        is QueryAnswer.Plan -> Reading { SelectionContainer { Text(coloured(answer.text, Syntax.Lang.Value), Step.Caption, ink = Inks.Fg, mono = true) } }
        is QueryAnswer.Text -> Reading { SelectionContainer { Text(coloured(answer.text, Syntax.Lang.Value), Step.Caption, ink = Inks.Fg, mono = true) } }
        is QueryAnswer.Value -> Reading { JSONTree(answer.value, if (answer.value.entries.isNullOrEmpty()) Modifier else Modifier.offset(x = -TREE)) }
        is QueryAnswer.Done, null -> Unit
    }
}

private fun answered(answer: QueryAnswer.Rows, spot: GridSpot, query: QueryDesk, toasts: Toasts?, context: Context): List<MenuEntry> {
    val row = answer.rows.getOrNull(spot.row) ?: return emptyList()
    return listOfNotNull(
        row.cells[spot.col].written?.let { MenuEntry.Item("Copy Value") { copied(it, "Value", spot.col in row.cut, toasts, context) } },
        MenuEntry.Item("Copy as JSON") { copied(answer.json(spot.row), "Row", row.cut.isNotEmpty(), toasts, context) }, MenuEntry.Item("Open Row") { query.reading = spot.row },
    )
}

private fun copied(text: String, what: String, cut: Boolean, toasts: Toasts?, context: Context) {
    Clipboard.copy(context, text)
    toasts?.show("$what copied${if (cut) ": ${QueryAnswer.CUT}" else ""}")
}

/** A row or a document of an answer, read whole. */
@Composable
private fun AnswerRow(query: QueryDesk) {
    val wide = LocalWide.current
    val toasts = LocalToasts.current
    val context = LocalContext.current
    when (val answer = query.answer) {
        is QueryAnswer.Documents -> AnswerDocument(query, answer.docs)
        is QueryAnswer.Rows -> {
            // It is still there while its sheet leaves.
            var last by remember { mutableIntStateOf(query.reading ?: 0) }
            query.reading?.let { last = it }
            val index = last
            val row = answer.rows.getOrNull(index) ?: return
            RowPage(
                "Result", "Row ${index + 1}", answer.look, row, index, step = { by -> if (index + by in answer.rows.indices) ({ query.reading = index + by }) else null },
                menu = listOf(MenuEntry.Item("Copy as JSON") { copied(answer.json(index), "Row", row.cut.isNotEmpty(), toasts, context) }),
            ) {
                query.reading = null
                if (wide) query.handle.select(GridSpot(index, 0))
            }
        }
        else -> Unit
    }
}

@Composable
fun ResultOver(scene: DataScene) {
    val query = scene.desk.query
    if (query.reading == null) return
    if (query.answer is QueryAnswer.Rows) Covers({ query.reading = null }) { AnswerRow(query) } else AnswerRow(query)
}
