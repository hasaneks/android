package build.servera.core.project

import build.servera.core.APIError
import build.servera.core.ProjectSummary
import build.servera.core.WayBack
import kotlinx.serialization.Serializable
import java.util.UUID

/** The body of a delete that ends data: the name again, and whether to go on without a last backup. */
@Serializable data class Confirmed(val confirmName: String, val skipFinalBackup: Boolean)

/** The question after the last backup failed. */
val WayBack.withoutBackup: String
    get() = "Backing up one of its databases failed, so nothing was deleted yet. " + if (this == WayBack.None) "Deleted now, every change since its last backup is lost." else words

/** Why the last backup failed, where that kept something from being deleted. */
val APIError.noFinalBackup: String?
    get() = if (code == "final_backup_failed") said.orEmpty().replace("final backup failed, nothing was deleted: ", "") else null

/**
 * What deleting a project, or one of its environments, does to what runs in it: as little as is true of it.
 * Without the project's row in the list nothing is known, and the most is said.
 */
fun whatStops(project: ProjectSummary?, environment: UUID? = null): String {
    val services = environment?.let { e -> project?.environments?.firstOrNull { it.id == e }?.services } ?: project?.services
    return when {
        services == 0 -> ""
        project?.preview?.none { it.kind == "database" } == true -> "Everything in it stops. "
        else -> "Running databases are backed up once more, then everything in it stops. "
    }
}
