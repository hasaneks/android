package build.servera.app.pages.service

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.min
import build.servera.app.entrance.Field
import build.servera.app.frame.ServiceMenu
import build.servera.app.frame.WhileSeen
import build.servera.app.model.InstallationHome
import build.servera.app.model.LocalHome
import build.servera.app.model.ProjectModel
import build.servera.app.model.ServiceQuestion
import build.servera.app.model.client
import build.servera.core.APIError
import build.servera.core.CanvasService
import build.servera.core.Deployment
import build.servera.core.Format
import build.servera.core.SettingsPane
import build.servera.core.Tone
import build.servera.core.Words
import build.servera.core.service.BucketInfo
import build.servera.core.service.BucketWords
import build.servera.core.service.ServiceAction
import build.servera.core.service.problem
import build.servera.core.words
import build.servera.design.ActionRow
import build.servera.design.Button
import build.servera.design.Clipboard
import build.servera.design.Confirm
import build.servera.design.CopyButton
import build.servera.design.Dialog
import build.servera.design.DialogFrame
import build.servera.design.DialogSize
import build.servera.design.DrawnCheck
import build.servera.design.Field
import build.servera.design.Groups
import build.servera.design.Hairline
import build.servera.design.IconButton
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.MenuItem
import build.servera.design.Page
import build.servera.design.PageError
import build.servera.design.Pane
import build.servera.design.PaneRow
import build.servera.design.RowMenu
import build.servera.design.Scale
import build.servera.design.Segmented
import build.servera.design.Skeleton
import build.servera.design.Spinner
import build.servera.design.Step
import build.servera.design.SwitchRow
import build.servera.design.Text
import build.servera.design.WorkButton
import build.servera.design.now
import build.servera.design.onPane
import build.servera.design.path
import java.time.Duration
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

/** A bucket as the server knows it, for its pages. */
@Stable
private class BucketModel(val project: ProjectModel, val id: UUID, private val home: InstallationHome) {
    var info by mutableStateOf<BucketInfo?>(null)
    var missing by mutableStateOf(false)
        private set
    var failure by mutableStateOf<String?>(null)
        private set
    /** It is being asked for, and has been. */
    private var asking by mutableStateOf(false)
    private var asked by mutableStateOf(false)
    private var failed = false
    val path = "/services/$id/bucket"

    suspend fun load() {
        try {
            info = project.client.get(path, project.query)
            missing = false
            failed = false
            failure = null
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            failed = true
            if (e is APIError && e.status == 404) { missing = true; failure = null } else if (info == null) failure = e.words
        }
    }

    /** Asked often while something is under way. */
    suspend fun follow() { while (true) { load(); delay(BucketInfo.pause(info, failed)) } }

    fun creating(item: CanvasService): Boolean = BucketInfo.creating(asking, asked, item.condition)

    /** The bucket is there a moment after its deployment is asked for. */
    fun create() {
        if (asking) return
        asking = true
        home.scope.launch {
            try {
                project.client.call<Deployment>("POST", "/services/$id/deployments", project.query)
                // Its state is the one before this until it is read again.
                project.loadServices()
                asked = true
            } catch (e: CancellationException) { throw e } catch (e: Exception) { home.toasts.fail(e) } finally { asking = false }
        }
    }

    suspend fun restore() { project.client.post("$path/restore", project.query); load() }
}

@Composable
private fun bucketOf(project: ProjectModel, item: CanvasService): BucketModel {
    val home = LocalHome.current
    val bucket = remember(item.id, project.environmentID) { BucketModel(project, item.id, home) }
    WhileSeen(bucket, item.deployment?.status) { bucket.follow() }
    return bucket
}

/** What a bucket shows first: how much is in it, with the way to use it, and its backup. */
@Composable
fun BucketOverviewPage(project: ProjectModel, item: CanvasService) {
    val bucket = bucketOf(project, item)
    val info = bucket.info
    val failure = bucket.failure
    Page {
        if (bucket.missing) BucketMissing(bucket, item)
        else if (info != null) Groups {
            if (info.gone == true) BucketLost(bucket, item, info)
            else {
                BucketHead(project, item, info)
                info.backup?.let { BucketBackup(bucket, item.service.name, info, it) }
            }
        } else if (failure != null) PageError(failure) { bucket.load() }
        else Groups(Modifier.semantics { contentDescription = "Loading" }) {
            BucketState(project, item, Tone.Neutral)
            Pane { PaneRow("Backup") { Skeleton(80.dp) } }
        }
    }
}

/** How it is in one word, large, with what can be done about it. Without a word it is on its way. */
@Composable
private fun BucketState(project: ProjectModel, item: CanvasService, tone: Tone, busy: Boolean = false, word: String? = null, aside: String? = null, action: (@Composable () -> Unit)? = null) = StateHead(
    tone, busy, word,
    aside = { if (aside != null) Text(aside, Step.Lead, ink = Inks.FgMuted, tabular = true) },
    actions = { Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { action?.invoke(); ServiceMenu(project, item) } },
)

/** What else can be done with it. */
@Composable
private fun ServiceMenu(project: ProjectModel, item: CanvasService) = MoreButton("service-menu") { ServiceActionItems(project, item, setOf(ServiceAction.Delete)) }

@Composable
private fun BucketHead(project: ProjectModel, item: CanvasService, info: BucketInfo) {
    var connects by remember { mutableStateOf(false) }
    val objects = info.objects
    val unknown = Words.service("unknown")
    BucketState(
        project, item, if (objects == null) unknown.tone else Tone.Success, word = if (objects == null) unknown.label else if (objects > 0) Format.bytes(info.sizeBytes) else "Empty",
        aside = if (objects == null) "The storage does not answer" else if (objects > 0) Format.plural(objects, "object") else null,
    ) {
        // With nothing in it, this is the first thing to do; unless what was in it should come back.
        Button("Connect", if (objects == 0 && !info.emptied) Kind.Primary else Kind.Secondary) { connects = true }
    }
    if (connects) Dialog({ connects = false }, DialogSize.Large) { BucketConnection(item.service.name, info) }
}

/** Not in this environment yet. */
@Composable
private fun BucketMissing(bucket: BucketModel, item: CanvasService) {
    val creating = bucket.creating(item)
    val failed = !creating && item.condition.now == "down"
    val deploys = LocalHome.current.session.deploys(bucket.project)
    BucketState(
        bucket.project, item, if (creating) Tone.Warning else if (failed) Tone.Danger else Tone.Neutral, creating, if (creating) "Creating" else "Not created",
        if (failed) item.deployment?.statusDetail?.ifEmpty { null } else null, if (deploys && !creating) { { Button("Create Bucket", Kind.Primary) { bucket.create() } } } else null,
    )
}

/** Its storage was lost, and it with it: its backup, if there is one, brings it back. */
@Composable
private fun BucketLost(bucket: BucketModel, item: CanvasService, info: BucketInfo) {
    val session = LocalHome.current.session
    val kept = info.backup?.kept ?: 0
    BucketState(bucket.project, item, Tone.Danger, word = Words.service("down").label)
    Column(Modifier.fillMaxWidth().onPane().padding(20.dp), Arrangement.spacedBy(16.dp)) {
        Text(
            if (kept > 0) "The storage no longer has this bucket. Its backup, made ${Format.ago(info.backup?.mirroredAt)}, has ${Format.plural(kept, "object")}." else "The storage no longer has this bucket, and there is no backup of it.",
            Step.Lead, ink = Inks.Fg,
        )
        if (kept > 0) { if (session.administers(bucket.project)) WorkButton("Restore", Kind.Primary) { bucket.restore() } }
        else if (session.deploys(bucket.project)) WorkButton("Create Again", Kind.Primary, goesOn = bucket.creating(item)) { bucket.create() }
    }
}

/** What any S3 client asks for, ready to copy: as it is, or as the variables of a service here say it. */
@Composable
private fun BucketConnection(name: String, info: BucketInfo) {
    val context = LocalContext.current
    var references by remember { mutableStateOf(false) }
    var shown by remember { mutableStateOf(false) }
    // The keys are for those who may deploy, and so are references: only they write variables.
    val mine = !info.secretAccessKey.isNullOrEmpty()
    val facts = listOf(
        Triple("Endpoint", "ENDPOINT", info.endpoint), Triple("Bucket", "BUCKET", info.bucket), Triple("Region", "REGION", info.region),
        Triple("Access key ID", "ACCESS_KEY_ID", info.accessKeyId.orEmpty()), Triple("Secret access key", "SECRET_ACCESS_KEY", info.secretAccessKey.orEmpty()),
    ).filter { it.third.isNotEmpty() }.map { (title, key, text) -> Triple(title, key, if (references) "\${{$name.$key}}" else text) }
    DialogFrame("Connect to $name") {
        if (mine) FlowRow(Modifier.fillMaxWidth().padding(bottom = 12.dp), Arrangement.SpaceBetween, Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            Segmented("As", references, listOf(false to "Values", true to "References")) { references = it }
            // To paste into the variables of a service here, or into a .env file anywhere else.
            WorkButton("Copy All", scale = Scale.Small, done = "Copied") { Clipboard.copy(context, (facts.map { "S3_${it.second}=${it.third}" } + "S3_FORCE_PATH_STYLE=true").joinToString("\n"), secret = !references) }
        }
        for ((title, key, text) in facts) {
            val secret = key == "SECRET_ACCESS_KEY" && !references
            Fact(title, if (secret && !shown) DOTS else text, text, secret) { if (secret) IconButton(if (shown) Icons.EyeOff else Icons.Eye, if (shown) "Hide" else "Show", 16.dp) { shown = !shown } }
            Hairline()
        }
        Fact("URL style", "Path", null)
    }
}

/** A name, what it is, and the way to copy it. An address takes as many lines as it needs. */
@Composable
private fun Fact(name: String, shown: String, copies: String?, secret: Boolean = false, end: @Composable () -> Unit = {}) = Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    Text(name, Step.Body, ink = Inks.FgMuted, lines = 2, modifier = Modifier.width(128.dp))
    Text(shown, if (copies == null) Step.Body else Step.Caption, ink = if (copies == null) Inks.FgMuted else Inks.Fg, mono = copies != null, modifier = Modifier.weight(1f).padding(vertical = 8.dp))
    Row(Modifier.offset(x = 10.dp)) { end(); if (copies != null) CopyButton(copies, "Copy $name", secret = secret) }
}

/** Its copy in another storage: when it was made, and what can be done with it. */
@Composable
private fun BucketBackup(bucket: BucketModel, name: String, info: BucketInfo, backup: BucketInfo.Backup) {
    val home = LocalHome.current
    var restores by remember { mutableStateOf(false) }
    var loses by remember { mutableStateOf(false) }
    var running by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    val words = BucketWords.of(info, backup, running, failure, now(Duration.ofSeconds(30)))
    // One that ends while someone looks says so; one that failed stays in the row.
    var before by remember { mutableStateOf(backup.restoreState) }
    LaunchedEffect(backup.restoreState) {
        if (before == "running" && backup.restoreState == "succeeded") home.toasts.show(backup.restoreDetail?.ifEmpty { null } ?: "Restored")
        before = backup.restoreState
    }
    /** `asIs`: also when the backup loses what the bucket no longer has. */
    fun run(asIs: Boolean = false) {
        if (running) return
        running = true
        home.scope.launch {
            try { bucket.project.client.post("${bucket.path}/mirror", bucket.project.query + if (asIs) mapOf("asIs" to "true") else emptyMap()); failure = null
            } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = e.words }
            bucket.load()
            running = false
        }
    }
    val mend = words.mend
    val would = info.emptied || info.unfinished
    val back = mend != BucketWords.Mend.Restore && backup.kept > 0
    Pane {
        if (!backup.elsewhere && home.session.isAdmin && words.problem == null) PaneRow("Backup", value = words.value, onClick = { home.route.openSettings(SettingsPane.Backups) })
        else PaneRow("Backup", note = words.problem, tone = Tone.Danger, value = if (words.busy) null else words.value, whole = true, trail = if (words.busy) { {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { Spinner(); Text(words.value.orEmpty(), Step.Body, ink = Inks.FgMuted) }
        } } else if (home.session.administers(bucket.project) && backup.elsewhere) { {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (mend != null) Button(if (mend == BucketWords.Mend.Restore) "Restore…" else "Try Again", scale = Scale.Small) { if (mend == BucketWords.Mend.Restore) restores = true else run() }
                if (would || mend != BucketWords.Mend.Backup || back) RowMenu("Backup") {
                    if (would) MenuItem(if (info.emptied) "Empty Backup…" else "Back Up as It Is…", danger = true) { loses = true }
                    else if (mend != BucketWords.Mend.Backup) MenuItem("Back Up Now") { run() }
                    if (back) MenuItem("Restore…") { restores = true }
                }
            }
        } } else null)
    }
    if (restores) Confirm(
        "Restore $name from Its Backup?", "Restore", { restores = false }, danger = !info.emptied,
        text = "It was made ${Format.ago(backup.mirroredAt)} and has ${Format.plural(backup.kept, "object")}." + if (info.emptied) "" else " What has the same name in the bucket is replaced; everything else stays.",
    ) { bucket.restore() }
    if (loses) Confirm(
        if (info.unfinished) "Back Up $name as It Is?" else "Empty the Backup of $name Too?", if (info.unfinished) "Back Up" else "Empty Backup", { loses = false },
        text = if (info.unfinished) "Its restore did not finish. What is missing from the bucket leaves the backup too, and cannot be restored after this."
        else "The bucket is empty. Its backup still has ${Format.plural(backup.kept, "object")}, which cannot be restored after this.",
    ) { run(asIs = true) }
}

@Serializable private class Named(val name: String)
@Serializable private class Allowed(val cors: Boolean)
@Serializable private class NewKeys(val redeployed: List<String>? = null)

/** What a bucket is called, who may use it, and its end. */
@Composable
fun BucketSettingsPage(project: ProjectModel, item: CanvasService) {
    val home = LocalHome.current
    val bucket = bucketOf(project, item)
    var asks by remember { mutableStateOf(false) }
    /** Why its keys were not reset. */
    var refused by remember { mutableStateOf<String?>(null) }
    val there = !bucket.missing && bucket.info?.gone != true
    val admin = home.session.administers(project)
    Page {
        Groups {
            Pane {
                if (home.session.deploys(project)) BucketName(project, item) else PaneRow("Name", value = item.service.name)
                if (there) BrowserAccess(bucket, item)
                if (admin && there) PaneRow("Keys", note = refused, tone = Tone.Danger) { Button("Reset…", scale = Scale.Small) { asks = true } }
            }
            if (admin) Pane { ActionRow("Delete Bucket…", danger = true) { home.route.asking = ServiceQuestion(ServiceQuestion.Kind.Delete, project.id, item.id) } }
        }
    }
    if (asks) Confirm(
        "Reset the Keys of ${item.service.name}?", "Reset", { asks = false },
        "The keys it has now stop working at once. The services here that use it are deployed again with the new ones; anything elsewhere needs them from you.",
    ) {
        val answer = try { project.client.call<NewKeys>("POST", "${bucket.path}/credentials", project.query) } catch (e: CancellationException) { throw e } catch (e: Exception) { refused = e.words; null }
        if (answer != null) {
            refused = null
            bucket.load()
            val names = answer.redeployed.orEmpty()
            home.toasts.show(if (names.isEmpty()) "The bucket has new keys" else "The bucket has new keys. Deploying ${whoUses(names)} with them")
        }
    }
}

/** Its name, saved when the field is left. */
@Composable
private fun BucketName(project: ProjectModel, item: CanvasService) {
    val home = LocalHome.current
    var name by remember(item.id) { mutableStateOf(item.service.name) }
    var naming by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(false) }
    LaunchedEffect(item.service.name) { if (!naming) name = item.service.name }
    fun rename() {
        val typed = name.trim()
        if (typed.isEmpty() || typed == item.service.name) { name = item.service.name; return }
        home.scope.launch {
            try {
                project.client.send("PATCH", "/services/${item.id}", Named(typed))
                project.loadServices()
                saved = true
                delay(1800)
                saved = false
            } catch (e: CancellationException) { throw e } catch (e: Exception) { home.toasts.fail(e) }
        }
    }
    val focus = LocalFocusManager.current
    PaneRow("Name", stacks = true) {
        Field(
            "Name", name, { name = it.take(64) }, modifier = Modifier.widthIn(max = 320.dp).onFocusChanged { if (naming && !it.hasFocus) rename(); naming = it.hasFocus }.onPreviewKeyEvent { press ->
                if (press.key != Key.Escape || name == item.service.name) false else { if (press.type == KeyEventType.KeyDown) name = item.service.name; true }
            }, trail = if (!saved) null else { { DrawnCheck(16.dp, Inks.Success, Modifier.padding(end = 8.dp)) } },
        ) { focus.clearFocus() }
    }
}

/**
 * A rule that someone set with an S3 client stays theirs. A server that does not say whose it is leaves it out
 * for one that was never set.
 */
@Composable
private fun BrowserAccess(bucket: BucketModel, item: CanvasService) {
    val home = LocalHome.current
    val title = "Browser access (CORS)"
    val info = bucket.info
    val on = info?.cors ?: item.config?.bucket?.cors
    when {
        on == null && info == null && bucket.failure == null -> PaneRow(title) { Skeleton(44.dp) }
        on == null && info?.objects != null && info.backup?.offsite != null -> PaneRow(title, value = "Your own rule")
        on == null && info?.objects == null -> PaneRow(title, value = "Cannot check")
        home.session.deploys(bucket.project) -> SwitchRow(title, on == true) { now ->
            val before = bucket.info?.cors
            bucket.info = bucket.info?.copy(cors = now)
            home.scope.launch {
                try { bucket.project.client.send("PUT", "${bucket.path}/cors", Allowed(now), bucket.project.query) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    bucket.info = bucket.info?.copy(cors = before)
                    home.toasts.fail(e)
                }
            }
        }
        else -> PaneRow(title, value = if (on == true) "On" else "Off")
    }
}
