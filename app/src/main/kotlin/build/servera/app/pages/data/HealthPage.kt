package build.servera.app.pages.data

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import build.servera.app.frame.WhileSeen
import build.servera.app.model.LocalRoute
import build.servera.core.Format
import build.servera.core.ServicePlace
import build.servera.core.Tone
import build.servera.core.code.Syntax
import build.servera.core.data.DBFinding
import build.servera.core.data.DBHealth
import build.servera.core.data.DataPlace
import build.servera.core.data.DataSort
import build.servera.core.data.GridSpot
import build.servera.core.data.HealthTable
import build.servera.core.data.facts
import build.servera.core.data.table
import build.servera.core.data.toSee
import build.servera.core.data.withoutPublic
import build.servera.design.Button
import build.servera.design.Chevron
import build.servera.design.Clipboard
import build.servera.design.Confirm
import build.servera.design.Dot
import build.servera.design.DrawnCheck
import build.servera.design.EmptyState
import build.servera.design.Groups
import build.servera.design.Hairline
import build.servera.design.Inks
import build.servera.design.LocalPageInsets
import build.servera.design.LocalToasts
import build.servera.design.LocalWide
import build.servera.design.Medium
import build.servera.design.MenuItem
import build.servera.design.MenuPopup
import build.servera.design.Page
import build.servera.design.PageError
import build.servera.design.PaneRow
import build.servera.design.PaneRows
import build.servera.design.PickerButton
import build.servera.design.RowMenu
import build.servera.design.Scale
import build.servera.design.Semibold
import build.servera.design.Size
import build.servera.design.Skeleton
import build.servera.design.SkeletonRows
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.WorkButton
import build.servera.design.coloured
import build.servera.design.pressRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun RowScope.HealthControls(scene: DataScene) {
    val desk = scene.desk.health
    val list = DataPlace.Listing.Queries
    val table = if (!LocalWide.current && scene.open == list.raw) desk.health?.table(list) else null
    // The list has no header to sort it by.
    if (table != null) PickerButton("Order", (desk.sort[list] ?: table.sort).column, table.columns.drop(1).map { it.name to if (it.name == "Total") "Total time" else if (it.name == "Average") "Average time" else it.name }) {
        desk.sort = desk.sort + (list to DataSort(it, desc = true))
    }
    Spacer(Modifier.weight(1f))
    ReloadButton(desk.busy) { scene.desk.scope.launch { desk.load(asked = true) } }
}

/**
 * Health: what the numbers mean first, in words, each with what mends it; then the numbers. A database that is
 * well says so in a word. A phone's page of one list shows that instead.
 */
@Composable
fun HealthPage(scene: DataScene) {
    val desk = scene.desk.health
    val route = LocalRoute.current
    WhileSeen(desk) { while (true) { desk.load(); delay(30_000) } }
    if (scene.pushed && !LocalWide.current) return HealthList(scene)
    val health = desk.health
    val failure = desk.failure
    if (health == null && failure != null) return PageError(failure, "The health could not be read") { desk.load() }
    Page {
        Groups {
            if (health == null) { Skeleton(144.dp, 32.dp); SkeletonRows(5) } else {
                val see = health.toSee
                if (see.all { it.level == "info" }) Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    DrawnCheck(24.dp, Inks.Success)
                    Text("Healthy", Step.Heading, Semibold, Inks.Fg, header = true)
                }
                if (see.isNotEmpty()) PaneRows { see.forEach { Finding(scene, it) } }
                PaneRows {
                    for (fact in health.facts) PaneRow(fact.name, value = fact.value, onClick = fact.opens?.let { list -> { route.go { it.copy(section = DataPlace.Health.raw, open = list.raw) } } })
                }
            }
        }
    }
}

/** The settings of the database a finding leads to, and how an address names each. */
private val settings = mapOf("scale" to ("Memory" to "deploy.resources.memoryMB"), "storage" to ("Volume" to "volume"), "database" to ("Pooling" to "pooling"))

/** What the numbers mean, one thing to a row: how grave, what, why, and what mends it. */
@Composable
private fun Finding(scene: DataScene, f: DBFinding) {
    val wide = LocalWide.current
    val route = LocalRoute.current
    val toasts = LocalToasts.current
    val action = f.action
    // The library is loaded when the database starts, so what was turned on may wait for a deploy.
    val waits = action == "enable-statements" && scene.item.pending > 0 && scene.item.config?.database?.extensions?.contains("pg_stat_statements") == true
    val tone = if (waits) Tone.Change else when (f.level) { "critical" -> Tone.Danger; "warning" -> Tone.Warning; else -> Tone.Neutral }
    val query = action?.startsWith("cancel:") == true
    val open: (() -> Unit)? = when (val pane = f.place) {
        null -> null
        "indexes" -> ({ route.go { it.copy(section = DataPlace.Health.raw, open = DataPlace.Listing.Indexes.raw) } })
        "slow-log" -> ({ scene.ask("SLOWLOG GET 20", route, run = true) })
        else -> ({ route.go { at -> at.copy(servicePlace = ServicePlace.Settings, section = pane, open = null).let { it.asking(it.asked.copy(requests = settings[pane]?.second)) } } })
    }
    val line: @Composable (Modifier) -> Unit = { modifier ->
        Row(modifier.heightIn(min = Size.Row).padding(start = 20.dp, end = if (open != null) 20.dp else 0.dp, top = 12.dp, bottom = 12.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            Dot(tone, label = if (f.level == "critical") "Urgent" else if (f.level == "warning") "Warning" else null)
            Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                Text(f.title, Step.Body, Medium, Inks.Fg)
                val detail = if (waits) "Waiting for a deploy" else f.detail
                if (detail != null) Text(detail, Step.Caption, ink = if (waits) Inks.Change else Inks.FgMuted, mono = query && !waits, lines = if (query && !waits) 5 else Int.MAX_VALUE)
            }
            if (wide) settings[f.place]?.let { Text(it.first, Step.Caption, ink = Inks.FgMuted, lines = 1) }
            if (open != null) Chevron()
        }
    }
    val mends: (@Composable () -> Unit)? = if (action == null || !scene.admin || scene.desk.engine == "redis" || waits) null else ({
        WorkButton(if (action == "vacuum") "Vacuum" else if (action == "enable-statements") "Turn On" else if (query) "Cancel Query" else action, scale = Scale.Small) {
            val done = scene.desk.health.act(action)
            if (done.pendingDeploy) scene.project.loadServices() else toasts?.show(done.message)
        }
    })
    if (open != null || wide) Row(Modifier.fillMaxWidth().padding(end = if (mends != null || open == null) 20.dp else 0.dp), verticalAlignment = Alignment.CenterVertically) {
        line(Modifier.weight(1f).then(if (open != null) Modifier.pressRow(onClick = open) else Modifier))
        mends?.invoke()
    } else Column(Modifier.fillMaxWidth().padding(end = 20.dp)) {
        line(Modifier)
        if (mends != null) Box(Modifier.padding(start = 44.dp, bottom = 10.dp)) { mends() }
    }
}

/**
 * What opens out of the numbers: tables, queries or commands in the grid the rows have, by any of their
 * columns; the indexes nothing used as rows.
 */
@Composable
fun HealthList(scene: DataScene) {
    val desk = scene.desk.health
    val wide = LocalWide.current
    val route = LocalRoute.current
    val list = DataPlace.Listing.of(scene.open) ?: DataPlace.Listing.Tables
    LaunchedEffect(desk) { if (desk.health == null) desk.load() }
    DisposableEffect(desk) { onDispose { desk.reading = null } }
    val health = desk.health
    val failure = desk.failure
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            if (wide) OpenLine(null, list.label, { route.settle { it.copy(open = null) } })
            Box(Modifier.weight(1f).fillMaxWidth()) {
                val table = health?.table(list)
                if (health == null) { if (failure != null) PageError(failure, "The health could not be read") { desk.load() } else WaitingRows() }
                else if (list == DataPlace.Listing.Indexes && health is DBHealth.Postgres) UnusedIndexes(scene, health.unusedIndexes.orEmpty())
                else if (table != null) Numbers(scene, list, table)
                else EmptyState("Nothing here")
            }
        }
    }
}

@Composable
private fun Numbers(scene: DataScene, list: DataPlace.Listing, table: HealthTable) {
    val desk = scene.desk.health
    val wide = LocalWide.current
    val route = LocalRoute.current
    val toasts = LocalToasts.current
    val context = LocalContext.current
    val sort = desk.sort[list] ?: table.sort
    val rows = remember(table, sort) { table.ordered(sort) }
    val foot = LocalPageInsets.current.calculateBottomPadding() + 60.dp
    fun copy(text: String, what: String) { Clipboard.copy(context, text); toasts?.show("$what copied") }
    fun open(index: Int) { if (list == DataPlace.Listing.Queries) desk.reading = index else route.go { it.copy(section = DataPlace.Browse.raw, open = rows[index].id) } }
    fun asked(query: String) = listOf(MenuEntry.Item("Open in Query") { desk.reading = null; scene.ask(query, route) }, MenuEntry.Item("Copy Query") { copy(query, "Query") })
    /** A large table takes minutes. */
    fun vacuum(table: String) {
        val name = table.withoutPublic
        toasts?.show("Vacuuming $name…", Tone.Neutral)
        scene.desk.scope.launch { try { desk.act("vacuum", table); toasts?.show("$name was vacuumed") } catch (e: CancellationException) { throw e } catch (e: Exception) { toasts?.fail(e) } }
    }
    fun menu(spot: GridSpot): List<MenuEntry> {
        val line = rows.getOrNull(spot.row) ?: return emptyList()
        if (list == DataPlace.Listing.Queries) return asked(line.id)
        return buildList {
            if (list == DataPlace.Listing.Tables) {
                add(MenuEntry.Item("Open ${table.columns[0].name}") { open(spot.row) })
                if (scene.admin && scene.desk.engine == "postgres") add(MenuEntry.Item("Vacuum") { vacuum(line.id) })
            }
            add(MenuEntry.Item("Copy Value") { copy(line.cells[spot.col].text, "Value") })
        }
    }

    if (!wide && list == DataPlace.Listing.Queries) LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = foot)) {
        // On a phone a query is a line of its own, with its numbers under it.
        itemsIndexed(rows) { index, line ->
            var pressed by remember { mutableStateOf(false) }
            if (index > 0) Hairline(Modifier.padding(start = 20.dp))
            Box {
                Column(Modifier.fillMaxWidth().pressRow(onLong = { pressed = true }) { desk.reading = index }.padding(horizontal = 20.dp, vertical = 12.dp), Arrangement.spacedBy(6.dp)) {
                    Text(coloured(line.id, Syntax.Lang.Sql), Step.Caption, ink = Inks.Fg, mono = true, lines = 2)
                    val (_, average, calls, total) = line.cells.map { it.text }
                    Text("$total in total · $average on average · $calls ${if (calls == "1") "call" else "calls"}", Step.Caption, ink = Inks.FgMuted, tabular = true)
                }
                MenuPopup(pressed, { pressed = false }) { MenuEntries(asked(line.id)) }
            }
        }
    } else DataGrid(
        GridContent(list.label, table.columns, rows.size, { rows.getOrNull(it)?.row }, table.columns.indexOfFirst { it.name == sort.column }, sort.desc, top = sort to list, menu = ::menu, onOpen = { if (list != DataPlace.Listing.Commands) open(it) }),
        desk.handle, foot = foot,
    ) { col, close -> SortItems(table.columns[col].name, sort) { close(); desk.sort = if (it == null) desk.sort - list else desk.sort + (list to it) } }

    val statement: @Composable () -> Unit = {
        // It is still there while its sheet leaves.
        var last by remember { mutableIntStateOf(desk.reading ?: 0) }
        desk.reading?.let { last = it }
        val index = last
        rows.getOrNull(index)?.let { line ->
            RowPage(list.label, "Query ${index + 1}", table.columns, line.row, line.id, step = { by -> if (index + by in rows.indices) ({ desk.reading = index + by }) else null }, menu = asked(line.id)) {
                desk.reading = null
                if (wide) desk.handle.select(GridSpot(index, 0))
            }
        }
    }
    if (desk.reading != null) { if (wide) Covers({ desk.reading = null }, statement) else TallSheet({ desk.reading = null }, content = statement) }
}

/** The indexes no query has used, each with the way to take it out. */
@Composable
private fun UnusedIndexes(scene: DataScene, indexes: List<DBHealth.Index>) {
    if (indexes.isEmpty()) return EmptyState("Every index is used")
    val wide = LocalWide.current
    val route = LocalRoute.current
    val toasts = LocalToasts.current
    val context = LocalContext.current
    var dropping by remember { mutableStateOf<DBHealth.Index?>(null) }
    Page {
        PaneRows {
            for (index in indexes) {
                val facts = "${index.tableName} · ${Format.bytes(index.bytes)}"
                Row(Modifier.fillMaxWidth().heightIn(min = Size.Row).padding(start = 20.dp, end = 12.dp, top = 8.dp, bottom = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                        Text(index.name, Step.Caption, ink = Inks.Fg, mono = true)
                        if (!wide) Text(facts, Step.Caption, ink = Inks.FgMuted)
                    }
                    if (wide) Text(facts, Step.Body, ink = Inks.FgMuted, tabular = true, lines = 1)
                    if (scene.admin) Button("Drop…", scale = Scale.Small) { dropping = index }
                    RowMenu("More about ${index.name}") {
                        MenuItem("Open Table") { route.go { it.copy(section = DataPlace.Browse.raw, open = "${index.schema}.${index.table}") } }
                        MenuItem("Copy as SQL") { Clipboard.copy(context, "${index.drop};"); toasts?.show("Statement copied") }
                    }
                }
            }
        }
    }
    dropping?.let { index ->
        Confirm("Drop ${index.name}?", "Drop", { dropping = null }, "A query on ${index.tableName} that runs once in a while may still need it, and is slow without it.") {
            scene.desk.health.drop(index)
            toasts?.show("${index.name} dropped")
        }
    }
}
