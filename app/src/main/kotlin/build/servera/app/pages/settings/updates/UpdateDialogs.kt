package build.servera.app.pages.settings.updates

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import build.servera.app.model.LocalHome
import build.servera.app.pages.settings.IdentityFields
import build.servera.core.said
import build.servera.core.settings.AutoHours
import build.servera.core.settings.Identity
import build.servera.core.settings.RunningVersion
import build.servera.core.settings.UpgradeState
import build.servera.core.settings.Version
import build.servera.core.settings.updateByItself
import build.servera.design.CancelButton
import build.servera.design.CodeBlock
import build.servera.design.CopyButton
import build.servera.design.DialogFrame
import build.servera.design.FieldRow
import build.servera.design.FormField
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.Medium
import build.servera.design.PickerButton
import build.servera.design.RedLine
import build.servera.design.Size
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.WorkButton
import build.servera.design.asSentence
import kotlinx.coroutines.CancellationException

/** A question the password answers: what will happen, then the password, then the act. `run` closes the dialog itself, once the page shows what it started. */
@Composable
fun UpgradeQuestion(title: String, text: String, run: suspend (Identity) -> Unit) {
    val twoStep = LocalHome.current.session.user?.twoStep == true
    var identity by remember { mutableStateOf(Identity()) }
    var failure by remember { mutableStateOf<String?>(null) }
    DialogFrame(title, text, actions = listOf(
        { CancelButton() },
        {
            WorkButton("Update", Kind.Primary) {
                failure = null
                try { run(identity) } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = e.said.asSentence }
            }
        },
    )) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            IdentityFields(identity, code = twoStep) { identity = it; failure = null }
            RedLine(failure)
        }
    }
}

/** The commands that do what the button does. `own`: Servera's own server, too. */
@Composable
fun UpgradeCommands(v: RunningVersion, own: Boolean, others: Int) = Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    val command = v.command
    if (own && command != null) CodeBlock(command, "On the server that runs Servera", copies = command)
    if (others > 0) {
        val agent = "sudo /opt/servera/upgrade.sh --agent-only --version ${if (own) v.latest?.version ?: v.current else v.current}"
        CodeBlock(agent, "${if (own) "Then on" else "On"} ${if (others == 1) "the other server" else "each other server"}", copies = agent)
    }
}

/** The upgrader's lines, from the end: what went wrong stands there. */
@Composable
fun UpgradeLog(text: String) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    val lines = text.trim()
    val scroll = rememberScrollState(Int.MAX_VALUE)
    LaunchedEffect(scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
    Box(Modifier.fillMaxWidth().heightIn(max = 320.dp).verticalScroll(scroll)) {
        SelectionContainer { Text(lines, Step.Caption, ink = Inks.FgMuted, mono = true) }
    }
    Box(Modifier.offset(x = (-10).dp)) { CopyButton(text, "Copy the log", worded = true) }
}

/** When Servera may update itself (ADR 0104). */
@Composable
fun AutoUpdateDialog(version: String, auto: UpgradeState.Auto?, changed: suspend () -> Unit) {
    val home = LocalHome.current
    val dismiss = LocalDismiss.current
    // What it was opened for stays, also while the answer comes in and the dialog goes.
    val before = remember { auto }
    var hours by remember { mutableStateOf(before?.hours ?: AutoHours()) }
    var identity by remember { mutableStateOf(Identity()) }
    var failure by remember { mutableStateOf<String?>(null) }
    val parts = Version.plain(version).split('.').take(2).mapNotNull { it.toIntOrNull() }
    DialogFrame(
        if (before != null) "Update Window" else "Update Automatically",
        if (parts.size == 2) "Servera installs ${parts[0]}.${parts[1]}.x by itself, with a backup first. ${parts[0]}.${parts[1] + 1} waits for you." else null,
        actions = listOf(
            { CancelButton() },
            {
                WorkButton(if (before != null) "Save" else "Turn On", Kind.Primary) {
                    failure = null
                    try {
                        home.client.updateByItself(hours, before, identity)
                        changed()
                        dismiss()
                    } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = e.said.asSentence }
                }
            },
        ),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            HoursFields(hours) { hours = it }
            IdentityFields(identity, code = home.session.user?.twoStep == true, focuses = false) { identity = it; failure = null }
            RedLine(failure)
        }
    }
}

/** The days as seven round buttons, and the hours in UTC with what they are here. */
@Composable
private fun HoursFields(hours: AutoHours, change: (AutoHours) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
    val haptics = LocalHapticFeedback.current
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
        for (day in AutoHours.week) {
            val on = hours.has(day.day)
            Box(
                Modifier.size(Size.Target).clip(CircleShape).toggleable(on, role = Role.Checkbox) {
                    val next = hours.toggled(day.day)
                    if (next != hours) { haptics.performHapticFeedback(HapticFeedbackType.SegmentTick); change(next) }
                }.semantics { contentDescription = day.name },
                Alignment.Center,
            ) {
                Box(Modifier.size(40.dp).background(if (on) Inks.Accent.color else Inks.Surface2.color, CircleShape), Alignment.Center) { Text(day.letter, Step.Body, Medium, if (on) Inks.AccentFg else Inks.FgMuted) }
            }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val clock = remember { (0..23).map { it to "${AutoHours.clock(it)} UTC" } }
        FieldRow(fields = arrayOf(
            { m -> FormField("From", modifier = m) { PickerButton("From", hours.startHour, clock, asField = true) { change(hours.copy(startHour = it)) } } },
            { m -> FormField("To", modifier = m) { PickerButton("To", hours.endHour, clock, asField = true) { change(hours.copy(endHour = it)) } } },
        ))
        hours.note()?.let { Text(it, Step.Caption, ink = Inks.FgMuted) }
    }
}
