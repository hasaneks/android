package build.servera.app.pages.logs

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import build.servera.app.model.Store
import build.servera.core.APIError
import build.servera.core.Unread
import build.servera.core.logs.LogLine
import build.servera.core.logs.LogPage
import build.servera.core.logs.LogQuery
import build.servera.core.logs.LogRecord
import build.servera.core.logs.LogSource
import build.servera.core.logs.LogSpan
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import java.time.Instant

/**
 * The lines of one search: the newest first, older and newer ones as the reader comes to them, and new ones as
 * they are written. A span someone chose is kept to; without one it grows as the reader goes back.
 */
@Stable
class LogFeed(
    val source: LogSource, val q: String = "",
    /** The span that was chosen, and the line to begin at instead of the newest. */
    private val asked: LogSpan? = null, private val at: Long? = null,
) {
    sealed interface Status {
        data object Loading : Status
        data object Ready : Status
        data class Failed(val message: String, val unreadable: Boolean) : Status
    }

    val words = LogQuery.words(q)
    var status by mutableStateOf<Status>(Status.Loading)
        private set
    var records by mutableStateOf(emptyList<LogRecord>())
        private set
    /** The same lines as they are read. */
    var lines by mutableStateOf(emptyList<LogLine>())
        private set
    /** The span the lines are from. */
    var span by mutableStateOf(asked ?: LogSpan(BACK[0]))
        private set
    /** There is more before the first line, and after the last. */
    var hasOlder by mutableStateOf(false)
        private set
    var hasNewer by mutableStateOf(false)
        private set
    /** The server has stopped answering; the feed goes on asking. */
    var lost by mutableStateOf(false)
        private set
    /** The line that is, or comes just before, the one it began at. */
    var start by mutableStateOf<Long?>(null)
        private set

    /** Whatever was asked in an earlier turn no longer matters. */
    private var turn = 0
    private var askingOlder = false
    private var askingNewer = false
    private var away = false
    private var gathered = 0
    private var silent = 0
    /** How far it has looked by itself, and before which moment. */
    private var reach = 0
    private var chosen = asked != null
    private var centre: Instant? = null

    private companion object {
        /** How far a feed looks back by itself: a busy place shows its last hour, a quiet one its week, or its month where the installation keeps one. */
        val BACK = listOf("1h", "24h", "168h", "720h")
        /** With fewer lines than this it looks further. */
        const val ENOUGH = 40
        /** Looking further may take this long; then what there is shows, and the rest is added above it. */
        const val PATIENCE = 400L
        const val CATCH_UP = 500
        const val EVERY = 2000L
        /** Lines kept while following: above the first number the oldest are let go, down to the second. */
        const val MANY = 6000
        const val KEEP = 5000
        /** Lines that may gather below someone who reads further up; then the feed waits for them. */
        const val AHEAD = 2000
    }

    /** Reads for as long as someone shows it. */
    suspend fun run() {
        if (status != Status.Ready) begin()
        while (true) {
            delay(EVERY)
            if (status != Status.Ready || span.until != null) continue
            if (away && gathered >= AHEAD && !hasNewer) hasNewer = true
            if (!(away && hasNewer)) follow()
        }
    }

    suspend fun retry() = begin()

    /** Whether someone reads further up: nothing they read is taken away then. */
    fun reading(away: Boolean) {
        if (away != this.away) gathered = 0
        this.away = away
    }

    suspend fun older() {
        val first = records.firstOrNull()
        if (!hasOlder || askingOlder || first == null) return
        askingOlder = true
        val turn = turn
        try {
            val before = first.cursor()
            var reach = reach
            var page = source.page(q, span, before = before)
            // Nothing left in this span: one that holds an older line, if there is one.
            while (turn == this.turn && page.lines.isEmpty() && !page.more && canWiden(reach)) {
                reach++
                page = source.page(q, reaching(reach), before = before)
            }
            if (turn != this.turn) return
            if (page.lines.isEmpty()) { hasOlder = page.more; return }
            this.reach = reach
            span = reaching(reach)
            records = page.lines + records
            lines = page.lines.map { it.line } + lines
            hasOlder = page.more || canWiden(reach)
        } catch (e: CancellationException) { throw e
        } catch (_: Exception) { // The next scroll asks again.
        } finally { if (turn == this.turn) askingOlder = false }
    }

    suspend fun newer() { if (hasNewer) follow() }

    /** Leaves what is on display for the end of the span. */
    suspend fun newest() = begin(atEnd = true)

    private fun canWiden(reach: Int) = !chosen && reach < BACK.size - 1

    private fun reaching(reach: Int): LogSpan {
        if (chosen && asked != null) return asked
        val centre = centre ?: return LogSpan(BACK[reach])
        val from = centre.epochSecond - (LogSpan(BACK[reach]).back ?: 0)
        return LogSpan(LogSpan.text(Instant.ofEpochSecond(Math.floorDiv(from, 60L) * 60)))
    }

    private class Found(val reach: Int, val span: LogSpan, val records: List<LogRecord>, val older: Boolean, val newer: Boolean, val start: Long?)

    /** The first lines of a span: its newest, or the ones on both sides of the line it begins at. */
    private suspend fun first(reach: Int, line: LogRecord?): Found = coroutineScope {
        val span = reaching(reach)
        if (line == null) return@coroutineScope source.page(q, span).let { Found(reach, span, it.lines, it.more, false, null) }
        val before = async { source.page(q, span, before = line.cursor(1)) }
        val after = async { source.page(q, span, after = line.cursor()) }
        val (page, rest) = before.await() to after.await()
        Found(reach, span, page.lines + rest.lines, page.more, rest.more, (page.lines.lastOrNull() ?: rest.lines.firstOrNull())?.id)
    }

    private fun show(f: Found, reach: Int = f.reach) {
        this.reach = reach
        silent = 0
        span = if (f.records.isEmpty()) reaching(reach) else f.span
        records = f.records
        lines = f.records.map { it.line }
        hasOlder = f.older || f.records.isNotEmpty() && canWiden(reach)
        hasNewer = f.newer
        start = f.start
        lost = false
        status = Status.Ready
    }

    private suspend fun begin(atEnd: Boolean = false) {
        val turn = ++turn
        askingOlder = false
        askingNewer = false
        gathered = 0
        if (status != Status.Ready) status = Status.Loading
        try {
            val line = if (at != null && !atEnd) source.around(at, 1)?.firstOrNull { it.id == at } else null
            centre = line?.at
            chosen = asked != null && (line == null || asked.covers(line.at))
            var found = first(0, line)
            var reach = 0
            var looked = 0
            while (turn == this.turn && found.records.size < ENOUGH && !found.older && !found.newer && canWiden(reach)) {
                reach++
                val more = supervisorScope {
                    val further = async { first(reach, line) }
                    val patience = launch {
                        delay(PATIENCE)
                        if (found.records.isEmpty() || turn != this@LogFeed.turn) return@launch
                        askingOlder = true
                        show(found, looked)
                    }
                    try { further.await() } catch (e: CancellationException) { throw e } catch (e: Exception) { if (found.records.isEmpty()) throw e; null } finally { patience.cancel() }
                } ?: break
                looked = reach
                // The span it is called by is the shortest that holds all of them.
                if (more.records.size > found.records.size) found = more
            }
            if (turn == this.turn) show(found, looked)
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) {
            if (turn == this.turn) status = Status.Failed(Unread.why(e), e is APIError && e.status in 400..499 && q.isNotEmpty())
        } finally { if (turn == this.turn) askingOlder = false }
    }

    /** What comes after the last line: further down in the span, or written since. */
    private suspend fun follow() {
        if (askingNewer) return
        askingNewer = true
        val turn = turn
        val last = records.lastOrNull()
        var behind = false
        try {
            val page: LogPage = if (last != null) source.page(q, span, after = last.cursor(), limit = CATCH_UP) else source.page(q, span)
            if (turn != this.turn) return
            silent = 0
            // Too much was written meanwhile to read all of it: go on from the end.
            if (last != null && page.more && !away && !hasNewer) { behind = true; return }
            lost = false
            if (page.lines.isNotEmpty()) {
                if (away) gathered += page.lines.size
                val drops = !away && records.size + page.lines.size > MANY
                val read = page.lines.map { it.line }
                records = if (drops) (records + page.lines).takeLast(KEEP) else records + page.lines
                lines = if (drops) (lines + read).takeLast(KEEP) else lines + read
                if (drops) hasOlder = true
                if (last == null) { reach = 0; span = reaching(0); hasOlder = page.more || canWiden(0) }
            }
            if (last != null) hasNewer = page.more
        } catch (e: CancellationException) { throw e
        } catch (_: Exception) {
            // One answer may go missing without a word about it.
            if (turn == this.turn && ++silent > 1) lost = true
        } finally {
            if (turn == this.turn) askingNewer = false
            if (behind) begin(atEnd = true)
        }
    }
}

/** What someone wants to see of a line, kept on this device: a project's lines and one service's own are looked at differently. */
@Stable
object LogLook {
    class Kept(private val name: String, usual: Boolean) {
        private var now by mutableStateOf(Store.settings.getBoolean("logs.$name", usual))
        var on: Boolean
            get() = now
            set(value) { now = value; Store.settings.edit().putBoolean("logs.$name", value).apply() }
    }

    val wraps = Kept("wraps", true)
    val fields = Kept("fields", true)
    /** Which service, among a project's lines. */
    val service = Kept("service", true)
    /** Which replica: among a project's lines, and among one service's. */
    val replica = Kept("replica", false)
    val ownReplica = Kept("ownReplica", true)
}
