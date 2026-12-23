package build.servera.core.project

import build.servera.core.APIClient
import build.servera.core.APIError
import build.servera.core.EnvironmentInfo
import build.servera.core.Id
import build.servera.core.JSONValue
import build.servera.core.Time
import kotlinx.serialization.Serializable
import java.net.URI
import java.util.UUID

/** GET /projects/{id}/webhooks: the webhooks, and every event there is. */
@Serializable
data class Webhooks(val webhooks: List<Webhook> = emptyList(), val catalog: List<Event> = emptyList()) {
    @Serializable data class Event(val type: String, val group: String = "", val label: String = "", val severity: String = "", val description: String = "")
}

/** A failed check in the words a person can act on (ChannelProblem). */
@Serializable
data class CheckProblem(val summary: String, val fix: String? = null) {
    /** What went wrong and what to do, in one line. */
    val line: String get() = fix?.let { "$summary. $it" } ?: summary
}

@Serializable data class CheckResult(val error: String = "", val problem: CheckProblem? = null)

@Serializable
data class Webhook(
    val id: Id, val name: String = "",
    /** Without what is secret in it. */
    val url: String = "",
    val headerNames: List<String> = emptyList(), val environmentIds: List<Id> = emptyList(), val events: List<String> = emptyList(), val enabled: Boolean = true,
    val lastError: String = "",
    /** The same for a person, from servers that know what it means. */
    val lastProblem: CheckProblem? = null,
    val lastDeliveryAt: Time? = null,
    /** slack, discord or servera. */
    val format: String = "servera",
) {
    @Serializable
    data class Delivery(val id: Id, val event: String, val attempts: Int? = null, val statusCode: Int = 0, val error: String = "", val durationMs: Int = 0, val createdAt: Time)

    val title: String get() = title(name, format, url)

    /** What it gets, where that is not what every one gets: nothing for the problems of every environment. */
    fun gets(catalog: List<Webhooks.Event>, environments: List<EnvironmentInfo>): String {
        val named = catalog.filter { it.type in events }.map { it.label }
        val from = environments.filter { it.id in environmentIds }.map { it.name }
        val what = when (WebhookEvents.of(events, catalog)) {
            WebhookEvents.All -> "Everything"
            WebhookEvents.Problems -> ""
            WebhookEvents.Some -> if (named.size > 2) "${named.size} events" else named.joinToString(", ")
        }
        return listOf(what, if (from.size > 2) "${from.size} environments" else from.joinToString(", ")).filter { it.isNotEmpty() }.joinToString(" · ")
    }

    companion object {
        /** What one is called: its name, else who receives it. */
        fun title(name: String, format: String, url: String): String = when {
            name.isNotEmpty() -> name
            format == "slack" -> "Slack"
            format == "discord" -> "Discord"
            else -> url.removePrefix("https://").removePrefix("http://").substringBefore("/")
        }

        /** What an address gets: Slack and Discord messages of their own, any other signed JSON. */
        fun receiver(address: String): String {
            val url = try { URI(address) } catch (_: java.net.URISyntaxException) { return "servera" }
            val host = url.host?.lowercase()
            if (url.scheme?.lowercase() !in setOf("http", "https") || host == null) return "servera"
            if (host == "hooks.slack.com") return "slack"
            val discord = host == "discord.com" || host.endsWith(".discord.com") || host == "discordapp.com"
            return if (discord && url.path.orEmpty().startsWith("/api/webhooks/")) "discord" else "servera"
        }

        /** The title, or the first number after it that is not taken: "Slack 2". */
        fun counted(title: String, taken: List<String>): String =
            if (title !in taken) title else generateSequence(2) { it + 1 }.map { "$title $it" }.first { it !in taken }
    }
}

/** The three ways the events of a webhook are chosen. */
enum class WebhookEvents {
    Problems, All, Some;

    companion object {
        fun of(events: List<String>, catalog: List<Webhooks.Event>): WebhookEvents = when {
            events == listOf("*") || catalog.all { it.type in events } -> All
            events.toSet() == catalog.problems.toSet() -> Problems
            else -> Some
        }
    }
}

val List<Webhooks.Event>.problems: List<String> get() = filter { it.severity != "info" }.map { it.type }
/** "Crashed" for deployment.crashed; one the catalog does not have keeps its type. */
fun List<Webhooks.Event>.label(type: String): String = if (type == "test") "Test" else firstOrNull { it.type == type }?.label ?: type

/** A header as the form has it. `stored`: the installation has it already; it never tells the value. */
data class HeaderDraft(val key: Int, val name: String = "", val value: String = "", val stored: Boolean = false) {
    val wants: String? get() {
        val named = name.isNotBlank()
        return if (value.isNotEmpty() && !named) "Enter its name" else if (!stored && named && value.isEmpty()) "Enter its value" else null
    }

    companion object {
        /** Only what is new: a value sets a header, null removes it, and one that is stored and left empty stays as it is. */
        fun changed(headers: List<HeaderDraft>, stored: List<String>): Map<String, String?> = buildMap {
            val left = headers.mapTo(HashSet()) { it.name.trim().lowercase() }
            for (name in stored) if (name.lowercase() !in left) put(name, null)
            for (h in headers) if ((!h.stored || h.value.isNotEmpty()) && h.name.isNotBlank()) put(h.name.trim(), h.value)
        }
    }
}

/** What is saved of a webhook. `checked`: these settings just passed a test. */
data class WebhookDraft(val name: String, val url: String?, val events: List<String>, val environments: Set<UUID>, val headers: Map<String, String?>, val checked: Boolean)

@Serializable
private data class WebhookBody(
    val name: String, val url: String?, val events: List<String>, val environmentIds: List<Id>, val headers: JSONValue, val checked: Boolean?,
)
@Serializable private data class CheckBody(val url: String?, val headers: JSONValue, val webhookId: Id?)
@Serializable data class CreatedWebhook(val webhook: Webhook, val secret: String? = null)

/** A null is written out here: left away, it would keep the header instead of removing it. */
private fun written(headers: Map<String, String?>): JSONValue = JSONValue.Obj(headers.mapValues { (_, v) -> v?.let { JSONValue.Str(it) } ?: JSONValue.Null })

private val WebhookDraft.body get() = WebhookBody(name, url, events, environments.toList(), written(headers), if (checked) true else null)

suspend fun APIClient.addWebhook(project: UUID, draft: WebhookDraft): CreatedWebhook = call("POST", "/projects/$project/webhooks", draft.body)
suspend fun APIClient.saveWebhook(id: UUID, draft: WebhookDraft) = send("PATCH", "/webhooks/$id", draft.body)

/** Tries one before it is kept; null from an installation that cannot. */
suspend fun APIClient.checkWebhook(project: UUID, url: String?, headers: Map<String, String?>, webhook: UUID?): CheckResult? = try {
    call<CheckResult, CheckBody>("POST", "/projects/$project/webhooks/check", CheckBody(url, written(headers), webhook))
} catch (e: APIError) {
    if (e.status == 404 || e.status == 405) null else throw e
}
