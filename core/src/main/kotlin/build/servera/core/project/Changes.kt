package build.servera.core.project

import build.servera.core.APIClient
import build.servera.core.CanvasService
import build.servera.core.Deployment
import build.servera.core.Format
import build.servera.core.Id
import build.servera.core.JSONValue
import build.servera.core.Json
import build.servera.core.Service
import build.servera.core.Time
import build.servera.core.code.Syntax
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.decodeFromJsonElement
import java.text.Collator
import java.util.Locale
import java.util.UUID

/** What waits for a deploy in an environment, as the server lists it (GET /projects/{id}/changes). */
@Serializable
data class WaitingList(val services: List<Entry> = emptyList()) {
    @Serializable data class Entry(val service: Named, val changes: Changes = Changes())
    @Serializable data class Named(val id: Id, val name: String)
    @Serializable data class Setting(val path: String, val from: JSONValue? = null, val to: JSONValue? = null, val by: String? = null, val at: Time? = null)
    @Serializable
    data class Variable(
        val key: String, val change: String,
        /** The two values, where both are references: those are no secrets. */
        val from: String? = null, val to: String? = null, val by: String? = null, val at: Time? = null,
    )
    @Serializable
    data class Changes(
        val fields: List<Setting>? = null, val settings: List<String>? = null, val variables: List<Variable>? = null, val shared: List<Variable>? = null,
        /** Without it a variable has no value to go back to: its deployment is from before they were kept. */
        val variablesRestorable: Boolean? = null,
    ) {
        /** Parts of a configuration that are named only as a whole. */
        val parts: List<String> get() = settings.orEmpty().filter { it in ChangeWords.parts }
        val count: Int get() = fields.orEmpty().size + parts.size + variables.orEmpty().size + shared.orEmpty().size
    }

    /**
     * Whether these are the changes the map counts. An edit reaches the map first; until the list has it too,
     * its count is an old one.
     */
    fun isInStep(waiting: List<CanvasService>): Boolean = waiting.all { w -> services.firstOrNull { it.service.id == w.id }?.changes?.count == w.pending }
}

/** The changes as Review shows them: by service, and what every service shares once. */
data class Review(
    /** Services with changes of their own. */
    val services: List<Part>,
    val shared: List<Change>,
    /** Services that are only deployed for the shared variables' sake. */
    val others: List<Part>,
) {
    data class Change(
        val id: String, val name: String,
        /** Its name is code, and its values are secrets, so only what happened to it is said. */
        val variable: Boolean = false,
        val say: Say, val by: String? = null, val at: Time? = null,
        /** What takes it back. Without it, only another edit does. */
        val undo: Undo? = null,
    )

    sealed interface Say {
        data class Saying(val word: String) : Say
        /** What runs now, and what will. Null is left alone, which comes to `unset`. */
        data class Values(val now: String?, val next: String?, val unset: String = "Not set", val code: Boolean, val lang: Syntax.Lang = Syntax.Lang.Text) : Say {
            /** One of them has several lines, as a command can. */
            val lines: Boolean get() = listOfNotNull(now, next).any { '\n' in it.trim() }
        }
    }

    data class Undo(val keys: List<String> = emptyList(), val paths: List<String> = emptyList()) {
        val count: Int get() = keys.size + paths.size
        operator fun plus(other: Undo) = Undo(keys + other.keys, paths + other.paths)
    }

    data class Part(val id: UUID, val name: String, val changes: List<Change>)
    data class Author(val by: String, val at: Time?) {
        val words: String get() = at?.let { "$by, ${Format.ago(it)}" } ?: by
    }

    /** A shared variable is one change, whoever uses it. */
    val count: Int get() = shared.size + services.sumOf { it.changes.size }

    /** What Discard All puts back, service by service. */
    val undos: List<Triple<UUID, String, Undo>>
        get() = services.mapNotNull { part ->
            part.changes.mapNotNull { it.undo }.fold(Undo(), Undo::plus).takeIf { it.count > 0 }?.let { Triple(part.id, part.name, it) }
        }

    /** "api and web go back to what runs now. Shared variables stay." */
    val discarding: String
        get() {
            val undos = undos
            val kept = services.flatMap { it.changes }.filter { it.undo == null }.map { it.name }
            return listOfNotNull(
                "${if (undos.size > 4) "${undos.size} services" else list(undos.map { it.second })} ${if (undos.size > 1) "go" else "goes"} back to what runs now.",
                if (shared.isEmpty()) null else "Shared variables stay.",
                if (kept.isEmpty()) null else "${if (kept.size > 2) "The other ${kept.size}" else list(kept)} cannot be discarded.",
            ).joinToString(" ")
        }

    companion object {
        /** `named` are the services of the environment, whose names a reference is said with. */
        fun of(entries: List<WaitingList.Entry>, named: List<Service> = emptyList()): Review {
            val services = ArrayList<Part>()
            val others = ArrayList<Part>()
            val shared = LinkedHashMap<String, Change>()
            for (entry in entries) {
                val c = entry.changes
                val changes = c.fields.orEmpty().map { f ->
                    // A function's code is known here by its fingerprint only.
                    val say = if (f.path == "source.bundle") Say.Saying("Edited")
                    else ChangeWords.values(f.path, f.from, f.to).let { (now, next) -> Say.Values(now, next, ChangeWords.unset(f.path), f.path in ChangeWords.code, ChangeWords.lang(f.path)) }
                    Change("setting:${f.path}", ChangeWords.label(f.path), say = say, by = f.by, at = f.at, undo = Undo(paths = listOf(f.path)))
                } + c.parts.map { Change("part:$it", ChangeWords.parts.getValue(it), say = Say.Saying("Changed")) } +
                    c.variables.orEmpty().map { variable(it, "variable", named, if (c.variablesRestorable == true) Undo(keys = listOf(it.key)) else null) }
                for (v in c.shared.orEmpty()) shared.getOrPut(v.key) { variable(v, "shared", named, null) }
                val part = Part(entry.service.id, entry.service.name, changes)
                if (changes.isNotEmpty()) services += part else if (c.count > 0) others += part
            }
            val order = Collator.getInstance(Locale.ENGLISH)
            return Review(services, shared.values.sortedWith { a, b -> order.compare(a.name, b.name) }, others)
        }

        private fun variable(v: WaitingList.Variable, kind: String, named: List<Service>, undo: Undo?) =
            Change("$kind:${v.key}", v.key, true, led(v, named) ?: Say.Saying(v.change.replaceFirstChar { it.uppercase() }), v.by, v.at, undo)

        /**
         * A variable that leads somewhere else now: to which service, and to which of its variables where that
         * is another one too. The same place written in another way is an edit like any.
         */
        private fun led(v: WaitingList.Variable, named: List<Service>): Say? {
            val (scope, key) = v.from?.let(::reference) ?: return null
            val (nextScope, nextKey) = v.to?.let(::reference) ?: return null
            fun name(s: String) = if (s.equals("shared", true)) "Shared"
            else (named.firstOrNull { it.name.equals(s, true) } ?: named.firstOrNull { it.slug.equals(s, true) })?.name ?: s
            fun say(s: String, k: String) = if (s.isEmpty()) k else if (key == nextKey) name(s) else "${name(s)} $k"
            val now = say(scope, key)
            val next = say(nextScope, nextKey)
            return if (now == next) null else Say.Values(now, next, code = false)
        }

        /** The server's syntax (internal/server/vars.go refRe), for a value that is one reference and nothing else. */
        private val whole = Regex("""\$\{\{\s*(?:([^{}]+?)\.)?([A-Za-z_][A-Za-z0-9_]*)\s*\}\}""")

        private fun reference(value: String): Pair<String, String>? = whole.matchEntire(value.trim())?.destructured?.let { (scope, key) ->
            val s = scope.trim()
            // Without the quotes Railway puts around a name with dots or spaces.
            (if (s.length >= 2 && s.first() in "\"'" && s.last() == s.first()) s.substring(1, s.length - 1).trim() else s) to key
        }

        /** Who made these, or most of them, and when they last did. The others are named beside theirs. */
        fun author(changes: List<Change>): Author? =
            changes.filter { it.by != null }.groupBy { it.by!! }.entries.sortedWith(compareBy({ -it.value.size }, { it.key })).firstOrNull()
                ?.let { (by, made) -> Author(by, made.mapNotNull { it.at }.maxOrNull()) }

        internal fun list(names: List<String>): String = when (names.size) {
            0, 1 -> names.firstOrNull().orEmpty()
            2 -> names.joinToString(" and ")
            else -> "${names.dropLast(1).joinToString(", ")}, and ${names.last()}"
        }
    }
}

/** What came of deploying changes: what began, and what did not and why. */
@Serializable
private data class DeployAnswer(val deployments: List<JSONValue>? = null, val failed: List<Failure>? = null) {
    @Serializable data class Failure(val name: String, val error: String)
}

@Serializable private data class DeployBody(val services: List<Id>, val message: String?)
@Serializable private data class DiscardBody(val keys: List<String>?, val paths: List<String>?)
@Serializable private data class ServiceOf(val serviceId: Id)

class Deployed(val started: List<Pair<UUID, Deployment>>, val problems: List<String>)

/** What waits, put live or put back (ADR 0056). */
class ChangesAPI(private val client: APIClient, private val project: UUID, private val query: Map<String, String>) {
    suspend fun list(): WaitingList = client.get("/projects/$project/changes", query)

    suspend fun deploy(services: List<UUID>, note: String?): Deployed {
        val answer: DeployAnswer = client.call("POST", "/projects/$project/changes/deploy", DeployBody(services, note), query)
        // A deployment and the service it is of stand in one object.
        val started = answer.deployments.orEmpty().map { it.element() }.map {
            Json.api.decodeFromJsonElement<ServiceOf>(it).serviceId to Json.api.decodeFromJsonElement<Deployment>(it)
        }
        return Deployed(started, answer.failed.orEmpty().map { "${it.name}: ${it.error}" })
    }

    suspend fun discard(service: UUID, undo: Review.Undo) =
        client.send("POST", "/services/$service/changes/discard", DiscardBody(undo.keys.ifEmpty { null }, undo.paths.ifEmpty { null }), query)
}
