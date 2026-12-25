package build.servera.core.servicesettings

import build.servera.core.Format
import build.servera.core.JSONValue
import build.servera.core.add.AddRequest
import build.servera.core.service.has
import build.servera.core.service.parts
import build.servera.core.service.without
import java.net.IDN
import kotlin.math.roundToLong

/** What a setting's field takes, and why not, in a sentence; null when the text can be saved. */
typealias Check = (String) -> String?

/** What the fields of the settings take (Validate in the server's internal/model/config.go). Empty leaves a setting unset. */
object SettingCheck {
    fun whole(range: IntRange): Check = { text ->
        if (text.isEmpty() || text.all { it in '0'..'9' } && text.toIntOrNull()?.let { it in range } == true) null
        else "Use a whole number from ${Format.count(range.first)} to ${Format.count(range.last)}."
    }

    /** Any amount, a fraction too, up to a most that makes sense. */
    fun amount(upTo: Double?): Check = { text ->
        if (text.isEmpty() || has("""^\d+(\.\d+)?$""", text) && text.toDouble() <= (upTo ?: Double.POSITIVE_INFINITY)) null
        else if (upTo != null) "Use a number up to ${Format.trim(upTo)}." else "Use a number."
    }

    /** As Add reads it: its page or the command that pulls it names an image too. */
    fun image(text: String): String? =
        if (text.isEmpty() || ImageName.read(text) != null) null else "An image has a name like ghcr.io/owner/app:1.2, in lower case."

    fun user(text: String): String? =
        if (text.isEmpty() || has("""^[A-Za-z0-9_][A-Za-z0-9_.-]{0,31}(:[A-Za-z0-9_][A-Za-z0-9_.-]{0,31})?$""", text)) null
        else "Use a name or a number, with an optional group: 1000:1000."

    fun absolute(text: String): String? = if (text.isEmpty() || text.startsWith("/") && text.length <= 255) null else "Start with a slash: /app."
    fun httpPath(text: String): String? = if (text.isEmpty() || text.startsWith("/")) null else "Start with a slash: /health."

    /** A folder or a file of the repository. */
    fun inside(text: String): String? = if (".." in text) "It has to be inside the repository." else null

    fun staticFolder(text: String): String? = when {
        text.startsWith("/") || ".." in text.split("/") -> "It has to be inside the root directory, without a slash in front."
        has("""^[\p{L}\p{N}._@+~/-]*$""", text) -> null
        else -> "Use only letters, digits and . _ - @ + ~ /"
    }

    /** The address a cron job calls. What a variable holds is only known when it is sent. */
    fun requestURL(text: String): String? = when {
        text.isEmpty() -> "It needs a URL to call."
        "\${{" in text -> if (text.without("""\$\{\{[^{}]*\}\}""").any { it.isWhitespace() }) "A URL has no spaces." else null
        AddRequest.isAddress(text) -> null
        else -> "Use a whole address: https://api.example.com/jobs."
    }

    fun headers(lines: List<String>): String? =
        lines.firstOrNull { !has("""^[A-Za-z0-9_!#$%&'*+.^`|~-]+:\s*\S""", it) }?.let { "Write “${if (it.length > 24) "${it.take(24)}…" else it}” as Name: value." }

    fun requestSize(request: JSONValue): String? {
        val all = listOf(request["url"].string, request["body"].string) + request["headers"].array.orEmpty().map { it.string }
        return if (all.sumOf { it.orEmpty().toByteArray().size } > 64 * 1024) "The URL, the headers and the body can have 64 KB together." else null
    }

    /** What is written on each line, without the empty ones. */
    fun lines(text: String): List<String> = text.lines().map { it.trim() }.filter { it.isNotEmpty() }

    /** Where a volume is mounted: a folder of its own. */
    fun mountPath(text: String): String? = when {
        !text.startsWith("/") -> "Start with a slash: /data."
        text.all { it == '/' } || ".." in text.split("/") -> "Use a folder of its own, like /data."
        else -> null
    }

    data class Address(val hostname: String, val port: String?)

    /** A domain and a port as they were meant, when an address was pasted: "https://shop.acme.dev:8080/cart". */
    fun address(text: String): Address {
        val rest = text.trim().without("^[a-zA-Z]+://")
        val read = parts("""^([^/:?#]*)(?::(\d+)(?=[/?#]|$))?""", rest) ?: return Address("", null)
        val typed = read[1].orEmpty().lowercase().removeSuffix(".")
        // "müller.de" is stored as DNS has it: "xn--mller-kva.de".
        return Address(if (typed.all { it.code < 128 }) typed else ascii(typed) ?: typed, read[2])
    }

    private fun ascii(name: String): String? {
        val wildcard = name.startsWith("*.")
        val coded = try { IDN.toASCII(name.removePrefix("*.")) } catch (_: IllegalArgumentException) { return null }
        return if (wildcard) "*.$coded" else coded
    }

    /** Whether an address says how it is opened: the port in it is then the visitor's, not the service's. */
    fun hasScheme(text: String): Boolean = has("^[a-zA-Z]+://", text.trim())

    fun domain(text: String): String? =
        if (text.isEmpty() || has("""^(\*\.)?([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z][a-z0-9-]{0,61}[a-z0-9]$""", text)) null
        else "A domain looks like app.example.com."

    /** "512 MB", "1.5 GB", "2g": what someone means by a size, in MB. A small bare number is gigabytes. */
    fun memory(text: String): Double? {
        val (_, number, unit) = parts("""^(\d+(?:[.,]\d+)?)\s*(m|mb|mib|g|gb|gib)?$""", text.trim().lowercase()) ?: return null
        val n = number!!.replace(',', '.').toDouble()
        return (if (unit?.startsWith("g") ?: (n < 64)) n * 1024 else n).roundToLong().toDouble()
    }

    /** A limit as it is set, to the megabyte: 1536 is "1.5 GB", 1300 stays "1300 MB". */
    fun memoryText(mb: Double): String = if (mb >= 1024 && mb % 256 == 0.0) "${plain(mb / 1024)} GB" else "${plain(mb)} MB"

    fun memoryLimit(text: String): String? {
        if (text.isEmpty()) return null
        val mb = memory(text) ?: return "Use a size like 512 MB or 2 GB."
        return if (mb < 16) "Nothing runs in less than 16 MB." else null
    }

    /** "0.5", "2 vCPU", "500m": a share of the server's processors. */
    fun processors(text: String): Double? {
        val (_, number, unit) = parts("""^(\d+(?:[.,]\d+)?|[.,]\d+)\s*(m|v?cpus?|cores?)?$""", text.trim().lowercase()) ?: return null
        val n = "0${number!!.replace(',', '.')}".toDouble()
        return ((if (unit == "m") n / 1000 else n) * 100).roundToLong() / 100.0
    }

    fun processorText(cpus: Double): String = "${plain(cpus)} vCPU"

    fun processorLimit(text: String): String? {
        if (text.isEmpty()) return null
        val cpus = processors(text) ?: return "Use a number of processors, like 0.5 or 2."
        return if (cpus < 0.05) "Use at least 0.05." else null
    }

    /** A number as it is typed: "1.5", "2", never grouped. */
    fun plain(n: Double): String = if (n == Math.rint(n) && Math.abs(n) < 1e15) n.toLong().toString() else n.toString()
}

/** An image's name, as somebody writes it down or copies it. */
object ImageName {
    private const val NAME =
        """^(?:[a-z0-9][a-z0-9.-]*(?::\d+)?/)?[a-z0-9][a-z0-9._-]*(?:/[a-z0-9][a-z0-9._-]*)*(?::[A-Za-z0-9_][A-Za-z0-9_.-]{0,127})?(?:@sha256:[0-9a-f]{64})?$"""

    /** Hosts that serve images and nothing else. */
    private const val REGISTRY =
        """^(?:docker\.io|ghcr\.io|quay\.io|gcr\.io|[\w-]+\.gcr\.io|[\w-]+-docker\.pkg\.dev|registry\.gitlab\.com|public\.ecr\.aws|mcr\.microsoft\.com|lscr\.io|registry\.[\w.-]+)(?::\d+)?$"""

    /** The image a text names where one is asked for: a word is enough, and so is its page or the command that pulls it. */
    fun read(text: String): String? {
        val whole = text.trim()
        parts("""^(?:\$\s+)?docker\s+pull\s+(.+)$""", whole)?.let { (_, given) ->
            return given!!.split(Regex("\\s+")).firstOrNull { !it.startsWith("-") }?.takeIf { has(NAME, it) }
        }
        val page = parts("(?i)^https?://([^/\\s?#]+)/?([^\\s?#]*)", whole) ?: if (whole.startsWith("hub.docker.com/")) listOf(whole, "hub.docker.com", whole.substringAfter("/")) else null
        return if (page != null) ofPage(page[1]!!.lowercase(), page[2].orEmpty().split("/").filter { it.isNotEmpty() }) else whole.takeIf { has(NAME, it) }
    }

    private fun ofPage(host: String, path: List<String>): String? {
        if (host == "hub.docker.com") return when {
            path.firstOrNull() == "_" && path.size > 1 -> path[1]
            path.firstOrNull() == "r" && path.size > 2 -> "${path[1]}/${path[2]}"
            else -> null
        }
        if (!has(REGISTRY, host) || path.isEmpty()) return null
        // quay.io's page of an image has a word more than its name.
        val name = if (host == "quay.io" && path[0] == "repository") path.drop(1) else path
        return (listOf(host) + name).joinToString("/").takeIf { has(NAME, it) }
    }
}
