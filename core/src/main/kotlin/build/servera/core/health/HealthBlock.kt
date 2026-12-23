package build.servera.core.health

import build.servera.core.JSONValue
import build.servera.core.charts.ChartUnit

/** What a chart on Health measures. */
enum class HealthMetric(
    val label: String, val unit: ChartUnit,
    /** What its name leaves open, quieter beside it. */
    val aside: String? = null,
    /** Counted over each step rather than measured in it. */
    val isSummed: Boolean = false,
    /** Measured where requests come in: a service without a domain has none of it, and a day is kept. */
    val isHTTP: Boolean = false,
) {
    Requests("Requests", ChartUnit.Count, isSummed = true, isHTTP = true),
    Latency("Response time", ChartUnit.Milliseconds, "p95", isHTTP = true),
    Errors("Failed requests", ChartUnit.Percent, "5xx", isHTTP = true),
    /** All of one core is 100 %, as everywhere else. */
    CPU("CPU", ChartUnit.Percent),
    Memory("Memory", ChartUnit.Bytes),
    Disk("Disk", ChartUnit.Bytes),
    Egress("Data sent", ChartUnit.Bytes, isSummed = true),
    Ingress("Data received", ChartUnit.Bytes, isSummed = true);

    val raw = name.lowercase()
    /** From the server's unit to the one it is read in. */
    val scale: Double get() = if (this == CPU) 100.0 else 1.0
    /** Said when there is nothing to draw. */
    val empty: String get() = if (isHTTP) "No requests" else "Nothing measured"

    companion object { fun of(raw: String): HealthMetric? = entries.firstOrNull { it.raw == raw } }
}

/** One block of Health as it is saved. What this app does not know of it is kept as it is. */
data class HealthBlock(val raw: Map<String, JSONValue>) {
    constructor(kind: String, id: String? = null) : this(mapOf("id" to JSONValue.Str(id ?: kind), "kind" to JSONValue.Str(kind), "title" to JSONValue.Str(name(kind))))

    private fun text(key: String) = raw[key]?.string.orEmpty()
    private fun with(key: String, value: JSONValue?) = HealthBlock(if (value == null) raw - key else raw + (key to value))
    private fun with(key: String, value: String) = with(key, if (value.isEmpty()) null else JSONValue.Str(value))
    private fun with(key: String, on: Boolean) = with(key, if (on) JSONValue.Bool(true) else null)

    val id get() = text("id")
    val kind get() = text("kind")
    val title get() = text("title")
    val description get() = text("description")
    val query get() = text("query")
    /** Of requests, only some: "5xx". */
    val status get() = text("status")
    val wide get() = raw["wide"]?.bool == true
    val errorsOnly get() = raw["errorsOnly"]?.bool == true
    /** The services it is about; none is all of them. */
    val services: List<String> get() = raw["services"]?.array.orEmpty().mapNotNull { it.string }

    fun kind(value: String) = with("kind", JSONValue.Str(value))
    fun title(value: String) = with("title", JSONValue.Str(value))
    fun description(value: String) = with("description", value)
    fun query(value: String) = with("query", value)
    fun status(value: String) = with("status", value)
    fun wide(value: Boolean) = with("wide", value)
    fun errorsOnly(value: Boolean) = with("errorsOnly", value)
    fun services(value: List<String>) = with("services", if (value.isEmpty()) null else JSONValue.Arr(value.map(JSONValue::Str)))

    val metric: HealthMetric? get() = HealthMetric.of(kind)
    /** What a block of lines looks for in the logs. */
    val search: String get() = listOf(if (errorsOnly) "@level:error" else "", query).filter { it.isNotEmpty() }.joinToString(" ")

    val usual: String get() = name(kind, errorsOnly)
    /** Whether a person gave the block its name. */
    val isNamed: Boolean get() = title.isNotEmpty() && title != usual && old[kind]?.contains(title) != true
    val shownTitle: String get() = if (isNamed) title else usual

    /** As it is saved once its form is done: without what its kind has no use for, and with a name. */
    fun finished(named: String): HealthBlock {
        var next = this
        if (kind != LINES) next = next.query("").errorsOnly(false)
        if (kind != ASKED) next = next.status("")
        if (kind == USAGE) next = next.services(emptyList())
        next = next.query(next.query.trim()).description(next.description.trim())
        return next.title(named.trim().ifEmpty { next.usual })
    }

    companion object {
        const val LINES = "logs"
        const val ASKED = "http_logs"
        const val USAGE = "usage"
        /** What can be added, in the order of the menu; the first are charts. */
        val kinds = HealthMetric.entries.map { it.raw } + listOf(USAGE, LINES, ASKED)

        /** What a block is called when nobody gave it a name. */
        fun name(kind: String, errorsOnly: Boolean = false): String = when (kind) {
            USAGE -> "Usage"
            LINES -> if (errorsOnly) "Errors" else "Logs"
            ASKED -> "Latest requests"
            else -> HealthMetric.of(kind)?.label ?: kind
        }

        /** The same in a menu, where every word has a capital. */
        fun inMenu(name: String): String = name.split(" ").filter { it.isNotEmpty() }.joinToString(" ") { word -> word.replaceFirstChar { it.uppercase() } }

        /** The names blocks were saved with before they had the ones they have now. */
        private val old = mapOf(
            "usage" to setOf("Resource Usage"), "cpu" to setOf("CPU Usage"), "memory" to setOf("Memory Usage"), "egress" to setOf("Network Egress"), "ingress" to setOf("Network Ingress"),
            "disk" to setOf("Disk Usage"), "requests" to setOf("HTTP Requests"), "errors" to setOf("HTTP 5xx Rate"), "latency" to setOf("HTTP Latency"),
            "logs" to setOf("Logs", "Error Logs", "Errors"), "http_logs" to setOf("HTTP Logs"),
        )

        private val withDomains = listOf("requests", "latency", "cpu", "memory")
        private val without = listOf("cpu", "memory")
        /** What "Start with a Simple Dashboard" once saved in one press, before Health drew itself. */
        private val simple = listOf("usage", "logs", "cpu", "memory", "egress", "disk", "requests", "latency")

        /** The charts Health draws by itself: how it is used and what it uses. Without a domain nobody asks it anything. */
        fun standard(domains: Boolean): List<HealthBlock> = (if (domains) withDomains else without).map { HealthBlock(it) }

        /** Whether nobody arranged anything, or put everything back. */
        fun drawsItself(blocks: List<HealthBlock>): Boolean {
            val untouched = blocks.all { !it.isNamed && it.description.isEmpty() && it.services.isEmpty() && !it.wide && it.query.isEmpty() && it.status.isEmpty() }
            return untouched && blocks.map { it.kind } in listOf(emptyList(), withDomains, without, simple)
        }
    }
}

/** With one of them at another place. */
fun List<HealthBlock>.moved(id: String, to: Int): List<HealthBlock> {
    val block = firstOrNull { it.id == id } ?: return this
    return filter { it.id != id }.toMutableList().apply { add(to.coerceIn(0, size), block) }
}

/** A block to add: named for what it shows, with an id none of the others has. */
fun List<HealthBlock>.fresh(kind: String): HealthBlock {
    var n = size + 1
    while (any { it.id == "$kind-$n" }) n++
    return HealthBlock(kind, "$kind-$n")
}
