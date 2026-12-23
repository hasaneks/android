package build.servera.app.pages.backups

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import build.servera.app.entrance.Field
import build.servera.app.model.InstallationHome
import build.servera.app.model.ProjectModel
import build.servera.app.model.client
import build.servera.app.pages.database.losses
import build.servera.core.APIError
import build.servera.core.CanvasService
import build.servera.core.Id
import build.servera.core.Service
import build.servera.core.ServiceConfig
import build.servera.core.Time
import build.servera.core.Tone
import build.servera.core.VolumeSummary
import build.servera.core.attempt
import build.servera.core.backups.BackupFile
import build.servera.core.backups.BackupReason
import build.servera.core.backups.BackupTime
import build.servera.core.backups.Clocks
import build.servera.core.backups.DeployedAround
import build.servera.core.backups.ImportResult
import build.servera.core.backups.KeptBackup
import build.servera.core.backups.PastDeployment
import build.servera.core.backups.Protection
import build.servera.core.backups.RecoveryState
import build.servera.core.backups.RestoreTest
import build.servera.core.backups.Restoring
import build.servera.core.backups.ServerAway
import build.servera.core.backups.at
import build.servera.core.backups.backupRules
import build.servera.core.backups.write
import build.servera.core.held
import build.servera.core.said
import build.servera.core.service.Schedule
import build.servera.core.service.reason
import build.servera.core.words
import build.servera.design.Field
import java.time.Duration
import java.time.Instant
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

/** What is backed up: a database, or the volume of an app. */
data class BackupSubject(
    val project: ProjectModel, val item: CanvasService,
    /** Which volume of its service it is; null for a database. */
    val volume: VolumeSummary? = null,
    /** Its server does not answer. */
    val away: ServerAway? = null,
) {
    /** What a sentence calls it: "postgres", "uploads". */
    val name: String get() = volume?.name ?: item.service.name
    val isVolume: Boolean get() = volume != null
    val service: Service get() = item.service
    val engine: String? get() = service.database?.engine
    val rules: ServiceConfig.Backup get() = item.config?.backup ?: ServiceConfig.Backup()
    /** Backups are only made of what runs. */
    val running: Boolean get() = item.condition.serves && item.condition.now != "asleep"
    /** Why nothing can be done with it now: its server does not answer, or it does not run. */
    val whyNot: String? get() = away?.let { "${it.server} does not answer" } ?: if (running) null else "$name does not run"
    /** It can go back to any second, into a new database. */
    val goesToMoments: Boolean get() = !isVolume && service.database?.pointInTimeRecovery == true
    /** A PostgreSQL restored to a moment replays its log as it starts, after the server has answered. */
    val startsLast: Boolean get() = engine == "postgres"
    /** A backup can be put back over what is there. */
    val restoresInPlace: Boolean get() = isVolume || service.database.let { it == null || it.restore ?: (it.engine != "redis") }
}

@Serializable private class BackupServer(val id: Id, val name: String = "", val lastSeenAt: Time? = null)
@Serializable private class TestBegun(val id: String? = null)
@Serializable private class ToMoment(val targetTime: String, val name: String)
@Serializable private class FromAddress(val sourceUrl: String)

/** A server that is not waited for says that it runs; an older one answers when it is done, with what it made or copied. */
@Serializable
private class Begun(val status: String? = null, val id: Id? = null, val counts: List<ImportResult.Count>? = null, val warnings: List<String>? = null) {
    fun over(kind: String): RecoveryState.Restore? =
        if (status == "pending") null else RecoveryState.Restore(kind, startedAt = Instant.now(), finishedAt = Instant.now(), serviceId = id, imported = ImportResult(counts, warnings))
}

/** How many deployments of a service are looked through for what happened. */
private const val PAST = 100

/**
 * Everything a page of backups knows, and what can be done from it. It lives on with its project while
 * something is being brought back, so that the end of it is told wherever its person has gone.
 */
@Stable
class BackupKeeper(subject: BackupSubject, private val home: InstallationHome) {
    val project = subject.project
    private val service = subject.item.id
    private val isVolume = subject.isVolume
    private val volume = subject.volume?.id
    /** An older installation does not say which volume a backup is of: it only makes them of the first. */
    private val isFirst = volume == subject.item.volumes?.firstOrNull()?.id
    private val path = "/services/$service"
    private val query = project.query

    var list by mutableStateOf<List<KeptBackup>?>(null)
        private set
    var failure by mutableStateOf<String?>(null)
        private set
    var recovery by mutableStateOf<RecoveryState?>(null)
        private set
    var recoveryFailure by mutableStateOf<String?>(null)
        private set
    var tests by mutableStateOf<List<RestoreTest>?>(null)
        private set
    var deployed by mutableStateOf<DeployedAround?>(null)
        private set
    private var server by mutableStateOf<BackupServer?>(null)
    /** When it was last read: what is said of times holds from then. */
    var now: Instant by mutableStateOf(Instant.now())
        private set
    /** The page is in view. */
    var here = false

    private class Asked(val at: Instant, val base: Boolean, val before: Set<String>)
    /** A backup asked for that the server does not list yet. */
    private var asked by mutableStateOf<Asked?>(null)
    private class Bringing(val state: RecoveryState.Restore, val before: Instant?)
    /** Data being brought back, until the server says so itself; and when the one before it began. */
    private var bringing by mutableStateOf<Bringing?>(null)
    /** One that this page did not begin: it was opened anew, or somebody else did. */
    private var followed: Instant? = null
    /** The one whose end was said already. */
    private var told: Instant? = null
    private class TestAsked(val at: Instant, val id: String?)
    /** A test restore that was asked for and is not listed yet, which takes as long as those of other databases do. An older installation does not say which it is. */
    private var testAsked by mutableStateOf<TestAsked?>(null)

    // What is known

    /** When one was asked for that the server does not list yet. */
    val early: Instant? get() = asked?.takeIf { !it.base }?.at
    val backingUp: Boolean get() = asked != null || list.orEmpty().any { it.own && it.running }
    val testing: Boolean get() = testAsked != null || tests?.firstOrNull()?.running == true

    /** What is being brought back now, by this person or another one. */
    val doing: RecoveryState.Restore? get() {
        recovery?.restore?.takeIf { it.finishedAt == null }?.let { return it }
        return bringing?.takeIf { it.before == recovery?.restore?.startedAt }?.state
    }

    /** Enough is known to say how it is. */
    val known: Boolean get() = list != null && (recovery != null || recoveryFailure != null)

    /** What is backed up, with the name of its server while that does not answer. */
    fun seen(subject: BackupSubject): BackupSubject =
        if (subject.item.condition.now != "unknown") subject else subject.copy(away = server?.let { ServerAway(it.name, it.lastSeenAt) } ?: ServerAway())

    fun protection(subject: BackupSubject): Protection = Protection(
        list.orEmpty(), doing?.let { (recovery ?: RecoveryState()).copy(restore = it) } ?: recovery, if (isVolume) null else tests, subject.rules, subject.running, subject.away, early != null,
    )

    // Reading

    /** How often to look again, in seconds: a change of it looks at once. */
    val pace: Long get() = if (backingUp || testing || doing != null) 2 else if (list.orEmpty().any { it.offsiteStatus == "pending" }) 5 else 15

    suspend fun run(subject: () -> BackupSubject) {
        while (true) {
            load()
            follow(subject())
            if (pace < 15) delay(pace * 1000) else home.live.wait(15, project.id)
        }
    }

    suspend fun load() = coroutineScope {
        val client = project.client
        launch {
            try {
                val all: List<KeptBackup> = client.get("$path/backups", query)
                val fresh = if (volume == null) all else all.filter { it.volumeId == volume || it.volumeId == null && isFirst }
                list = fresh
                asked?.let { a -> if (Duration.between(a.at, Instant.now()).seconds > 20 || fresh.any { it.id !in a.before && !it.own == a.base }) asked = null }
                failure = null
            } catch (e: CancellationException) { throw e } catch (e: Exception) { if (list == null) failure = e.words }
        }
        launch {
            try {
                recovery = client.get<RecoveryState>("$path/recovery", query)
                recoveryFailure = null
                val theirs = recovery?.restore
                if (bringing == null && theirs != null && theirs.finishedAt == null) followed = theirs.startedAt
            } catch (e: CancellationException) { throw e } catch (e: Exception) { if (recovery == null) recoveryFailure = BackupReason.sentence(e.words) }
        }
        if (!isVolume) launch {
            val fresh = attempt { client.get<List<RestoreTest>>("$path/backups/drills", query) } ?: return@launch
            testAsked?.let { a ->
                val listed = if (a.id != null) fresh.any { it.id == a.id } else fresh.firstOrNull()?.startedAt?.let { it >= a.at.minusSeconds(5) } == true
                if (listed || Duration.between(a.at, Instant.now()).seconds > (if (a.id == null) 20 else 600)) testAsked = null
            }
            tests = fresh
        }
        Unit
    }.also { now = Instant.now() }

    // Making

    /** It is in the list from the moment it is asked for, though the server lists it a little later; how it ends is said by the list and by the top of the page. */
    suspend fun take(base: Boolean = false) {
        // A second press while the button is on its way out asks for nothing more.
        if (if (base) asked != null else backingUp) return
        asked = Asked(Instant.now(), base, list.orEmpty().map { it.id }.toSet())
        try { project.client.post("$path/${if (base) "base-backups" else "backups"}", if (volume == null) query else query + ("volume" to volume.toString()))
        } catch (e: CancellationException) { throw e } catch (e: Exception) { asked = null; home.toasts.fail(e) }
        load()
    }

    suspend fun test() {
        if (testing) return
        testAsked = TestAsked(Instant.now(), null)
        try { project.client.act<TestBegun>("POST", "$path/backups/drills", query).id?.let { testAsked = TestAsked(Instant.now(), it) }
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            testAsked = null
            // Somebody else's runs already.
            if (e is APIError && e.status == 409) home.toasts.show(e.message, Tone.Neutral) else home.toasts.fail(e)
        }
    }

    suspend fun delete(backup: KeptBackup) {
        try { project.client.delete("/backups/${backup.id}") } catch (e: APIError) {
            if (e.status != 404 && e.status != 405) throw e
            load()
            if (list.orEmpty().none { it.id == backup.id }) return
            throw APIError(e.status, "This installation cannot delete a single backup yet. Update Servera first.")
        }
        list = list?.filter { it.id != backup.id }
        load()
    }

    // Bringing back

    /** Asks the installation once or not at all: put back a second time, it would go over what was written since. */
    private val once by lazy { Restoring.once(project.client) }
    private val unwaited = query + ("wait" to "false")

    fun restore(backup: KeptBackup, subject: BackupSubject) = bring("backup", backup.createdAt, subject, { once.act("POST", "/backups/${backup.id}/restore", mapOf("wait" to "false")) }) {
        home.toasts.show("${subject.name} is back to ${BackupTime.inSentence(backup.createdAt)}")
    }

    /** A new database beside this one, as it was then. */
    fun restore(moment: Instant, subject: BackupSubject) = bring("moment", moment, subject, {
        once.call("POST", "$path/pitr", ToMoment(Instant.ofEpochSecond(moment.epochSecond).toString(), Clocks.restoredName(subject.service.name, moment)), unwaited)
    }) { ended ->
        project.loadServices()
        val made = ended.serviceId
        if (here && made != null) home.route.openService(made)
        else {
            val name = project.item(made)?.service?.name ?: "The new database"
            home.toasts.show("$name is ${if (subject.startsLast) "starting" else "ready"}", if (subject.startsLast) Tone.Neutral else Tone.Success, action = if (made == null) null else "Open") { made?.let { home.route.openService(it) } }
        }
    }

    fun import(address: String, subject: BackupSubject) = bring("import", null, subject, { once.call("POST", "$path/import-data", FromAddress(address), unwaited) }) { ended ->
        val words = ended.imported?.words(subject.engine)
        val doubt = words?.doubt
        if (doubt != null) home.toasts.show("The data is in ${subject.name}, but not all as it was. $doubt", Tone.Warning, stays = true, action = "Close") {}
        else home.toasts.show("The data is in ${subject.name}${words?.held?.let { ": $it" }.orEmpty()}")
    }

    /** What the server says of the restore that runs, or ran last. */
    private suspend fun last(): RecoveryState.Restore? = project.client.get<RecoveryState>("$path/recovery", query).also { recovery = it }.restore

    /** Asks for it once and follows it to its end, wherever its person has gone. */
    private fun bring(kind: String, to: Instant?, subject: BackupSubject, begin: suspend () -> Begun, done: suspend (RecoveryState.Restore) -> Unit) {
        if (doing != null) return
        val before = recovery?.restore?.startedAt
        bringing = Bringing(RecoveryState.Restore(kind, to, Instant.now()), before)
        home.scope.launch {
            try {
                // An installation that says what each engine can do also says what it restores.
                val ended = Restoring.follow({ begin().over(kind) }, ::last, before, tells = subject.service.database?.restore != null || project.losses.looks)
                settled()
                done(ended)
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                settled()
                failed(e, kind, before, subject)
            }
            load()
        }
    }

    /** Its end is known, and said by whoever asked for it. */
    private fun settled() { told = recovery?.restore?.startedAt; bringing = null }

    private fun what(kind: String, subject: BackupSubject) = if (kind == "import") "The import into ${subject.name}" else "The restore of ${subject.name}"

    private fun failed(error: Exception, kind: String, before: Instant?, subject: BackupSubject) {
        val known = recovery?.restore
        if (error is Restoring.Unsure) home.toasts.show("The server did not answer. ${what(kind, subject)} may still be running.", Tone.Warning, action = "Close") {}
        // On its page, the top says that it failed and why.
        else if (!here || known?.error.isNullOrEmpty() || known?.startedAt == before) home.toasts.fail("${what(kind, subject)} failed: ${BackupReason.restore(kind, error.said).reason}")
    }

    /** Says how the one that is followed ended. That it failed, and why, the top of its page says. */
    private fun follow(subject: BackupSubject) {
        val since = followed ?: return
        val end = recovery?.restore ?: return
        if (end.startedAt != since || end.finishedAt == null) return
        followed = null
        if (told == since) return
        told = since
        home.scope.launch { project.loadServices() }
        val error = end.error
        val to = end.to
        when {
            !error.isNullOrEmpty() -> if (!here) home.toasts.fail("${what(end.kind, subject)} failed: ${BackupReason.restore(end.kind, error).reason}")
            end.kind == "import" -> home.toasts.show("The data is in ${subject.name}")
            end.kind == "backup" && to != null -> home.toasts.show("${subject.name} is back to ${BackupTime.inSentence(to)}")
            else -> home.toasts.show("The new database is ${if (subject.startsLast) "starting" else "ready"}")
        }
    }

    /** What its server is called, and when it was last heard, once it does not answer. */
    suspend fun loadServer(subject: BackupSubject) {
        val id = subject.item.deployment?.nodeId
        if (subject.item.condition.now != "unknown" || id == null) { server = null; return }
        attempt { project.client.get<List<BackupServer>>("/nodes") }?.let { all -> server = all.firstOrNull { it.id == id } }
    }

    // Around it

    /** What was deployed around the database: the services that use it, or, where no variable says so, the project's apps. */
    suspend fun loadDeployed() {
        val apps = project.services.orEmpty().filter { it.service.kind !in setOf("database", "bucket") && it.id != service }
        val users = project.connections.filter { it.to == service }.map { it.from }.toSet()
        val around = (if (users.isEmpty()) apps else apps.filter { it.id in users }).take(12)
        val lists = coroutineScope {
            around.map { async { it.service.name to attempt { project.client.get<List<PastDeployment>>("/services/${it.id}/deployments", query + ("limit" to "$PAST")) }.orEmpty() } }.awaitAll()
        }
        deployed = DeployedAround(lists, lists.map { it.second }.filter { it.size >= PAST }.mapNotNull { it.lastOrNull()?.createdAt }.maxOrNull())
    }
}

/** Changes how something is backed up. It applies at once, and its row says so. */
@Stable
class BackupSaving(private val home: InstallationHome) {
    enum class Field { Schedule, Keep, Pause, Pitr, Test }
    /** What was chosen, until the project has heard of it. */
    private var draft by mutableStateOf<ServiceConfig.Backup?>(null)
    var saved by mutableStateOf<Field?>(null)
        private set
    private var turn = 0

    fun rules(subject: BackupSubject): ServiceConfig.Backup = draft ?: subject.rules

    suspend fun save(field: Field, subject: BackupSubject, change: (ServiceConfig.Backup) -> ServiceConfig.Backup): Boolean {
        draft = change(rules(subject))
        val mine = ++turn
        try {
            // The one change goes into what is saved at that moment: somebody else may have set another.
            subject.project.client.changeConfig(subject.item.id, subject.project.query) { change(backupRules(it)).write(it) }
            subject.project.loadServices()
            if (mine != turn) return true
            draft = null
            saved = field
            home.scope.launch { delay(1800); if (turn == mine) saved = null }
            return true
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            if (mine == turn) draft = null
            home.toasts.fail(e)
            return false
        }
    }
}

/** A backup's file on its way to where its person says. One at a time; its row says how far it is. */
@Stable
class BackupSaver(private val project: ProjectModel, private val home: InstallationHome) {
    private var backup by mutableStateOf<String?>(null)
    private var share by mutableIntStateOf(0)
    val busy: Boolean get() = backup != null

    fun words(id: String): String? = if (backup != id) null else if (share > 0) "$share%" else "Preparing…"

    /** Asks what the file is called, then `place` asks where it goes. */
    fun begin(b: KeptBackup, place: (String) -> Unit) {
        if (busy) return
        backup = b.id
        share = 0
        home.scope.launch { try { place(BackupFile.name(project.client, path(b.id))) } catch (e: CancellationException) { throw e } catch (e: Exception) { fail(e); backup = null } }
    }

    private fun path(id: String) = "/backups/$id/download"

    /** The place was chosen, or not. The file goes there as it comes: it can be larger than the memory. */
    fun save(uri: Uri?, context: Context) {
        val id = backup
        val files = context.applicationContext.contentResolver
        if (uri == null) { backup = null; return }
        fun remove() { runCatching { DocumentsContract.deleteDocument(files, uri) } }
        // Nobody knows any more what was to go there.
        if (id == null) return remove()
        home.scope.launch {
            try {
                val name = withContext(Dispatchers.IO) {
                    files.openOutputStream(uri, "wt").use { out -> BackupFile.download(project.client, path(id), progress = { share = (it * 100).toInt() }) { bytes, count -> out!!.write(bytes, 0, count) } }
                    files.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
                }
                home.toasts.show("${name ?: "The backup"} saved")
            } catch (e: Exception) {
                // Half a backup is none.
                withContext(NonCancellable + Dispatchers.IO) { remove() }
                if (e is CancellationException) throw e
                fail(e)
            } finally { backup = null }
        }
    }

    private fun fail(e: Exception) = home.toasts.fail(
        if (e is APIError && (e.status == 404 || e.status == 405)) "This installation cannot send its backups yet. Update Servera first." else "The backup was not downloaded: ${BackupReason.of(e.said)}",
    )
}

