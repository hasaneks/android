package build.servera.app.pages.settings.updates

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import build.servera.app.frame.WhileSeen
import build.servera.app.model.LocalHome
import build.servera.app.pages.service.FirstFit
import build.servera.app.pages.service.MoreButton
import build.servera.app.pages.settings.ReadsAgain
import build.servera.app.pages.settings.rememberOpener
import build.servera.core.Tone
import build.servera.core.said
import build.servera.core.settings.AutoLine
import build.servera.core.settings.RunningVersion
import build.servera.core.settings.UpgradeStanding
import build.servera.core.settings.UpgradeState
import build.servera.core.settings.UpgradeStep
import build.servera.core.settings.Version
import build.servera.core.settings.startUpgrade
import build.servera.core.settings.stopUpdatingByItself
import build.servera.core.settings.upgradeServers
import build.servera.design.Button
import build.servera.design.Dialog
import build.servera.design.DialogFrame
import build.servera.design.DialogSize
import build.servera.design.Dot
import build.servera.design.DrawnCheck
import build.servera.design.FoldRow
import build.servera.design.Groups
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalWide
import build.servera.design.MenuItem
import build.servera.design.PageError
import build.servera.design.Pane
import build.servera.design.PaneRow
import build.servera.design.Semibold
import build.servera.design.Size
import build.servera.design.Skeleton
import build.servera.design.SkeletonRows
import build.servera.design.Step
import build.servera.design.Switch
import build.servera.design.Text
import build.servera.design.WorkButton
import build.servera.design.asSentence
import build.servera.design.largeType
import build.servera.design.now
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant

private enum class Ask(val size: DialogSize) { Upgrade(DialogSize.Small), Servers(DialogSize.Small), News(DialogSize.Large), Terminal(DialogSize.Large), Last(DialogSize.Large), Auto(DialogSize.Medium) }

/** What the head says of where the installation stands. */
private class Says(
    val tone: Tone, val title: String, val aside: String? = null,
    /** The one sentence it takes, where it takes one. */
    val why: String? = null,
    /** It goes on now, since when. */
    val busy: Boolean = false, val since: Instant? = null,
    /** Something just ended well: a check instead of the dot. */
    val done: Boolean = false,
)

/**
 * Which version runs and, when there is something to do about it, the one thing to do. Upgrading (ADR 0022,
 * ADR 0070) shows its steps, waits while Servera restarts, and goes on when the new version answers.
 */
@Composable
fun UpdatesPane() {
    val home = LocalHome.current
    val client = home.client
    val open = rememberOpener()
    val upgrades = remember(client) { Upgrades(client) }
    var asking by remember { mutableStateOf<Ask?>(null) }
    var turningOff by remember { mutableStateOf(false) }
    // Why it could not be turned off.
    var refused by remember { mutableStateOf<String?>(null) }
    // A press starts the watching anew, at the pace of what it started.
    var round by remember { mutableIntStateOf(0) }
    WhileSeen(round) { upgrades.watch { home.model.loadVersion() } }
    ReadsAgain { upgrades.read() }

    val v = upgrades.version
    val u = upgrades.upgrade
    if (v == null || u == null) {
        val failure = upgrades.failure
        if (failure != null) PageError(failure) { upgrades.read(); round++ }
        else Groups {
            Row(Modifier.height(Size.Button), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) { Skeleton(12.dp, 12.dp, 6.dp); Skeleton(208.dp, 20.dp) }
            SkeletonRows(1)
        }
        return
    }

    val plainly = UpgradeStanding.of(v, u)
    // Servera itself did not answer the check: what stood there before is not news of now.
    val at = upgrades.unanswered?.takeIf { plainly.isQuiet }?.let(UpgradeStanding::Unreachable) ?: plainly

    suspend fun checkNow() {
        try { upgrades.check() } catch (e: CancellationException) { throw e } catch (e: Exception) {
            // Something more important stands in the head, so a failure is said beside it.
            if (!plainly.isQuiet) home.toasts.show("Could not check for updates: ${e.said}", Tone.Danger)
        }
    }
    suspend fun turnOff() {
        turningOff = true
        try {
            client.stopUpdatingByItself()
            upgrades.read()
        } catch (e: CancellationException) { throw e } catch (e: Exception) { refused = e.said } finally { turningOff = false }
    }
    /** The page shows what was just started before the dialog goes. */
    suspend fun started() {
        upgrades.read()
        round++
        asking = null
    }

    Groups {
        Head(
            if (upgrades.checking) Says(Tone.Neutral, "Checking for updates", Version.plain(v.current), busy = true) else says(at, v, u, upgrades.away, upgrades.greets),
            action = when {
                at is UpgradeStanding.New && u.available -> { { Button("Update", Kind.Primary) { asking = Ask.Upgrade } } }
                at is UpgradeStanding.Failed && u.available -> { { Button("Try Again", Kind.Primary) { asking = Ask.Upgrade } } }
                at is UpgradeStanding.Behind && at.servers.any { it.online } -> { { Button(if (at.servers.size == 1) "Update Server" else "Update Servers", Kind.Primary) { asking = Ask.Servers } } }
                at is UpgradeStanding.Unreachable -> { { WorkButton("Try Again") { checkNow() } } }
                else -> null
            },
            menu = menu(at, v, u, upgrades.greets, { asking = it }, { open(it) }) { home.scope.launch { checkNow() } },
        )
        when {
            at is UpgradeStanding.Upgrading -> if (at.serversOnly) {
                // A server alone is in the head already.
                if (u.ownServers(v).size > 1) ServerSteps(v, u)
            } else {
                UpgradeSteps(u, UpgradeStep.of(u, upgrades.away, at.to))
                LogPane(u.status?.log)
            }
            at is UpgradeStanding.Failed -> LogPane(at.log)
            at is UpgradeStanding.Behind && at.servers.size > 1 -> Pane {
                for (n in at.servers) PaneRow(n.name, if (n.online) u.why(n.name) else "Offline", if (n.online) Tone.Danger else null, "${Version.plain(n.version)} → ${Version.plain(v.current)}")
            }
            // Servera cannot move itself to the release: what to do instead is on the page.
            at is UpgradeStanding.New && !u.available -> UpgradeCommands(v, own = true, others = u.others.size)
        }
        if (at is UpgradeStanding.New) NewsPanes(v.behind.ifEmpty { listOf(at.release) })
        val installed = v.installed
        if (at == UpgradeStanding.Current && upgrades.greets && installed != null) NewsPanes(listOf(installed), before = false)
        if (Version.isRelease(v.current) && !u.underWay && (v.checkEnabled || u.auto != null)) Pane {
            // Turning it on, or moving the window, takes the password; turning it off does not.
            val line = AutoLine.of(v, u)
            val on = u.auto != null && !turningOff
            PaneRow("Update automatically", refused ?: line.note, if (refused != null) Tone.Danger else line.tone, line.next) {
                Switch(on, "Update automatically") {
                    refused = null
                    if (it) asking = Ask.Auto else home.saving.launch { turnOff() }
                }
            }
            if (on) u.auto?.hours?.let { PaneRow("Update window", value = it.words, whole = true, onClick = { asking = Ask.Auto }) }
        }
    }

    Dialog(asking, { asking = null }, asking?.size ?: DialogSize.Large) { ask ->
        when (ask) {
            Ask.Upgrade -> v.latest?.let { release ->
                UpgradeQuestion("Update to ${Version.plain(release.version)}?", u.scope) { client.startUpgrade(release.version, it); started() }
            }
            Ask.Servers -> {
                val one = (plainly as? UpgradeStanding.Behind)?.servers?.singleOrNull()?.name
                UpgradeQuestion("Update ${one ?: "the servers"} to ${Version.plain(v.current)}?", "Apps keep running.") { client.upgradeServers(it); started() }
            }
            Ask.News -> if (plainly is UpgradeStanding.Failed) NewsDialog(plainly.to, v.behind.ifEmpty { listOfNotNull(v.latest) }) else NewsDialog(v.current, listOfNotNull(v.installed))
            Ask.Terminal -> DialogFrame("Update from a Terminal", "It does the same as the button, with the backup first.") { UpgradeCommands(v, own = plainly !is UpgradeStanding.Behind, others = u.others.size) }
            Ask.Last -> DialogFrame("Last Update", u.last()) { u.status?.log?.ifEmpty { null }?.let { UpgradeLog(it) } }
            Ask.Auto -> AutoUpdateDialog(v.current, u.auto) { upgrades.read() }
        }
    }
}

private fun says(at: UpgradeStanding, v: RunningVersion, u: UpgradeState, away: Boolean, greets: Boolean): Says {
    val version = Version.plain(v.current)
    return when (at) {
        is UpgradeStanding.Upgrading -> Says(
            Tone.Warning, if (at.serversOnly) "Updating ${u.ownServers(v).singleOrNull() ?: "the servers"}" else "Updating to ${Version.plain(at.to)}",
            why = if (away) "Servera is restarting. This page comes back by itself." else "Apps keep running, and you can leave this page.",
            busy = true, since = if (at.serversOnly) null else u.plan?.startedAt ?: Version.date(u.status?.startedAt),
        )
        is UpgradeStanding.Failed -> Says(Tone.Danger, "The update to ${Version.plain(at.to)} failed", "still on $version", at.why)
        is UpgradeStanding.New -> Says(
            if (v.mustUpdate) Tone.Warning else Tone.Success, "${Version.plain(at.release.version)} is available", "you run $version",
            if (!u.available) u.reason?.asSentence else if (v.mustUpdate) v.urgency else null,
        )
        is UpgradeStanding.Behind -> {
            val why = at.servers.firstNotNullOfOrNull { if (it.online) u.why(it.name) else null }
            val tone = if (why == null) Tone.Warning else Tone.Danger
            val one = at.servers.singleOrNull()
            if (one == null) Says(tone, "${at.servers.size} servers run an older Servera")
            else Says(tone, "${one.name} runs an older Servera", "${Version.plain(one.version)} → $version", if (one.online) why else "It is offline. Update it once it is back.")
        }
        UpgradeStanding.Source -> Says(Tone.Neutral, "Development build", version.takeIf { it != "dev" })
        UpgradeStanding.Off -> Says(Tone.Neutral, "Checks for updates are off", version, "SERVERA_UPDATE_CHECK is off on the server.")
        is UpgradeStanding.Unreachable -> Says(Tone.Neutral, "Could not check for updates", version, Version.unreachable(at.why))
        UpgradeStanding.Unchecked -> Says(Tone.Neutral, "Not checked yet", version)
        UpgradeStanding.Current -> if (greets) Says(Tone.Success, "Servera is on $version", done = true) else Says(Tone.Success, "Up to date", version)
    }
}

/** What else can be done about it; null when there is nothing. */
private fun menu(
    at: UpgradeStanding, v: RunningVersion, u: UpgradeState, greets: Boolean, ask: (Ask) -> Unit, open: (String) -> Unit, check: () -> Unit,
): (@Composable ColumnScope.() -> Unit)? {
    if (!Version.isRelease(v.current) || at is UpgradeStanding.Upgrading) return null
    val new = at as? UpgradeStanding.New
    val failed = at is UpgradeStanding.Failed
    val news = failed || new == null && v.installed != null && !greets
    val checks = at !is UpgradeStanding.Unreachable && v.checkEnabled
    val terminal = at is UpgradeStanding.Behind || v.updateAvailable && !(new != null && !u.available)
    val last = !failed && u.status != null
    if (!news && new == null && !checks && !terminal && !last) return null
    return {
        if (news) MenuItem("What’s New") { ask(Ask.News) }
        if (new != null) MenuItem("Open on GitHub") { open(new.release.url) }
        if (checks) MenuItem("Check Now", onClick = check)
        if (terminal) MenuItem("Update from a Terminal…") { ask(Ask.Terminal) }
        if (last) MenuItem("Last Update…") { ask(Ask.Last) }
    }
}

/** Where the installation stands, and the one thing to do about it. On a phone the button comes after the words. */
@Composable
private fun Head(says: Says, action: (@Composable () -> Unit)?, menu: (@Composable ColumnScope.() -> Unit)?) {
    val wide = LocalWide.current
    val height = if (largeType) Size.Button * 1.5f else Size.Button
    Column {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            Row(Modifier.weight(1f).padding(top = 3.dp), Arrangement.spacedBy(14.dp)) {
                Box(Modifier.width(12.dp).height(height), Alignment.Center) { if (says.done) DrawnCheck(20.dp, Inks.Success) else Dot(says.tone, says.busy, 12.dp) }
                @Composable fun title(lines: Int) = Box(Modifier.heightIn(min = height), Alignment.CenterStart) { Text(says.title, Step.Heading, Semibold, Inks.Fg, lines = lines, header = true) }
                @Composable fun aside(lines: Int) {
                    val text = if (says.since != null) running(says.since, now(Duration.ofSeconds(1), says.since)) else says.aside ?: return
                    Text(text, Step.Lead, ink = Inks.FgMuted, tabular = true, lines = lines)
                }
                FirstFit(Modifier.weight(1f), {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) { title(1); aside(1) }
                }, { Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { title(Int.MAX_VALUE); aside(Int.MAX_VALUE) } })
            }
            if (wide && action != null) Box(Modifier.heightIn(min = Size.Target), Alignment.Center) { action() }
            if (menu != null) MoreButton("updates-more", menu)
        }
        if (says.why != null) Text(says.why, Step.Body, ink = if (says.tone == Tone.Danger) Inks.Danger else Inks.FgMuted, modifier = Modifier.padding(start = 26.dp, top = if (wide) 4.dp else 8.dp))
        if (!wide && action != null) Box(Modifier.padding(start = 26.dp, top = 20.dp)) { action() }
    }
}

/** How long it has been going on: "1:05". */
private fun running(since: Instant, now: Instant): String {
    val s = maxOf(0, Duration.between(since, now).seconds)
    return if (s < 3600) "%d:%02d".format(s / 60, s % 60) else "%d:%02d:%02d".format(s / 3600, s % 3600 / 60, s % 60)
}

/** An upgrade from the click until every server runs the new version, one row a step. */
@Composable
private fun UpgradeSteps(u: UpgradeState, now: UpgradeStep) {
    val others = u.others.size
    val order = if (others > 0) UpgradeStep.entries else UpgradeStep.entries - UpgradeStep.Servers
    // Without another server, Servera answering on the new version ends the last step.
    val at = order.indexOf(now).let { if (it < 0) order.size else it }
    val left = u.leftBehind
    Pane {
        order.forEachIndexed { i, step ->
            val servers = step == UpgradeStep.Servers && i == at
            StepRow(
                step.label, if (i < at) UpgradeState.Stage.Done else if (i == at) UpgradeState.Stage.Now else UpgradeState.Stage.Later,
                if (servers) "${minOf(others, u.nodesDone.size + 1)} of $others" else null, if (servers) left?.first else null, left?.second ?: Tone.Danger,
            )
        }
    }
}

@Composable
private fun ServerSteps(v: RunningVersion, u: UpgradeState) = Pane {
    for ((name, stage) in u.ownSteps(v)) StepRow(name, stage, if (u.nodes.any { it.name == name && !it.online }) "Offline" else null, if (stage == UpgradeState.Stage.Failed) u.why(name) else null)
}

/** A step of what takes a while. `tone` is that of `why`. */
@Composable
internal fun StepRow(title: String, stage: UpgradeState.Stage, value: String? = null, why: String? = null, tone: Tone? = Tone.Danger) = PaneRow(
    title, why, tone, value, modifier = Modifier.alpha(if (stage == UpgradeState.Stage.Later) 0.6f else 1f).semantics { stateDescription = stage.says },
    lead = {
        Box(Modifier.width(16.dp), Alignment.Center) {
            when (stage) {
                UpgradeState.Stage.Done -> DrawnCheck(16.dp, Inks.Success)
                UpgradeState.Stage.Now -> Dot(Tone.Warning, busy = true)
                UpgradeState.Stage.Failed -> Dot(Tone.Danger)
                UpgradeState.Stage.Later -> Dot(Tone.Neutral)
            }
        }
    },
)

/** What the upgrader wrote, behind one row. */
@Composable
private fun LogPane(text: String?) { if (!text.isNullOrBlank()) Pane { FoldRow("Log") { UpgradeLog(text) } } }
