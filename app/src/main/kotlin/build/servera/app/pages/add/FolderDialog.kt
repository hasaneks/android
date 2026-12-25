package build.servera.app.pages.add

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import build.servera.core.Format
import build.servera.core.code.Syntax
import build.servera.core.folder.FolderPlan
import build.servera.core.folder.FolderQuestions
import build.servera.core.folder.PackedFolder
import build.servera.design.Button
import build.servera.design.DialogButton
import build.servera.design.DialogFrame
import build.servera.design.FoldRow
import build.servera.design.FormField
import build.servera.design.Hairline
import build.servera.design.Icon
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LinkedText
import build.servera.design.LocalFills
import build.servera.design.LocalReturns
import build.servera.design.MainButton
import build.servera.design.Medium
import build.servera.design.Motion
import build.servera.design.PickerButton
import build.servera.design.Scale
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.TextArea
import build.servera.design.WorkButton
import build.servera.design.layoutWider

/**
 * What a folder becomes, and Deploy. It shows a field for each value that only a person knows; when there is
 * none, there is only the button.
 */
@Composable
fun FolderDialog(work: FolderWork) {
    // The plan that is to be something new, although it is there already.
    var again by remember { mutableStateOf<Any?>(null) }
    when (val stage = work.stage) {
        is FolderWork.Stage.Working -> DialogFrame(work.name.ifEmpty { "Folder" }, stage.says) { FolderProgress(stage.done, stage.says) }
        is FolderWork.Stage.Failed -> FolderStopped(work, stage.problem, stage.packed != null)
        is FolderWork.Stage.Planned -> {
            val planned = stage.planned
            if (planned.plan.kind == "unclear") return FolderStopped(work, planned.plan.problem.orEmpty(), false)
            val update = planned.update != null && again != planned.id
            key(planned.id, update) {
                val asks = remember { FolderQuestions(planned, stage.packed.env, update) }
                FolderReview(work, stage.packed, asks, if (planned.update == null) null else { { again = if (update) planned.id else null } })
            }
        }
    }
}

/** How far it is. */
@Composable
private fun FolderProgress(done: Double, says: String) {
    val at by animateFloatAsState(done.toFloat().coerceIn(0.02f, 1f), Motion.surface(), label = "progress")
    Box(Modifier.padding(vertical = 6.dp).fillMaxWidth().height(6.dp).clip(CircleShape).background(Inks.Surface2.color).semantics { contentDescription = says; progressBarRangeInfo = ProgressBarRangeInfo(at, 0f..1f) }) {
        Box(Modifier.fillMaxWidth(at).height(6.dp).clip(CircleShape).background(Inks.Accent.color))
    }
}

/** Nothing came of it: why, and what helps. */
@Composable
private fun FolderStopped(work: FolderWork, problem: String, again: Boolean) {
    val context = LocalContext.current.applicationContext
    val choose = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { if (it != null) work.open(context, it, tree = true, work.place) }
    val archive = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) work.open(context, it, tree = false, work.place) }
    DialogFrame(work.name.ifEmpty { "Folder" }, actions = if (again) listOf { MainButton("Try Again") { work.again() } } else listOf(
        // The system chooses folders and files in two different ways.
        { DialogButton("Choose an Archive…") { archive.launch(archives) } }, { DialogButton("Choose Another Folder…") { choose.launch(null) } },
    )) { SelectionContainer { Text(problem, Step.Body, ink = Inks.FgMuted) } }
}

@Composable
private fun FolderReview(work: FolderWork, folder: PackedFolder, asks: FolderQuestions, instead: (() -> Unit)?) {
    val plan = asks.planned.plan
    val values = remember { mutableStateMapOf<String, String>().apply { asks.own.forEach { put(it.name, asks.value(it).orEmpty()) } } }
    val start = remember { mutableStateMapOf<String, String>() }
    val databases = remember { mutableStateMapOf<String, FolderQuestions.At>() }
    var pressed by remember { mutableStateOf(false) }
    var deploying by remember { mutableStateOf(false) }
    // The field that is to take the keyboard, and how often one was asked to.
    var next by remember { mutableStateOf("" to 0) }
    val returns = LocalReturns.current

    fun asked(id: String) = if (next.first == id) next.second else 0
    fun focus(id: String) { next = id to next.second + 1 }
    /** The first field that has to be answered and is not. */
    fun empty(): String? = asks.starts.firstOrNull { start[it.name].isNullOrBlank() }?.let { "start:${it.name}" } ?: asks.needed.firstOrNull { values[it.name].isNullOrBlank() }?.name
    /** The keyboard's own key goes to the next empty field; only the button goes on without one. */
    fun enter() { empty()?.let(::focus) ?: returns?.press() }
    fun paste(text: String, name: String) {
        values += FolderQuestions.pasted(text, name, (asks.needed + asks.own + asks.optional).map { it.name }) ?: return
        // The line that was pasted into may be gone, and what came is whole.
        empty()?.let(::focus)
    }

    val missing = asks.needed.count { values[it.name].isNullOrBlank() }
    val chosen = if (asks.update) emptyList() else asks.databases.filter { it.among.size > 1 }
    val notes = plan.notes + if (!asks.planned.address && plan.apps.any { it.answers }) listOf("It gets an address when this Servera has a domain.") else emptyList()
    val secrets = remember(asks) { asks.secrets(folder.left) }
    val more = when {
        asks.own.isNotEmpty() -> "${Format.plural(asks.own.size, "value")} from your .env" + if (asks.optional.isNotEmpty()) ", ${asks.optional.size} optional" else ""
        asks.optional.isNotEmpty() -> Format.plural(asks.optional.size, "optional value")
        else -> null
    }

    @Composable fun value(v: FolderPlan.Variable) = FolderValue(
        v, if (plan.apps.size > 1 && v.apps.size < plan.apps.size) v.apps.joinToString(", ") else null, values[v.name].orEmpty(), { values[v.name] = it }, asked(v.name), { paste(it, v.name) }, ::enter,
    )

    DialogFrame(work.name, says(work, asks), actions = buildList {
        if (instead != null) add {
            val fills = LocalFills.current
            Button(
                if (!asks.update) "Make It a New Version" else if (work.place.project == null) "Make a New Project" else "Add It as Another App",
                Kind.Ghost, if (fills) Scale.Tall else Scale.Regular, fill = fills, enabled = !deploying, onClick = instead,
            )
        }
        add {
            WorkButton(if (deploying) "Deploy" else FolderQuestions.deploys(missing, asks.needed.size), if (missing == 0) Kind.Primary else Kind.Secondary) {
                pressed = true
                val still = asks.starts.firstOrNull { start[it.name].isNullOrBlank() }
                if (still != null) return@WorkButton focus("start:${still.name}")
                deploying = true
                try { work.deploy(asks.answers(values.toMap(), start.toMap(), databases.toMap())) } finally { deploying = false }
            }
        }
    }, content = if (notes.isEmpty() && asks.starts.isEmpty() && asks.needed.isEmpty() && chosen.isEmpty() && more == null && secrets.isEmpty()) null else { {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            if (notes.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                for (note in notes) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.CircleAlert, 16.dp, Inks.Warning, Modifier.padding(top = 3.dp))
                    Text(note, Step.Body, ink = Inks.FgMuted, modifier = Modifier.weight(1f))
                }
            }
            for (app in asks.starts) {
                val label = if (asks.starts.size > 1) "Start command of ${app.name}" else "Start command"
                val wrong = pressed && start[app.name].isNullOrBlank()
                FormField(label, "Nothing in the folder says how it starts", if (wrong) "Type the command that starts it" else null) {
                    PasteLine(label, start[app.name].orEmpty(), { start[app.name] = it }, wrong = wrong, asked = asked("start:${app.name}"), paste = { start[app.name] = FolderQuestions.oneLine(it) }, lang = Syntax.Lang.Shell, enter = ::enter)
                }
            }
            for (v in asks.needed) key(v.name) { value(v) }
            for (database in chosen) FormField(database.name) {
                PickerButton(
                    database.name, databases[database.id] ?: database.among[0].kind, database.among.map { it.kind to if (it.kind is FolderQuestions.At.Service) "${it.name} of this project" else it.name }, asField = true,
                ) { databases[database.id] = it }
            }
            if (more != null || secrets.isNotEmpty()) Column(Modifier.layoutWider(20.dp)) {
                if (more != null) FoldRow(more) { Column(verticalArrangement = Arrangement.spacedBy(20.dp)) { for (v in asks.own + asks.optional) key(v.name) { value(v) } } }
                if (more != null && secrets.isNotEmpty()) Hairline(Modifier.padding(horizontal = 20.dp))
                // An archive was sent as it is, and the server left them out.
                if (secrets.isNotEmpty()) FoldRow("${Format.plural(secrets.size, "file")} with secrets ${if (folder.files > 0) "stayed on this device" else "left out"}") {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { for (path in secrets) Text(path, Step.Caption, ink = Inks.FgMuted, mono = true) }
                }
            }
        }
    } })
}

private fun says(work: FolderWork, asks: FolderQuestions): String {
    val there = asks.planned.update?.takeIf { asks.update } ?: return asks.planned.plan.summary
    // On the projects page the project is what is recognised; on its map, the app.
    val what = if (work.place.project == null) there.project else there.services.keys.sorted().joinToString(" and ")
    return "A new version of $what" + (if (there.environment == "production") "" else " in ${there.environment}") + there.address?.let { ", $it" }.orEmpty()
}

private val address = Regex("""https://[^\s)>\]"']+[^\s)>\]"'.,;:]""")

/** One value. A private key has many lines and gets the room for them. `apps`: the ones that read it, where not all do. */
@Composable
private fun FolderValue(v: FolderPlan.Variable, apps: String?, text: String, write: (String) -> Unit, asked: Int, paste: (String) -> Unit, enter: () -> Unit) {
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            // A long name breaks after an underscore.
            Text(v.name.replace("_", "_\u200B"), Step.Caption, Medium, Inks.Fg, Modifier.weight(1f).alignByBaseline(), mono = true)
            if (apps != null) Text(apps, Step.Caption, ink = Inks.FgSubtle, align = TextAlign.End, modifier = Modifier.weight(1f, fill = false).alignByBaseline())
        }
        if (text.any { it == '\n' }) TextArea(v.name, text, write, mono = true, lines = 5..5, lang = Syntax.Lang.Value)
        else PasteLine(v.name, text, write, v.value.orEmpty(), v.secret == true, asked = asked, paste = paste, enter = enter)
        // An address in what the folder says opens.
        v.hint?.let { hint -> LinkedText(FolderQuestions.hint(hint).replace(address) { "[${it.value.drop(8)}](${it.value})" }, Step.Caption, Inks.FgSubtle) }
    }
}
