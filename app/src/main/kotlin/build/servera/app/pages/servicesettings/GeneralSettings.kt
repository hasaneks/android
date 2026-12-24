package build.servera.app.pages.servicesettings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import build.servera.app.model.LocalHome
import build.servera.app.model.ServiceQuestion
import build.servera.app.pages.service.does
import build.servera.core.attempt
import build.servera.core.project.label
import build.servera.design.ActionRow
import build.servera.design.Corner
import build.servera.design.Dialog
import build.servera.design.DialogFrame
import build.servera.design.DialogSize
import build.servera.design.Field
import build.servera.design.Icon
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.LocalDismiss
import build.servera.design.Pane
import build.servera.design.ServiceIcon
import build.servera.design.Size
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.layoutWider
import build.servera.design.pressRow
import build.servera.design.type
import kotlinx.serialization.Serializable

@Composable
fun NameSetting() {
    val settings = LocalSettings.current
    SettingField("Name", settings.name, check = { if (it.isEmpty()) "It needs a name." else if (it.length > 64) "Use at most 64 letters." else null }, keys = Keys.Name, modifier = Modifier.anchored("name")) { name ->
        settings.client.send("PATCH", settings.path, body = mapOf("name" to name))
        settings.project.loadServices()
    }
}

@Composable
fun DeleteSetting() {
    val settings = LocalSettings.current
    if (settings.isAdmin) Pane {
        Box(Modifier.anchored("delete")) {
            ActionRow("Delete Service…", danger = true) { settings.home.route.asking = ServiceQuestion(ServiceQuestion.Kind.Delete, settings.project.id, settings.service) }
        }
    }
}

@Serializable private data class Logo(val icon: String = "", val name: String = "")

/** The logos of the known images; every template brings its own. */
private val known = listOf(Logo("postgres", "PostgreSQL"), Logo("mysql", "MySQL"), Logo("mariadb", "MariaDB"), Logo("mongo", "MongoDB"), Logo("redis", "Redis"))

/** The logo a service shows: that of what it runs, unless another is chosen. */
@Composable
fun IconSetting() {
    val settings = LocalSettings.current
    var logos by remember { mutableStateOf(known) }
    var choosing by remember { mutableStateOf(false) }
    val now = logos.firstOrNull { it.icon == settings.item.service.icon }
    val name = now?.name ?: "Automatic"
    LaunchedEffect(settings) {
        val stacks = attempt { settings.client.get<List<Logo>>("/stacks") } ?: return@LaunchedEffect
        logos = (known + stacks.filter { it.icon.isNotEmpty() }).distinctBy { it.icon }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    }
    if (settings.canEdit) SettingRow("Icon", stacks = true, modifier = Modifier.anchored("icon")) {
        FieldPress("Icon", name, { choosing = true }) {
            ServiceIcon(settings.item, 18.dp)
            Text(name, Step.Body, ink = Inks.Fg, lines = 1)
        }
    } else SettingRow("Icon", value = name, modifier = Modifier.anchored("icon")) { ServiceIcon(settings.item, 18.dp) }
    if (choosing) Dialog({ choosing = false }, DialogSize.Small, scrolls = false) {
        SearchList("Icon", "Search", "No icon matches.", listOf(Logo("", "Automatic")) + logos, chosen = { it.icon == now?.icon.orEmpty() }, text = { it.name }, label = { logo ->
            val source = settings.item.config?.source
            if (logo.icon.isEmpty()) ServiceIcon("app", settings.item.service.template, null, source?.type, source?.repo, source?.image, 18.dp)
            else ServiceIcon("app", null, logo.icon, null, null, null, 18.dp)
            Text(logo.name, Step.Body, ink = Inks.Fg, lines = 1)
        }) { logo ->
            if (logo.icon == now?.icon.orEmpty()) return@SearchList
            settings.client.send("PATCH", settings.path, body = mapOf("icon" to logo.icon))
            settings.project.loadServices()
        }
    }
}

/** One of many, found by typing: a dialog that closes when something is picked. */
@Composable
fun <T : Any> SearchList(
    title: String, prompt: String,
    /** What it says when nothing matches. */
    none: String,
    items: List<T>, chosen: (T) -> Boolean, text: (T) -> String, label: @Composable RowScope.(T) -> Unit, pick: suspend (T) -> Unit,
) {
    val home = LocalHome.current
    val dismiss = LocalDismiss.current
    var query by remember { mutableStateOf("") }
    val hits = remember(query, items) { query.trim().let { typed -> if (typed.isEmpty()) items else items.filter { text(it).contains(typed, ignoreCase = true) } } }
    fun take(item: T) = home.does { pick(item); dismiss() }
    DialogFrame(title) {
        Field(prompt, query, { query = it }, prompt, focusesFirst = true) { hits.firstOrNull()?.let(::take) }
        PickLines {
            if (hits.isEmpty()) item { NothingHere(none) }
            items(hits) { item -> PickRow(chosen(item), { take(item) }) { label(item) } }
        }
    }
}

/** The lines of a list in a dialog, which move by themselves under the field that finds them. */
@Composable
fun PickLines(height: Dp = 360.dp, content: LazyListScope.() -> Unit) = LazyColumn(Modifier.padding(top = 12.dp).layoutWider(10.dp).fillMaxWidth().height(height), content = content)

@Composable
fun NothingHere(text: String) = Text(text, Step.Body, ink = Inks.FgMuted, align = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(24.dp))

/** Something to pick from a list in a dialog. */
@Composable
fun PickRow(on: Boolean = false, action: () -> Unit, label: @Composable RowScope.() -> Unit) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(Corner.Control.dp)).pressRow(onClick = action).semantics(mergeDescendants = true) { selected = on }.heightIn(min = Size.Row).padding(horizontal = 10.dp),
    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
) {
    Row(Modifier.weight(1f), Arrangement.spacedBy(12.dp), Alignment.CenterVertically, label)
    if (on) Icon(Icons.Check, 16.dp, Inks.Fg)
}
