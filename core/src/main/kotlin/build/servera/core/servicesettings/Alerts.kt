package build.servera.core.servicesettings

import build.servera.core.Format
import build.servera.core.Id
import build.servera.core.JSONValue
import build.servera.core.Time
import build.servera.core.service.has
import kotlinx.serialization.Serializable
import java.time.Instant
import kotlin.math.roundToInt

/** Something to be told about (GET /services/{id}/monitors). */
@Serializable
data class Alert(
    val id: Id, val metric: String, val comparison: String = "above", val threshold: Double = 0.0, val durationMinutes: Int = 5, val enabled: Boolean = true,
    val state: String? = null, val lastValue: Double? = null, val stateChangedAt: Time? = null, val name: String? = null,
) {
    val isOn: Boolean get() = enabled && state == "alerting"

    /** What it watches for: "CPU above 80%". The server names a monitor the same way (monitorName). */
    val watches: String get() {
        val n = SettingCheck.plain(threshold)
        val more = "${if (comparison == "below") "Fewer" else "More"} than $n"
        return when (metric) {
            "cpu_percent" -> "CPU $comparison $n%"
            "memory_mb" -> "Memory $comparison $n MB"
            "memory_percent" -> "Memory $comparison $n%"
            "restarts" -> "$more ${if (threshold == 1.0) "restart" else "restarts"}"
            "http_error_rate" -> "Failed requests $comparison $n%"
            "http_p95_ms" -> "Response time $comparison $n ms"
            "http_requests" -> "$more ${if (threshold == 1.0) "request" else "requests"} a minute"
            else -> "$metric $comparison $n"
        }
    }

    /** The name someone gave it; not one that only repeats what it watches for ("cpu_percent above 80"). */
    val givenName: String? get() = name?.takeIf { it.isNotEmpty() && it != watches && !has("""^[a-z0-9_]+ (above|below) [\d.e+-]+$""", it) }
    val title: String get() = givenName ?: watches

    /** For how long: "for 5 min", or "in 30 min" for what is counted over that time. */
    val span: String get() = "${if (Metric.isWindowed(metric)) "in" else "for"} ${Format.duration(durationMinutes * 60.0)}"

    /** What is wrong now, with what it watches where a name stands over it. */
    fun note(now: Instant = Instant.now()): String? = listOfNotNull(
        if (givenName == null) null else watches, if (isOn) lastValue?.let { "${Metric.words(metric, it)} now" } else null,
        if (isOn) stateChangedAt?.let { "began ${Format.ago(it, now)}" } else null,
    ).joinToString(" · ").ifEmpty { null }

    /** What makes another one like it. */
    val again: JSONValue get() = JSONValue.obj(
        "metric" to JSONValue.Str(metric), "comparison" to JSONValue.Str(comparison), "threshold" to JSONValue.Num(threshold),
        "durationMinutes" to JSONValue.number(durationMinutes), "enabled" to JSONValue.Bool(enabled),
    ).let { body -> givenName?.let { body.with("name", JSONValue.Str(it)) } ?: body }
}

/** What an alert can watch (monitorMetrics in internal/server/alerts.go), in the order it is offered. */
data class Metric(
    val key: String, val label: String, val unit: String? = null,
    /** What exactly is measured, where the label could mean two things. */
    val hint: String? = null,
    /** What someone who adds one most likely wants to hear about. */
    val usual: String, val usualComparison: String = "above", val most: Double? = null,
) {
    companion object {
        val all = listOf(
            Metric("cpu_percent", "CPU", "%", "Of one processor, all replicas together: two busy ones are 200%.", "80"),
            Metric("memory_percent", "Memory in %", "%", "Of its memory limit, or of the server’s memory without one.", "90", most = 100.0),
            Metric("memory_mb", "Memory in MB", "MB", "All replicas together.", ""),
            Metric("restarts", "Restarts", usual = "2"),
            Metric("http_error_rate", "Failed requests", "%", "Those answered with a 5xx status.", "5", most = 100.0),
            Metric("http_p95_ms", "Response time", "ms", "95 of 100 requests are answered faster.", "1000"),
            Metric("http_requests", "Requests a minute", hint = "On average.", usual = "1", usualComparison = "below"),
        )

        fun of(key: String): Metric? = all.firstOrNull { it.key == key }

        /** Measured over its minutes; anything else has to stay past the threshold all that time. */
        fun isWindowed(key: String): Boolean = key == "restarts" || key.startsWith("http_")

        /** What was measured, in its unit: "93%", "1.3 s". */
        fun words(key: String, value: Double): String = when (key) {
            "cpu_percent", "memory_percent", "http_error_rate" -> Format.percent(value)
            "memory_mb" -> Format.megabytes(value)
            "restarts" -> Format.plural(value.roundToInt(), "restart")
            "http_p95_ms" -> Format.latency(value)
            "http_requests" -> "${Format.count(value.roundToInt())} a minute"
            else -> SettingCheck.plain(value)
        }
    }
}

@Serializable
data class AlertList(
    val monitors: List<Alert> = emptyList(),
    /** What the server measures, by its name. */
    val metrics: JSONValue? = null,
    /** Whether anyone is told. A server that does not know yet says nothing. */
    val heard: Boolean? = null,
) {
    /** Whether the server measures it; one that does not say what it measures takes any. */
    fun has(key: String): Boolean = metrics == null || !metrics[key].isNull

    fun with(alert: Alert): AlertList = copy(monitors = if (monitors.any { it.id == alert.id }) monitors.map { if (it.id == alert.id) alert else it } else monitors + alert)
    fun without(alert: Alert): AlertList = copy(monitors = monitors.filter { it.id != alert.id })
}
