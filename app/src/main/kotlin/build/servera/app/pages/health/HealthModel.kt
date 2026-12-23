package build.servera.app.pages.health

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import build.servera.core.APIClient
import build.servera.core.APIError
import build.servera.core.CanvasService
import build.servera.core.Unread
import build.servera.core.health.ActivityReads
import build.servera.core.health.Happening
import build.servera.core.health.HealthAnswer
import build.servera.core.health.HealthAsk
import build.servera.core.health.HealthBlock
import build.servera.core.health.HealthReads
import build.servera.core.health.HealthTrouble
import build.servera.core.health.fresh
import build.servera.design.Toasts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.util.UUID

/** How an environment does over time: what stands on Health, and what it shows, kept current for as long as someone looks. */
@Stable
class HealthModel(client: APIClient, project: UUID, environment: Map<String, String>) {
    /** An answer, and the range it is of; while another is read it stays, pale. */
    class Shown(val answer: HealthAnswer, val hours: Int)

    private val reads = HealthReads(client, project, environment)
    val shown = mutableStateMapOf<HealthAsk, Shown>()
    /** What could not be read, and why. */
    val unread = mutableStateMapOf<HealthAsk, String>()
    var trouble by mutableStateOf(HealthTrouble())
        private set
    /** Everything has been answered once, or waited for long enough: it comes in one piece. */
    var ready by mutableStateOf(false)
        private set
    /** Trouble stands above the charts and would push them down, so it is waited for longer than they are. */
    private var troubleSettled = false
    private var late = false

    companion object { val ranges = listOf(1 to "Last hour", 6 to "Last 6 hours", 24 to "Last 24 hours", 168 to "Last 7 days") }

    suspend fun run(asks: Set<HealthAsk>, hours: Int, services: List<UUID>, domains: Boolean) {
        while (true) {
            coroutineScope {
                val patience = launch {
                    delay(600)
                    late = true
                    if (troubleSettled) ready = true
                    delay(3400)
                    ready = true
                }
                coroutineScope {
                    launch { readTrouble(hours, services, domains) }
                    for (ask in asks) launch { read(ask, hours) }
                }
                patience.cancel()
            }
            ready = true
            // Where a step is an hour, a minute more or less is not seen.
            delay(if (hours > 24) 60_000 else 15_000)
        }
    }

    /** None of the charts could be read: that is said once. */
    fun whyUnread(asks: List<HealthAsk>): String? {
        val charts = asks.filterIsInstance<HealthAsk.Series>()
        return if (charts.all { unread[it] != null && shown[it] == null }) charts.firstOrNull()?.let { unread[it] } else null
    }

    suspend fun again(asks: List<HealthAsk>, hours: Int) = coroutineScope { for (ask in asks) launch { read(ask, hours) } }

    /** Reads one of them again. */
    suspend fun read(ask: HealthAsk, hours: Int) {
        try {
            shown[ask] = Shown(reads.answer(ask, hours), hours)
            unread -= ask
        } catch (e: CancellationException) { throw e } catch (e: Exception) { if (shown[ask] == null) unread[ask] = Unread.why(e) }
    }

    suspend fun readTrouble(hours: Int, services: List<UUID>, domains: Boolean) {
        trouble = reads.trouble(hours, services, domains)
        troubleSettled = true
        if (late) ready = true
    }
}

/**
 * What someone arranged on Health, saved for the environment. Every change shows at once and is saved as it is
 * made; one that cannot be saved goes back. `scope` outlives the page, so that leaving it loses no change.
 */
@Stable
class HealthBoard(client: APIClient, project: UUID, environment: Map<String, String>, private val scope: CoroutineScope, private val toasts: Toasts) {
    private val reads = HealthReads(client, project, environment)
    private var saved by mutableStateOf<List<HealthBlock>?>(null)
    /** Why it could not be read. */
    var failure by mutableStateOf<String?>(null)
        private set
    /** Whether anything here can be asked for over the web. */
    var domains by mutableStateOf(false)
    private var work: Job? = null
    private var changes = 0
    /** The messages that offer to put one back. */
    private val offers = ArrayList<Toasts.Note>()

    /** What stands there: the arranged blocks, or the ones Health draws by itself. */
    val blocks: List<HealthBlock>? get() = saved?.let { if (HealthBlock.drawsItself(it)) HealthBlock.standard(domains) else it }
    val isArranged: Boolean get() = saved?.let { !HealthBlock.drawsItself(it) } ?: false

    suspend fun load() {
        try {
            val turn = changes
            val fresh = reads.board()
            if (turn != changes) return
            saved = fresh
            failure = null
        } catch (e: CancellationException) { throw e } catch (e: Exception) { if (saved == null) failure = Unread.why(e) }
    }

    fun change(next: (List<HealthBlock>) -> List<HealthBlock>) = put(next(blocks.orEmpty()))

    /** `offer`: the message that offers to take it back. */
    private fun put(blocks: List<HealthBlock>, offer: () -> Toasts.Note? = { null }) {
        val before = saved
        saved = blocks
        val turn = ++changes
        val earlier = work
        // One after the other, so that the last one made is the one that stays.
        work = scope.launch {
            earlier?.join()
            try { reads.save(blocks) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                // It is undone already.
                offer()?.let(toasts::remove)
                toasts.fail(e)
                if (turn == changes) { saved = before; load() }
            }
        }
    }

    fun add(kind: String): String {
        val block = blocks.orEmpty().fresh(kind)
        change { it + block }
        return block.id
    }

    fun remove(block: HealthBlock) {
        val before = saved.orEmpty()
        val at = blocks.orEmpty().indexOfFirst { it.id == block.id }.coerceAtLeast(0)
        var note: Toasts.Note? = null
        put(blocks.orEmpty().filter { it.id != block.id }) { note }
        val turn = changes
        note = toasts.show("${block.shownTitle} removed", action = "Put Back") {
            // Everything as it was, or only this one when more was changed since.
            if (changes == turn) put(before) else change { all -> all.toMutableList().apply { add(minOf(at, size), block) } }
        }.also(offers::add)
    }

    fun reset() {
        val before = saved.orEmpty()
        var note: Toasts.Note? = null
        put(emptyList()) { note }
        // They are all back: one more would stand there twice.
        offers.forEach(toasts::remove)
        offers.clear()
        note = toasts.show("Default charts are back", action = "Put Back") { put(before) }
    }
}

/** What happened in the environment, page by page. */
@Stable
class HealthActivity(client: APIClient, project: UUID, environment: Map<String, String>) {
    private val reads = ActivityReads(client, project, environment)
    var all by mutableStateOf<List<Happening>?>(null)
        private set
    /** Why it could not be read. */
    var failure by mutableStateOf<String?>(null)
        private set
    var more by mutableStateOf(false)
        private set
    var reading by mutableStateOf(false)
        private set
    private var oldest: Instant? = null
    /** The installation has no list of its own yet. */
    private var isOld = false

    /** Reads the newest again, keeping the older pages that were asked for. */
    suspend fun load(services: List<CanvasService>) {
        try {
            val page = try { if (isOld) reads.old(services) else reads.page(null, services) } catch (e: APIError) {
                if (e.status != 404 || isOld) throw e
                isOld = true
                reads.old(services)
            }
            val end = page.all.lastOrNull()?.at
            val kept = if (end == null || isOld) emptyList() else all.orEmpty().filter { it.at < end }
            all = page.all + kept
            if (kept.isEmpty()) { oldest = page.oldest; more = page.more }
            failure = null
        } catch (e: CancellationException) { throw e } catch (e: Exception) { if (all == null) failure = Unread.why(e) }
    }

    suspend fun older(services: List<CanvasService>) {
        val before = oldest
        if (!more || reading || before == null) return
        reading = true
        try {
            val page = reads.page(before, services)
            val known = all.orEmpty().mapTo(HashSet()) { it.id }
            all = all.orEmpty() + page.all.filter { it.id !in known }
            oldest = page.oldest
            more = page.more
        } catch (e: CancellationException) { throw e } catch (_: Exception) { // Pressing it again asks again.
        } finally { reading = false }
    }
}
