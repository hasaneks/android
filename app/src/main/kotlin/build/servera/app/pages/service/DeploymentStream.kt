package build.servera.app.pages.service

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import build.servera.core.APIClient
import build.servera.core.APIError
import build.servera.core.Deployment
import build.servera.core.DeploymentLogLine
import build.servera.core.Json
import build.servera.core.attempt
import build.servera.core.logs.LogLine
import build.servera.core.words
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

private val mark = Regex("^(▸|✖|✔) ")
private val pipe = Regex("^ {2}│ ")

/** Without the marks the server sets for a terminal: the log has its own. */
private val DeploymentLogLine.shown: LogLine get() {
    val wrong = level == "error" || line.startsWith("✖")
    // Servera's own lines stand out from what the build and the app print under them.
    return LogLine(seq.toLong(), ts, line.replace(mark, "").replace(pipe, "  "), if (wrong) "error" else null, under = !wrong && line.firstOrNull()?.isWhitespace() == true)
}

/** A deployment as it goes: what it is, and its lines as they are written. */
@Stable
class DeploymentStream(private val client: APIClient, private val id: UUID) {
    var deployment by mutableStateOf<Deployment?>(null)
        private set
    var lines by mutableStateOf(emptyList<DeploymentLogLine>())
        private set
    /** The same lines as the log shows them. */
    var shown by mutableStateOf(emptyList<LogLine>())
        private set
    var ended by mutableStateOf(false)
        private set
    var failure by mutableStateOf<String?>(null)
        private set
    /** It is not there, or not any more. */
    var missing by mutableStateOf(false)
        private set

    /** How often it was asked for again: whoever follows it begins anew. */
    var tries by mutableIntStateOf(0)
        private set
    fun again() { tries++ }

    /** Follows it until it is over. For the page that shows it, never as work of its own, which would go on after it. */
    suspend fun open() {
        ended = false
        failure = null
        missing = false
        refresh()
        while (!ended && !missing) {
            var last = lines.lastOrNull()?.seq ?: -1
            try {
                client.events("/deployments/$id/logs", if (last >= 0) mapOf("after" to last.toString()) else emptyMap()).collect { event ->
                    when (event.name) {
                        "logs" -> {
                            val read = withContext(Dispatchers.Default) { attempt { Json.api.decodeFromString<List<DeploymentLogLine>>(event.data) }.orEmpty().filter { it.seq > last }.let { it to it.map { line -> line.shown } } }
                            // Another reading of the same log may have brought some of them meanwhile.
                            val known = lines.lastOrNull()?.seq ?: -1
                            val from = read.first.indexOfFirst { it.seq > known }
                            if (from >= 0) { last = read.first.last().seq; lines = lines + read.first.drop(from); shown = shown + read.second.drop(from) }
                        }
                        "deployment" -> attempt { Json.api.decodeFromString<Deployment>(event.data) }?.let(::take)
                        "end" -> ended = true
                    }
                }
                if (deployment?.inProgress == false) ended = true
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                if (deployment == null || lines.isEmpty() && deployment?.inProgress == false) { failure = e.words; return }
            }
            if (!ended) { delay(1500); refresh() }
        }
    }

    /** The answer has its containers beside it. */
    @Serializable private class Told(val deployment: Deployment)

    suspend fun refresh() {
        try { take(client.get<Told>("/deployments/$id").deployment)
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            if (e is APIError && e.status == 404) missing = true else if (deployment == null) failure = e.words
        }
    }

    /** The newest word on it counts, whichever way it came, and that it is over counts always. */
    private fun take(new: Deployment) {
        val mine = deployment
        val before = mine?.updatedAt
        val after = new.updatedAt
        if (mine != null && (new.inProgress || !mine.inProgress) && before != null && after != null && after < before) return
        // That its log could not be read stays true.
        if (mine == null) failure = null
        // What it changed is not told along with its log.
        deployment = if (new.changes == null) new.copy(changes = mine?.changes) else new
    }
}
