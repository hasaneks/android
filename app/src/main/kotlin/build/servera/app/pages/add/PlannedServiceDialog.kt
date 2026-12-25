package build.servera.app.pages.add

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import build.servera.app.pages.project.FirstThatFits
import build.servera.app.pages.variables.MaskedValue
import build.servera.app.pages.variables.splits
import build.servera.core.Tone
import build.servera.core.add.ComposePlan
import build.servera.core.add.ComposeService
import build.servera.core.add.ComposeValues
import build.servera.core.add.ImportWords
import build.servera.core.add.sentenceStart
import build.servera.core.code.Syntax
import build.servera.core.variables.Reference
import build.servera.design.ActionRow
import build.servera.design.DialogFrame
import build.servera.design.Inks
import build.servera.design.LocalWide
import build.servera.design.Medium
import build.servera.design.Pane
import build.servera.design.PaneRow
import build.servera.design.Segmented
import build.servera.design.Size
import build.servera.design.Step
import build.servera.design.Switch
import build.servera.design.Text
import build.servera.design.coloured
import build.servera.design.pressRow
import java.text.NumberFormat
import java.util.Locale

/**
 * What will be set for one service of the file, and the two things a person may decide about it. `sources` leads
 * to where a private image gets its registry.
 */
@Composable
fun PlannedServiceDialog(work: ComposeImport, name: String, sources: () -> Unit) {
    val s = work.service(name) ?: return
    DialogFrame(s.shownName) {
        Column(verticalArrangement = Arrangement.spacedBy(32.dp)) {
            // What of the file is missed, each with why. What has a row of its own is said there.
            val lost = s.notCarried.orEmpty().filter { it.isMissed && !it.isVolume }
            if (lost.isNotEmpty()) Pane("Stays behind") { for (it in lost) PaneRow(it.what.sentenceStart, note = it.why.sentenceStart) }
            Setup(work, s, sources)
            Variables(work, s)
            // And what is not, in one line.
            val moot = s.notCarried.orEmpty().filter { !it.isMissed && !it.isVolume && it.what != "bucket" && !it.what.startsWith("build: ") && !it.what.startsWith("image ") }
            if (moot.isNotEmpty()) Text("Not needed here: ${moot.joinToString(", ") { it.what }}", Step.Caption, ink = Inks.FgMuted, modifier = Modifier.padding(horizontal = 4.dp).offset(y = (-12).dp))
        }
    }
}

@Composable
private fun Setup(work: ComposeImport, s: ComposeService, sources: () -> Unit) {
    val wide = LocalWide.current
    val bucket = s.database == "bucket"
    val build = s.build
    val limits = listOfNotNull(s.cpus?.let { "${NumberFormat.getInstance(Locale.ENGLISH).format(it)} CPU" }, s.memoryMB?.let { "$it MB" }).joinToString(" · ")
    Pane {
        if (s.database != null && build == null) {
            val label = if (bucket) "Servera Bucket" else "Managed Database"
            PaneRow(label, note = if (s.managed) s.becomes.takeIf { !wide && !bucket } else "Runs ${s.image} as it is, without backups", value = s.becomes.takeIf { wide && s.managed && !bucket }, trail = {
                // A database has no domain: what was public over HTTP starts private.
                Switch(s.managed, label) { on -> work.choose(s.name) { it.copy(managed = on, public = if (on && s.public == "domain") "" else null) } }
            })
        } else if (build == null) Fact("Image", s.image, imageNote(s, sources), warns = s.missingImage != null)
        if (build != null) PaneRow("Repository", note = "Connect it after the import${if (build.context.isEmpty() || build.context == ".") "" else ", with ${build.context} as its root directory"}", tone = Tone.Warning)
        // A build has no image to run yet, and a bucket is reached through the storage's own address.
        if (build == null && !s.isBucket) PaneRow("Address", stacks = true, trail = {
            Segmented("Address", s.public, (if (s.managed) emptyList() else listOf("domain" to "Domain")) + listOf("tcp" to "TCP Proxy", "" to "Private")) { to -> work.choose(s.name) { it.copy(public = to) } }
        })
        if (!s.managed) s.port?.let { Fact("Port", "$it") }
        s.startCommand?.let { Fact("Start Command", it.removePrefix("exec "), lang = Syntax.Lang.Shell) }
        s.healthcheckPath?.let { Fact("Health Check", it) }
        s.replicas?.takeIf { it > 1 }?.let { Fact("Replicas", "$it") }
        if (limits.isNotEmpty()) Fact("Limits", limits)
        if (!s.managed) s.restart?.takeIf { it != "always" && it != "unless-stopped" }?.let { Fact("Restart", it) }
        s.user?.let { Fact("User", it) }
        s.workingDir?.let { Fact("Working Directory", it) }
        s.shmSizeMB?.let { Fact("Shared Memory", "$it MB") }
        for (v in s.volumes.orEmpty()) Fact("Volume", v.path, if (v.bind == true) AnnotatedString("Starts empty: ${v.source ?: "its directory"} stays behind") else null, warns = true)
    }
}

/** Why an image cannot be pulled, and where a private one gets its registry; or why an S3 server could not become a bucket. */
@Composable
private fun imageNote(s: ComposeService, sources: () -> Unit): AnnotatedString? {
    val why = s.missingImage?.why ?: return s.notCarried?.firstOrNull { it.what == "bucket" }?.let { AnnotatedString(it.why.sentenceStart) }
    if (!why.startsWith("its registry")) return AnnotatedString(why.sentenceStart)
    return buildAnnotatedString {
        append("Its registry does not have it. For a private image, add the registry in ")
        withLink(LinkAnnotation.Clickable("sources", TextLinkStyles(SpanStyle(textDecoration = TextDecoration.Underline))) { sources() }) { append("Sources") }
    }
}

/** A few more than eight are shown at once. */
private const val FIRST = 8

@Composable
private fun Variables(work: ComposeImport, s: ComposeService) {
    var all by remember { mutableStateOf(false) }
    val list = remember(s.variables) { s.variables.toList().sortedWith { a, b -> ImportWords.compare(a.first, b.first) } }
    if (list.isEmpty()) return
    val shown = if (all || list.size <= FIRST + 4) list else list.take(FIRST)
    Pane("Variables") {
        for ((name, value) in shown) VariableLine(name, value, work.variables.firstOrNull { value == "\${${it.name}}" && work.typed[it.name].isNullOrBlank() }, work.services)
        if (shown.size < list.size) ActionRow("Show ${list.size - shown.size} More") { all = true }
    }
}

private val secretive = Regex("(password|passwd|secret|token|_key$|^key$|apikey|api_key|private)", RegexOption.IGNORE_CASE)

/**
 * A variable as the service gets it, told as in its Variables. A secret is hidden until it is pressed. `open` is
 * the file's own variable it waits for; `services` are all that come, for the references between them.
 */
@Composable
private fun VariableLine(name: String, value: String, open: ComposePlan.Variable?, services: List<ComposeService>) {
    val wide = LocalWide.current
    var seen by remember { mutableStateOf(false) }
    val secret = open == null && value.isNotEmpty() && "\${" !in value && secretive.containsMatchIn(name)
    @Composable fun label(modifier: Modifier) = Text(name.splits, Step.Caption, Medium, Inks.Fg, modifier.semantics { contentDescription = name }, mono = true)
    @Composable fun said() {
        when {
            open != null -> ComposeValues.madeHere(open).let { made -> Text(if (made) "Generated" else "Needs a value", Step.Caption, ink = if (made) Inks.FgSubtle else Inks.Warning) }
            value.isEmpty() -> Text("Empty", Step.Caption, ink = Inks.FgSubtle)
            secret && !seen -> MaskedValue()
            else -> FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for (part in Reference.split(value)) part.reference?.let { Path(it, services) } ?: SelectionContainer { Text(coloured(part.text, Syntax.Lang.Value), Step.Caption, ink = Inks.FgMuted, mono = true) }
            }
        }
    }
    val row = Modifier.fillMaxWidth().then(if (secret) Modifier.pressRow(label = if (seen) "Hide" else "Show") { seen = !seen } else Modifier).padding(horizontal = 20.dp, vertical = if (wide) 14.dp else 12.dp)
    if (wide) Row(row, Arrangement.spacedBy(20.dp)) { label(Modifier.width(200.dp)); said() } else Column(row, Arrangement.spacedBy(4.dp)) { label(Modifier); said() }
}

@Composable
private fun Path(r: Reference, services: List<ComposeService>) = Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
    services.firstOrNull { it.slug.equals(r.scope, true) || it.shownName.equals(r.scope, true) }?.let { PlannedIcon(it, 16.dp) }
    val (muted, strong) = Inks.FgMuted.color to Inks.Fg.color
    Text(buildAnnotatedString {
        if (r.scope.isNotEmpty()) withStyle(SpanStyle(muted)) { append("${r.scope}.\u200B") }
        withStyle(SpanStyle(strong)) { append(r.key.splits) }
    }, Step.Caption, mono = true)
}

/** A setting that is only read here, as it is written: a long one takes lines of its own. */
@Composable
private fun Fact(label: String, value: String, note: AnnotatedString? = null, warns: Boolean = false, lang: Syntax.Lang = Syntax.Lang.Text) {
    @Composable fun said() = SelectionContainer { Text(coloured(value, lang), Step.Caption, ink = Inks.FgMuted, mono = true) }
    Column(Modifier.fillMaxWidth().heightIn(min = Size.Row).padding(horizontal = 20.dp, vertical = 14.dp), Arrangement.spacedBy(2.dp, Alignment.CenterVertically)) {
        FirstThatFits(Modifier.fillMaxWidth(), {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) { Text(label, Step.Body, Medium, Inks.Fg, Modifier.padding(end = 24.dp), lines = 1); said() }
        }, { Column(verticalArrangement = Arrangement.spacedBy(2.dp)) { Text(label, Step.Body, Medium, Inks.Fg); said() } })
        if (note != null) Text(note, Step.Caption, ink = if (warns) Inks.Warning else Inks.FgMuted)
    }
}
