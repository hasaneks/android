package build.servera.app.pages.data

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import build.servera.app.model.Store
import build.servera.app.pages.code.CodeHandle
import build.servera.core.Json
import build.servera.core.attempt
import build.servera.core.code.CodeGrammar
import build.servera.core.code.Syntax
import build.servera.core.data.QueryAnswer
import build.servera.core.data.Refused
import build.servera.core.data.withoutPublic
import build.servera.core.said
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer

/** What was asked in Query, what it answered, and what was asked before. */
@Stable
class QueryDesk(private val desk: DataDesk, environment: String) {
    /** Null until something was typed, chosen or asked for. */
    private var text by mutableStateOf<String?>(null)
    /** Only what is selected runs. */
    var selecting by mutableStateOf(false)
    var write by mutableStateOf(false)
    var running by mutableStateOf(false)
        private set
    var answer by mutableStateOf<QueryAnswer?>(null)
        private set
    private var took by mutableDoubleStateOf(0.0)
    var problem by mutableStateOf<Refused?>(null)
        private set
    /** Another run starts at the top again. */
    var run by mutableIntStateOf(0)
        private set
    var databases by mutableStateOf(emptyList<String>())
        private set
    /** The row or document of the answer that is open. */
    var reading by mutableStateOf<Int?>(null)
    var handle = GridHandle()
        private set
    val editor = CodeHandle()

    private val asked = "servera.query.${desk.key}"
    private val named = "servera.query-db.${desk.key}"
    private val strings = ListSerializer(String.serializer())
    var history by mutableStateOf(Store.settings.getString(asked, null)?.let { try { Json.api.decodeFromString(strings, it) } catch (_: SerializationException) { null } }.orEmpty())
        private set
    private var chosen by mutableStateOf(Store.settings.getString(named, null))

    /** What the editor holds: what was typed, else what was asked last, else a first question. */
    var shown: String
        get() = text ?: history.firstOrNull() ?: desk.last?.takeIf { desk.sql }?.let { "select * from ${it.withoutPublic} limit 100" }.orEmpty()
        set(value) { text = value; problem = null }

    val hint: String get() = when (desk.engine) {
        "mongo" -> "db.users.find({ active: true })"
        "redis" -> "HGETALL user:1"
        else -> "select * from users limit 100"
    }

    /** The same, for what is only read. */
    val lang: Syntax.Lang get() = if (desk.engine == "mongo") Syntax.Lang.Mongo else if (desk.engine == "redis") Syntax.Lang.Shell else Syntax.Lang.Sql
    val grammar: CodeGrammar get() = if (desk.engine == "mongo") CodeGrammar.Shell else if (desk.engine == "redis") CodeGrammar.Redis else CodeGrammar.Sql

    /** The MongoDB database it runs on: the one chosen here, else the one that was browsed last. */
    val database: String? get() = if (desk.engine != "mongo") null
    else listOfNotNull(chosen, desk.last?.substringBefore('.')).firstOrNull { it in databases } ?: databases.firstOrNull() ?: "test"

    fun choose(database: String) {
        chosen = database
        Store.settings.edit { putString(named, database) }
    }

    suspend fun loadDatabases() { if (desk.engine == "mongo") attempt { desk.calls.databases() }?.let { databases = it } }

    fun take(next: String, run: Boolean) {
        shown = next
        if (run) submit(all = true)
    }

    fun submit(all: Boolean = false) {
        val source = shown
        val part = if (all) null else editor.selection
        val asks = (part ?: source).trim()
        if (running || asks.isEmpty()) return
        val writes = write
        running = true
        desk.scope.launch {
            try {
                // Asked before the databases are known, it would run on an empty one.
                if (databases.isEmpty()) loadDatabases()
                val began = System.nanoTime()
                val said = desk.calls.query(asks, writes, database)
                took = (System.nanoTime() - began) / 1e6
                answer = withContext(Dispatchers.Default) { QueryAnswer.read(said, asks) }
                handle = GridHandle()
                problem = null
                run += 1
                reading = null
                history = (listOf(asks) + history.filter { it != asks }).take(MOST)
                Store.settings.edit { putString(asked, Json.api.encodeToString(strings, history)) }
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                val refused = Refused.of(e.said, asks)
                // The server reads it without the space around it: places are counted from its first letter.
                val from = source.indexOf(asks)
                problem = refused.copy(said = refused.said.copy(at = refused.said.at?.takeIf { from >= 0 }?.let { it.first + from..it.last + from }))
                answer = null
                return@launch
            } finally { running = false }
            if (writes) { desk.changed(); desk.keys.reload() }
        }
    }

    /** "first 1,000 rows · 12 ms", "3 rows changed · 12 ms" */
    val words: String get() = answer?.words(took).orEmpty()

    private companion object { const val MOST = 50 }
}
