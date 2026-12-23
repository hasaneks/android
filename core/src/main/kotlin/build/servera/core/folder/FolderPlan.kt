package build.servera.core.folder

import build.servera.core.APIClient
import build.servera.core.APIError
import build.servera.core.Id
import kotlinx.serialization.Serializable
import java.util.UUID

/** What a folder would become, as the server plans it (ADR 0106). Nothing is made until it is applied. */
@Serializable
data class PlannedFolder(
    val id: Id, val plan: FolderPlan, val update: Update? = null,
    /** The databases of the project it is added to. */
    val databases: List<Database> = emptyList(),
    /** Whether what answers requests gets an address. */
    val address: Boolean = true,
) {
    @Serializable data class Database(val kind: String, val serviceId: Id, val name: String)

    /** The apps are in this project already: a new version of them. */
    @Serializable
    data class Update(
        val project: String, val environment: String,
        /** The services by the names of the plan's apps. */
        val services: Map<String, Id> = emptyMap(),
        /** The variables nobody has answered yet. */
        val ask: List<String> = emptyList(), val address: String? = null,
    )
}

@Serializable
data class FolderPlan(
    val kind: String, val name: String = "", val summary: String = "", val apps: List<App> = emptyList(), val databases: List<Database> = emptyList(),
    val variables: List<Variable> = emptyList(), val notes: List<String> = emptyList(), val left: List<Left> = emptyList(),
    /** Why nothing can be made of it. */
    val problem: String? = null,
) {
    @Serializable data class App(val name: String, val dir: String = "", val answers: Boolean = false, val askStart: Boolean? = null)
    /** `elsewhere`: the folder's .env already names one on another server. */
    @Serializable data class Database(val kind: String, val name: String, val elsewhere: Boolean? = null)
    @Serializable data class Left(val path: String? = null, val why: String)

    @Serializable
    data class Variable(
        val name: String,
        /** The apps that read it. */
        val apps: List<String> = emptyList(),
        /** Where its value comes from: "person" is the only one that is asked for. */
        val from: String,
        /** The database it is of, or the one a secret was written with. */
        val of: String? = null,
        /** The folder's .env has a value for it, which stayed on this phone. */
        val own: Boolean? = null,
        /** The app starts without it. */
        val optional: Boolean? = null,
        val secret: Boolean? = null,
        /** What the folder says about it. */
        val hint: String? = null,
        val value: String? = null,
    )
}

/** What was made of a folder. */
@Serializable
data class AppliedFolder(
    val project: Project, val environment: Environment, val services: List<Service> = emptyList(), val deployments: List<Started> = emptyList(),
    /** Services that were there got a new version. */
    val updated: Boolean = false,
) {
    @Serializable data class Project(val id: Id, val name: String)
    @Serializable data class Environment(val id: Id)
    @Serializable data class Service(val id: Id, val kind: String)
    @Serializable data class Started(val id: Id, val serviceId: Id)
}

/** Where a folder goes: into a project's environment, or into a new project of a workspace. */
data class FolderPlace(val project: UUID? = null, val environment: UUID? = null, val workspace: UUID? = null)

/** Sends a packed folder; `sent` hears how much of it is there, from 0 to 1. */
suspend fun APIClient.plan(folder: PackedFolder, place: FolderPlace, sent: (Double) -> Unit): PlannedFolder {
    val query = buildMap {
        put("name", folder.name)
        if (place.project != null) { put("project", "${place.project}"); place.environment?.let { put("environment", "$it") } }
        place.workspace?.let { put("workspace", "$it") }
    }
    return decode(PlannedFolder.serializer(), upload("/plans", query, folder.file, folder.type, sent = sent))
}

@Serializable
private data class Applying(
    val answers: Map<String, String>, val databases: Map<String, String>, val start: Map<String, String>, val without: List<String>, val update: Boolean,
    val projectId: Id?, val environmentId: Id?, val workspaceId: Id?,
)

/** Makes everything the plan says, or nothing. */
suspend fun APIClient.apply(plan: UUID, answers: FolderAnswers, place: FolderPlace): AppliedFolder {
    // A new version goes where the one before it is.
    val to = if (answers.update) FolderPlace() else if (place.project == null) FolderPlace(workspace = place.workspace) else place.copy(workspace = null)
    val body = Applying(answers.values, answers.databases, answers.start, answers.without, answers.update, to.project, to.environment, to.workspace)
    return decode(AppliedFolder.serializer(), ask("POST", "/plans/$plan/apply", body = build.servera.core.Json.api.encodeToString(Applying.serializer(), body)))
}

/** The same, sending the folder again when its plan is gone: it lay there for more than an hour, or the server was set up anew. */
suspend fun APIClient.apply(planned: PlannedFolder, folder: PackedFolder, answers: FolderAnswers, place: FolderPlace): AppliedFolder =
    try { apply(planned.id, answers, place) } catch (e: APIError) {
        if (e.status != 404) throw e
        apply(plan(folder, place) {}.id, answers, place)
    }
