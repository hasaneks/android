package build.servera.core.service

import build.servera.core.Format
import build.servera.core.Id
import build.servera.core.Time
import kotlinx.serialization.Serializable

/** GET /services/{id}/cron-runs: how a job's last runs went, and when the next one is due (ADR 0055). */
@Serializable
data class CronRuns(val runs: List<CronRun> = emptyList(), val nextRunAt: Time? = null)

@Serializable
data class CronRun(
    val id: Id, val trigger: String = "", val triggeredBy: Id? = null, val triggeredByName: String? = null, val status: String = "", val detail: String? = null,
    val output: String? = null, val exitCode: Int? = null, val deploymentId: Id? = null, val startedAt: Time, val finishedAt: Time? = null,
) {
    /** How it went. */
    val title: String
        get() = when (status) {
            "running" -> "Running"
            "skipped" -> "Skipped"
            "stopped" -> "Stopped after $took"
            // Without an exit code it never ran to an end, and what the server knows says more than a time.
            "failed" -> if (exitCode == null) "Failed" else "Failed after $took"
            else -> "Finished in $took"
        }

    /** When it failed or did not start, why. */
    val note: String?
        get() = when (status) {
            "skipped" -> "The one before it was still running"
            "failed" -> if (exitCode == null) detail?.ifEmpty { null }?.let(::upper) else if (exitCode == 137) "It was killed, usually for lack of memory" else ownWords(detail) ?: "Exit code $exitCode"
            else -> null
        }

    /** What it printed, and whether that is only the end of it: from a line's beginning, or from within a long one. */
    val printed: Pair<String, Boolean> get() = output.orEmpty().let { it.removePrefix("…\n") to it.startsWith("…") }

    private val took get() = Format.duration(seconds(startedAt, finishedAt ?: startedAt))
}

/** What a program printed about its own end, when the server found it in its output. */
fun ownWords(detail: String?): String? = detail?.substringAfter(" it last printed: ", "")?.ifEmpty { null }
