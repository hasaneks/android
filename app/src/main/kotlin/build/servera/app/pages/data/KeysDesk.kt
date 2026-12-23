package build.servera.app.pages.data

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import build.servera.core.APIError
import build.servera.core.Format
import build.servera.core.Unread
import build.servera.core.data.DBRedisKey
import build.servera.core.data.DBRedisKeyDetail
import build.servera.core.data.DataRow
import build.servera.core.data.GridColumn
import build.servera.core.data.GridWidths
import build.servera.core.data.JSONText
import build.servera.core.data.KeyChange
import build.servera.core.data.KeyName
import build.servera.core.data.KeyWrite
import build.servera.core.data.TableEdits
import build.servera.core.data.address
import build.servera.core.data.inOrder
import build.servera.core.data.table
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant

/** The keys of a Redis or Valkey that were found, and the ones that were opened. */
@Stable
class KeysDesk(private val desk: DataDesk) {
    private var text by mutableStateOf("")
    /** What was typed into the field. */
    var typed: String
        get() = text
        set(value) { if (value != text) { text = value; ask() } }
    var keys by mutableStateOf<List<DBRedisKey>?>(null)
        private set
    var total by mutableStateOf(0L)
        private set
    var failure by mutableStateOf<String?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    /** The key that is open while the address names none. */
    var first by mutableStateOf<String?>(null)
        private set
    private var pattern by mutableStateOf("*")
    private var cursor by mutableStateOf("0")
    private var question = 0
    private var asking: Job? = null
    private val opened = HashMap<String, KeyDesk>()

    val more: Boolean get() = cursor != "0"

    /** "954 keys", or while there is more to look through "more than 300 keys". */
    val words: String? get() {
        val found = keys
        if (found == null || total <= 0) return null
        val n = if (pattern == "*") total else found.size.toLong()
        return (if (pattern != "*" && more) "more than " else "") + "${Format.count(n)} ${if (n == 1L) "key" else "keys"}"
    }

    private fun ask() {
        asking?.cancel()
        asking = desk.scope.launch {
            delay(250)
            if (KeyName.pattern(text) == pattern) return@launch
            pattern = KeyName.pattern(text)
            // What is typed next stops the waiting, not the reading: another question takes its place.
            desk.scope.launch { again() }
        }
    }

    /** Return may come before its answer: the first key is told once that is there. */
    suspend fun find(): String? {
        asking?.cancel()
        if (KeyName.pattern(text) != pattern) {
            pattern = KeyName.pattern(text)
            reload()
        }
        while (keys?.isEmpty() == true && more && failure == null) { if (busy) delay(50) else read(cursor) }
        return keys?.firstOrNull()?.address
    }

    /** The key after this one, or else the one before it. */
    fun beside(address: String): String? {
        val all = keys ?: return null
        val at = all.indexOfFirst { it.address == address }
        return if (at < 0) null else (all.getOrNull(at + 1) ?: all.getOrNull(at - 1))?.address
    }

    suspend fun reload() = desk.scope.launch { again() }.join()

    private suspend fun again() {
        if (desk.engine != "redis") return
        question += 1
        read("0")
        opened.values.filter { it.detail != null && it.draft == null }.map { desk.scope.launch { it.load() } }.joinAll()
    }

    fun readOn() { if (more && !busy) desk.scope.launch { read(cursor) } }

    /** SCAN, never KEYS, which would hold up everyone else; it answers in no order. */
    private suspend fun read(start: String) {
        val mine = question
        busy = true
        try {
            val page = desk.calls.keys(pattern, start)
            val known = if (start == "0") emptyList() else keys.orEmpty()
            val all = withContext(Dispatchers.Default) { (known + page.keys).inOrder() }
            if (mine != question) return
            keys = all
            total = page.total
            cursor = page.cursor
            failure = null
            if (first == null) first = all.firstOrNull()?.address
        } catch (e: CancellationException) { throw e } catch (e: Exception) { if (mine == question) failure = Unread.why(e) } finally { if (mine == question) busy = false }
    }

    fun key(address: String): KeyDesk = KeyName.hex(address).let { hex -> opened.getOrPut(hex) { KeyDesk(desk, address, hex) } }

    /** What is written goes on whether its page is still there or not; it is sent once. */
    private suspend fun send(write: KeyWrite) { desk.scope.async { runCatching { desk.calls.write(write) } }.await().getOrThrow() }

    /** The held changes to what one key holds: all of them, or none. */
    suspend fun write(id: String, held: TableEdits) {
        val type = id.substringBefore(' ')
        send(KeyWrite("edit", id.substringAfter(' '), type = type, changes = KeyChange.of(type, held)))
    }

    /** The key of these edits. */
    fun named(id: String): KeyDesk? = opened[id.substringAfterLast(' ')]

    suspend fun create(name: String, type: String, first: Map<String, String>, ttl: Long) {
        val write = KeyWrite("create", KeyName.hex(name), ttl = ttl)
        send(if (type == "string") write.copy(value = first["value"].orEmpty()) else write.copy(type = type, changes = KeyChange.of(type, TableEdits().edit { add(first) })))
        desk.scope.launch { again() }
    }

    suspend fun write(op: String, hex: String, value: String? = null, ttl: Long? = null) {
        send(KeyWrite(op, hex, value, ttl))
        if (op != "delete") return reload()
        keys = keys?.filter { it.hex != hex }
        total = maxOf(0, total - 1)
        opened -= hex
        if (first?.let(KeyName::hex) == hex) first = keys?.firstOrNull()?.address
        if (desk.last?.let(KeyName::hex) == hex) desk.last = null
    }
}

/** One key: what it holds, and what is being written over it. What was begun is still there after a look at another key. */
@Stable
class KeyDesk(val desk: DataDesk, val address: String, val hex: String) {
    private class Read(val detail: DBRedisKeyDetail, val look: List<GridColumn>, val rows: List<DataRow>, val goes: Instant?)
    private var read by mutableStateOf<Read?>(null)
    val detail: DBRedisKeyDetail? get() = read?.detail
    val look: List<GridColumn> get() = read?.look.orEmpty()
    /** What it holds, without the changes that wait. */
    val rows: List<DataRow> get() = read?.rows.orEmpty()
    /** When it goes; null when it stays, or for longer than calendars reach. */
    val goes: Instant? get() = read?.goes

    var gone by mutableStateOf(false)
        private set
    var failure by mutableStateOf<String?>(null)
        private set
    var draft by mutableStateOf<String?>(null)
    var reading by mutableStateOf<Int?>(null)
    val handle = GridHandle()

    /** The whole text of a value that is one. */
    val text: String? get() = detail?.takeIf { it.type == "string" && it.value?.kind == "text" }?.let { it.value?.text.orEmpty() }
    val written: String? get() = text?.let { JSONText.pretty(it) ?: it }

    /** Of JSON only the space may have changed: that is no change. */
    val changed: Boolean get() {
        val now = draft ?: return false
        val was = text ?: return false
        return now != written && !(JSONText.parse(was) != null && JSONText.same(now, was))
    }

    suspend fun load() = desk.scope.launch {
        try {
            val next = desk.calls.key(hex)
            val (look, rows) = withContext(Dispatchers.Default) { next.table }
            read = Read(next, look, rows, if (next.ttl < 0 || next.ttl > 100_000_000_000_000) null else Instant.now().plusMillis(next.ttl))
            gone = false
            failure = null
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            gone = (e as? APIError)?.status == 404
            failure = Unread.why(e)
        }
    }.join()

    /** Another page does not stop it half way: what is written would still stand there as a draft. */
    suspend fun save() = desk.scope.async { runCatching {
        val typed = draft
        val was = text
        if (typed != null && was != null) {
            if (changed) desk.keys.write("set", hex, value = JSONText.rewrite(was, typed))
            load()
            draft = null
        }
    } }.await().getOrThrow()

    fun lost(new: Int) {
        handle.lost(new)
        reading = reading?.let { GridWidths.after(new, it) }
    }
}
