package build.servera.app.pages.database

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import build.servera.app.model.LocalHome
import build.servera.app.pages.servicesettings.anchored
import build.servera.core.Tone
import build.servera.core.database.DatabaseExtension
import build.servera.core.said
import build.servera.design.Button
import build.servera.design.Confirm
import build.servera.design.Dialog
import build.servera.design.DialogFrame
import build.servera.design.DialogSize
import build.servera.design.DrawnCheck
import build.servera.design.Field
import build.servera.design.Hairline
import build.servera.design.Icon
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.LocalWide
import build.servera.design.Medium
import build.servera.design.PaneRow
import build.servera.design.Scale
import build.servera.design.Skeleton
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.WorkButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What was added to PostgreSQL (ADR 0027); behind it everything the image has, to install or remove. */
@Composable
fun ExtensionsRow(settings: DatabaseSettings) {
    var open by remember { mutableStateOf(false) }
    val here = Modifier.anchored("extensions")
    val failure = settings.extensionsFailure
    val all = settings.extensions
    when {
        !settings.running -> PaneRow("Extensions", value = "Shown while it runs", modifier = here)
        // What the database cannot be asked now, its version has said already.
        failure != null -> if (settings.versionFailure == null) PaneRow("Extensions", note = failure, tone = Tone.Danger, modifier = here, trail = { WorkButton("Try Again", scale = Scale.Small) { settings.loadExtensions() } })
        all == null -> PaneRow("Extensions", modifier = here, trail = { Skeleton(96.dp) })
        else -> {
            val mine = all.filter { it.chosen }
            val waiting = mine.filter { it.installed == null }
            PaneRow(
                "Extensions", note = if (waiting.isEmpty()) null else "${DatabaseExtension.inShort(waiting, true)} ${if (waiting.size == 1) "waits" else "wait"} for a deploy", tone = Tone.Change,
                value = DatabaseExtension.inShort(mine, LocalWide.current), modifier = here.testTag("extensions"), onClick = { open = true },
            )
        }
    }
    if (open && all != null) Dialog({ open = false }, DialogSize.Large, scrolls = false) { ExtensionsDialog(settings, all) }
}

@Composable
private fun ExtensionsDialog(settings: DatabaseSettings, all: List<DatabaseExtension>) {
    // Those that were there when it opened are on top; one that is installed now stays where it was.
    val first = remember { all.filter { it.chosen }.mapTo(HashSet()) { it.name } }
    var text by remember { mutableStateOf("") }
    val shelves = remember(all, text) { DatabaseExtension.shelves(all, first, text) }
    DialogFrame("Extensions") {
        Field("Search extensions", text, { text = it }, "Search extensions", lead = { Icon(Icons.Search, 16.dp, Inks.FgSubtle) })
        LazyColumn(Modifier.fillMaxWidth().height(LocalConfiguration.current.screenHeightDp.dp * 0.6f)) {
            shelves.forEachIndexed { at, shelf ->
                item("# ${shelf.title}") { Text(shelf.title, Step.Caption, Medium, Inks.FgSubtle, Modifier.padding(top = if (at == 0) 20.dp else 28.dp, bottom = 4.dp), header = true) }
                itemsIndexed(shelf.items, { _, it -> it.name }) { i, extension ->
                    Column {
                        if (i > 0) Hairline()
                        ExtensionLine(settings, extension)
                    }
                }
            }
            if (shelves.isEmpty()) item { Text("No extension like “${text.trim()}”", Step.Body, ink = Inks.FgMuted, align = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(vertical = 64.dp)) }
        }
    }
}

@Composable
private fun ExtensionLine(settings: DatabaseSettings, item: DatabaseExtension) {
    val home = LocalHome.current
    var asking by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    var installed by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    fun install() {
        if (working) return
        working = true
        failure = null
        home.scope.launch {
            try {
                val waits = settings.set(item, true)
                working = false
                if (!waits) { installed = true; delay(1800); installed = false }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = e.said } finally { working = false }
        }
    }
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(vertical = 10.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                Text(item.name, Step.Body, Medium, Inks.Fg)
                Text(listOfNotNull(item.installed ?: item.version, if (item.preload) "loads at start" else null).joinToString(" · "), Step.Caption, ink = Inks.FgSubtle)
            }
            val comment = item.comment
            if (item.chosen && item.installed == null) Text("Waiting for a deploy", Step.Caption, ink = Inks.Change)
            else if (!comment.isNullOrEmpty()) Text(comment.removeSuffix(".").replaceFirstChar(Char::uppercase), Step.Caption, ink = Inks.FgMuted)
            failure?.let { SelectionContainer { Text(it, Step.Caption, ink = Inks.Danger) } }
        }
        if (installed) Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            DrawnCheck(14.dp, Inks.FgMuted)
            Text("Installed", Step.Caption, Medium, Inks.FgMuted)
        } else if (home.session.isWorkspaceAdmin) {
            if (item.chosen) Button("Remove…", scale = Scale.Small) { asking = true }
            else WorkButton("Install", scale = Scale.Small, goesOn = working) { install() }
        }
    }
    if (asking) Confirm(
        "Remove ${item.name}?", "Remove", { asking = false },
        "Its functions and types leave the database${if (item.preload) ", and with the next deploy it stops loading at start" else ""}. PostgreSQL refuses while a table uses them.",
    ) {
        failure = null
        try { settings.set(item, false) } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = e.said }
    }
}
