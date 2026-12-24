package build.servera.app.pages.servicesettings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import build.servera.core.DeploymentStatus
import build.servera.core.Format
import build.servera.core.JSONValue
import build.servera.core.SettingsPane
import build.servera.core.attempt
import build.servera.core.project.label
import build.servera.core.servicesettings.GitBranches
import build.servera.core.servicesettings.GitRepository
import build.servera.core.servicesettings.ImageName
import build.servera.core.servicesettings.RepoName
import build.servera.core.servicesettings.RepositoryTree
import build.servera.core.servicesettings.SettingCheck
import build.servera.core.words
import build.servera.design.Button
import build.servera.design.Dialog
import build.servera.design.DialogFrame
import build.servera.design.DialogSize
import build.servera.design.Field
import build.servera.design.FormField
import build.servera.design.Icon
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.MarkImage
import build.servera.design.MenuButton
import build.servera.design.MenuItem
import build.servera.design.QuestionFrame
import build.servera.design.Scale
import build.servera.design.Size
import build.servera.design.Skeleton
import build.servera.design.Step
import build.servera.design.TemplateMark
import build.servera.design.TemplateMarks
import build.servera.design.Text
import build.servera.design.WorkButton
import build.servera.design.layoutWider
import java.time.Instant
import kotlinx.coroutines.CancellationException

private const val GITHUB = "M12 .3a12 12 0 0 0-3.8 23.38c.6.12.83-.26.83-.57L9 21.07c-3.34.72-4.04-1.61-4.04-1.61-.55-1.39-1.34-1.76-1.34-1.76-1.08-.74.09-.73.09-.73 1.2.09 1.83 1.24 1.83 1.24 1.07 1.83 2.81 1.3 3.5 1 .1-.78.42-1.31.76-1.61-2.67-.3-5.47-1.33-5.47-5.93 0-1.31.47-2.38 1.24-3.22-.14-.3-.54-1.52.1-3.18 0 0 1-.32 3.3 1.23a11.5 11.5 0 0 1 6 0c2.28-1.55 3.29-1.23 3.29-1.23.64 1.66.24 2.88.12 3.18a4.65 4.65 0 0 1 1.23 3.22c0 4.61-2.8 5.63-5.48 5.92.42.36.81 1.1.81 2.22l-.01 3.29c0 .31.2.69.82.57A12 12 0 0 0 12 .3"
/** Simple Icons (CC0-1.0). */
private const val GITLAB = "m23.6004 9.5927-.0337-.0862L20.3.9814a.851.851 0 0 0-.3362-.405.8748.8748 0 0 0-.9997.0539.8748.8748 0 0 0-.29.4399l-2.2055 6.748H7.5375l-2.2057-6.748a.8573.8573 0 0 0-.29-.4412.8748.8748 0 0 0-.9997-.0537.8585.8585 0 0 0-.3362.4049L.4332 9.5015l-.0325.0862a6.0657 6.0657 0 0 0 2.0119 7.0105l.0113.0087.03.0213 4.976 3.7264 2.462 1.8633 1.4995 1.1321a1.0085 1.0085 0 0 0 1.2197 0l1.4995-1.1321 2.4619-1.8633 5.006-3.7489.0125-.01a6.0682 6.0682 0 0 0 2.0094-7.003z"

/** "A Git repository", wherever it lives: GitHub's mark, and GitLab's over its corner with a cut between the two. */
@Composable
fun GitReposMark(size: Dp = 20.dp) {
    val ink = Inks.Fg.color
    val (one, other) = remember { PathParser().parsePathString(GITHUB).toPath() to PathParser().parsePathString(GITLAB).toPath() }
    Canvas(Modifier.size(size).graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
        val whole = this.size
        val part = 0.625f
        val scale = this.size.width / 24
        withTransform({ scale(scale * part, scale * part, Offset.Zero) }) { drawPath(one, ink) }
        withTransform({ translate(whole.width * (1 - part), whole.height * (1 - part)); scale(scale * part, scale * part, Offset.Zero) }) {
            drawPath(other, Color.Black, blendMode = BlendMode.DstOut)
            drawPath(other, Color.Black, style = Stroke(4f, join = StrokeJoin.Round), blendMode = BlendMode.DstOut)
            drawPath(other, Color(0xFFFC6D26))
        }
    }
}

/** Whose a repository is: GitHub's mark, the mark of a Git server that has one, or a branch. */
@Composable
fun GitMark(repo: String, provider: String? = null, size: Dp = 18.dp) {
    val whose = provider ?: if (repo.isEmpty()) "github" else RepoName.provider(repo)
    Box(Modifier.size(size), Alignment.Center) {
        when {
            whose == "github" -> MarkImage("logo-github", size - 2.dp, Inks.Fg.color)
            whose != null && whose in TemplateMarks.all -> TemplateMark(whose, size)
            else -> Icon(Icons.GitBranch, size, Inks.Fg)
        }
    }
}

/**
 * The repositories of the Git accounts the workspace may use, the one last worked on first, found by typing.
 * What is typed, when it names a repository the list lacks (a public one, or one on a server that is not
 * connected), is offered first as it is.
 */
@Composable
fun RepositoryList(value: String = "", pick: (source: String, branch: String?) -> Unit) {
    val settings = LocalSettings.current
    val dismiss = LocalDismiss.current
    var repositories by remember { mutableStateOf<List<GitRepository>?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    val all = repositories.orEmpty()
    val hits = remember(repositories, query) { GitRepository.find(all, query) }
    val typed = RepoName.of(query).takeIf { name -> RepoName.isRef(name) && all.none { RepoName.same(it.source, name) } }
    suspend fun load() {
        val workspace = settings.home.session.workspace?.id ?: return
        try { repositories = settings.client.get<List<GitRepository>>("/git/repos", mapOf("workspace" to "$workspace")).sortedByDescending { it.pushedAt ?: Instant.MIN }
        } catch (e: CancellationException) { throw e
        // Reading them again and failing keeps the list there was.
        } catch (e: Exception) { failure = e.words }
    }
    LaunchedEffect(settings) { load() }
    Field("Search", query, { query = it }, "Search, or paste a repository’s address", focusesFirst = true) {
        if (typed != null) pick(typed, null) else hits.firstOrNull()?.let { pick(it.source, it.defaultBranch) }
    }
    PickLines(320.dp) {
        if (typed != null) item { PickRow(action = { pick(typed, null) }) { GitMark(typed); Text("Use ${RepoName.label(typed)}", Step.Body, ink = Inks.Fg, lines = 1) } }
        if (repositories == null && failure == null) items(6) { i ->
            Row(Modifier.height(Size.Row).padding(horizontal = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Skeleton(18.dp, 18.dp, 9.dp)
                Skeleton(listOf(160, 112, 192, 128, 144, 176)[i].dp)
            }
        } else if (repositories == null) item { NothingHere("Connect GitHub, GitLab, Gitea or Forgejo to list your repositories, or paste a public one’s address.") }
        else if (hits.isEmpty() && typed == null) item { NothingHere(if (all.isEmpty()) "Your Git accounts have no repositories yet." else "No repository matches. Paste its address.") }
        items(hits) { repository ->
            PickRow(RepoName.same(repository.source, value), { pick(repository.source, repository.defaultBranch) }) {
                GitMark(repository.source, repository.provider)
                Text(repository.fullName, Step.Body, ink = Inks.Fg, lines = 1, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.weight(1f))
                if (repository.private == true) Icon(Icons.Lock, 14.dp, Inks.FgSubtle, Modifier.semantics { contentDescription = "Private" })
                repository.pushedAt?.let { Text(Format.ago(it), Step.Caption, ink = Inks.FgSubtle, lines = 1) }
            }
        }
    }
    Row(Modifier.fillMaxWidth().padding(top = 12.dp).layoutWider(14.dp), Arrangement.SpaceBetween) {
        if (settings.home.session.isAdmin || settings.canEdit) Button("Git Servers", Kind.Ghost, Scale.Small) { dismiss(); settings.home.route.openSettings(SettingsPane.Sources) } else Spacer(Modifier)
        WorkButton("Refresh", Kind.Ghost, Scale.Small) { load() }
    }
}

/** More than a menu can show at a glance are searched instead. */
private const val MOST = 24

/**
 * The branches of a repository, read from its Git server, the default one first and marked. A branch is not
 * typed: when they cannot be read, the default one is built, or the one already set.
 */
@Composable
fun BranchField(repo: String, value: String, pick: (String) -> Unit) {
    val settings = LocalSettings.current
    var answer by remember(repo) { mutableStateOf<GitBranches?>(null) }
    var failure by remember(repo) { mutableStateOf<String?>(null) }
    var searching by remember { mutableStateOf(false) }
    LaunchedEffect(repo) {
        val workspace = settings.home.session.workspace?.id
        if (!RepoName.isRef(repo) || workspace == null) return@LaunchedEffect
        try { answer = settings.client.get("/git/branches", mapOf("repo" to repo, "workspace" to "$workspace"))
        } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = e.words }
    }
    @Composable fun face(branch: String) = FieldFace { Text(branch, Step.Caption, ink = Inks.Fg, mono = true, lines = 1, overflow = TextOverflow.MiddleEllipsis) }
    val read = answer
    if (read == null) return Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.alpha(if (failure == null || value.isNotEmpty()) 1f else 0.6f)) {
            FieldFace(arrow = false) {
                if (failure == null && value.isEmpty()) Skeleton(96.dp)
                else Text(value.ifEmpty { "Default branch" }, if (value.isEmpty()) Step.Body else Step.Caption, ink = if (value.isEmpty()) Inks.FgSubtle else Inks.Fg, mono = value.isNotEmpty(), lines = 1, overflow = TextOverflow.MiddleEllipsis)
            }
        }
        failure?.let { Text("Its branches could not be read: $it", Step.Caption, ink = Inks.FgMuted) }
    }
    val first = read.defaultBranch.orEmpty()
    val shown = value.ifEmpty { first }
    val all = read.all
    if (all.size <= MOST) MenuButton("Branch: $shown", Modifier.fillMaxWidth(), menu = {
        for (branch in all) MenuItem(if (branch == first) "$branch (default)" else branch, checked = branch == shown) { pick(branch) }
    }) { face(shown) }
    else Box(Modifier.clickable(role = Role.Button) { searching = true }.semantics(mergeDescendants = true) { contentDescription = "Branch: $shown" }) { face(shown) }
    if (searching) Dialog({ searching = false }, DialogSize.Small, scrolls = false) {
        SearchList("Branch", "Find a branch", "No branch matches", all, chosen = { it == shown }, text = { it }, label = { branch ->
            Text(branch, Step.Caption, ink = Inks.Fg, mono = true, lines = 1, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.weight(1f, fill = false))
            if (branch == first) Text("default", Step.Caption, ink = Inks.FgSubtle)
        }) { pick(it) }
    }
}

/** The folders of the repository the settings name, read again when it or its branch changes. */
@Composable
fun rememberTree(): RepositoryTree {
    val settings = LocalSettings.current
    val repo = RepoName.of(settings["source.repo"].string)
    val branch = settings["source.branch"].string.orEmpty()
    var tree by remember { mutableStateOf(RepositoryTree()) }
    LaunchedEffect(repo, branch) {
        val workspace = settings.home.session.workspace?.id
        tree = if (!RepoName.isRef(repo) || workspace == null) RepositoryTree()
        else attempt { settings.client.get<RepositoryTree>("/git/tree", mapOf("repo" to repo, "branch" to branch, "workspace" to "$workspace")) } ?: RepositoryTree()
    }
    return tree
}

// Another source

/** The dialogs that give a service another source, or none. `name`: what it would be disconnected from. */
@Composable
fun SourceDialogs(asking: SourceQuestion?, name: String, close: () -> Unit) = Dialog(asking, close) {
    when (it) {
        SourceQuestion.Repository -> ConnectRepository()
        SourceQuestion.Image -> ConnectImage()
        SourceQuestion.Disconnect -> Disconnect(name)
    }
}

/** An image's name, until it can be one. */
@Composable
fun ImageForm(title: String, text: String? = null, now: String = "", save: suspend (String) -> Unit) {
    val dismiss = LocalDismiss.current
    var image by remember { mutableStateOf(now) }
    SettingForm(title, text, "Use Image", save = { save(ImageName.read(image.trim()) ?: image.trim()); dismiss() }) {
        FormInput("Image", image, { image = it }, "ghcr.io/owner/app:latest", mono = true, focusesFirst = true, check = SettingCheck::image, wants = "Enter an image", patient = true)
    }
}

/** First which one, then its branch. */
@Composable
private fun ConnectRepository() {
    val settings = LocalSettings.current
    val dismiss = LocalDismiss.current
    var repo by remember { mutableStateOf("") }
    var branch by remember { mutableStateOf("") }
    if (repo.isEmpty()) return DialogFrame("Use a Repository") { RepositoryList { source, first -> repo = source; branch = first.orEmpty() } }
    SettingForm("Use a Repository", submit = "Use Repository", save = {
        val (source, of) = repo to branch
        settings.save {
            it.with("source.type", JSONValue.text("repo")).with("source.repo", JSONValue.text(source)).with("source.branch", JSONValue.text(of))
                .with("source.image", JSONValue.Null).with("source.autoDeploy", JSONValue.Bool(true))
        }
        dismiss()
    }) {
        FormField("Repository") {
            FieldPress("Repository", RepoName.label(repo), { repo = "" }) {
                GitMark(repo)
                Text(RepoName.label(repo), Step.Body, ink = Inks.Fg, lines = 1, overflow = TextOverflow.MiddleEllipsis)
            }
        }
        FormField("Branch") { BranchField(repo, branch) { branch = it } }
    }
}

@Composable
private fun ConnectImage() {
    val settings = LocalSettings.current
    ImageForm("Use an Image") { image ->
        settings.save { it.with("source.type", JSONValue.text("image")).with("source.image", JSONValue.text(image)).with("source.autoDeploy", JSONValue.Bool(false)) }
    }
}

/** Asks before a service is left without a source. What was set for the old one goes with it. */
@Composable
private fun Disconnect(name: String) {
    val settings = LocalSettings.current
    val dismiss = LocalDismiss.current
    QuestionFrame(
        "Disconnect $name?", "Disconnect",
        if (settings.item.deployment?.status == DeploymentStatus.Active) "${settings.name} keeps running. Nothing new can be deployed until it has another source." else "Nothing can be deployed until it has another source.",
    ) {
        settings.save { config ->
            listOf("type", "repo", "branch", "image", "waitForCI", "rootDir", "watchPaths").fold(config) { c, it -> c.with("source.$it", JSONValue.Null) }.with("source.autoDeploy", JSONValue.Bool(false))
        }
        dismiss()
    }
}
