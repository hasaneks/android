package build.servera.core.logs

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** How lines are written down. */
enum class LogFormat(val label: String, val ending: String) {
    Text("Text", "log"), JSON("JSON", "jsonl"), CSV("CSV", "csv");

    fun written(lines: List<LogRecord>): String = when (this) {
        JSON -> lines.joinToString("\n") { it.json().json }
        CSV -> (listOf("timestamp,service,level,message,attributes,deployment,replica") + lines.map { l ->
            listOf(l.ts, l.serviceName, l.level, l.message, fields(l), l.deployment, l.replica).joinToString(",", transform = ::cell)
        }).joinToString("\n")
        Text -> lines.joinToString("\n") { l -> "${l.ts} ${l.serviceName} [${l.level}] ${LogText.plain(l.message)}${fields(l).let { if (it.isEmpty()) "" else " $it" }}" }
    }

    companion object {
        /** The most lines one file holds. */
        const val MOST = 50_000

        private fun fields(l: LogRecord) = if (l.attributes.isEmpty()) "" else WrittenJSON.Object(l.attributes).json
        private fun cell(s: String) = if (s.any { it in "\",\r\n" }) "\"${s.replace("\"", "\"\"")}\"" else s

        /** "storefront-production-2026-12-22-14-02.log" */
        fun file(name: String, ending: String, now: Instant = Instant.now()): String =
            "$name-${DateTimeFormatter.ofPattern("yyyy-MM-dd-HH-mm").format(now.atZone(ZoneId.systemDefault()))}.$ending"
    }
}
