package build.servera.app.pages.settings.backups

import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import build.servera.core.APIClient
import build.servera.core.APIError
import build.servera.core.Unread
import build.servera.core.backups.BackupReason
import build.servera.core.settings.BackedUp
import build.servera.core.settings.BackupsOverview
import build.servera.core.settings.Covered
import build.servera.core.settings.OwnBackup
import build.servera.core.settings.StorageState
import build.servera.core.settings.StorageTarget
import build.servera.design.Toasts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import java.time.Instant

/** What the installation knows of all its backups. */
@Stable
class InstallationBackups(private val client: APIClient) {
    var overview by mutableStateOf<BackupsOverview?>(null)
        private set
    var target by mutableStateOf<StorageTarget?>(null)
        private set
    var failure by mutableStateOf<String?>(null)
        private set
    /** Null on an installation that does not list it. */
    var coverage by mutableStateOf<List<BackedUp>?>(null)
        private set
    var coverageFailure by mutableStateOf<String?>(null)
        private set
    var own by mutableStateOf<List<OwnBackup>?>(null)
        private set
    var ownFailure by mutableStateOf<String?>(null)
        private set
    /** Everything was asked for once. */
    var read by mutableStateOf(false)
        private set
    /** Since when one of Servera itself is being made. It is said until the list has it. */
    var making by mutableStateOf<Instant?>(null)
        private set
    /** Where the one is that has just been made. */
    var made by mutableStateOf<String?>(null)
        private set
    /** It was asked for, and the answer has not come: an older installation answers once it is made. */
    private var asking = false

    val covered: List<Covered> by derivedStateOf { Covered.all(coverage.orEmpty(), elsewhere = target != null) }

    /** Copies are on their way; the newest of Servera's own follows to a new storage within a minute. */
    private val waits: Boolean
        get() = target != null && (overview?.note?.text != null || own?.firstOrNull { it.good }?.offsite.let { it != null && it != "uploaded" })

    /** Milliseconds until everything is read again. */
    val pace: Long by derivedStateOf { if (making != null) 1500 else if (waits) 5000 else 60_000 }

    suspend fun load() = coroutineScope {
        val overview = async { answer { client.get<BackupsOverview>("/settings/backups/overview") } }
        val state = async { answer { client.get<StorageState>("/settings/backup-target") } }
        val coverage = async { answer { client.get<List<BackedUp>>("/settings/backups/coverage") } }
        val own = async { answer { client.get<List<OwnBackup>>(OWN) } }
        val says = overview.await()
        val goes = state.await()
        val why = says.exceptionOrNull() ?: goes.exceptionOrNull()
        if (why == null) {
            this@InstallationBackups.overview = says.getOrThrow()
            target = goes.getOrThrow().storage
        }
        failure = why?.let(Unread::why)
        coverage.await().onSuccess { this@InstallationBackups.coverage = it; coverageFailure = null }.onFailure {
            if (it is APIError && it.status in listOf(404, 405)) coverageFailure = null
            else if (this@InstallationBackups.coverage == null) coverageFailure = Unread.why(it)
        }
        own.await().mapCatching { follow(it) }.onSuccess { ownFailure = null }.onFailure {
            if (it is CancellationException) throw it
            if (this@InstallationBackups.own == null) ownFailure = Unread.why(it)
        }
        read = true
    }

    /** One answer that fails does not stop the others. */
    private suspend fun <T> answer(ask: suspend () -> T): Result<T> = try { Result.success(ask()) } catch (e: CancellationException) { throw e } catch (e: Exception) { Result.failure(e) }

    /** The list, and what it and the overview say of the one that is being made. */
    private suspend fun follow(list: List<OwnBackup>) {
        var now = list
        when (val turn = OwnBackup.next(making, asking, overview?.ownBackupSince)) {
            is OwnBackup.Turn.Runs -> making = turn.since
            OwnBackup.Turn.Ended -> {
                // The list may be from before its end.
                now = client.get(OWN)
                made = now.firstOrNull()?.location?.takeIf { it != own?.firstOrNull()?.location }
                making = null
            }
            OwnBackup.Turn.None -> {}
        }
        own = now
    }

    /** Makes one more. The server makes it to its end whether or not anybody watches, and says since when. */
    suspend fun backUp(toasts: Toasts) {
        if (making != null) return
        asking = true
        making = Instant.now()
        val asked = try { answer { client.send("POST", OWN, query = mapOf("wait" to "false")) } } finally { asking = false }
        load()
        // One that was already being made is what was asked for.
        val why = asked.exceptionOrNull() ?: return
        if (overview?.ownBackupSince != null) return
        making = null
        toasts.fail("Servera was not backed up. ${BackupReason.sentence(Unread.why(why))}")
    }

    fun kitSaved(at: Instant) { overview = overview?.copy(kitSavedAt = at) }

    private companion object { const val OWN = "/settings/control-plane-backups" }
}
