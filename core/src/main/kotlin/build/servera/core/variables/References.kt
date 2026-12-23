package build.servera.core.variables

import kotlinx.serialization.Serializable
import java.text.Collator
import java.util.Locale

// References to other variables: ${{KEY}}, ${{shared.KEY}}, ${{Service.KEY}}. What a value can use, the one
// being typed, a match that ranks them the way people type ("pgs" finds Postgres, "pgurl"
// Postgres.DATABASE_URL), and what to write instead of one that leads nowhere.

/** `scope`: the service it names, "shared", or nothing for the service the value belongs to. */
data class Reference(val scope: String, val key: String) {
    /** What it says between its braces. */
    val path: String get() = if (scope.isEmpty()) key else "$scope.$key"
    val isShared: Boolean get() = scope.equals("shared", true)

    /** A piece of a value: text, or a reference as it is written. */
    data class Part(val text: String, val at: Int, val reference: Reference? = null) {
        val range: IntRange get() = at until at + text.length
    }

    companion object {
        /** The server's syntax (internal/server/vars.go refRe). */
        private val pattern = Regex("""\$\{\{\s*(?:([^{}]+?)\.)?([A-Za-z_][A-Za-z0-9_]*)\s*\}\}""")

        /** A path as it is written in a value. */
        fun written(path: String): String = "\${{$path}}"

        /** A value in the order it is written: its text, and the references in it. */
        fun split(value: String): List<Part> = buildList {
            var last = 0
            for (match in pattern.findAll(value)) {
                if (match.range.first > last) add(Part(value.substring(last, match.range.first), last))
                add(Part(match.value, match.range.first, Reference(named(match.groups[1]?.value.orEmpty()), match.groupValues[2])))
                last = match.range.last + 1
            }
            if (last < value.length) add(Part(value.substring(last), last))
        }

        /** The one reference a value is, when it is that and nothing else. */
        fun whole(value: String): Reference? = split(value.trim()).singleOrNull()?.reference

        /** The name in a scope, without the quotes Railway puts around one with dots or spaces. */
        private fun named(raw: String): String {
            val s = raw.trim()
            return if (s.length >= 2 && s[0] in "\"'" && s.last() == s[0]) s.substring(1, s.length - 1).trim() else s
        }
    }
}

/** GET /projects/{id}/references: every variable a value in the environment can lead to. */
@Serializable
data class References(val shared: List<String> = emptyList(), val services: List<Scope> = emptyList()) {
    @Serializable
    data class Scope(
        val id: String, val name: String, val slug: String, val kind: String, val template: String? = null, val icon: String? = null,
        val sourceType: String? = null, val repo: String? = null, val own: List<String> = emptyList(), val provided: List<String> = emptyList(),
    )

    enum class Gap { Service, Variable }

    /** The service a scope names, by its name or its slug in any case, as the server looks it up. */
    fun service(scope: String): Scope? = services.firstOrNull { it.name.equals(scope, true) } ?: services.firstOrNull { it.slug.equals(scope, true) }
    fun byId(id: String?): Scope? = id?.let { services.firstOrNull { s -> s.id == it } }

    /**
     * The same with the names a list holds right now: the server's answer is a moment older than an edit.
     * `own` is the service the list belongs to, none for the shared variables.
     */
    fun with(names: List<String>, own: String?): References =
        if (own == null) copy(shared = names)
        else copy(services = services.map { if (it.id == own) it.copy(own = names, provided = it.provided - names.toSet()) else it })

    /** What a reference names that does not exist here; nothing when it leads somewhere. */
    fun gap(r: Reference, own: String?): Gap? {
        if (r.isShared) return if (r.key in shared) null else Gap.Variable
        // In a shared value a name alone belongs to whichever service uses it, so nobody can say here.
        val service = (if (r.scope.isEmpty()) byId(own) else service(r.scope)) ?: return if (r.scope.isEmpty()) null else Gap.Service
        return if (r.key in service.own || r.key in service.provided) null else Gap.Variable
    }

    /** `path`: what goes between ${{ and }}. `service`: the service a `Service` one belongs to. */
    data class Candidate(val path: String, val kind: Kind, val key: String, val service: String? = null, val rank: Int) {
        enum class Kind { Own, Provided, Shared, Service }

        /** The part before the key, with its dot. */
        val scope: String get() = path.dropLast(key.length)
    }

    /**
     * The references a value can use: for a service's own value its variables, the shared ones, and every
     * other service's, by name unless the name cannot be written in a reference or is not the only one, then
     * by slug. `except` is the variable being written: it cannot lead to itself.
     */
    fun candidates(own: String?, except: String? = null): List<Candidate> = buildList {
        val me = byId(own)
        if (me != null) {
            for (key in me.own) if (key != except) add(Candidate(key, Candidate.Kind.Own, key, rank = ITS_OWN))
            for (key in me.provided) if (key != except) add(Candidate(key, Candidate.Kind.Provided, key, rank = FACT))
        }
        for (key in shared) if (me != null || key != except) add(Candidate("shared.$key", Candidate.Kind.Shared, key, rank = SHARED))
        for (s in services) {
            if (s.id == own) continue
            val writable = s.name.isNotEmpty() && s.name.none { it in "{}.'\"" } && !s.name.equals("shared", true) && services.count { it.name.equals(s.name, true) } == 1
            val scope = if (writable) s.name else s.slug
            val address = if (s.kind == "database") s.own.firstOrNull { it.endsWith("_URL") && "PUBLIC" !in it } else null
            for (key in s.own) add(Candidate("$scope.$key", Candidate.Kind.Service, key, s.id, if (key == address) DATABASE else ANOTHERS))
            for (key in s.provided) {
                val reaches = !VariableList.isFact(key) || key == "SERVERA_PRIVATE_DOMAIN" && address == null && s.kind != "bucket"
                add(Candidate("$scope.$key", Candidate.Kind.Service, key, s.id, if (reaches) REACHED_BY else FACT))
            }
        }
    }

    /**
     * What a reference that leads nowhere most likely meant: the same variable of a service whose name is
     * close, or of the only one that has it; else the variable of that name nearest to it.
     */
    fun repair(r: Reference, among: List<Candidate>): String? {
        val order = Collator.getInstance(Locale.ENGLISH)
        fun best(list: List<Candidate>, score: (Candidate) -> Double): Pair<String, Double>? = list.map { it.path to score(it) }
            .minWithOrNull(compareByDescending<Pair<String, Double>> { it.second }.thenComparing({ it.first }, order::compare))
        val named = r.scope.isNotEmpty() && !r.isShared
        val service = if (named) service(r.scope) else null
        if (named && service == null) {
            val has = among.filter { it.kind == Candidate.Kind.Service && it.key == r.key }
            val found = best(has) { c -> byId(c.service)?.let { maxOf(alike(it.name, r.scope), alike(it.slug, r.scope), alike(it.template.orEmpty(), r.scope)) } ?: 0.0 }
            return found?.takeIf { it.second >= NEAR || has.size == 1 }?.first
        }
        val kin = among.filter {
            if (service != null) it.service == service.id else if (r.scope.isEmpty()) it.kind != Candidate.Kind.Service else it.kind == Candidate.Kind.Shared
        }
        return best(kin) { alike(it.key, r.key) }?.takeIf { it.second >= NEAR }?.first
    }

    private companion object {
        // What is offered first while nothing typed says more. What others reach a service by, its private
        // name or a bucket's keys, comes before the rest; Servera's facts come last.
        const val DATABASE = 0
        const val REACHED_BY = 1
        const val SHARED = 2
        const val ANOTHERS = 3
        const val ITS_OWN = 4
        const val FACT = 5

        /** Below this two names are different things, not one of them misspelt. */
        const val NEAR = 0.6
    }
}

/** The reference being typed: where it stands, and what was typed of it so far. */
data class TypedReference(val range: IntRange, val query: String) {
    companion object {
        private val open = Regex("""\$\{(?:\{\s*([^{}\n]*))?$""")
        private val rest = Regex("""^[^{}\n]*\}\}""")
        private val bare = Regex("""(^|[^A-Za-z0-9$])\$([A-Za-z0-9_.-]*)$""")

        /**
         * The reference at the caret. After "${{" it is anything a service may be called; after a "$" alone
         * it ends with the word, and a "$" inside a word ("pa$sword") starts none.
         */
        fun at(caret: Int, text: String): TypedReference? {
            if (caret !in 0..text.length) return null
            val before = text.substring(0, caret)
            // `$` at the end of a pattern also matches before a last line break.
            if (before.endsWith("\n")) return null
            open.find(before)?.let { m ->
                // The rest of one that was whole already, or the braces typed before, go with it.
                val tail = rest.find(text.substring(caret))?.value?.length ?: 0
                return TypedReference(m.range.first until caret + tail, m.groups[1]?.value.orEmpty())
            }
            val m = bare.find(before) ?: return null
            return TypedReference(m.range.first + m.groupValues[1].length until caret, m.groupValues[2])
        }
    }
}

data class ReferenceMatch(val candidate: References.Candidate, val score: Double) {
    companion object {
        /**
         * The candidates that match, best first; among equals the ones that suit the variable `name`, then by
         * rank. A query that names a service matches all its variables alike; one with a "." or one that names
         * no service matches the whole path.
         */
        fun rank(query: String, candidates: List<References.Candidate>, name: String = ""): List<ReferenceMatch> {
            val order = Collator.getInstance(Locale.ENGLISH)
            return candidates.mapNotNull { c ->
                val scope = c.path.length - c.key.length - 1
                val inScope = if (query.isNotEmpty() && scope > 0 && '.' !in query) fuzzy(query, c.path.take(scope)) else null
                (inScope?.plus(30) ?: fuzzy(query, c.path))?.let { ReferenceMatch(c, it) to suits(name, c) }
            }.sortedWith(
                compareByDescending<Pair<ReferenceMatch, Int>> { it.first.score }.thenByDescending { it.second }.thenBy { it.first.candidate.rank }
                    .thenComparing({ it.first.candidate.path }, order::compare),
            ).map { it.first }
        }

        /**
         * Every character of the query in order, in any case. One at the start of a word (after ".", "_" or a
         * change of case) and runs of them count more.
         */
        fun fuzzy(query: String, path: String): Double? {
            if (query.isEmpty()) return 0.0
            val q = query.lowercase()
            val p = path.lowercase()
            if (p.length != path.length) return null
            fun starts(i: Int) = i == 0 || path[i - 1] == '.' || path[i - 1] == '_' || path[i - 1] in 'a'..'z' && path[i] in 'A'..'Z'
            var best: Double? = null
            for (from in p.indices) {
                if (p[from] != q[0]) continue
                val hits = ArrayList<Int>(q.length)
                var i = from
                for (ch in q) {
                    // The next start of a word that matches, else the next character.
                    val ahead = i until p.length
                    val at = ahead.firstOrNull { p[it] == ch && (starts(it) || hits.lastOrNull()?.plus(1) == it) } ?: ahead.firstOrNull { p[it] == ch } ?: break
                    hits += at
                    i = at + 1
                }
                if (hits.size != q.length) continue
                var score = 0.0
                hits.forEachIndexed { n, h ->
                    score += 1
                    if (starts(h)) score += 8
                    if (n > 0 && h == hits[n - 1] + 1) score += 5
                }
                score -= hits[0] * 0.5
                score -= (p.length - q.length) * 0.05
                if (p.startsWith(q)) score += 20
                best = maxOf(best ?: score, score)
            }
            return best
        }

        private val between = Regex("[^a-z0-9]+")

        /**
         * How well a candidate suits the variable being written, by name alone: DATABASE_URL most likely wants
         * another DATABASE_URL, PG_HOST a PGHOST, API_URL something of the service api and AWS_ACCESS_KEY_ID a
         * bucket's ACCESS_KEY_ID.
         */
        fun suits(name: String, c: References.Candidate): Int {
            val want = flat(name)
            if (want.isEmpty()) return 0
            val key = flat(c.key)
            if (key == want) return 10
            val scope = flat(c.scope)
            val asked = name.lowercase().split(between).filter { it.isNotEmpty() }
            val inKey = asked.count { it.length > 1 && it in key }
            val inScope = asked.count { it.length > 1 && scope != "shared" && it in scope }
            // One word in common ("URL") says little; together with the service, or all of them, it does.
            if (inKey + inScope >= asked.size) return 6
            if (inScope > 0) return 3 + inKey
            return if (name.uppercase().endsWith("_${c.key.uppercase()}")) 2 else 0
        }
    }
}

private fun flat(s: String): String = s.lowercase().filter { it in 'a'..'z' || it in '0'..'9' }

/** How alike two names are, 0 to 1: the share of letter pairs they have in common. */
fun alike(a: String, b: String): Double {
    val x = flat(a)
    val y = flat(b)
    if (x.isEmpty() || y.isEmpty()) return 0.0
    if (x == y) return 1.0
    val rest = y.zipWithNext().toMutableList()
    val total = x.length - 1 + rest.size
    val common = x.zipWithNext().count(rest::remove)
    return if (total > 0) 2.0 * common / total else 0.0
}
