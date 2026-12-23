package build.servera.app.pages.project.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import build.servera.app.model.ProjectModel
import build.servera.core.Format
import build.servera.core.Id
import build.servera.core.Time
import build.servera.core.attempt
import build.servera.core.project.Previews
import build.servera.design.CancelButton
import build.servera.design.DialogFrame
import build.servera.design.FieldRow
import build.servera.design.FormField
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.PickerButton
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.WorkButton
import kotlinx.serialization.Serializable
import java.time.Instant
import java.util.UUID

/** The little of a map that is asked for here: which of its services are databases. */
@Serializable
private data class Databases(val services: List<Item> = emptyList()) {
    @Serializable data class Item(val service: Service)
    @Serializable data class Service(val id: Id, val name: String, val database: Engine? = null, val standbyOf: Id? = null)
    @Serializable data class Engine(val engine: String)
}

/** What a preview is made from, and how long it stays awake; saved together, since a backup belongs to its environment. */
@Composable
fun PreviewSettingsDialog(project: ProjectModel, model: PreviewsModel, previews: Previews) {
    val dismiss = LocalDismiss.current
    val settings = previews.settings
    var base by remember { mutableStateOf(previews.base?.id) }
    var sleep by remember { mutableIntStateOf(if (settings.sleepMinutes == 30) 0 else settings.sleepMinutes ?: 0) }
    var limit by remember { mutableIntStateOf(settings.limit ?: 5) }
    // The backup each database starts from; none, and it starts empty (ADR 0087).
    var seeds by remember { mutableStateOf(settings.seeds.orEmpty().associate { it.serviceId to it.backupId }) }
    var databases by remember { mutableStateOf(previews.databases.orEmpty()) }
    val bases = project.environments.filter { it.preview == null }

    // The databases of an environment that a preview could start with data.
    LaunchedEffect(base) {
        val from = base ?: return@LaunchedEffect
        if (from == previews.base?.id) { databases = previews.databases.orEmpty(); return@LaunchedEffect }
        databases = emptyList()
        val canvas = attempt { project.client.get<Databases>("/projects/${project.id}/canvas", mapOf("environment" to from.toString())) } ?: return@LaunchedEffect
        // The server knows how to restore every engine but Redis.
        databases = canvas.services.map { it.service }.filter { it.database != null && it.database.engine != "redis" && it.standbyOf == null }.map { Previews.Database(it.id, it.name) }
    }

    DialogFrame("Each Preview", actions = listOf({ CancelButton() }, {
        WorkButton("Save", Kind.Primary) {
            val chosen = databases.mapNotNull { d -> seeds[d.id]?.let { Previews.Seed(d.id, it) } }
            // An older installation does not know of backups here, and refuses what it does not know.
            model.set(Previews.Settings(settings.enabled, base, limit, sleep, chosen.takeIf { previews.databases != null }))
            dismiss()
        }
    })) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            if (bases.size > 1) FormField("Copied from") {
                PickerButton("Copied from", base, bases.map { it.id to it.name }, asField = true) {
                    if (it == base) return@PickerButton
                    base = it
                    // A backup is of one environment's database.
                    seeds = emptyMap()
                }
            }
            base?.let { from -> for (database in databases) key(from, database.id) { DataField(project, from, database, seeds[database.id]) { seeds = if (it == null) seeds - database.id else seeds + (database.id to it) } } }
            if (databases.any { it.id in seeds }) Text("The code of pull requests can read this data, except from forks.", Step.Caption, ink = Inks.FgSubtle)
            FieldRow(fields = arrayOf(
                { width -> FormField("Sleep after", modifier = width) { PickerButton("Sleep after", sleep, Previews.naps(sleep), asField = true) { sleep = it } } },
                { width -> FormField("At most", modifier = width) { PickerButton("At most", limit, Previews.limits(limit), asField = true) { limit = it } } },
            ))
        }
    }
}

@Serializable private data class Backup(val id: Id, val kind: String = "", val status: String = "", val createdAt: Time, val sizeBytes: Long? = null)

/** Which backup a database of every preview starts from. */
@Composable
private fun DataField(project: ProjectModel, environment: UUID, database: Previews.Database, chosen: UUID?, choose: (UUID?) -> Unit) {
    var backups by remember { mutableStateOf<List<Backup>?>(null) }
    LaunchedEffect(Unit) {
        backups = attempt { project.client.get<List<Backup>>("/services/${database.id}/backups", mapOf("environment" to environment.toString())) }?.filter { it.kind == "logical" && it.status == "succeeded" }
    }
    fun named(at: Instant, size: Long?) = size?.let { "${Format.dayTime(at)} · ${Format.bytes(it.toDouble())}" } ?: Format.dayTime(at)
    val options = buildList<Pair<UUID?, String>> {
        add(null to if (backups?.isEmpty() == true) "None, it has no backup yet" else "None")
        // The chosen one stays a choice while the list is on its way, and when it is gone.
        if (chosen != null && backups.orEmpty().none { it.id == chosen }) {
            val seed = database.seed?.takeIf { it.missing != true }
            add(chosen to (seed?.createdAt?.let { named(it, seed.sizeBytes) } ?: "A backup that is gone"))
        }
        for (it in backups.orEmpty()) add(it.id to named(it.createdAt, it.sizeBytes))
    }
    FormField("Data in ${database.name}") { PickerButton("Data in ${database.name}", chosen, options, asField = true, onSelect = choose) }
}
