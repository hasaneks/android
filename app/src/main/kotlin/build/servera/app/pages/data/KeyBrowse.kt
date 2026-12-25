package build.servera.app.pages.data

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import build.servera.app.model.LocalRoute
import build.servera.app.pages.code.CodeField
import build.servera.app.pages.code.CodeKey
import build.servera.app.pages.service.FirstFit
import build.servera.core.Tone
import build.servera.core.code.CodeGrammar
import build.servera.core.code.Refusal
import build.servera.core.code.Syntax
import build.servera.core.data.DBRedisKey
import build.servera.core.data.DBRedisKeyDetail
import build.servera.core.data.JSONText
import build.servera.core.data.Refused
import build.servera.core.data.address
import build.servera.core.data.facts
import build.servera.core.data.keyLeft
import build.servera.core.data.keyWord
import build.servera.core.data.words
import build.servera.core.said
import build.servera.design.Button
import build.servera.design.CancelButton
import build.servera.design.Clipboard
import build.servera.design.Confirm
import build.servera.design.CopyButton
import build.servera.design.Dialog
import build.servera.design.DialogFrame
import build.servera.design.DigitKeys
import build.servera.design.Digits
import build.servera.design.Dot
import build.servera.design.EmptyState
import build.servera.design.Field
import build.servera.design.FieldRow
import build.servera.design.FormField
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.LocalPageInsets
import build.servera.design.LocalToasts
import build.servera.design.LocalWide
import build.servera.design.Medium
import build.servera.design.MenuItem
import build.servera.design.MenuSection
import build.servera.design.PageError
import build.servera.design.PickerButton
import build.servera.design.RowMenu
import build.servera.design.Scale
import build.servera.design.Size
import build.servera.design.Skeleton
import build.servera.design.SkeletonRows
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.TextArea
import build.servera.design.TroubleNote
import build.servera.design.WantsLine
import build.servera.design.WorkButton
import build.servera.design.coloured
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.Base64
import kotlin.math.roundToLong

// Browse, for Redis and Valkey: the keys, found by a part of their name, and what the open one holds.

/** The key that shows: the one asked for, or on a wide window the last one, or the first. */
fun DataScene.key(wide: Boolean): String? = open ?: if (wide) desk.last ?: desk.keys.first else null

@Composable
fun RowScope.KeyControls(scene: DataScene) {
    val wide = LocalWide.current
    if (!wide && scene.pushed) return
    val keys = scene.desk.keys
    val route = LocalRoute.current
    var adding by remember { mutableStateOf(false) }
    Spacer(Modifier.weight(1f))
    if (wide) {
        keys.words?.let { Counted(it) }
        ReloadButton(keys.busy) { scene.desk.scope.launch { keys.reload() } }
    }
    if (scene.admin) Button("Add Key", modifier = Modifier.padding(start = 4.dp)) { adding = true }
    if (adding) Dialog({ adding = false }) { AddKey(keys) { route.browse(it, wide = false) } }
}

@Composable
fun KeyBrowse(scene: DataScene) {
    val keys = scene.desk.keys
    val wide = LocalWide.current
    val route = LocalRoute.current
    LaunchedEffect(keys) { if (keys.keys == null) keys.reload() }
    val failure = keys.failure
    if (keys.keys == null && failure != null) return PageError(failure, "The keys could not be read") { keys.reload() }
    if (keys.keys != null && keys.total == 0L && !scene.pushed) return EmptyState("No keys yet")
    val open = scene.key(wide)
    fun show(address: String) = route.browse(address, wide)
    DataSplit(scene.pushed, 360.dp, names = {
        Column(Modifier.fillMaxSize()) {
            FindField("Search keys", keys.typed, { keys.typed = it }, Modifier.padding(start = 20.dp, end = if (wide) 12.dp else 20.dp, bottom = 8.dp), "Search, or user:*") { scene.desk.scope.launch { keys.find()?.let(::show) } }
            val edits = scene.desk.edits.keys
            KeyList(keys, if (wide) open else null, remember(edits) { edits.map { it.substringAfterLast(' ') }.toSet() }, ::show)
        }
    }) { if (open != null) key(open) { KeyView(scene, keys.key(open)) } }
}

private val waits = listOf(160, 112, 144, 176, 128, 160)

@Composable
private fun Waits(n: Int) = Column(Modifier.semantics { contentDescription = "Loading" }) {
    for (width in waits.take(n)) Box(Modifier.heightIn(min = Size.Target).padding(horizontal = 14.dp), Alignment.CenterStart) { Skeleton(width.dp) }
}

/** The keys that were found, by name: what each is, and how long it stays. More are read near the end. */
@Composable
private fun KeyList(keys: KeysDesk, open: String?, /** The keys with changes that are not applied yet, by their bytes. */ edited: Set<String>, choose: (String) -> Unit) {
    val wide = LocalWide.current
    val all = keys.keys ?: return Box(Modifier.padding(start = if (wide) 20.dp else 6.dp)) { Waits(6) }
    Pulls(!wide, keys::reload) {
        LazyColumn(Modifier.fillMaxSize().semantics { contentDescription = "Keys" }, contentPadding = PaddingValues(start = if (wide) 20.dp else 6.dp, end = if (wide) 12.dp else 6.dp, bottom = LocalPageInsets.current.calculateBottomPadding() + 24.dp)) {
            items(all, { it.hex }) { key ->
                val address = key.address
                NameRow(address == open, { choose(address) }) {
                    KeyLabel(key, Modifier.weight(1f))
                    if (key.hex in edited) Dot(Tone.Change, label = "Changed")
                    keyLeft(key.ttl)?.let { Text(it, Step.Micro, ink = Inks.FgSubtle, tabular = true, lines = 1) }
                    Text(keyWord(key.type), Step.Micro, ink = Inks.FgSubtle, lines = 1, align = TextAlign.End, modifier = Modifier.widthIn(min = 62.dp))
                }
            }
            if (keys.more) item("more") {
                // It asks again after each part, for one of them may hold nothing that is new.
                LaunchedEffect(all, keys.busy) { if (keys.failure == null) keys.readOn() }
                Waits(3)
            } else if (all.isEmpty()) item("none") { Text("No key matches", Step.Body, ink = Inks.FgMuted, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) }
        }
    }
}

/** A long name keeps its end when that is short: it is where user:1 and user:2 differ. */
@Composable
private fun KeyLabel(key: DBRedisKey, modifier: Modifier) = Box(modifier) {
    val text = key.key.text ?: return@Box Word(key.key.words)
    val cut = text.dropLast(1).lastIndexOf(':') + 1
    val kept = text.length - cut <= 14
    Row {
        if (cut > 0) Text(text.take(cut), Step.Caption, ink = Inks.FgMuted, mono = true, lines = 1, modifier = Modifier.weight(1f, fill = false))
        Text(text.drop(cut), Step.Caption, ink = Inks.Fg, mono = true, lines = 1, modifier = if (kept) Modifier else Modifier.weight(1f, fill = false))
    }
}

/** One key: what it is in a line, and all it holds, each type in the shape it has. */
@Composable
private fun KeyView(scene: DataScene, key: KeyDesk) {
    val desk = scene.desk
    val wide = LocalWide.current
    val route = LocalRoute.current
    val toasts = LocalToasts.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val work = keyWork(key, scene.admin)
    var expiring by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var discarding by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var saved by remember { mutableIntStateOf(0) }
    var wrong by remember { mutableStateOf<Refusal?>(null) }
    val start = if (wide) 48.dp else 20.dp
    LaunchedEffect(key) {
        desk.last = key.address
        if (key.draft == null) key.load()
    }
    fun stop() { wrong = null; key.draft = null }
    suspend fun save() {
        if (saving) return
        saving = true
        val changed = key.changed
        try {
            key.save()
            wrong = null
            if (changed) saved += 1
        } catch (e: CancellationException) { throw e } catch (e: Exception) { wrong = Refused.of(e.said).said } finally { saving = false }
    }

    val detail = key.detail
    val failure = key.failure
    if (detail == null && key.gone) return EmptyState("This key is gone")
    if (detail == null && failure != null) return PageError(failure, "The key could not be read") { key.load() }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = start, end = if (wide) 20.dp else 12.dp, bottom = if (wide) 4.dp else 0.dp).heightIn(min = if (wide) 40.dp else 60.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            val name: @Composable () -> Unit = { SelectionContainer { Text(key.address, Step.Body, Medium, Inks.Fg, mono = true, lines = 1, overflow = TextOverflow.MiddleEllipsis) } }
            val facts: @Composable () -> Unit = { if (detail != null) Text(detail.facts, Step.Caption, ink = Inks.FgMuted, lines = if (LocalDensity.current.fontScale > 1.5f) 4 else 1) }
            Box(Modifier.weight(1f)) {
                // What it is goes under a name that needs the line.
                if (wide) FirstFit(Modifier, { Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) { name(); facts() } }, { Column { name(); facts() } }) else facts()
            }
            if (detail != null) {
                if (key.draft != null) {
                    Button("Cancel", scale = Scale.Small, enabled = !saving) { stop() }
                    WorkButton("Save", Kind.Primary, Scale.Small, enabled = !saving) { save() }
                } else {
                    Answered("Saved", saved)
                    val text = key.text
                    if (text != null && !detail.partial) {
                        CopyButton(text, "Copy Value")
                        if (scene.admin) Button("Edit", scale = Scale.Small) { key.draft = key.written }
                    }
                    work.part?.let { Button("Add $it", scale = Scale.Small) { work.add() } }
                    RowMenu {
                        MenuItem("Copy Key") { Clipboard.copy(context, key.address); toasts?.show("Key copied") }
                        if (scene.admin) {
                            MenuItem("Set Expiry…") { expiring = true }
                            MenuSection { MenuItem("Delete…", danger = true) { deleting = true } }
                        }
                    }
                }
            }
        }
        wrong?.let { Said(it, Modifier.padding(start = start, end = start, bottom = 8.dp)) }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            val draft = key.draft
            if (detail == null) Box(Modifier.padding(start = start, end = start, top = 8.dp)) { SkeletonRows(5) }
            else if (draft != null) CodeField(
                draft, { key.draft = it; wrong = null }, remember(draft) { CodeGrammar.value(draft) }, "Value",
                Modifier.fillMaxSize().padding(start = start, end = if (wide) 20.dp else 12.dp, top = 8.dp), fills = true, focusesFirst = true, readOnly = saving,
                onKey = { press ->
                    when (press) {
                        CodeKey.Run, CodeKey.Save -> scope.launch { save() }
                        CodeKey.Leave -> if (key.changed) discarding = true else stop()
                        CodeKey.Enter -> return@CodeField false
                    }
                    true
                },
            )
            else if (detail.type == "string") StringValue(detail)
            else {
                DataGrid(work.content(), key.handle, foot = LocalPageInsets.current.calculateBottomPadding() + 88.dp)
                if (key.count == 0) EmptyState("Nothing in it")
            }
        }
    }
    if (!wide && key.reading != null) TallSheet({ key.reading = null }, desk) { KeyDetail(key, scene.admin) }
    if (expiring) Dialog({ expiring = false }) { SetExpiry(desk.keys, key) }
    if (discarding) Confirm("Discard What You Wrote?", "Discard", { discarding = false }) { stop() }
    if (deleting) Confirm("Delete ${key.address}?", "Delete", { deleting = false }, "Only a backup brings it back.") {
        // The one after it opens, so that several can be deleted one after the other.
        val next = if (wide) desk.keys.beside(key.address) else null
        desk.keys.write("delete", key.hex)
        key.forget()
        toasts?.show("${key.address} deleted")
        route.settle { it.copy(open = next) }
    }
}

@Composable
private fun StringValue(detail: DBRedisKeyDetail) {
    val wide = LocalWide.current
    val value = detail.value ?: return
    Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = if (wide) 48.dp else 20.dp, end = 20.dp, top = 8.dp, bottom = LocalPageInsets.current.calculateBottomPadding() + 32.dp)) {
        val text = value.text
        val bytes = value.base64
        if (value.kind == "image" && bytes != null) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { PictureOf(bytes) { Base64.getDecoder().decode(bytes) }; Word(value.words) }
        else if (text != null) {
            val json = remember(text) { JSONText.parse(text) }
            if (json != null) JSONTree(json, if (json.entries.isNullOrEmpty()) Modifier else Modifier.offset(x = -TREE))
            else if (text.isEmpty()) Word("empty")
            else SelectionContainer { Text(coloured(text, Syntax.Lang.Value), Step.Body, ink = Inks.Fg, mono = true) }
        } else Word(value.words)
    }
}

@Composable
fun KeyOver(scene: DataScene) {
    val key = scene.key(wide = true)?.let(scene.desk.keys::key) ?: return
    if (key.reading != null) Covers({ key.reading = null }) { KeyDetail(key, scene.admin) }
}

// Dialogs

private val units = listOf(0L to "Never", 1000L to "Seconds", 60_000L to "Minutes", 3_600_000L to "Hours", 86_400_000L to "Days")

/** How long a key stays: a number and its unit, or for good. */
private class Stay(amount: String, unit: Long) {
    var amount by mutableStateOf(amount)
    var unit by mutableLongStateOf(unit)
    /** Zero is for good. More than fits a number of the server's is nothing it could keep. */
    val ms: Long get() = try { Math.multiplyExact(amount.toLongOrNull() ?: 0, unit) } catch (_: ArithmeticException) { 0 }
    /** What it still wants, before it can be kept. */
    val wants: String? get() = if (unit > 0 && ms == 0L) "Enter how long" else null
}

@Composable
private fun Expiry(stay: Stay) {
    val unit: @Composable (Modifier) -> Unit = { PickerButton("Unit", stay.unit, units, asField = true, modifier = it) { next -> stay.unit = next } }
    if (stay.unit > 0) FieldRow(Modifier, 8.dp, { Field("Amount", stay.amount, { text -> stay.amount = text.filter { it in '0'..'9' } }, keyboard = KeyboardType.Number, modifier = it) }, unit)
    else unit(Modifier.fillMaxWidth())
}

private val types = listOf("string" to "String", "hash" to "Hash", "list" to "List", "set" to "Set", "zset" to "Sorted Set")

/** What a key of a type starts with, by the names of its columns. */
private fun parts(type: String): List<Pair<String, String>> = when (type) {
    "hash" -> listOf("field" to "Field", "value" to "Value")
    "list" -> listOf("value" to "Item")
    "set" -> listOf("member" to "Member")
    "zset" -> listOf("member" to "Member", "score" to "Score")
    else -> listOf("value" to "Value")
}

@Composable
private fun AddKey(keys: KeysDesk, added: (String) -> Unit) {
    val dismiss = LocalDismiss.current
    var name by remember { mutableStateOf("") }
    var type by remember { mutableStateOf("string") }
    // The value, field, member or score, by the names the parts of a collection have.
    var first by remember { mutableStateOf(emptyMap<String, String>()) }
    val stay = remember { Stay("1", 0) }
    var failure by remember { mutableStateOf<String?>(null) }
    DialogFrame("Add Key", actions = listOf({ CancelButton() }, {
        WorkButton("Add", Kind.Primary) {
            failure = null
            try { keys.create(name, type, first, stay.ms) } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = Refused.of(e.said).said.text; return@WorkButton }
            dismiss()
            added(name)
        }
    })) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            FieldRow(Modifier, 12.dp,
                { FormField("Key", wants = if (name.isEmpty()) "Enter a key" else null, modifier = it) { Field("Key", name, { text -> name = text }, mono = true, focusesFirst = true) } },
                { FormField("Type", modifier = Modifier.width(132.dp)) { PickerButton("Type", type, types, asField = true, modifier = Modifier.fillMaxWidth()) { next -> type = next } } })
            val parts = parts(type)
            for ((part, label) in parts) key(part) {
                val text = first[part].orEmpty()
                val write = { next: String -> first = first + (part to next) }
                FormField(label, wants = if (part != "value" && text.isEmpty()) "Enter a ${label.lowercase()}" else null) {
                    if (part == "value") TextArea(label, text, write, mono = true, lines = (if (parts.size > 1) 3 else 4)..10, lang = Syntax.Lang.Value) else DigitKeys(Digits.Number.takeIf { part == "score" }) { Field(label, text, write, mono = true) }
                }
            }
            FormField("Expires after", wants = stay.wants) { Expiry(stay) }
            failure?.let { TroubleNote(it) }
        }
    }
}

@Composable
private fun SetExpiry(keys: KeysDesk, key: KeyDesk) {
    val dismiss = LocalDismiss.current
    val stay = remember {
        val ttl = key.detail?.ttl ?: -1
        val unit = if (ttl < 0) 3_600_000L else units.last { (ms) -> ms <= maxOf(ttl, 1000) }.first
        Stay(if (ttl < 0) "1" else "${maxOf(1, (ttl.toDouble() / unit).roundToLong())}", unit)
    }
    var failure by remember { mutableStateOf<String?>(null) }
    DialogFrame("Set Expiry", actions = listOf({ CancelButton() }, {
        WorkButton("Set", Kind.Primary) {
            failure = null
            try { keys.write("expire", key.hex, ttl = stay.ms) } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = Refused.of(e.said).said.text; return@WorkButton }
            key.load()
            dismiss()
        }
    })) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            WantsLine("Expires after", stay.wants) { Expiry(stay) }
            failure?.let { TroubleNote(it) }
        }
    }
}
