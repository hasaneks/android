package build.servera.core.variables

import build.servera.core.Time
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.text.Collator
import java.util.Locale

@Serializable
data class ListedVariable(val key: String, val value: String = "", val sealed: Boolean? = null) {
    val isSealed: Boolean get() = sealed == true
}

/** What a variable is since the last deploy. */
@Serializable
data class VariableChange(val key: String, val change: Kind, val by: String? = null, val at: Time? = null) {
    @Serializable
    enum class Kind {
        @SerialName("added") Added,
        @SerialName("edited") Edited,
        @SerialName("removed") Removed,
    }
}

/** PATCH of a service's or a project's shared variables. */
@Serializable
data class VariablePatch(val set: Map<String, String>? = null, val remove: List<String>? = null, val seal: List<String>? = null) {
    /** The variables it is about. */
    val touched: Set<String> get() = set.orEmpty().keys + remove.orEmpty() + seal.orEmpty()
}

/** A list of variables, and what an edit does to it. */
data class VariableList(
    val variables: List<ListedVariable>,
    /** What the app gets, with every reference followed; a shared variable's is not known here. */
    val resolved: Map<String, String> = emptyMap(),
    /** Names whose value nobody may read: the sealed ones, and those that lead to one (ADR 0051). */
    val unreadable: Set<String> = emptySet(),
    val provided: List<String> = emptyList(),
    /** The names it gets from its project. */
    val shared: List<String> = emptyList(),
    /** What the server could not follow, in its words. None: it was not asked (shared variables). */
    val warnings: List<String>? = null,
    /** Names somebody said are meant to be public: no deployment is held back for them (ADR 0105). */
    val public: Set<String> = emptySet(),
    /** What waits for a deploy, by name. */
    val changes: Map<String, VariableChange> = emptyMap(),
) {
    operator fun get(key: String): ListedVariable? = variables.firstOrNull { it.key == key }

    /**
     * The list as a patch leaves it, before the server has answered. `deployed`: something runs with what the
     * list held, so that a change waits for a deploy.
     */
    fun patched(patch: VariablePatch, deployed: Boolean): VariableList {
        val held = variables.associateByTo(LinkedHashMap()) { it.key }
        val resolved = resolved.toMutableMap()
        val unreadable = unreadable.toMutableSet()
        val changes = changes.toMutableMap()
        fun changed(key: String, kind: VariableChange.Kind) { if (deployed) changes[key] = VariableChange(key, kind) }
        for (key in patch.remove.orEmpty()) {
            held.remove(key) ?: continue
            resolved -= key
            unreadable -= key
            if (changes[key]?.change == VariableChange.Kind.Added) changes -= key else changed(key, VariableChange.Kind.Removed)
        }
        for ((key, value) in patch.set.orEmpty()) {
            val old = held[key]
            if (old == null) changed(key, if (key in changes) VariableChange.Kind.Edited else VariableChange.Kind.Added)
            else if (changes[key]?.change != VariableChange.Kind.Added) changed(key, VariableChange.Kind.Edited)
            val sealed = old?.isSealed == true
            held[key] = ListedVariable(key, if (sealed) "" else value, old?.sealed)
            // What a reference leads to is the server's to say.
            if (sealed || leads(value)) resolved -= key else resolved[key] = value
            if (!sealed) unreadable -= key
        }
        for (key in patch.seal.orEmpty()) {
            if (key !in held) continue
            held[key] = ListedVariable(key, "", true)
            resolved -= key
            unreadable += key
        }
        val order = byName()
        return copy(variables = held.values.sortedWith { a, b -> order.compare(a.key, b.key) }, resolved = resolved, unreadable = unreadable, changes = changes)
    }

    /** A patch on its way, with what it does to each variable it is about, as of when it was made. */
    data class Edit(val patch: VariablePatch, val did: Map<String, VariableChange>)

    fun edit(patch: VariablePatch, deployed: Boolean): Edit = Edit(patch, patched(patch, deployed).changes.filterKeys(patch.touched::contains))

    /**
     * The list with an edit on top. The server answers in two halves, what there is and what was changed, and
     * either may come first; so what an edit did is not worked out again from a list that has it already.
     */
    fun with(edit: Edit, deployed: Boolean): VariableList = patched(edit.patch, deployed).let { it.copy(changes = it.changes - edit.patch.touched + edit.did) }

    /**
     * What puts a patch back, from what the list held before it; none when that is not known, because a sealed
     * value was replaced or deleted.
     */
    fun inverse(patch: VariablePatch): VariablePatch? {
        val set = LinkedHashMap<String, String>()
        val remove = ArrayList<String>()
        for (key in patch.set.orEmpty().keys + patch.remove.orEmpty()) {
            val old = this[key]
            if (old?.isSealed == true) return null
            if (old != null) set[key] = old.value else if (key in patch.set.orEmpty()) remove += key
        }
        return VariablePatch(set, remove)
    }

    /**
     * Another name for a variable: the new one with its value, the old one gone, and in the same list whatever
     * led to the old name leads to the new one.
     */
    fun renamed(from: String, to: String, refs: References?, own: String?): VariablePatch {
        fun here(r: Reference) = if (own == null) r.isShared else r.scope.isEmpty() || refs?.service(r.scope)?.id == own
        val set = LinkedHashMap<String, String>()
        for (v in variables) {
            if (v.isSealed) continue
            val value = Reference.split(v.value).joinToString("") { p ->
                p.reference?.takeIf { it.key == from && here(it) }?.let { Reference.written(it.copy(key = to).path) } ?: p.text
            }
            if (v.key == from) set[to] = value else if (value != v.value) set[v.key] = value
        }
        return VariablePatch(set, listOf(from))
    }

    /** The values that differ from the list's. A sealed one always does: nobody can compare it. */
    fun news(values: Map<String, String>): Map<String, String> = values.filter { (key, value) -> this[key]?.let { it.isSealed || it.value != value } ?: true }

    // In words

    data class Counts(val added: Int = 0, val updated: Int = 0, val deleted: Int = 0) {
        /** "5 variables added", "5 added, 2 updated". */
        val said: String get() {
            val parts = listOf(added to "added", updated to "updated", deleted to "deleted").filter { it.first > 0 }
            return when (parts.size) {
                0 -> "Nothing changed"
                1 -> parts[0].let { (n, what) -> "$n ${if (n == 1) "variable" else "variables"} $what" }
                else -> parts.joinToString(", ") { "${it.first} ${it.second}" }
            }
        }

        /** What would be done: "2 to add, 1 to change". */
        val ahead: String get() = listOf(added to "add", updated to "change", deleted to "delete").filter { it.first > 0 }.joinToString(", ") { "${it.first} to ${it.second}" }
    }

    fun counts(patch: VariablePatch): Counts {
        val set = patch.set.orEmpty()
        val updated = set.keys.count { this[it] != null }
        return Counts(set.size - updated, updated, patch.remove.orEmpty().size)
    }

    // Rows

    /** `gone`: it is deleted here, and still in what runs. */
    data class Row(val key: String, val variable: ListedVariable? = null, val gone: VariableChange? = null, val id: String = key) {
        /** By its name, or by what it leads to. A hidden value is never searched. */
        fun found(looked: String): Boolean = named(key, looked) ||
            variable != null && !variable.isSealed && leads(variable.value) && variable.value.contains(looked.trim(), ignoreCase = true)
    }

    /**
     * The variables by name, with the deleted ones among them where they can be put back. `ids`: the rows of
     * names that were renamed.
     */
    fun rows(withDeleted: Boolean, ids: Map<String, String> = emptyMap()): List<Row> {
        val held = variables.mapTo(HashSet()) { it.key }
        val gone = if (withDeleted) changes.values.filter { it.change == VariableChange.Kind.Removed && it.key !in held } else emptyList()
        val order = byName()
        return (variables.map { Row(it.key, it, id = ids[it.key] ?: it.key) } + gone.map { Row(it.key, gone = it, id = ids[it.key] ?: it.key) })
            .sortedWith { a, b -> order.compare(a.key, b.key) }
    }

    // As text

    /** The list as .env text to edit, by name; a sealed one is a comment in its place, since nobody can read its value. */
    val asText: String get() {
        val order = byName()
        return variables.sortedWith { a, b -> order.compare(a.key, b.key) }.joinToString("\n") { if (it.isSealed) "# ${it.key} is sealed" else Dotenv.write(mapOf(it.key to it.value)) }
    }

    /** What the edited text changes: a line that is gone deletes its variable, except a sealed one. */
    fun fromText(text: String): Pair<VariablePatch, List<Dotenv.Refusal>> {
        val parsed = Dotenv.parse(text)
        val remove = variables.filter { !it.isSealed && it.key !in parsed.values }.map { it.key }
        return VariablePatch(news(parsed.values), remove.ifEmpty { null }) to parsed.errors
    }

    /** `left`: how many are sealed and left out. */
    data class Copy(val text: String, val count: Int, val left: Int)

    /** The values as the app gets them, as .env text. */
    val toCopy: Copy get() {
        val readable = variables.filter { it.key !in unreadable && !it.isSealed }
        return Copy(Dotenv.write(readable.associate { it.key to (resolved[it.key] ?: it.value) }), readable.size, variables.size - readable.size)
    }

    /** One value as the app gets it; none when nobody may read it, or it is empty. */
    fun copied(v: ListedVariable): String? = if (v.isSealed || v.key in unreadable) null else (resolved[v.key] ?: v.value).ifEmpty { null }

    companion object {
        /** What a service receives that is neither its own nor Servera's: its project shares it. */
        fun shared(variables: List<ListedVariable>, resolved: Map<String, String>, unreadable: Set<String>, provided: List<String>): List<String> =
            (unreadable + resolved.keys - variables.map { it.key }.toSet() - provided.toSet()).sortedWith(byName())

        /** What a service receives beside its own, on one line: "2 shared, 9 from Servera". */
        fun fromElsewhere(shared: Int, provided: Int): String =
            listOfNotNull(if (shared > 0) "$shared shared" else null, if (provided > 0) "$provided from Servera" else null).joinToString(", ")

        /** By name, as a person sorts them. A new one each time: a Collator is not for two threads at once. */
        fun byName(): Comparator<String> {
            val order = Collator.getInstance(Locale.ENGLISH)
            return Comparator<String>(order::compare).thenBy { it }
        }

        /** Whether a value follows others, or stands for itself. */
        fun leads(value: String): Boolean = Reference.split(value).any { it.reference != null }

        /** The lines of a paste that are not among the variables, in words. */
        fun leftOut(errors: List<Dotenv.Refusal>): String? = when (errors.size) {
            0 -> null
            1 -> "Line ${errors[0].line} was left out: ${errors[0].why}"
            in 2..4 -> "Lines ${errors.dropLast(1).joinToString(", ") { it.line.toString() }} and ${errors.last().line} were left out"
            else -> "${errors.size} lines were left out"
        }

        /** Whether a name is looked for: "api key" finds API_KEY. */
        fun named(name: String, looked: String): Boolean = name.contains(asName(looked.trim()), ignoreCase = true)

        private val address = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://")
        private val password = Regex("""(://[^:/@]*:).*@""", RegexOption.DOT_MATCHES_ALL)

        /** A value with its secret hidden: a URL's password, or all but its first few characters. */
        fun hushed(value: String): String =
            if (address.containsMatchIn(value)) password.replace(value) { "${it.groupValues[1]}•••@" } else if (value.length > 6) "${value.take(4)}•••" else "•••"

        private const val DOTS = "••••"
        private val scheme = Regex("^[a-zA-Z][a-zA-Z0-9+.:-]*://")

        /**
         * What stands beside a reference, with all of it that could be a secret behind dots: the scheme of an
         * address and what only separates give nothing away.
         */
        fun veiled(text: String): String {
            val open = scheme.find(text)?.value.orEmpty()
            val rest = text.substring(open.length)
            return open + if (rest.any { it.isLetterOrDigit() || it.isSurrogate() }) DOTS else rest
        }

        /** What a person hears where another sees dots, a mark or a lock. */
        fun spoken(v: ListedVariable, shown: Boolean): String {
            if (v.isSealed) return "sealed"
            if (v.value.isEmpty()) return "empty"
            val parts = Reference.split(v.value)
            if (parts.none { it.reference != null }) return if (shown) v.value else "hidden"
            return parts.joinToString(" ") { p -> p.reference?.path ?: if (shown) p.text else veiled(p.text).replace(DOTS, " hidden").trim() }
        }

        /** Servera's own facts about a service are no secret; a pooler's address and a bucket's keys are. */
        fun isFact(name: String): Boolean = name.startsWith("SERVERA_") || name.startsWith("RAILWAY_")

        private val between = Regex("""[\s-]+""")

        /** The name being typed as it can be: what stands between words becomes "_". */
        fun asName(typed: String): String = typed.replace(between, "_")

        /** Why a variable cannot be saved like this. The server's own rules (vars.go). */
        fun refusal(name: String, value: String): String? = when {
            name.isEmpty() -> "It needs a name"
            !Dotenv.isNameLetter(name[0]) || name[0] in '0'..'9' -> "A name starts with a letter"
            !name.all(Dotenv::isNameLetter) -> "A name has only letters, digits and _"
            name.length > 256 -> "The name is longer than 256 characters"
            value.toByteArray().size > 64 * 1024 -> "The value is larger than 64 KB"
            else -> null
        }
    }
}
