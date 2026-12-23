package build.servera.app.pages.settings.notifications

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import build.servera.app.frame.WhileSeen
import build.servera.app.model.LocalHome
import build.servera.core.APIClient
import build.servera.core.Tone
import build.servera.core.said
import build.servera.core.settings.Channel
import build.servera.core.settings.ChannelKind
import build.servera.core.settings.ChannelTarget
import build.servera.core.settings.NotificationSettings
import build.servera.core.settings.TelegramLookup
import build.servera.core.settings.TelegramLookup.Chat
import build.servera.core.settings.isBotToken
import build.servera.core.settings.line
import build.servera.core.settings.telegram
import build.servera.design.DialogButton
import build.servera.design.DialogFrame
import build.servera.design.Dot
import build.servera.design.Field
import build.servera.design.FormField
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LinkedText
import build.servera.design.NumberedSteps
import build.servera.design.PickList
import build.servera.design.Size
import build.servera.design.Spinner
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.TickLine
import build.servera.design.WantsLine
import build.servera.design.WorkButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * Who a bot is and which chats it can write to: by a token as typed, or else by the one a saved channel has.
 * While its chats are shown Telegram is asked again and again, so that a message to the bot turns up by itself.
 */
@Stable
class TelegramBot(channel: Channel?) {
    var token by mutableStateOf("")
        private set
    var found by mutableStateOf<TelegramLookup?>(null)
        private set
    private var failure by mutableStateOf<String?>(null)
    var looking by mutableStateOf(false)
        private set
    private val channel = channel?.id
    /** The chat a saved channel writes to. It stays on the list, even when Telegram does not mention it any more. */
    val current: Chat? = channel?.let { Chat(it.chatId.orEmpty(), it.chatName.orEmpty()) }
    var picked by mutableStateOf<Chat?>(null)
    /** A chat's id, typed instead of chosen. */
    var typed by mutableStateOf(current?.takeIf { it.title.isEmpty() }?.id)
    /** The chats there were at first: one that turns up later is the one that was just written to. */
    private var before by mutableStateOf<Set<String>?>(null)

    fun type(text: String) {
        if (text == token) return
        token = text
        found = null
        failure = null
        before = null
    }

    val plainToken: String get() = token.trim()
    private val looksRight: Boolean get() = isBotToken(plainToken)

    /** What is wrong with the token: Telegram's own word on it, or that it cannot be one. */
    fun problem(asked: Boolean): String? {
        if (plainToken.isNotEmpty() && !looksRight) return if (asked) "This is not a bot token. It looks like 123456789:AAH…" else null
        return failure ?: found?.takeIf { it.bot == null }?.problem?.line
    }

    val chats: List<Chat>
        get() {
            val list = found?.chats.orEmpty()
            return if (current == null || current.title.isEmpty() || list.any { it.id == current.id }) list else listOf(current) + list
        }
    val chat: Chat?
        get() {
            typed?.let { return Chat(it.trim()) }
            val list = found?.chats.orEmpty()
            return picked ?: current ?: before?.let { had -> list.firstOrNull { it.id !in had } } ?: list.singleOrNull()
        }

    /** Another program reads the bot's messages, or Telegram would not say. */
    val unlisted: Boolean get() = found?.let { it.bot != null && (it.listUnavailable == true || it.problem != null) } == true

    suspend fun look(client: APIClient) {
        if (!looksRight && (channel == null || plainToken.isNotEmpty())) return
        val asked = token
        looking = true
        try {
            val now = client.telegram(plainToken, channel)
            if (asked != token) return
            // Telegram did not say this once: what it said before still stands.
            if (now.bot != null && now.problem != null && found?.bot != null) return
            found = now
            failure = null
            if (now.bot != null && before == null) before = now.chats.map { it.id }.toSet()
        } catch (e: CancellationException) { throw e } catch (e: Exception) { if (asked == token && found == null) failure = e.said } finally { looking = false }
    }

    suspend fun watch(client: APIClient) {
        while (true) {
            look(client)
            if (found?.bot == null || found?.listUnavailable == true) return
            delay(3000)
        }
    }
}

/** The bot's token. Once Telegram knows it, the dialog goes on by itself. */
@Composable
fun TelegramTokenForm(bot: TelegramBot, back: () -> Unit, next: () -> Unit) {
    val client = LocalHome.current.client
    var asked by remember { mutableStateOf(false) }
    // Gone back to: this token is not left again by itself.
    val stays = remember { if (bot.found?.bot != null) bot.token else null }
    val latest by rememberUpdatedState(next)
    LaunchedEffect(bot.token) {
        if (stays == bot.token) return@LaunchedEffect
        bot.look(client)
        if (bot.found?.bot != null) latest()
    }
    DialogFrame("Connect Telegram", actions = listOf(
        { DialogButton("Back", onClick = back) },
        {
            WorkButton("Continue", Kind.Primary) {
                asked = true
                if (bot.found?.bot == null) bot.look(client)
                if (bot.found?.bot != null) next()
            }
        },
    )) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            NumberedSteps(listOf("Message [@BotFather](https://t.me/BotFather) in Telegram and send /newbot", "Give the bot a name and a username", "Copy the token it answers with"))
            TokenField(bot, asked, first = true) { asked = true }
        }
    }
}

@Composable
private fun TokenField(bot: TelegramBot, asked: Boolean, saved: Boolean = false, first: Boolean = false, pasted: () -> Unit) {
    val problem = bot.problem(asked)
    FormField("Bot token", error = problem, wants = if (!saved && bot.plainToken.isEmpty()) "Paste the token" else null) {
        Field("Bot token", bot.token, { typed ->
            // A pasted one is whole: what is wrong with it can be said at once.
            if (typed.length > bot.token.length + 8) pasted()
            bot.type(typed)
        }, prompt = if (saved) "Unchanged" else "123456789:AAH…", secure = true, wrong = problem != null, focusesFirst = first)
    }
}

/** Where a bot writes: the chats it is in, and the ways into another one. */
@Composable
fun TelegramForm(title: String, bot: TelegramBot, channel: Channel?, settings: NotificationSettings, back: Back, saved: (Channel, String?) -> Unit) {
    val client = LocalHome.current.client
    var asked by remember { mutableStateOf(false) }
    WhileSeen(bot.token) { bot.watch(client) }
    val chat = bot.chat
    val target = if (channel == null) ChannelTarget(botToken = bot.plainToken, chatId = chat?.id.orEmpty(), chatName = chat?.title.orEmpty()) else {
        val moved = chat?.takeIf { it.id != channel.chatId || it.title != channel.chatName.orEmpty() }
        ChannelTarget(botToken = bot.plainToken.ifEmpty { null }, chatId = moved?.id, chatName = moved?.title)
    }
    ChannelForm(title, ChannelKind.Telegram, channel, settings, target, back, saved) {
        if (channel == null) Chats(bot, first = true) else {
            TokenField(bot, asked, saved = true) { asked = true }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Chat", Step.Body, FontWeight.Medium, Inks.Fg)
                Chats(bot, first = false)
            }
        }
    }
}

@Composable
private fun Chats(bot: TelegramBot, first: Boolean) = Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    val chosen = bot.chat?.id.orEmpty()
    if (bot.typed != null || bot.unlisted) {
        if (bot.unlisted) Text(bot.found?.problem?.line ?: "Another program reads this bot’s messages, so its chats cannot be listed.", Step.Body, ink = Inks.FgMuted)
        FormField("Chat ID", hint = "A number such as -1001234567890, or a public channel’s @name.", wants = if (chosen.isEmpty()) "Enter an ID" else null) {
            Field("Chat ID", bot.typed ?: bot.current?.id.orEmpty(), { bot.typed = it }, mono = true, focusesFirst = first)
        }
        if (!bot.unlisted) Box(Modifier.clickable(role = Role.Button) { bot.typed = null }.heightIn(min = Size.Target), Alignment.CenterStart) {
            Text(AnnotatedString("Choose from List", SpanStyle(textDecoration = TextDecoration.Underline)), Step.Body, FontWeight.Medium, Inks.Fg)
        }
        return@Column
    }
    val name = bot.found?.bot?.username
    WantsLine("Chat", if (bot.found?.bot == null || chosen.isNotEmpty()) null else if (bot.chats.isEmpty()) "Send the bot a message first" else "Choose a chat") {
        if (bot.chats.isNotEmpty()) Box(Modifier.selectableGroup()) {
            PickList { for (chat in bot.chats) TickLine(chat.title.ifEmpty { chat.id }, chosen == chat.id, value = chat.kind, one = true) { bot.picked = chat } }
        } else if (name != null) Row(Modifier.heightIn(min = Size.Target), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Dot(Tone.Warning, busy = true)
            Text("Waiting for a message to @$name", Step.Body, ink = Inks.Fg)
        } else if (bot.looking) Box(Modifier.heightIn(min = Size.Target), Alignment.CenterStart) { Spinner() }
    }
    if (name == null) return@Column
    val browser = LocalUriHandler.current
    val here = remember(browser) { object : UriHandler { override fun openUri(uri: String) { if (uri == TYPE_ID) bot.typed = "" else browser.openUri(uri) } } }
    CompositionLocalProvider(LocalUriHandler provides here) {
        LinkedText("${if (bot.chats.isEmpty()) "" else "Not here? "}[Message it](https://t.me/$name?start=servera), [add it to a group](https://t.me/$name?startgroup=servera) or [enter an ID]($TYPE_ID).", Step.Body, Inks.FgMuted)
    }
}

/** The one of the words' links that leads to a field here. */
private const val TYPE_ID = "servera-type:id"
