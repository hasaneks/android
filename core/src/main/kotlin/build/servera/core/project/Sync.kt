package build.servera.core.project

import build.servera.core.APIClient
import build.servera.core.Id
import build.servera.core.JSONValue
import kotlinx.serialization.Serializable
import java.util.UUID

/** GET /projects/{id}/environments/compare: what differs between two environments (ADR 0057). */
@Serializable
data class SyncComparison(val services: List<Service> = emptyList(), val shared: List<Variable> = emptyList()) {
    @Serializable data class Setting(val path: String, val from: JSONValue? = null, val to: JSONValue? = null, val suggested: Boolean = false)
    @Serializable data class Variable(val key: String, val change: String, val sealed: Boolean? = null, val suggested: Boolean = false)
    @Serializable data class Service(val serviceId: Id, val name: String, val settings: List<Setting> = emptyList(), val variables: List<Variable> = emptyList())
}

data class SyncRow(
    val id: String, val name: String,
    /** What the server calls it: a setting's path or a variable's key. */
    val path: String? = null, val key: String? = null,
    /** What copying does, where there are no values to show: variables are secrets. */
    val word: String? = null,
    val now: String? = null, val next: String? = null, val code: Boolean = false,
    /** Its value cannot be read, so it cannot be copied either. */
    val sealed: Boolean = false,
    val suggested: Boolean = false,
)

/** One service, or the variables all of them share. */
data class SyncPart(val service: UUID?, val name: String, val rows: List<SyncRow>) {
    val id: String get() = service?.toString() ?: "shared"
    fun taken(chosen: Set<String>): List<SyncRow> = rows.filter { !it.sealed && it.id in chosen }

    companion object {
        fun suggested(parts: List<SyncPart>): Set<String> = parts.flatMap { it.rows }.filter { it.suggested && !it.sealed }.mapTo(HashSet()) { it.id }

        fun of(c: SyncComparison): List<SyncPart> {
            fun variables(id: String, list: List<SyncComparison.Variable>) = list.map { v ->
                val sealed = v.sealed == true
                val word = when (v.change) { "added" -> "Added"; "changed" -> "Edited"; "removed" -> "Removed"; else -> v.change }
                SyncRow("$id/key/${v.key}", v.key, key = v.key, word = if (sealed) "Sealed, add it by hand" else word, sealed = sealed, suggested = v.suggested)
            }
            val services = c.services.map { s ->
                SyncPart(s.serviceId, s.name, s.settings.map { d ->
                    val row = SyncRow("${s.serviceId}/path/${d.path}", ChangeWords.label(d.path), path = d.path, suggested = d.suggested)
                    // A function's code is known here by its fingerprint only.
                    if (d.path == "source.bundle") row.copy(word = "Edited")
                    else ChangeWords.values(d.path, d.to, d.from).let { (now, next) -> row.copy(now = now, next = next, code = d.path in ChangeWords.code) }
                } + variables(s.serviceId.toString(), s.variables))
            }
            return (services + SyncPart(null, "Shared Variables", variables("shared", c.shared))).filter { it.rows.isNotEmpty() }
        }
    }
}

@Serializable private data class SyncService(val serviceId: Id, val paths: List<String>, val keys: List<String>)
@Serializable private data class SyncBody(val from: Id, val to: Id, val services: List<SyncService>, val shared: List<String>)
@Serializable private data class SyncAnswer(val copied: Int)

suspend fun APIClient.compareEnvironments(project: UUID, from: UUID, to: UUID): List<SyncPart> =
    SyncPart.of(get("/projects/$project/environments/compare", mapOf("from" to from.toString(), "to" to to.toString())))

/** Copies what was chosen, and says how much that was. Nothing is deployed. */
suspend fun APIClient.copyEnvironment(project: UUID, from: UUID, to: UUID, parts: List<SyncPart>, chosen: Set<String>): Int {
    val taken = parts.map { it to it.taken(chosen) }.filter { it.second.isNotEmpty() }
    val body = SyncBody(
        from, to,
        taken.mapNotNull { (part, rows) -> part.service?.let { SyncService(it, rows.mapNotNull(SyncRow::path), rows.mapNotNull(SyncRow::key)) } },
        taken.filter { it.first.service == null }.flatMap { (_, rows) -> rows.mapNotNull(SyncRow::key) },
    )
    return call<SyncAnswer, SyncBody>("POST", "/projects/$project/environments/sync", body).copied
}
