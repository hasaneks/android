package build.servera.core.folder

import java.util.UUID

/** What Deploy sends of a planned folder: every value that was given, and by name what stays empty on purpose (web/src/features/add/drop/values.ts). */
data class FolderAnswers(
    val values: Map<String, String> = emptyMap(),
    /** By kind: a new one, or the id of one the project has. */
    val databases: Map<String, String> = emptyMap(),
    /** Start commands by app. */
    val start: Map<String, String> = emptyMap(),
    val without: List<String> = emptyList(),
    /** A new version of what is there. */
    val update: Boolean = false,
)

/** The questions of a planned folder, with what its own .env files say. */
class FolderQuestions(val planned: PlannedFolder, private val env: FolderValues, val update: Boolean) {
    /** Where one of the folder's databases is. */
    sealed interface At {
        data object New : At
        data object Own : At
        data class Service(val id: UUID) : At
    }
    data class Where(val kind: At, val name: String)
    /** `among`: the first is where it is unless somebody chooses. */
    data class Choice(val id: String, val name: String, val among: List<Where>)

    /** What only a person knows, in the order the folder names it. */
    val needed = ArrayList<FolderPlan.Variable>()
    /** What was found in the folder's own .env. */
    val own = ArrayList<FolderPlan.Variable>()
    /** What the app starts without. */
    val optional = ArrayList<FolderPlan.Variable>()

    init {
        for (v in planned.plan.variables) {
            // Of a new version only what is new since.
            if (update && planned.update?.ask?.contains(v.name) != true) continue
            // These follow the database that is chosen.
            if (v.from == "database" || v.from == "secret") continue
            if (v.own == true && value(v) != null) own += v
            else if (v.from != "person") continue
            else if (v.optional == true) optional += v
            else needed += v
        }
    }

    /** The value a variable has in the folder's own .env: the app's folder first, then the ones around it. */
    fun value(v: FolderPlan.Variable): String? {
        for (name in v.apps.ifEmpty { listOf(null) }) {
            var dir = planned.plan.apps.firstOrNull { it.name == name }?.dir.orEmpty()
            while (true) {
                env[dir]?.get(v.name)?.takeIf { it.isNotEmpty() }?.let { return it }
                if (dir.isEmpty()) break
                dir = dir.substringBeforeLast('/', "")
            }
        }
        return null
    }

    /** The apps whose start command nobody knows. */
    val starts: List<FolderPlan.App> get() = planned.plan.apps.filter { it.askStart == true && !(update && planned.update?.services?.containsKey(it.name) == true) }

    val databases: List<Choice> = planned.plan.databases.map { database ->
        val own = if (database.elsewhere == true) planned.plan.variables.filter { it.of == database.name && it.from == "database" && it.own == true }.firstNotNullOfOrNull(::value) else null
        Choice(database.kind, database.name, listOfNotNull(own?.let { Where(At.Own, host(it)) }, Where(At.New, "A new ${database.name}"))
            + planned.databases.filter { it.kind == database.kind }.map { Where(At.Service(it.serviceId), it.name) })
    }

    fun answers(values: Map<String, String>, start: Map<String, String>, databases: Map<String, At>): FolderAnswers {
        val given = LinkedHashMap<String, String>()
        for (v in own) value(v)?.let { given[v.name] = it }
        for ((name, value) in values) if (value.isBlank()) given.remove(name) else given[name] = value
        val places = LinkedHashMap<String, String>()
        if (!update) for (database in this.databases) when (val at = databases[database.id] ?: database.among[0].kind) {
            At.New -> places[database.id] = "new"
            is At.Service -> places[database.id] = "${at.id}"
            // With it go the secrets that what is in it was written with.
            At.Own -> for (v in planned.plan.variables) if (v.of == database.name && v.own == true) given[v.name] = value(v).orEmpty()
        }
        return FolderAnswers(given, places, start, (needed + own).map { it.name }.filter { given[it].isNullOrBlank() }, update)
    }

    /** The files with secrets that did not go along. The .env is named where its values are. */
    fun secrets(left: List<PackedFolder.Left>): List<String> =
        (left.filter { it.why == FolderWhy.Secret }.map { it.path } + planned.plan.left.filter { it.why == "secret" }.mapNotNull { it.path })
            .filter { it.isNotEmpty() && !(own.isNotEmpty() && FolderRules.base(it).lowercase().startsWith(".env")) }.distinct()

    companion object {
        private val server = Regex("""^(?i:[a-z][a-z0-9+.-]*)://(?:[^/@\s]*@)?([^/:?#\s]+)""")
        /** The server a database's address names; what is not an address is only called by where it is from. */
        private fun host(address: String) = server.find(address)?.groupValues?.get(1) ?: "The one in your .env"

        /** What the main button says while values are missing: it goes on without them. */
        fun deploys(missing: Int, of: Int): String = when (missing) {
            0 -> "Deploy"
            1 -> "Deploy Without It"
            of -> "Deploy Without Them"
            else -> "Deploy Without $missing of Them"
        }

        /** Several lines pasted into a value: a whole .env fills all it names, anything else is this one's. None for a single line. */
        fun pasted(text: String, into: String, known: List<String>): Map<String, String>? {
            val whole = text.trim()
            if (whole.none { it == '\n' || it == '\r' }) return null
            return FolderEnv.read(text).filter { it.first in known }.toMap().ifEmpty { mapOf(into to whole) }
        }

        private val broken = Regex("""\s*\\?\R\s*""")
        /** A command is one line, however it was broken. */
        fun oneLine(text: String): String = text.replace(broken, " ").trim()

        private val sentence = Regex("""^\p{L}+(?:[\s,]|:\s)""")
        /** A comment begins like a sentence; an example value stays as it is written. */
        fun hint(text: String): String = if (sentence.containsMatchIn(text)) text.replaceFirstChar { it.uppercase() } else text
    }
}
