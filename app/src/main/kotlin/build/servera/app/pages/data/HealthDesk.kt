package build.servera.app.pages.data

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import build.servera.core.Unread
import build.servera.core.data.DBActionResult
import build.servera.core.data.DBHealth
import build.servera.core.data.DataPlace
import build.servera.core.data.DataSort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async

/** The health of a database, read again while its page shows, and the lists that open out of it. */
@Stable
class HealthDesk(private val desk: DataDesk) {
    var health by mutableStateOf<DBHealth?>(null)
        private set
    var failure by mutableStateOf<String?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var sort by mutableStateOf(emptyMap<DataPlace.Listing, DataSort>())
    var reading by mutableStateOf<Int?>(null)
    val handle = GridHandle()

    suspend fun load(asked: Boolean = false) {
        if (asked) busy = true
        try {
            health = desk.calls.health()
            failure = null
        } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = Unread.why(e) } finally { busy = false }
    }

    /** It goes on whether its page is still there or not; it is sent once. */
    suspend fun act(action: String, table: String? = null): DBActionResult = desk.scope.async { runCatching { desk.calls.act(action, table).also { load() } } }.await().getOrThrow()

    suspend fun drop(index: DBHealth.Index) = desk.scope.async { runCatching { desk.calls.query(index.drop, write = true); load() } }.await().getOrThrow()
}
