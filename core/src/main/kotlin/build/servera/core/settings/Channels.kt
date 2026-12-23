package build.servera.core.settings

import build.servera.core.APIClient
import build.servera.core.APIError
import build.servera.core.JSONValue
import build.servera.core.Json
import build.servera.core.Time
import build.servera.core.push.PhoneNotifications
import build.servera.core.service.listed
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** GET /settings/notifications: who is told, and of what. */
@Serializable
data class NotificationSettings(
    val channels: List<Channel> = emptyList(), val events: List<String> = emptyList(),
    /** What fails, and when it works again. */
    val problemEvents: List<String>? = null,
    val platformEvents: List<String> = emptyList(),
    /** Whole, so that a save of it loses nothing this app does not know. */
    val smtp: JSONValue = JSONValue.obj(),
) {
    val mail: EmailServer get() = EmailServer(smtp)
    /** A Servera before it named them has the same list here. */
    val problems: List<String> get() = problemEvents ?: events.filter { it !in setOf("deployment.started", "deployment.succeeded", "deployment.removed", "database.rebuilt") }
}

@Serializable
data class Channel(
    val id: String, val name: String, val kind: String, val target: String = "", val events: List<String> = emptyList(), val enabled: Boolean = true, val lastDeliveryAt: Time? = null,
    val lastError: String = "", val lastProblem: Problem? = null, val chatId: String? = null, val chatName: String? = null,
) {
    val trouble: String? get() = if (lastError.isEmpty()) null else lastProblem?.line ?: plainError(lastError)
}

/** What went wrong and what to do, in one line. */
val Problem.line: String get() = fix?.let { "$summary. $it" } ?: summary

/** Why the email server cannot go yet: the channels that would fall silent with it. */
val List<Channel>.stillSending: String?
    get() {
        val names = filter { it.kind == "email" }.map { it.name }
        return if (names.isEmpty()) null else if (names.size == 1) "${names[0]} sends its emails through it. Delete that channel first."
        else "${listed(names)} send their emails through it. Delete those channels first."
    }

/** Where a channel goes, in the order they are offered. */
enum class ChannelKind {
    Slack, Discord, Telegram, Email, Webhook;

    val id = name.lowercase()

    /** What a channel is called when nobody named it: where it goes, or its kind, counted when that is taken. */
    fun name(target: ChannelTarget, taken: List<String>): String {
        val place = when (this) {
            Slack, Discord -> null
            Telegram -> target.chatName
            Email -> target.email
            Webhook -> target.url.orEmpty().toHttpUrlOrNull()?.let { if (it.port == HttpUrl.defaultPort(it.scheme)) it.host else "${it.host}:${it.port}" }
        }
        val name = place?.ifEmpty { null } ?: this.name
        return if (name !in taken) name else generateSequence(2) { it + 1 }.map { "$name $it" }.first { it !in taken }
    }

    companion object { fun of(kind: String) = entries.firstOrNull { it.id == kind } ?: Webhook }
}

/** What reaches a channel, as far as it is known; on a change, only what is new. */
data class ChannelTarget(val url: String? = null, val botToken: String? = null, val chatId: String? = null, val chatName: String? = null, val email: String? = null) {
    /** The same after a change. */
    fun with(new: ChannelTarget) = ChannelTarget(new.url ?: url, new.botToken ?: botToken, new.chatId ?: chatId, new.chatName ?: chatName, new.email ?: email)
    val fields: Map<String, JSONValue>
        get() = listOf("url" to url, "botToken" to botToken, "chatId" to chatId, "chatName" to chatName, "email" to email).mapNotNull { (k, v) -> v?.let { k to JSONValue.Str(it) } }.toMap()
    override fun toString() = "ChannelTarget"
}

/** What a channel is told: what fails, everything, or only of the servers. `Some` is a list made through the API. */
enum class ChannelScope {
    Problems, All, Servers, Some;

    fun events(d: NotificationSettings): List<String> = when (this) {
        Problems -> d.problems
        Servers -> d.platformEvents
        All, Some -> listOf("*")
    }

    companion object {
        fun of(events: List<String>, d: NotificationSettings): ChannelScope = when (events.toSet()) {
            d.events.toSet(), setOf("*") -> All
            d.problems.toSet() -> Problems
            d.platformEvents.toSet() -> Servers
            else -> Some
        }
    }
}

/** A channel as a form describes it: `channel` is the one being changed. */
class ChannelDraft(private val kind: ChannelKind, private val channel: Channel?, private val settings: NotificationSettings) {
    private val others = settings.channels.filter { it.id != channel?.id }
    val was: ChannelScope? = channel?.let { ChannelScope.of(it.events, settings) }
    /** A webhook's address says nothing about its channel: a second one is told apart by its name. */
    val asksName: Boolean = channel != null || (kind == ChannelKind.Slack || kind == ChannelKind.Discord) && others.any { it.kind == kind.id }

    fun name(target: ChannelTarget): String {
        val taken = others.map { it.name }
        if (channel == null) return kind.name(target, taken)
        // One that is called after where it went is called after where it goes now; a name it was given stays.
        val went = ChannelTarget(url = channel.target, chatName = channel.chatName, email = channel.target)
        return if (target.fields.isEmpty() || channel.name != kind.name(went, emptyList())) channel.name else kind.name(went.with(target), taken)
    }

    /** What a save would write: nothing where nothing changed. */
    fun changes(target: ChannelTarget, typed: String?, scope: ChannelScope): Map<String, JSONValue> = target.fields + buildMap {
        val called = typed?.trim().orEmpty().ifEmpty { name(target) }
        if (called != channel?.name) put("name", JSONValue.Str(called))
        if (scope != was && scope != ChannelScope.Some) put("events", JSONValue.Arr(scope.events(settings).map(JSONValue::Str)))
    }
}

/** What a try-out said: `error` is empty when it arrived. */
@Serializable data class CheckResult(val error: String = "", val problem: Problem? = null)
@Serializable data class CreatedChannel(val channel: Channel, val secret: String? = null) { override fun toString() = "CreatedChannel(${channel.id})" }

suspend fun APIClient.checkChannel(kind: ChannelKind, channel: Channel?, changes: Map<String, JSONValue>): CheckResult =
    call("POST", "/settings/notifications/check", changes + if (channel != null) "channelId" to JSONValue.Str(channel.id) else "kind" to JSONValue.Str(kind.id))

/** `checked`: a test of just this arrived. */
suspend fun APIClient.saveChannel(kind: ChannelKind, channel: Channel?, changes: Map<String, JSONValue>, checked: Boolean): CreatedChannel {
    val body = if (checked) changes + ("checked" to JSONValue.Bool(true)) else changes
    return if (channel != null) CreatedChannel(call("PATCH", "/settings/notifications/${channel.id}", body))
    else call("POST", "/settings/notifications", body + ("kind" to JSONValue.Str(kind.id)))
}

/** The server that alerts and invitations by email go through, as it is stored: its password is never told. */
class EmailServer(internal val raw: JSONValue) {
    val configured: Boolean = raw["configured"].bool == true
    val host: String = raw["host"].string.orEmpty()
    val port: Int = raw["port"].int ?: 587
    val username: String = raw["username"].string.orEmpty()
    val from: String = raw["from"].string.orEmpty()
    val tls: String = raw["tls"].string.orEmpty()

    companion object {
        /** Encrypted from the start on 465, once asked on the others, as is the custom. */
        fun security(port: String): String = if (port == "465") "tls" else "starttls"
    }
}

@Serializable
data class EmailServerInput(val host: String, val port: Int, val username: String, val password: String, val from: String, val tls: String) {
    /** The stored password goes on: it is the same account. */
    fun keeps(server: EmailServer): Boolean = server.configured && server.username.isNotEmpty() && host == server.host && username == server.username
    override fun toString() = "EmailServerInput($host)"
}

suspend fun APIClient.checkEmailServer(input: EmailServerInput): CheckResult = try { call("POST", "/settings/smtp/check", input) } catch (e: APIError) {
    // A Servera before the check keeps what it is given.
    if (e.status == 404 || e.status == 405) CheckResult() else throw e
}

suspend fun APIClient.saveEmailServer(input: EmailServerInput, server: EmailServer) {
    val body = JSONValue.from(Json.api.encodeToJsonElement(EmailServerInput.serializer(), input)).obj.orEmpty()
    saveWhole("PUT", "/settings/smtp", body, server.raw.obj.orEmpty() - "configured")
}

suspend fun APIClient.removeEmailServer() = try { delete("/settings/smtp") } catch (e: APIError) {
    throw if (e.status == 404 || e.status == 405) APIError(e.status, "This Servera cannot remove it yet. Update it first.") else e
}

/** Who a bot is and which chats it can write to. */
@Serializable
data class TelegramLookup(val bot: Bot? = null, val chats: List<Chat> = emptyList(), val listUnavailable: Boolean? = null, val problem: Problem? = null) {
    @Serializable data class Bot(val name: String = "", val username: String = "")
    @Serializable data class Chat(val id: String, val title: String = "", val type: String = "") {
        val kind: String? get() = when (type) { "private" -> "Direct message"; "group", "supergroup" -> "Group"; "channel" -> "Channel"; else -> null }
    }
}

private val botToken = Regex("""\d{3,20}:[A-Za-z0-9_-]{20,}""")
/** What a bot's token looks like; anything else is not looked up. */
fun isBotToken(text: String): Boolean = botToken.matches(text)

suspend fun APIClient.telegram(token: String, channel: String?): TelegramLookup =
    call("POST", "/settings/notifications/telegram", body = if (token.isEmpty()) mapOf("channelId" to channel.orEmpty()) else mapOf("botToken" to token))

/** A Slack app that does nothing but post here: made from this, it asks for the channel by itself. */
val slackApp: String = "https://api.slack.com/apps?new_app=1&manifest_json=" + escaped(
    """{"display_information":{"name":"Servera","description":"Tells you when something on your servers fails"},"features":{"bot_user":{"display_name":"Servera"}},"oauth_config":{"scopes":{"bot":["incoming-webhook"]}}}""",
)

/** What a phone can be told, by group. What happens to servers is told to the installation's administrators only. */
val PhoneNotifications.groups: List<Pair<String, List<PhoneNotifications.Event>>> get() = catalog.groupBy { it.group }.filterKeys { it != "Servers" || admin }.toList()
val PhoneNotifications.count: String
    get() {
        val every = groups.flatMap { it.second }
        val chosen = every.count { it.type in events }
        return if (chosen == every.size) "Everything" else if (chosen == 0) "Nothing" else "$chosen of ${every.size} events"
    }
