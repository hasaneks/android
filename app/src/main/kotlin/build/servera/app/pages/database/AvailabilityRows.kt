package build.servera.app.pages.database

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import build.servera.app.model.LocalHome
import build.servera.app.pages.servicesettings.anchored
import build.servera.core.HomePlace
import build.servera.core.Tone
import build.servera.core.database.Standby
import build.servera.core.said
import build.servera.core.service.problem
import build.servera.core.service.reason
import build.servera.design.Button
import build.servera.design.CancelButton
import build.servera.design.CodeBlock
import build.servera.design.Confirm
import build.servera.design.Dialog
import build.servera.design.DialogFrame
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.LocalWide
import build.servera.design.MenuItem
import build.servera.design.MenuSection
import build.servera.design.NumberedSteps
import build.servera.design.Pane
import build.servera.design.PaneRow
import build.servera.design.RowMenu
import build.servera.design.Scale
import build.servera.design.Skeleton
import build.servera.design.Spinner
import build.servera.design.Switch
import build.servera.design.WorkButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** The database's server is lost, and its standby can become the database: said first, and alone. */
@Composable
fun PrimaryLost(settings: DatabaseSettings) {
    val s = settings.standby ?: return
    val session = LocalHome.current.session
    var asking by remember { mutableStateOf(false) }
    val lost = s.primaryNode ?: "Its server"
    val standby = s.node ?: "another server"
    val name = settings.service.name
    Pane {
        PaneRow(
            "$lost is lost", note = if (s.takesOverAlone) "The standby on $standby takes over by itself once most servers agree." else "The standby on $standby can take over.", tone = Tone.Danger, whole = true,
            trail = if (!session.isAdmin) null else { { Button("Take Over…", Kind.Danger, Scale.Small) { asking = true } } },
        )
    }
    if (asking) Confirm(
        "Is $lost Really Off?", "Take Over", { asking = false },
        "The standby on $standby becomes $name, with its name, address and variables. If $lost still runs somewhere, cut off, what it writes there is lost.", typing = name,
    ) {
        owner("Make the standby $name")
        settings.promote()
    }
}

/** A copy of a Postgres on another server that follows it (ADR 0032), and whether it takes over by itself. */
@Composable
fun AvailabilityRows(settings: DatabaseSettings) {
    val route = LocalHome.current.route
    val here = Modifier.anchored("standby")
    val of = settings.service.standbyOf
    val s = settings.standby
    val failure = settings.standbyFailure
    when {
        of != null -> {
            val database = settings.project.item(of)?.service
            if (database == null) PaneRow("Standby of", value = "another database", modifier = here)
            else PaneRow("Standby of", value = database.name, modifier = here, onClick = { route.settle { it.leavingService().copy(service = of) } })
        }
        s != null -> {
            if (s.state == "none") NoStandby(settings, s, here) else StandbyRow(settings, s, here)
            s.takeover?.takeIf { s.state != "none" || it.automatic }?.let { TakeoverRow(settings, s, it) }
            for (data in s.previous) key(data.docker) { LeftBehind(data) }
        }
        failure != null -> PaneRow("Standby", note = failure, tone = Tone.Danger, modifier = here, trail = { WorkButton("Try Again", scale = Scale.Small) { settings.loadStandby() } })
        else -> PaneRow("Standby", modifier = here, trail = { Skeleton(96.dp) })
    }
}

private const val SECOND = "Needs a second server"

@Composable
private fun NoStandby(settings: DatabaseSettings, status: Standby, modifier: Modifier) {
    val home = LocalHome.current
    var open by remember { mutableStateOf(false) }
    // A phone has no room for it beside the name.
    val wide = LocalWide.current
    val reason = status.reason.orEmpty()
    when {
        !home.session.isAdmin -> PaneRow("Standby", value = "None", modifier = modifier)
        // The one thing it takes: another server.
        !status.canAdd && "second server" in reason ->
            PaneRow("Standby", note = if (wide) null else SECOND, value = if (wide) SECOND else null, modifier = modifier, onClick = { home.route.go { it.leavingProject().copy(home = HomePlace.Servers) } })
        !status.canAdd && "must be running" in reason -> PaneRow("Standby", value = "Needs a running database", modifier = modifier)
        status.canAdd -> PaneRow("Standby", modifier = modifier, trail = { Button("Add…", scale = Scale.Small) { open = true } })
        else -> PaneRow("Standby", note = if (reason.isEmpty()) null else "${reason.replaceFirstChar(Char::uppercase)}.", value = "None", modifier = modifier)
    }
    if (open) Dialog({ open = false }) { AddStandby(settings) }
}

@Composable
private fun AddStandby(settings: DatabaseSettings) {
    var failure by remember { mutableStateOf<String?>(null) }
    val dismiss = LocalDismiss.current
    DialogFrame("Add Standby", actions = listOf({ CancelButton() }, {
        WorkButton("Add Standby", Kind.Primary) {
            failure = null
            try { settings.addStandby(); dismiss() } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = e.said }
        }
    })) {
        Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
            NumberedSteps(listOf(
                "${settings.service.name} is copied to another server while it runs, and takes the same memory and disk there.",
                "The copy follows it: each write waits until both have it.", "If this server is lost, the copy takes over with nothing lost.",
            ))
            failure?.let { Trouble(it) }
        }
    }
}

@Composable
private fun StandbyRow(settings: DatabaseSettings, status: Standby, modifier: Modifier) {
    val home = LocalHome.current
    val wide = LocalWide.current
    var asking by remember { mutableStateOf(false) }
    val says = status.says
    val name = settings.service.name
    // A phone has no room for a server's name beside another: there it stands under the title.
    val under = !wide && says.problem == null
    val copy = status.standby?.id
    val menu = copy != null || home.session.isAdmin
    PaneRow(
        "Standby", note = if (under) says.value else says.problem, tone = if (under) null else Tone.Danger, value = if (says.busy || under) null else says.value, modifier = modifier,
        trail = if (!says.busy && !menu) null else { {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (says.busy) { if (wide) BusyWords(says.value) else Spinner(16.dp) }
                if (menu) RowMenu("More about the standby") {
                    if (copy != null) MenuItem("Open Standby") { home.route.settle { it.leavingService().copy(service = copy) } }
                    if (home.session.isAdmin) MenuSection(first = copy == null) { MenuItem("Remove Standby…", danger = true) { asking = true } }
                }
            }
        } },
    )
    if (asking) Confirm("Remove the Standby of $name?", "Remove", { asking = false }, "Its copy is deleted. A new one copies the database again.") {
        owner("Remove the standby of $name")
        settings.removeStandby()
    }
}

/** Automatic takeover: a majority of the servers decides, and nothing acknowledged is lost. */
@Composable
private fun TakeoverRow(settings: DatabaseSettings, status: Standby, takeover: Standby.Takeover) {
    val home = LocalHome.current
    var asking by remember { mutableStateOf(false) }
    var turningOn by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    val says = takeover.says()
    val title = "Take over automatically"
    fun turnOn() {
        failure = null
        turningOn = true
        home.saving.launch {
            try { settings.setTakeover(true) } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = e.said } finally { turningOn = false }
        }
    }
    PaneRow(
        title, note = failure ?: if (turningOn) "Asking the servers to vote, which takes up to a minute." else says?.text,
        tone = if (failure != null) Tone.Danger else if (!turningOn && says?.warning == true) Tone.Warning else null,
        value = if (home.session.isAdmin) null else if (takeover.automatic) "On" else "Off", modifier = takeover.decides?.let { Modifier.semantics { stateDescription = it } } ?: Modifier,
        trail = if (!home.session.isAdmin) null else { {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (turningOn) Spinner(14.dp)
                Switch(takeover.automatic || turningOn, title, enabled = !turningOn && (takeover.automatic || takeover.available)) { if (it) turnOn() else asking = true }
            }
        } },
    )
    if (asking) Confirm(
        "Turn Off Automatic Takeover?", "Turn Off", { asking = false },
        "If ${status.primaryNode ?: "its server"} is lost, ${settings.service.name} stays down until someone confirms the takeover.", danger = false,
    ) {
        failure = null
        settings.setTakeover(false)
    }
}

/** The data on a server the database left. Only a hand on that server can delete it. */
@Composable
private fun LeftBehind(data: Standby.Previous) {
    var open by remember { mutableStateOf(false) }
    PaneRow("Old data on ${data.on}", value = data.name, onClick = { open = true })
    if (open) Dialog({ open = false }) {
        DialogFrame("Old Data on ${data.on}", "A takeover left it there, in case something is missing. When nothing is, delete it on that server:") {
            CodeBlock("docker volume rm ${data.docker}", "Terminal")
        }
    }
}
