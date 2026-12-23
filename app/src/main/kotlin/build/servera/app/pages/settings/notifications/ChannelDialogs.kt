package build.servera.app.pages.settings.notifications

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import build.servera.app.model.LocalHome
import build.servera.app.pages.settings.BrandLogo
import build.servera.app.pages.settings.Tried
import build.servera.app.pages.settings.act
import build.servera.core.Format
import build.servera.core.settings.Channel
import build.servera.core.settings.ChannelDraft
import build.servera.core.settings.ChannelKind
import build.servera.core.settings.ChannelScope
import build.servera.core.settings.ChannelTarget
import build.servera.core.settings.EmailServer
import build.servera.core.settings.EmailServerInput
import build.servera.core.settings.NotificationSettings
import build.servera.core.settings.checkChannel
import build.servera.core.settings.checkEmailServer
import build.servera.core.settings.removeEmailServer
import build.servera.core.settings.saveChannel
import build.servera.core.settings.saveEmailServer
import build.servera.core.settings.slackApp
import build.servera.core.settings.stillSending
import build.servera.design.CopyField
import build.servera.design.DialogButton
import build.servera.design.DialogFrame
import build.servera.design.Field
import build.servera.design.FieldRow
import build.servera.design.FormField
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.MainButton
import build.servera.design.NumberedSteps
import build.servera.design.PickLine
import build.servera.design.PickList
import build.servera.design.PickerButton
import build.servera.design.QuestionFrame
import build.servera.design.RedLine
import build.servera.design.Segmented
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.WorkButton
import kotlinx.coroutines.delay

/** The button that leads out of a form: one step back, or away. */
class Back(val label: String, val go: () -> Unit)

private sealed interface At {
    data object Pick : At
    data object Server : At
    data class Of(val kind: ChannelKind) : At
    data object Chat : At
    data class Secret(val secret: String, val arrived: Boolean) : At { override fun toString() = "Secret" }
}

/** Adding a channel: which kind, then only what that kind needs and where that is found. */
@Composable
fun AddChannelDialog(settings: NotificationSettings, reload: suspend () -> Unit, saved: (Channel) -> Unit) {
    val dismiss = LocalDismiss.current
    var at by remember { mutableStateOf<At>(At.Pick) }
    val bot = remember { TelegramBot(null) }
    fun back() { at = At.Pick }
    fun done(channel: Channel, secret: String?) {
        if (secret != null) at = At.Secret(secret, channel.lastDeliveryAt != null) else dismiss()
        saved(channel)
    }
    when (val now = at) {
        At.Pick -> DialogFrame("Add Channel") {
            PickList {
                for (kind in ChannelKind.entries) PickLine(kind.name, press = { at = if (kind == ChannelKind.Email && !settings.mail.configured) At.Server else At.Of(kind) }) { BrandLogo(kind.id) }
            }
        }
        At.Server -> EmailServerForm(settings.mail, "Set Up Email Server", "Servera needs one to send emails.", ::back, emptyList()) { reload(); at = At.Of(ChannelKind.Email) }
        At.Chat -> TelegramForm("Where Should @${bot.found?.bot?.username ?: "your bot"} Write?", bot, null, settings, Back("Back") { at = At.Of(ChannelKind.Telegram) }, ::done)
        is At.Of -> when (now.kind) {
            ChannelKind.Telegram -> TelegramTokenForm(bot, ::back) { at = At.Chat }
            ChannelKind.Email -> EmailForm("Add Email Address", null, settings, Back("Back", ::back), ::done)
            else -> AddressForm(if (now.kind == ChannelKind.Webhook) "Add Webhook" else "Connect ${now.kind.name}", now.kind, null, settings, Back("Back", ::back), ::done)
        }
        is At.Secret -> DialogFrame(
            "Copy the Signing Secret", "${if (now.arrived) "The test arrived. " else ""}Each request’s X-Servera-Signature is made with this secret, which is not shown again.",
            actions = listOf({ MainButton("Done", leaves = true) { dismiss() } }),
        ) { CopyField(now.secret, secret = true) }
    }
}

/** Changing a channel. */
@Composable
fun EditChannelDialog(channel: Channel, settings: NotificationSettings, saved: (Channel) -> Unit) {
    val dismiss = LocalDismiss.current
    val bot = remember { TelegramBot(channel) }
    val title = "Edit ${channel.name}"
    val back = Back("Cancel") { dismiss() }
    fun done(channel: Channel, @Suppress("UNUSED_PARAMETER") secret: String?) { dismiss(); saved(channel) }
    when (val kind = ChannelKind.of(channel.kind)) {
        ChannelKind.Telegram -> TelegramForm(title, bot, channel, settings, back, ::done)
        ChannelKind.Email -> EmailForm(title, channel, settings, back, ::done)
        else -> AddressForm(title, kind, channel, settings, back, ::done)
    }
}

/**
 * What every kind of channel comes down to: where it goes (the fields of its kind), what it is told, and a
 * test on the way in, so that one nobody can be reached through is not saved by mistake. `target` is where it
 * goes; on a change, only what is new.
 */
@Composable
fun ChannelForm(
    title: String, kind: ChannelKind, channel: Channel?, settings: NotificationSettings, target: ChannelTarget, back: Back, saved: (Channel, String?) -> Unit, fields: @Composable () -> Unit,
) {
    val home = LocalHome.current
    val draft = remember(settings) { ChannelDraft(kind, channel, settings) }
    // As it was typed; until then it follows where the channel goes.
    var name by remember { mutableStateOf<String?>(null) }
    var scope by remember { mutableStateOf(draft.was ?: ChannelScope.Problems) }
    val tried = remember { Tried() }
    LaunchedEffect(target) { tried.clear() }
    // Only what reaches somewhere is worth a test: a new name saves at once.
    val reaches = channel == null || target.fields.isNotEmpty()

    suspend fun run(test: Boolean) {
        val body = draft.changes(target, name, scope)
        tried.run(if (test) { { home.client.checkChannel(kind, channel, body) } } else null) {
            val made = home.client.saveChannel(kind, channel, body, checked = test)
            // A moment to see that it arrived; a secret says it on its own page.
            if (!test || made.secret != null) saved(made.channel, made.secret)
            else home.act { delay(Tried.SEEN); saved(made.channel, null) }
        }
    }
    @Composable fun nameField() {
        val fallback = draft.name(target)
        FormField("Name") { Field("Name", name ?: if (channel == null) "" else fallback, { name = it }, prompt = fallback) }
    }

    DialogFrame(title, actions = buildList {
        add { DialogButton(back.label, leaves = channel != null, onClick = back.go) }
        if (tried.problem != null && tried.answer.isNotEmpty()) add { WorkButton(if (channel == null) "Add Anyway" else "Save Anyway") { run(false) } }
        add {
            WorkButton(if (channel == null) "Test and Add" else if (reaches) "Test and Save" else "Save", Kind.Primary, done = if (reaches) "Delivered" else null) {
                if (channel != null && draft.changes(target, name, scope).isEmpty()) back.go() else run(reaches)
            }
        }
    }) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            if (channel != null && draft.asksName) nameField()
            fields()
            if (channel == null && draft.asksName) nameField()
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("What it gets", Step.Body, FontWeight.Medium, Inks.Fg)
                Segmented("What it gets", scope, listOf(ChannelScope.Problems to "Problems", ChannelScope.All to "Everything", ChannelScope.Servers to "Servers Only")) { scope = it }
                if (scope == ChannelScope.Some) Text("${Format.plural(channel?.events.orEmpty().size, "event")}, chosen through the API", Step.Caption, ink = Inks.FgSubtle)
            }
            tried.Note()
        }
    }
}

/** Slack, Discord and any receiver of one's own: an address to post to. */
@Composable
private fun AddressForm(title: String, kind: ChannelKind, channel: Channel?, settings: NotificationSettings, back: Back, saved: (Channel, String?) -> Unit) {
    var url by remember { mutableStateOf("") }
    val typed = url.trim()
    val webhook = kind == ChannelKind.Webhook
    val label = if (webhook) "URL" else "Webhook URL"
    val prompt = when {
        // The address of a webhook names its receiver; the others are secrets that say nothing.
        channel != null -> if (webhook) channel.target else "Unchanged"
        kind == ChannelKind.Slack -> "https://hooks.slack.com/services/…"
        kind == ChannelKind.Discord -> "https://discord.com/api/webhooks/…"
        else -> "https://example.com/alerts"
    }
    ChannelForm(title, kind, channel, settings, ChannelTarget(url = typed.ifEmpty { null }), back, saved) {
        if (channel == null && kind == ChannelKind.Slack) NumberedSteps(listOf("[Create the app]($slackApp) in your Slack workspace", "Install it, and choose the channel", "Copy the URL under Incoming Webhooks"))
        if (channel == null && kind == ChannelKind.Discord) NumberedSteps(listOf("Open the channel’s settings in Discord, then Integrations", "Make a webhook there and copy its URL"))
        FormField(label, hint = if (channel != null && webhook) "Leave it empty to keep this one." else null, wants = if (typed.isEmpty() && channel == null) "Paste the URL" else null) {
            Field(label, url, { url = it }, prompt = prompt, focusesFirst = channel == null, keyboard = KeyboardType.Uri)
        }
    }
}

@Composable
private fun EmailForm(title: String, channel: Channel?, settings: NotificationSettings, back: Back, saved: (Channel, String?) -> Unit) {
    val mine = LocalHome.current.session.user?.email.orEmpty()
    var typed by remember { mutableStateOf<String?>(null) }
    val start = channel?.target ?: if (settings.channels.any { it.kind == "email" && it.target == mine }) "" else mine
    val email = (typed ?: start).trim()
    ChannelForm(title, ChannelKind.Email, channel, settings, ChannelTarget(email = email.takeIf { it != channel?.target }), back, saved) {
        FormField("Email address", wants = if ("@" in email) null else "Enter an address") {
            Field("Email address", typed ?: start, { typed = it }, focusesFirst = channel == null, keyboard = KeyboardType.Email)
        }
    }
}

/**
 * The server that alerts and invitations by email go through, filled in with what is stored. Its password is
 * never sent back, so it is asked for again only when it is for another account. `back` is set when it is a step
 * on the way to something else; `channels` write through it, and it is not removed while there are any.
 */
@Composable
fun EmailServerForm(smtp: EmailServer, title: String, text: String?, back: (() -> Unit)?, channels: List<Channel>, saved: suspend () -> Unit) {
    val home = LocalHome.current
    val dismiss = LocalDismiss.current
    // The page behind reads itself again: the form stays the one that was opened.
    val server = remember { smtp }
    var host by remember { mutableStateOf(server.host) }
    var port by remember { mutableStateOf(server.port.toString()) }
    var username by remember { mutableStateOf(server.username) }
    var password by remember { mutableStateOf("") }
    // These two follow what is typed above them until someone says otherwise.
    var from by remember { mutableStateOf(server.from.ifEmpty { null }) }
    var tls by remember { mutableStateOf(server.tls.takeIf { it.isNotEmpty() && it != EmailServer.security(server.port.toString()) }) }
    val tried = remember { Tried() }
    var removing by remember { mutableStateOf(false) }
    // Why it cannot be removed, said once that was asked.
    var refused by remember { mutableStateOf<String?>(null) }
    val input = EmailServerInput(host.trim(), port.toIntOrNull() ?: 0, username.trim(), password, (from ?: if ("@" in username) username else "").trim(), tls ?: EmailServer.security(port))
    val kept = input.keeps(server)
    LaunchedEffect(input) { tried.clear() }

    if (removing) return QuestionFrame("Remove ${server.host.ifEmpty { "Email Server" }}?", "Remove", "Servera forgets it and its password. Invitations are then links that you send yourself.") {
        home.client.removeEmailServer()
        dismiss()
        saved()
    }
    suspend fun run(test: Boolean) = tried.run(if (test) { { home.client.checkEmailServer(input) } } else null) {
        home.client.saveEmailServer(input, server)
        home.act {
            if (test) delay(Tried.SEEN)
            if (back == null) dismiss()
            saved()
        }
    }
    DialogFrame(title, text, actions = buildList {
        if (server.configured && back == null) add { DialogButton("Remove…", Kind.Ghost) { val why = channels.stillSending; if (why == null) removing = true else refused = why } }
        add { DialogButton(if (back == null) "Cancel" else "Back", leaves = back == null) { if (back != null) back() else dismiss() } }
        if (tried.problem != null && tried.answer.isNotEmpty()) add { WorkButton("Save Anyway") { run(false) } }
        add { WorkButton("Test and Save", Kind.Primary, done = "Sent") { run(true) } }
    }) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            FormField("Host", wants = if (input.host.isEmpty()) "Enter the host" else null) { Field("Host", host, { host = it }, prompt = "smtp.example.com", focusesFirst = !server.configured, keyboard = KeyboardType.Uri) }
            FieldRow(fields = arrayOf(
                { m -> FormField("Port", wants = if (input.port in 1..65535) null else "From 1 to 65535", modifier = m) { Field("Port", port, { typed -> port = typed.filter { it in '0'..'9' } }, keyboard = KeyboardType.Number) } },
                { m -> FormField("Security", modifier = m) { PickerButton("Security", input.tls, listOf("starttls" to "STARTTLS", "tls" to "TLS", "none" to "None"), asField = true) { tls = it } } },
            ))
            FormField("Username") { Field("Username", username, { username = it }, keyboard = KeyboardType.Email) }
            FormField("Password", wants = if (input.username.isEmpty() || password.isNotEmpty() || kept) null else "Enter the password") {
                Field("Password", password, { password = it }, prompt = if (kept) "Unchanged" else "", secure = true)
            }
            FormField("From", hint = home.session.user?.let { "The test goes to ${it.email}." }, wants = if ("@" in input.from) null else "Enter an address") {
                Field("From", from ?: if ("@" in username) username else "", { from = it }, prompt = "servera@example.com", keyboard = KeyboardType.Email)
            }
            tried.Note()
            RedLine(refused)
        }
    }
}
