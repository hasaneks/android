package build.servera.app.pages.database

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import build.servera.app.model.LocalHome
import build.servera.app.model.ProjectModel
import build.servera.app.pages.service.does
import build.servera.app.pages.servicesettings.SwitchControlRow
import build.servera.app.pages.servicesettings.anchored
import build.servera.core.CanvasService
import build.servera.core.Format
import build.servera.core.ServicePlace
import build.servera.core.Tone
import build.servera.core.database.DatabaseKind
import build.servera.core.database.DatabasePooling
import build.servera.core.database.DatabaseWay
import build.servera.core.database.databaseVariables
import build.servera.core.health.moved
import build.servera.core.words
import build.servera.design.Button
import build.servera.design.Chevron
import build.servera.design.Confirm
import build.servera.design.CopyButton
import build.servera.design.Dialog
import build.servera.design.DialogFrame
import build.servera.design.DialogSize
import build.servera.design.Hairline
import build.servera.design.IconButton
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.LocalDismiss
import build.servera.design.LocalWide
import build.servera.design.Medium
import build.servera.design.PageError
import build.servera.design.Pane
import build.servera.design.PaneRow
import build.servera.design.Scale
import build.servera.design.Segmented
import build.servera.design.Size
import build.servera.design.Skeleton
import build.servera.design.Step
import build.servera.design.StepButton
import build.servera.design.Switch
import build.servera.design.Text
import build.servera.design.fieldGround
import build.servera.design.type
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** Everything a client asks for, a press away beside the database's state. For those who may read its variables. */
@Composable
fun ConnectButton(project: ProjectModel, item: CanvasService) {
    var open by remember { mutableStateOf(false) }
    if (LocalHome.current.session.role == "viewer" || DatabaseKind.of(item.service) == null) return
    Button("Connect", modifier = Modifier.testTag("connect")) { open = true }
    if (open) Dialog({ open = false }, DialogSize.Large) { ConnectionDialog(remember { DatabaseSettings(project, item) }) }
}

/**
 * How a database is reached, in one line: its connection string without the password, the public one where it has
 * one. `otherwise` stands there for whoever may not read it, and for one Servera does not know.
 */
@Composable
fun ConnectionString(project: ProjectModel, item: CanvasService, otherwise: @Composable () -> Unit) {
    val wide = LocalWide.current
    val reads = LocalHome.current.session.role != "viewer" && DatabaseKind.of(item.service) != null && item.condition.now != "none"
    var way by remember(item.id) { mutableStateOf<DatabaseWay?>(null) }
    var failed by remember(item.id) { mutableStateOf(false) }
    // Another deployment may have come with another password or another way in.
    LaunchedEffect(item.id, item.deployment?.id, reads) {
        if (!reads) return@LaunchedEffect
        try {
            way = DatabaseWay.all(item.service, project.client.databaseVariables(item.id, project.query)).lastOrNull { it.kind != DatabaseWay.Kind.Pooled }
            failed = way == null
        } catch (e: CancellationException) { throw e } catch (_: Exception) { failed = true }
    }
    val now = way
    if (!reads || failed && now == null) return otherwise()
    Pane {
        Row(Modifier.fillMaxWidth().heightIn(min = Size.Row).padding(start = 20.dp, end = 10.dp).testTag("connection-string"), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            if (now == null) Skeleton(288.dp, modifier = Modifier.weight(1f, fill = false)) else {
                val text = now.url ?: "${now.host}:${now.port}"
                val masked = DatabaseWay.masked(text)
                val kind: @Composable () -> Unit = { if (now.kind == DatabaseWay.Kind.Inside) Text("Private", Step.Body, ink = Inks.FgMuted) }
                // A phone has no room beside it: the whole string is shown, and what it is comes below.
                Column(Modifier.weight(1f).padding(vertical = if (wide) 0.dp else 12.dp)) {
                    Text(
                        if (wide) masked else masked.replace("@", "@\u200B"), Step.Body, Medium, Inks.Fg, Modifier.semantics { contentDescription = masked },
                        lines = if (wide) 1 else Int.MAX_VALUE, overflow = TextOverflow.MiddleEllipsis,
                    )
                    if (!wide) kind()
                }
                if (wide) kind()
                CopyButton(text, "Copy Connection String", secret = true)
            }
        }
    }
}

@Composable
private fun ConnectionDialog(settings: DatabaseSettings) {
    var ways by remember { mutableStateOf<List<DatabaseWay>?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var picked by remember { mutableStateOf(DatabaseWay.Kind.Inside) }
    suspend fun read() {
        failure = null
        try { ways = DatabaseWay.all(settings.service, settings.variables()) } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = e.words }
    }
    LaunchedEffect(settings) { read() }
    DialogFrame("Connect to ${settings.service.name}") {
        val all = ways
        val way = all?.firstOrNull { it.kind == picked } ?: all?.firstOrNull()
        val why = failure
        if (all != null && way != null) Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (all.size > 1) Segmented("From", picked, all.map { it.kind to it.kind.label }) { picked = it }
            Facts(settings, way, all)
        } else if (why != null) Box(Modifier.fillMaxWidth().heightIn(min = 280.dp)) { PageError(why) { read() } }
        else Column(Modifier.clearAndSetSemantics { contentDescription = "Loading" }) {
            listOf(200, 176, 200, 40, 64, 80, 48).forEachIndexed { i, width ->
                if (i > 0) Hairline()
                Row(Modifier.height(48.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Box(Modifier.width(84.dp)) { Skeleton(48.dp) }
                    Skeleton(width.dp)
                }
            }
        }
    }
}

@Composable
private fun Facts(settings: DatabaseSettings, way: DatabaseWay, among: List<DatabaseWay>) = Column {
    val route = LocalHome.current.route
    val dismiss = LocalDismiss.current
    var shown by remember { mutableStateOf(false) }
    val lines = buildList<@Composable () -> Unit> {
        way.url?.let { url -> add { FactLine("URL", if (shown) url else DatabaseWay.masked(url), url, secret = true) } }
        way.reference?.let { add { FactLine("Reference", it, it) } }
        add { FactLine("Host", way.host, way.host) }
        add { FactLine("Port", way.port, way.port) }
        add { FactLine("User", way.user, way.user) }
        val password = way.password
        if (password == null) add { FactLine("Password", "Sealed") }
        else add { FactLine("Password", if (shown) password else DatabaseWay.DOTS, password, secret = true) { IconButton(if (shown) Icons.EyeOff else Icons.Eye, if (shown) "Hide" else "Show", 16.dp) { shown = !shown } } }
        way.database?.let { add { FactLine("Database", it, it) } }
        if (!settings.isStandby && among.none { it.kind == DatabaseWay.Kind.Outside }) add {
            Row(Modifier.clickable(null, null, onClickLabel = "Open Networking", role = Role.Button) {
                dismiss()
                route.settle { it.copy(servicePlace = ServicePlace.Settings, section = "networking") }
            }, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { FactLine("Public", "Off") }
                Chevron()
            }
        }
    }
    lines.forEachIndexed { i, line -> if (i > 0) Hairline(); line() }
}

/** One thing a client asks for, and its copy. Without `copies` it is only said. An address may break anywhere on a phone. */
@Composable
fun FactLine(name: String, text: String, copies: String? = null, column: Dp = 84.dp, secret: Boolean = false, end: (@Composable () -> Unit)? = null) =
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Text(name, Step.Body, ink = Inks.FgMuted, lines = 2, modifier = Modifier.width(column))
        Text(
            remember(text) { if (copies == null) text else text.toList().joinToString("\u200B") }, if (copies == null) Step.Body else Step.Caption, ink = if (copies == null) Inks.FgMuted else Inks.Fg, mono = copies != null,
            modifier = Modifier.weight(1f).padding(vertical = 8.dp).semantics { contentDescription = text },
        )
        Row(Modifier.offset(x = 10.dp)) {
            end?.invoke()
            if (copies != null) CopyButton(copies, "Copy $name", secret = secret)
        }
    }

/** A new password, set in the database and in every service that uses it. */
@Composable
fun PasswordRow(settings: DatabaseSettings) {
    var asking by remember { mutableStateOf(false) }
    val last = settings.rotation
    val busy = last?.status == "running"
    val name = settings.service.name
    if (!LocalHome.current.session.isWorkspaceAdmin && !busy) return
    PaneRow(
        "Password", note = if (busy) last?.steps?.lastOrNull() else if (last?.status == "failed") "The last reset failed: ${last.error ?: "no reason was given"}" else null,
        tone = if (last?.status == "failed") Tone.Danger else null, value = if (last?.status == "succeeded") "Changed ${Format.ago(last.finishedAt ?: last.startedAt)}" else null,
        modifier = Modifier.anchored("password").then(if (settings.running || busy) Modifier else Modifier.semantics { stateDescription = "The database has to be running" }),
        trail = { if (busy) BusyWords("Resetting…") else Button("Reset…", scale = Scale.Small, enabled = settings.running) { asking = true } },
    )
    if (asking) Confirm(
        "Reset the Password of $name?", "Reset", { asking = false },
        "The services that use it are deployed again with the new one. Open connections stay; new ones fail until then, usually for less than a minute.", danger = false,
    ) {
        owner("Reset the password of $name")
        settings.resetPassword()
    }
}

/**
 * PgBouncer beside a Postgres (ADR 0062). It takes effect as it is switched, without a deploy; apps go through it
 * once they use its reference, which stands under the switch while it is on.
 */
@Composable
fun PoolingRows(settings: DatabaseSettings) {
    val home = LocalHome.current
    val may = home.session.role != "viewer"
    val now = settings.pooling
    fun save(next: DatabasePooling) { home.does { settings.setPooling(next) } }
    if (may && now != null) SwitchControlRow("Connection pooling", now.enabled, modifier = Modifier.anchored("pooling")) { settings.setPooling(DatabasePooling(it, now.poolSize)) }
    else if (may) PaneRow("Connection pooling", modifier = Modifier.anchored("pooling"), trail = { Switch(false, "Connection pooling", enabled = false) {} })
    else PaneRow("Connection pooling", value = now?.let { if (it.enabled) "On" else "Off" }, modifier = Modifier.anchored("pooling"))
    if (now?.enabled != true) return
    val reference = "\${{${settings.service.name}.DATABASE_POOL_URL}}"
    PaneRow("Pooled connection", trail = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (LocalWide.current) Text(reference, Step.Caption, ink = Inks.FgMuted, mono = true, lines = 1, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.widthIn(max = 320.dp))
            Box(Modifier.offset(x = 10.dp)) { CopyButton(reference, "Copy Reference") }
        }
    })
    // What was typed last is not to switch it on again.
    if (may) PoolSize(now.size) { if (settings.pooling?.enabled == true) save(DatabasePooling(true, it)) } else PaneRow("Pool size", value = Format.count(now.size))
}

/** How many of the database's connections it shares out. Saved once the typing or stepping stops. */
@Composable
private fun PoolSize(size: Int, save: (Int) -> Unit) {
    var typed by remember { mutableStateOf<String?>(null) }
    var focused by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val number = (typed ?: size.toString()).toIntOrNull()?.takeIf { it in DatabasePooling.range }
    val wrong = number == null && !typed.isNullOrEmpty()
    // A lambda and no function: a reference to a local function equals the one before it, and the number it knew would stay the first.
    val settle: () -> Unit = settle@{
        if (typed == null || number == null) return@settle
        if (number != size) save(number)
        typed = null
    }
    val leave by rememberUpdatedState(settle)
    DisposableEffect(Unit) { onDispose { leave() } }
    LaunchedEffect(typed) { if (typed != null) { delay(900); leave() } }
    fun move(up: Boolean) { typed = DatabasePooling.moved(number ?: size, up).toString() }
    PaneRow("Pool size", note = if (wrong) "Between 1 and 1,000" else null, tone = if (wrong) Tone.Danger else null, trail = {
        Row(Modifier.fieldGround(focused, wrong), verticalAlignment = Alignment.CenterVertically) {
            StepButton(Icons.Minus, "Fewer connections", enabled = number != null && number > DatabasePooling.range.first) { move(false) }
            BasicTextField(
                typed ?: size.toString(), { text -> typed = text.filter(Char::isDigit) },
                Modifier.width(48.dp).onFocusChanged {
                    if (focused && !it.isFocused) { if (typed?.isEmpty() == true) typed = null else settle() }
                    focused = it.isFocused
                }.onPreviewKeyEvent {
                    if (it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (it.key) {
                        Key.DirectionUp -> { move(true); true }
                        Key.DirectionDown -> { move(false); true }
                        Key.Escape -> if (typed == null) false else { typed = null; true }
                        else -> false
                    }
                }.semantics { contentDescription = "Pool size" },
                textStyle = type(Step.Body, color = Inks.Fg.color).copy(textAlign = TextAlign.Center), singleLine = true, cursorBrush = SolidColor(Inks.Fg.color),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
            )
            StepButton(Icons.Plus, "More connections", enabled = number != null && number < DatabasePooling.range.last) { move(true) }
        }
    })
}
