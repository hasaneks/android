package build.servera.core.variables

import java.util.UUID

/** What is wrong with a variable, and what mends it. */
data class VariableProblem(
    val text: String,
    val fix: Fix? = null,
    /** The service it leads to was deleted: with that put back, nothing is wrong. */
    val gone: Gone? = null,
    /** Where the reference stands in the value, to choose another in its place. */
    val at: IntRange? = null,
) {
    /** The reference it most likely meant, and the value with it. */
    data class Fix(val path: String, val value: String)

    /** A service that was deleted and can still be put back. */
    data class Gone(val id: UUID, val name: String) {
        val text: String get() = "$name was deleted"
    }

    /** The server's warnings (internal/server/vars.go envResolver), read back. */
    private sealed interface Warning {
        data class NoService(val scope: String) : Warning
        data class NoVariable(val scope: String, val key: String) : Warning
        data class Circle(val scope: String, val key: String) : Warning
        data object Deep : Warning
    }

    /** By name, and what the server says about none of them in particular. */
    data class Found(val rows: Map<String, VariableProblem> = emptyMap(), val rest: List<String> = emptyList())

    companion object {
        private val noService = Regex("""reference to unknown service "(.*)"""")
        private val noVariable = Regex("""reference to unknown variable (.*)\.([^.]+)""")
        private val circle = Regex("""circular variable reference: (.*)\.([^.]+)""")
        private val escaped = Regex("""\\(["\\])""")

        private fun read(w: String): Warning? {
            noService.matchEntire(w)?.let { m -> return Warning.NoService(escaped.replace(m.groupValues[1]) { it.groupValues[1] }) }
            noVariable.matchEntire(w)?.let { return Warning.NoVariable(it.groupValues[1], it.groupValues[2]) }
            circle.matchEntire(w)?.let { return Warning.Circle(it.groupValues[1], it.groupValues[2]) }
            return if (w == "variable references nested too deeply") Warning.Deep else null
        }

        /** The one a reference calls by its name. */
        private fun List<Gone>.of(scope: String): Gone? = firstOrNull { alike(it.name, scope) == 1.0 }

        /**
         * What is wrong with each variable, by name, with what mends it; and what the server says about none of
         * them in particular: a reference that is broken further on, or in a sealed value.
         */
        fun of(list: VariableList, refs: References, own: String?, deleted: List<Gone> = emptyList()): Found {
            val rows = LinkedHashMap<String, VariableProblem>()
            val me = refs.byId(own)
            // The server has them in no order, another one each time.
            val warnings = list.warnings?.sorted()?.map { it to read(it) }
            val told = HashSet<String>()
            // The server has to say so too: names here may be a moment older than its answer.
            fun confirmed(r: Reference, gap: References.Gap): Boolean {
                if (warnings == null) return true
                val scope = r.scope.ifEmpty { me?.slug.orEmpty() }
                val means = if (gap == References.Gap.Service) Warning.NoService(scope) else Warning.NoVariable(scope, r.key)
                val same = warnings.filter { it.second == means }
                same.mapTo(told) { it.first }
                return same.isNotEmpty()
            }
            for (v in list.variables) {
                if (v.isSealed) continue
                for (part in Reference.split(v.value)) {
                    val r = part.reference ?: continue
                    val gap = refs.gap(r, own) ?: continue
                    if (!confirmed(r, gap) || v.key in rows) continue
                    val gone = if (gap == References.Gap.Service) deleted.of(r.scope) else null
                    rows[v.key] = if (gone != null) {
                        // Never another service in its place: that one's database may be another app's.
                        VariableProblem(gone.text, gone = gone, at = part.range)
                    } else {
                        val path = refs.repair(r, refs.candidates(own, v.key))
                        VariableProblem(broken(refs, r, gap), path?.let { Fix(it, v.value.replaceRange(part.range, Reference.written(it))) }, at = part.range)
                    }
                }
            }
            val rest = LinkedHashSet<String>()
            for ((words, warning) in warnings.orEmpty()) {
                if (words in told) continue
                if (warning is Warning.Circle) {
                    val mine = !warning.scope.equals("shared", true) && me != null && refs.service(warning.scope)?.id == me.id
                    val path = "${warning.scope}.${warning.key}"
                    val here = list.variables.firstOrNull { v -> if (mine) v.key == warning.key else Reference.split(v.value).any { it.reference?.path == path } }
                    if (here != null) {
                        if (here.key !in rows) {
                            val inside = Reference.split(here.value).filter { it.reference != null }
                            rows[here.key] = VariableProblem(if (mine) "It leads back to itself" else "$path leads back to itself", at = inside.singleOrNull()?.range)
                        }
                        continue
                    }
                }
                rest += further(warning, words, deleted)
            }
            return Found(rows, rest.toList())
        }

        private fun broken(refs: References, r: Reference, gap: References.Gap): String = when {
            gap == References.Gap.Service -> "No service is called ${r.scope}"
            r.scope.isEmpty() -> "No variable is called ${r.key}"
            r.isShared -> "No shared variable is called ${r.key}"
            else -> "${refs.service(r.scope)?.name ?: r.scope} has no variable called ${r.key}"
        }

        private fun further(warning: Warning?, words: String, deleted: List<Gone>): String = when (warning) {
            null -> words
            is Warning.NoService -> deleted.of(warning.scope)?.text ?: "A value leads to a service called ${warning.scope}, which does not exist"
            is Warning.NoVariable -> "A value leads to ${warning.scope}.${warning.key}, which does not exist"
            is Warning.Circle -> "${warning.scope}.${warning.key} leads back to itself"
            Warning.Deep -> "A value leads on through more than ten references"
        }
    }
}
