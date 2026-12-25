package build.servera.core.add

import build.servera.core.APIClient
import build.servera.core.APIError
import build.servera.core.CanvasService
import build.servera.core.Id
import build.servera.core.JSONValue
import build.servera.core.ServicePlace
import build.servera.core.attempt
import build.servera.core.map.MapLayout
import build.servera.core.words
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import java.util.UUID
import kotlin.math.roundToInt

/** Where things are made: a project, in one of its environments. */
data class AddAt(val project: UUID, val environment: UUID) { val query get() = mapOf("environment" to "$environment") }

/** What was made, and where it opens when it is one thing. */
data class AddFilled(val services: List<Made> = emptyList(), val place: ServicePlace = ServicePlace.Overview, val deployment: UUID? = null) {
    @Serializable data class Made(val id: Id, val name: String? = null)
}

data class AddArrival(val project: UUID, val filled: AddFilled) { val service: UUID? get() = filled.services.singleOrNull()?.id }

@Serializable
data class CreatedProject(val project: Part, val environment: Part) { @Serializable data class Part(val id: Id) }

/**
 * Makes what was chosen and deploys it: in the open project (`at`), or in a new one of the workspace named
 * after it. `there` are the services of the open project; `fail` says what went wrong beside what was made.
 */
class AddMaker(
    private val client: APIClient, private val at: AddAt?, private val workspace: UUID?, private val there: suspend () -> List<CanvasService>, private val fail: (String) -> Unit,
) {
    enum class Starter(val raw: String, val service: String) { Http("http", "function"), Webhook("webhook", "webhook"), Cron("cron", "cron") }

    suspend fun repo(code: AddRepoRef) = run(AddNames.code(code.repo), listOf(from(code)))

    /** Every app of one repository, each from its own folder. */
    suspend fun apps(code: AddRepoRef, folders: List<String>) = run(AddNames.code(code.repo), folders.map { from(code.copy(rootDir = it.ifEmpty { null })) })

    suspend fun image(image: String) = run(AddNames.image(image), listOf(from(image)))

    suspend fun job(job: AddJob, schedule: String) = when (job) {
        is AddJob.Function -> run(AddNames.random(), listOf(from(job.runtime, Starter.Cron, schedule)), ServicePlace.Code)
        is AddJob.Repo -> run(AddNames.code(job.code.repo, job.code.rootDir), listOf(from(job.code, schedule)))
        is AddJob.Image -> run(AddNames.image(job.image), listOf(from(job.image, schedule, job.command)))
        // It opens where its headers and its body are written.
        is AddJob.Request -> run(
            AddNames.random(), listOf(AddNewService(AddNames.host(job.url), AddNewService.Source("http", request = AddNewService.Request(job.url, job.method), autoDeploy = false), cronSchedule = schedule)),
            ServicePlace.Settings,
        )
    }

    /** From a starter it opens on its code, which is what there is to do next. */
    suspend fun function(runtime: AddRuntime, starter: Starter) = run(AddNames.random(), listOf(from(runtime, starter)), ServicePlace.Code)

    suspend fun function(runtime: AddRuntime, code: AddRepoRef) = run(
        AddNames.code(code.repo),
        listOf(AddNewService(AddNames.code(code.repo, code.rootDir), AddNewService.Source("code", repo = code.repo, branch = code.branch, rootDir = code.rootDir, runtime = runtime.key, autoDeploy = true))),
    )

    // Databases, buckets and templates deploy themselves.
    suspend fun database(database: AddDatabase, version: String?) = put(database.name) { AddFilled(add(listOf(AddNewService(database.name, template = database.key, version = version)), it)) }
    suspend fun bucket() = put("storage") { AddFilled(add(listOf(AddNewService("Bucket", template = "bucket")), it)) }
    suspend fun template(template: AddTemplate) = put(template.name) { deploying(client.act("POST", "/projects/${it.project}/stacks/${template.key}"), it) }
    /** A project the workspace saved, with the values it was saved without. */
    suspend fun saved(template: SavedTemplate, given: Map<String, String> = emptyMap()) = put(template.name) {
        deploying(client.call("POST", "/projects/${it.project}/templates/${template.id}", body = mapOf("answers" to template.answers(given))), it)
    }
    suspend fun compose(name: String, content: String) = put(name) { deploying(client.call("POST", "/projects/${it.project}/compose", body = mapOf("content" to content)), it) }

    /** An empty service in a project; at home, an empty project called `name`. */
    suspend fun empty(name: String = AddNames.random()) = put(name) { if (this.at == null) AddFilled() else AddFilled(add(listOf(AddNewService("service")), it)) }

    private fun from(code: AddRepoRef, schedule: String? = null) = AddNewService(
        AddNames.code(code.repo, code.rootDir), AddNewService.Source("repo", repo = code.repo, branch = code.branch, rootDir = code.rootDir, autoDeploy = true), cronSchedule = schedule,
    )
    private fun from(image: String, schedule: String? = null, command: String? = null) =
        AddNewService(AddNames.image(image), AddNewService.Source("image", image = image, autoDeploy = false), startCommand = command, cronSchedule = schedule)
    private fun from(runtime: AddRuntime, starter: Starter, schedule: String? = null) =
        AddNewService(starter.service, AddNewService.Source("code", runtime = runtime.key, autoDeploy = false), starter = starter.raw, cronSchedule = schedule)

    @Serializable private data class NewProject(val name: String, val workspaceId: Id?)

    /**
     * Makes the project first, at home. When filling it fails it is there and empty: it opens, and the same
     * choice can be made in it.
     */
    private suspend fun put(name: String, fill: suspend (AddAt) -> AddFilled): AddArrival {
        if (at != null) return AddArrival(at.project, fill(at))
        val made: CreatedProject = client.call("POST", "/projects", NewProject(name, workspace))
        val filled = try { fill(AddAt(made.project.id, made.environment.id)) } catch (e: CancellationException) { throw e } catch (e: Exception) {
            fail("The project was created, but adding to it failed: ${e.words}")
            AddFilled()
        }
        return AddArrival(made.project.id, filled)
    }

    private suspend fun add(things: List<AddNewService>, at: AddAt): List<AddFilled.Made> {
        val there = there()
        val names = there.mapTo(ArrayList()) { it.service.name }
        val placed = MapLayout.positions(there.map { MapLayout.Item(it) }).values
        val x = placed.maxOfOrNull { it.x }?.plus(STEP) ?: 0f
        val y = placed.minOfOrNull { it.y } ?: 0f
        val made = ArrayList<AddFilled.Made>()
        for ((i, thing) in things.withIndex()) {
            try { made += create(thing.copy(canvasX = (x + i * STEP).roundToInt().toDouble(), canvasY = y.roundToInt().toDouble()), at, names) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                // What is there already is deployed and shown; nothing is made twice by trying again.
                if (made.isEmpty()) throw e
                fail("Only ${made.size} of ${things.size} services were created: ${e.words}")
                return made
            }
        }
        return made
    }

    /**
     * Nobody typed these names, so one that is taken where the map does not show it (in another environment, or
     * since a moment ago) is no reason to stop: the next one is tried.
     */
    private suspend fun create(thing: AddNewService, at: AddAt, names: MutableList<String>): AddFilled.Made {
        var tries = 1
        while (true) {
            val service = thing.copy(name = AddNames.free(thing.name, names))
            names += service.name
            try { return post(service, at).let { it.copy(name = it.name ?: service.name) } } catch (e: APIError) { if (e.status != 409 || tries++ >= 5) throw e }
        }
    }

    /** An installation from before a schedule came with the service takes it as a setting, before it is deployed. */
    private suspend fun post(service: AddNewService, at: AddAt): AddFilled.Made = try {
        client.call("POST", "/projects/${at.project}/services", service)
    } catch (e: APIError) {
        if (e.status != 400 || "unknown field" !in e.message || service.cronSchedule == null) throw e
        // One from before ADR 0118 has no other way to send a request.
        if (service.source?.request != null) throw APIError(400, APIError.APART)
        val made: AddFilled.Made = client.call("POST", "/projects/${at.project}/services", service.copy(startCommand = null, cronSchedule = null))
        client.changeConfig(made.id, at.query) { config ->
            val timed = config.with("deploy.cronSchedule", JSONValue.Str(service.cronSchedule))
            service.startCommand?.let { timed.with("deploy.startCommand", JSONValue.Str(it)) } ?: timed
        }
        made
    }

    @Serializable private data class Begun(val id: Id)

    /** Makes them and deploys them; a deployment that cannot begin is said, and the service opens. */
    private suspend fun run(name: String, things: List<AddNewService>, place: ServicePlace = ServicePlace.Deployments) = put(name) { at ->
        val made = add(things, at)
        var deployment: UUID? = null
        var failure: Exception? = null
        for ((i, service) in made.withIndex()) try {
            val begun: Begun = client.act("POST", "/services/${service.id}/deployments", at.query)
            if (i == 0 && place == ServicePlace.Deployments) deployment = begun.id
        } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = failure ?: e }
        failure?.let { fail("${if (made.size == 1) made[0].name ?: "It" else "Everything"} was created, but could not be deployed: ${it.words}") }
        AddFilled(made, place, deployment)
    }

    /** What the server deploys by itself; one service alone opens on that deployment. */
    private suspend fun deploying(services: List<AddFilled.Made>, at: AddAt): AddFilled {
        val newest = services.singleOrNull()?.let { one -> attempt { client.get<List<Begun>>("/services/${one.id}/deployments", at.query + ("limit" to "1")) } }
        return AddFilled(services, ServicePlace.Deployments, newest?.firstOrNull()?.id)
    }

    private companion object {
        /** From one card to the next beside it. */
        const val STEP = MapLayout.CARD_WIDTH + 60
    }
}
