package build.servera.app.pages.servicesettings

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import build.servera.app.frame.WhileSeen
import build.servera.app.frame.browse
import build.servera.core.JSONValue
import build.servera.core.attempt
import build.servera.core.project.Repository
import build.servera.core.project.label
import build.servera.core.said
import build.servera.core.service.problem
import build.servera.core.servicesettings.RepoName
import build.servera.core.servicesettings.RepositoryTree
import build.servera.core.servicesettings.ServerChoice
import build.servera.core.servicesettings.SettingCheck
import build.servera.core.servicesettings.SettingRules
import build.servera.design.Corner
import build.servera.design.Dialog
import build.servera.design.DialogFrame
import build.servera.design.Inks
import build.servera.design.LocalDismiss
import build.servera.design.LocalWide
import build.servera.design.MarkImage
import build.servera.design.MenuItem
import build.servera.design.MenuSection
import build.servera.design.Pane
import build.servera.design.PaneRow
import build.servera.design.RowMenu
import build.servera.design.Scale
import build.servera.design.Size
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.WorkButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

/** Where the code or the image comes from, and how it becomes a deployment. */
@Composable
fun SourceSettings() = when (LocalSettings.current["source.type"].string.orEmpty()) {
    "code" -> FunctionSource()
    "repo" -> RepositorySource()
    "image" -> ImageSource()
    "http" -> RequestSource()
    else -> NoSource()
}

/** What a source can be changed to, and its end. */
enum class SourceQuestion { Repository, Image, Disconnect }

/** Nothing is connected: what can be. Files deployed from someone's computer need nothing more. */
@Composable
private fun NoSource() {
    val settings = LocalSettings.current
    var asking by remember { mutableStateOf<SourceQuestion?>(null) }
    val uploaded = !(settings.item.next ?: settings.item.deployment)?.source?.upload.isNullOrEmpty()
    val build = buildRows(settings)
    val servers = rememberServers()
    Pane {
        if (uploaded) SettingRow("Deployed from a computer", modifier = Modifier.anchored("source"))
        else if (!settings.canEdit) SettingRow("Source", value = "None", modifier = Modifier.anchored("source"))
        if (settings.canEdit) {
            PaneRow("Use a Repository…", lead = { GitReposMark() }, onClick = { asking = SourceQuestion.Repository }, modifier = Modifier.anchored(if (uploaded) "connect" else "source"))
            PaneRow("Use an Image…", lead = { MarkImage("brand-docker", 20.dp) }, onClick = { asking = SourceQuestion.Image })
        }
        if (uploaded) Advanced(build) { BuildSetting(it, servers) }
    }
    SourceDialogs(asking, "") { asking = null }
}

@Composable
private fun RepositorySource() {
    val settings = LocalSettings.current
    val pushes = settings["source.autoDeploy"].bool == true
    val servers = rememberServers()
    val rows = buildRows(settings) + AdvancedRow("source.watchPaths", settings.isSet("source.watchPaths"))
    // Checks are only waited for where a push deploys.
    LaunchedEffect(settings.target) { if (settings.target == "source.waitForCI" && !pushes) settings.show("source.autoDeploy") }
    Pane {
        RepositorySetting()
        BranchSetting()
        SwitchSetting("source.autoDeploy")
        if (pushes) SwitchSetting("source.waitForCI", "A push whose checks fail is not deployed.")
        Advanced(rows) { if (it == "source.watchPaths") WatchPathsSetting() else BuildSetting(it, servers) }
    }
}

/** Saves what a menu or a list chose, and keeps why it could not. */
@Stable
class Chosen(private val settings: ServiceSettings) {
    var problem by mutableStateOf<String?>(null)
        private set

    fun save(change: (JSONValue) -> JSONValue) = settings.home.saving.launch {
        try { settings.save(change); problem = null } catch (e: CancellationException) { throw e } catch (e: Exception) { problem = e.said }
    }
}

@Composable
fun rememberChosen(): Chosen { val settings = LocalSettings.current; return remember(settings) { Chosen(settings) } }

@Composable
private fun RepositorySetting() {
    val settings = LocalSettings.current
    val context = LocalContext.current
    val chosen = rememberChosen()
    var picking by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf<SourceQuestion?>(null) }
    val repo = RepoName.of(settings["source.repo"].string)
    val label = RepoName.label(repo)
    if (!settings.canEdit) return RepositoryValue(repo, label, modifier = Modifier.anchored("source.repo"))
    SettingRow("Repository", waiting = settings.waiting("source.repo"), problem = chosen.problem, stacks = true, modifier = Modifier.anchored("source.repo")) {
        Row(Modifier.clip(RoundedCornerShape(Corner.Control.dp)).background(Inks.Field.color).padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).clickable(role = Role.Button) { picking = true }.semantics(mergeDescendants = true) { contentDescription = "Repository: $label" }.heightIn(min = Size.Field).padding(start = 14.dp),
                Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
            ) {
                GitMark(repo)
                Text(label, Step.Body, ink = Inks.Fg, lines = 1, overflow = TextOverflow.MiddleEllipsis)
            }
            RowMenu("More about the repository") {
                val url = RepoName.url(repo)
                if (url.isNotEmpty()) MenuItem(RepoName.provider(repo)?.let { RepoName.providers[it] }?.let { "Open on $it" } ?: "Open Repository") { context.browse(url) }
                MenuItem("Use an Image Instead…") { asking = SourceQuestion.Image }
                MenuSection { MenuItem("Disconnect…", danger = true) { asking = SourceQuestion.Disconnect } }
            }
        }
    }
    if (picking) Dialog({ picking = false }, scrolls = false) {
        val dismiss = LocalDismiss.current
        DialogFrame("Repository") {
            RepositoryList(repo) { source, branch ->
                // A new repository builds its own default branch until another is picked.
                chosen.save { it.with("source.repo", JSONValue.text(source)).with("source.branch", JSONValue.text(branch.orEmpty())) }
                dismiss()
            }
        }
    }
    SourceDialogs(asking, label) { asking = null }
}

/** A repository that is only shown. */
@Composable
private fun RepositoryValue(repo: String, text: String, hint: String? = null, modifier: Modifier = Modifier) =
    SettingRow("Repository", hint = hint, waiting = LocalSettings.current.waiting("source.repo"), modifier = modifier) {
        Row(if (LocalWide.current) Modifier.widthIn(max = 220.dp) else Modifier, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            GitMark(repo, size = 16.dp)
            Text(text, Step.Body, ink = Inks.FgMuted, lines = 1, overflow = TextOverflow.MiddleEllipsis)
        }
    }

@Composable
private fun BranchSetting() {
    val settings = LocalSettings.current
    val chosen = rememberChosen()
    val branch = settings["source.branch"].string.orEmpty()
    if (settings.canEdit) SettingRow("Branch", waiting = settings.waiting("source.branch"), problem = chosen.problem, stacks = true, modifier = Modifier.anchored("source.branch")) {
        BranchField(RepoName.of(settings["source.repo"].string), branch) { next -> chosen.save { it.with("source.branch", JSONValue.text(next)) } }
    } else SettingRow("Branch", waiting = settings.waiting("source.branch"), value = branch.ifEmpty { "Default branch" }, mono = branch.isNotEmpty(), modifier = Modifier.anchored("source.branch"))
}

private val builders = listOf(
    SettingChoice("automatic", "Automatic", "The Dockerfile if there is one, otherwise Railpack."),
    SettingChoice("railpack", "Railpack", "Finds out the language and builds without a Dockerfile."),
    SettingChoice("dockerfile", "Dockerfile", "Builds the Dockerfile with BuildKit."),
    SettingChoice("static", "Static files", "Serves a folder of HTML, CSS and JavaScript as it is."),
)

/**
 * The servers, to know whether one of them builds for the others. Unread, nothing is offered. Asked again: one failure
 * would hide it for as long as the page is open, and one may be made a build server meanwhile.
 */
@Composable
private fun rememberServers(): List<ServerChoice> {
    val settings = LocalSettings.current
    var servers by remember { mutableStateOf(emptyList<ServerChoice>()) }
    WhileSeen {
        while (true) {
            attempt { settings.client.get<List<ServerChoice>>("/nodes") }?.let { servers = it }
            delay(30_000)
        }
    }
    return servers
}

private fun buildRows(settings: ServiceSettings) = listOf(
    AdvancedRow("source.rootDir", settings.isSet("source.rootDir")),
    AdvancedRow("build.builder", SettingRules.build.any(settings::isSet), brings = setOf(SettingRules.BUILD_SERVER)),
)

/** What it is built from and how: one row, or a choice with the one or two things that way of building can be told. */
@Composable
private fun BuildSetting(id: String, servers: List<ServerChoice>) {
    if (id == "source.rootDir") return RootDirectorySetting()
    val settings = LocalSettings.current
    val chosen = rememberChosen()
    val builder = settings["build.builder"].string.orEmpty().ifEmpty { "automatic" }
    ChoiceRow("Builder", builder, builders, waiting = settings.waiting("build.builder"), problem = chosen.problem, modifier = Modifier.anchored("build.builder")) { next ->
        chosen.save { it.with("build.builder", JSONValue.text(if (next == "automatic") "" else next)) }
    }
    when (builder) {
        "static" -> {
            TextSetting("build.staticDir", "From the root directory. Left empty, it is public if there is one, else the root directory itself.", "Automatic", SettingCheck::staticFolder, mono = true)
            SwitchSetting("build.spaFallback", "A path without a file is answered with index.html, so an app that has its own routes loads on any of them.")
        }
        "dockerfile" -> TextSetting("build.dockerfilePath", "From the root directory.", "Dockerfile", SettingCheck::inside, mono = true)
        else -> TextSetting("build.buildCommand", "Used in place of the command Railpack finds.", "Automatic", mono = true, long = true)
    }
    if (SettingRules.offersBuildServer(settings.config ?: JSONValue.Null, servers, added = settings.project.addsBuildServers)) SwitchSetting(SettingRules.BUILD_SERVER, "Its image is then copied to the server it runs on.")
}

@Composable
private fun RootDirectorySetting() {
    val settings = LocalSettings.current
    val tree = rememberTree()
    val now = settings["source.rootDir"].string
    // The one it has is no choice.
    val folders = remember(tree, now) { tree.folders(now).filter { RepositoryTree.root(it) != RepositoryTree.root(now) } }
    TextSetting("source.rootDir", "The folder it is built from, for a repository with several apps.", "/", SettingCheck::inside, mono = true, offers = folders, offersNote = tree.note)
}

// A function

/** A function's source (ADR 0067): what runs it and when. Its files are in Code, or in a repository. */
@Composable
private fun FunctionSource() {
    val settings = LocalSettings.current
    val repo = settings["source.repo"].string.orEmpty()
    Pane {
        RuntimeSetting()
        RunsSetting()
        if (repo.isNotEmpty()) RepositoryValue(
            repo, listOfNotNull(RepoName.label(repo), settings["source.rootDir"].string, settings["source.branch"].string).filter { it.isNotEmpty() }.joinToString(" · "),
            "Its files are changed there: a push deploys them.",
        )
    }
}

@Serializable private data class Runtime(val key: String, val name: String = "", val version: String = "")

@Composable
private fun RuntimeSetting() {
    val settings = LocalSettings.current
    var runtimes by remember { mutableStateOf(emptyList<Runtime>()) }
    var problem by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(settings) { attempt { settings.client.get<List<Runtime>>("/functions/runtimes") }?.let { runtimes = it } }
    val key = settings["source.runtime"].string.orEmpty()
    val version = settings["source.runtimeVersion"].string.orEmpty()
    val runtime = runtimes.firstOrNull { it.key == key }
    // "1.3.0" of "1.3.0-2": the runtime's own version, without the number of Servera's build of it.
    fun own(version: String) = version.replace(Regex("""-\d+$"""), "")
    SettingRow("Runtime", waiting = settings.waiting("source.runtimeVersion"), problem = problem, value = "${runtime?.name ?: key.replaceFirstChar { it.uppercase() }} ${own(version)}", modifier = Modifier.anchored("source.runtimeVersion"),
        control = if (!settings.canEdit || runtime == null || version.isEmpty() || runtime.version == version) null else { {
            WorkButton("Use ${own(runtime.version)}", scale = Scale.Small) {
                try { settings.save("source.runtimeVersion", JSONValue.text(runtime.version)); problem = null } catch (e: CancellationException) { throw e } catch (e: Exception) { problem = e.said }
            }
        } })
}

@Composable
private fun RunsSetting() {
    val settings = LocalSettings.current
    if (settings.isSet("deploy.cronSchedule")) SettingRow("Runs", value = "On a schedule", onClick = { settings.show("deploy.cronSchedule") })
    else SavedChoiceRow("source.mode", settings["source.mode"].string ?: "http", listOf(
        SettingChoice("http", "On requests", "Answers HTTP requests."),
        SettingChoice("worker", "Always", "Starts once and keeps running, as a worker."),
    ), "Runs")
}
