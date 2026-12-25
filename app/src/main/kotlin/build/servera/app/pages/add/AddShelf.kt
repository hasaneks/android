package build.servera.app.pages.add

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import build.servera.app.model.InstallationHome
import build.servera.core.APIClient
import build.servera.core.APIError
import build.servera.core.add.AddCatalogue
import build.servera.core.add.AddDatabase
import build.servera.core.add.AddGitHub
import build.servera.core.add.AddReading
import build.servera.core.add.AddRepo
import build.servera.core.add.AddRepoRef
import build.servera.core.add.AddRuntime
import build.servera.core.add.AddTemplate
import build.servera.core.add.AddTree
import build.servera.core.add.SavedTemplate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.UUID

/** What there is to add, read once for an installation and kept: the next time Add opens it is there. */
@Stable
class AddShelf private constructor(private val client: APIClient, private val scope: CoroutineScope) {
    var databases by mutableStateOf(AddReading<List<AddDatabase>>())
        private set
    var templates by mutableStateOf(AddReading<List<AddTemplate>>())
        private set
    var runtimes by mutableStateOf(AddReading<List<AddRuntime>>())
        private set
    var github by mutableStateOf(AddReading<AddGitHub>())
        private set
    /** By workspace: each has Git accounts of its own. */
    private val repos = mutableStateMapOf<UUID?, AddReading<List<AddRepo>>>()
    fun repos(workspace: UUID?): AddReading<List<AddRepo>> = repos[workspace] ?: AddReading()
    /** The templates each workspace saved. */
    private val saved = mutableStateMapOf<UUID, AddReading<List<SavedTemplate>>>()
    fun saved(workspace: UUID?): AddReading<List<SavedTemplate>> = saved[workspace] ?: AddReading()
    /** Whether projects can be saved as templates here; null until that is known. */
    var savesTemplates by mutableStateOf<Boolean?>(null)
        private set
    /** Changes with everything read, for what is worked out from it. */
    var revision by mutableIntStateOf(0)
        private set
    private val reposRead = HashMap<UUID?, Long>()
    private val trees = HashMap<String, Deferred<AddTree>>()

    /** The databases, templates and languages have answered, or said why not. */
    fun ready(workspace: UUID?): Boolean = !databases.pending && !templates.pending && !runtimes.pending && (workspace == null || !saved(workspace).pending)
    fun problem(workspace: UUID?): String? = databases.error ?: templates.error ?: runtimes.error ?: saved(workspace).error

    /** What the workspace saved itself comes first. */
    fun templates(workspace: UUID?): List<AddTemplate> = saved(workspace).data.orEmpty().map { it.listed } + templates.data.orEmpty()

    fun catalogue(workspace: UUID?) = AddCatalogue(databases.data.orEmpty(), templates(workspace), repos(workspace).data.orEmpty(), runtimes.data.orEmpty())

    /** What was read once stays when reading it again fails. */
    private suspend fun <T> read(was: () -> AddReading<T>, keep: (AddReading<T>) -> Unit, ask: suspend () -> T) {
        try { keep(AddReading(ask())) } catch (e: CancellationException) { throw e } catch (e: Exception) { if (was().data == null) keep(AddReading.failed(e)) }
        revision++
    }

    suspend fun readAll() = coroutineScope {
        launch { read({ databases }, { databases = it }) { client.get<List<AddDatabase>>("/templates") } }
        launch { read({ templates }, { templates = it }) { client.get<List<AddTemplate>>("/stacks") } }
        launch { read({ runtimes }, { runtimes = it }) { client.get<List<AddRuntime>>("/functions/runtimes") } }
        Unit
    }

    suspend fun readSaved(workspace: UUID?) {
        if (workspace == null) return
        read({ saved(workspace) }, { saved[workspace] = it }) {
            try { client.get<List<SavedTemplate>>("/workspaces/$workspace/templates").also { savesTemplates = true } } catch (e: APIError) {
                // An installation from before projects could be saved as templates.
                if (e.status != 404) throw e
                savesTemplates = false
                emptyList()
            }
        }
    }

    /** Whether to offer that a project of this workspace is saved as one. When asking failed too: the dialog says what is wrong. */
    fun offersTemplates(workspace: UUID?): Boolean = savesTemplates ?: (saved(workspace).error != null)

    suspend fun delete(template: SavedTemplate, workspace: UUID) {
        // Somebody else may have deleted it a moment ago.
        try { client.delete("/workspaces/$workspace/templates/${template.id}") } catch (e: APIError) { if (e.status != 404) throw e }
        saved[workspace] = AddReading(saved(workspace).data.orEmpty().filter { it.id != template.id })
        revision++
    }

    /** The repositories, unless they were read a moment ago. */
    suspend fun readRepos(workspace: UUID?, fresh: Boolean = false) {
        val now = System.nanoTime()
        if (!fresh && repos[workspace]?.data != null && reposRead[workspace]?.let { now - it < 10_000_000_000 } == true) return
        if (repos[workspace]?.error != null) repos[workspace] = AddReading()
        reposRead[workspace] = now
        read({ repos(workspace) }, { repos[workspace] = it }) { client.get<List<AddRepo>>("/git/repos", workspace?.let { mapOf("workspace" to "$it") }.orEmpty()) }
    }

    suspend fun readGitHub() = read({ github }, { github = it }) { client.get<AddGitHub>("/github") }

    /** What is in a repository; reading it ahead and then for real asks once. */
    fun tree(ref: AddRepoRef, known: AddRepo?, workspace: UUID?): Deferred<AddTree> {
        val branch = ref.branch ?: known?.defaultBranch.orEmpty()
        val key = "${ref.repo} $branch ${workspace ?: ""}"
        return trees.getOrPut(key) {
            scope.async { client.get<AddTree>("/git/tree", mapOf("repo" to ref.repo, "branch" to branch, "workspace" to workspace?.toString().orEmpty())) }.also { task ->
                scope.launch {
                    task.join()
                    if (!task.isCancelled) delay(60_000)
                    trees.remove(key)
                }
            }
        }
    }

    companion object { fun of(home: InstallationHome): AddShelf = home.keep("add shelf") { AddShelf(home.client, home.scope) } }
}
