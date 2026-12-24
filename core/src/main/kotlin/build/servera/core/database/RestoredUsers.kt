package build.servera.core.database

import build.servera.core.CanvasService
import build.servera.core.Connection
import build.servera.core.Format
import build.servera.core.Service
import build.servera.core.project.WaitingList
import build.servera.core.service.listed
import java.util.UUID

/**
 * Who uses the database another one was restored from, and who will use the restored one once it is
 * deployed: a variable that leads to it is among the changes that wait.
 */
class RestoredUsers(services: List<CanvasService>, connections: List<Connection>, id: UUID, from: UUID, changes: List<WaitingList.Entry> = emptyList()) {
    private val apps = services.map { it.service }.filter { it.standbyOf == null && it.restoredFrom == null }
    val other: Service? = services.firstOrNull { it.id == from }?.service
    val using: List<Service> = apps.filter { app -> connections.any { it.from == app.id && it.to == from } }
    val waiting: List<Service> = apps.filter { app ->
        val waits = changes.firstOrNull { it.service.id == app.id }?.changes
        val keys = (waits?.variables.orEmpty() + waits?.shared.orEmpty()).mapTo(HashSet()) { it.key }
        connections.any { c -> c.from == app.id && c.to == id && c.keys.orEmpty().any { it in keys } }
    }

    companion object {
        /** "web and worker", "4 services". */
        fun who(some: List<Service>): String = if (some.size > 3) Format.plural(some.size, "service") else listed(some.map { it.name })
        /** The same, and what they do: "web and worker use". */
        fun says(some: List<Service>): String = "${who(some)} ${if (some.size == 1) "uses" else "use"}"

        /**
         * Those that lead to a restored database and have variables that wait: whether they were pointed here is
         * among those changes, by the variables' names. Empty for what was not restored.
         */
        fun edited(services: List<CanvasService>, connections: List<Connection>, item: CanvasService): List<String> {
            if (item.service.restoredFrom == null) return emptyList()
            return services.filter { s -> s.pending > 0 && s.variablesChanged == true && connections.any { it.from == s.id && it.to == item.id } }.map { "${it.id} ${it.pending}" }
        }
    }
}
