package build.servera.app.pages.database

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import build.servera.app.model.LocalHome
import build.servera.app.pages.servicesettings.anchored
import build.servera.core.Format
import build.servera.core.ServicePlace
import build.servera.core.Tone
import build.servera.core.database.DatabaseImage
import build.servera.core.database.InPlaceUpgrade
import build.servera.core.database.MongoVersion
import build.servera.core.database.MySQLVersion
import build.servera.core.database.PostgresVersion
import build.servera.core.database.Rebuild
import build.servera.core.database.RedisVersion
import build.servera.core.said
import build.servera.core.service.problem
import build.servera.core.service.steps
import build.servera.core.words
import build.servera.design.Button
import build.servera.design.CancelButton
import build.servera.design.Chevron
import build.servera.design.Choice
import build.servera.design.Confirm
import build.servera.design.Dialog
import build.servera.design.DialogFrame
import build.servera.design.DialogSize
import build.servera.design.Field
import build.servera.design.FormField
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.LocalWide
import build.servera.design.MainButton
import build.servera.design.NumberedSteps
import build.servera.design.PaneRow
import build.servera.design.Scale
import build.servera.design.Semibold
import build.servera.design.Skeleton
import build.servera.design.Spinner
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.WorkButton
import build.servera.design.pressRow
import kotlinx.coroutines.CancellationException

/** What a database runs, by its engine, and the way to a newer one. */
@Composable
fun VersionRows(settings: DatabaseSettings) {
    val version = settings.version
    val failure = settings.versionFailure
    when {
        // Only a member may ask the database itself: its image tells enough.
        LocalHome.current.session.role == "viewer" || !settings.running -> VersionRow(settings)
        version is PostgresVersion -> PostgresRows(settings, version)
        version is MySQLVersion -> InPlaceRow(settings, InPlaceUpgrade(version))
        version is MongoVersion -> { InPlaceRow(settings, InPlaceUpgrade(version)); FinishRow(settings, version) }
        version is RedisVersion -> RedisRows(settings, version)
        version != null -> VersionRow(settings)
        failure != null -> PaneRow("Version", note = failure, tone = Tone.Danger, modifier = Modifier.anchored("version"), trail = { Button("Try Again", scale = Scale.Small) { settings.again() } })
        else -> PaneRow("Version", modifier = Modifier.anchored("version"), trail = { Skeleton(112.dp) })
    }
}

/**
 * The version, how long it gets security fixes, and under it whatever is not as it should be: what the row was
 * given, an image that waits for a deploy, support that ends.
 */
@Composable
private fun VersionRow(
    settings: DatabaseSettings,
    /** What else a screen reader says of it. */
    fact: String? = null,
    busy: String? = null, note: String? = null, tone: Tone? = null, action: (() -> Unit)? = null, end: (@Composable () -> Unit)? = null,
) {
    val wide = LocalWide.current
    val version = if (settings.running) settings.version else null
    val support = version?.support?.words
    val item = settings.item
    val name = version?.name ?: DatabaseImage.name(item.deployment?.config?.get("source.image")?.string ?: item.config?.source?.image.orEmpty())
    val waits = settings.imageWaits?.let { if (DatabaseImage.name(it) == version?.image?.let(DatabaseImage::name)) "A newer image waits for a deploy" else "${DatabaseImage.name(it)} waits for a deploy" }
    val said = note ?: waits ?: if (support?.ends == true || !wide) support?.text else null
    val ink = if (note != null) tone else if (waits != null) Tone.Change else if (support?.ends == true) Tone.Warning else null
    val facts = listOfNotNull(support?.takeIf { !it.ends && it.text != said }?.text, fact).joinToString(" · ")
    var here = Modifier.anchored("version")
    // The whole row opens, its end too.
    if (action != null) here = here.pressRow(onClick = action)
    if (facts.isNotEmpty()) here = here.semantics { stateDescription = facts }
    PaneRow(
        // A phone's row has no room for a name, a version and a button: there the version is the name.
        if (wide) "Version" else busy ?: name.ifEmpty { "Version" }, note = said, tone = ink, value = if (wide && busy == null) name else null, modifier = here,
        trail = if (busy == null && action == null && end == null) null else { {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (busy != null) { if (wide) BusyWords(busy) else Spinner(16.dp) }
                if (action != null) Chevron()
                end?.invoke()
            }
        } },
    )
}

// PostgreSQL

@Composable
private fun PostgresRows(settings: DatabaseSettings, version: PostgresVersion) {
    var open by remember { mutableStateOf(false) }
    val rebuild = version.rebuild
    val state = remember(rebuild) { rebuild?.state() }
    val fact = "Sorted ${if (version.codePoint) "by code point" else "as ${version.collation}"}"
    val free = LocalHome.current.session.isWorkspaceAdmin && state !is Rebuild.State.Switched && state !is Rebuild.State.Running && settings.imageWaits == null
    val move: (@Composable () -> Unit)? = if (!free) null else { {
        Button(if (version.goesUp) "Upgrade…" else "Rebuild…", scale = Scale.Small, modifier = Modifier.testTag("rebuild")) { open = true }
    } }
    when (state) {
        // Going back is one step; there is nothing more to see of it.
        is Rebuild.State.Running -> VersionRow(settings, fact, busy = state.title, note = state.step, action = if (rebuild?.step == "rolling-back") null else ({ open = true }))
        is Rebuild.State.Failed -> VersionRow(settings, fact, note = state.text, tone = Tone.Danger, end = move)
        else -> VersionRow(settings, fact, end = move)
    }
    if (rebuild != null && state is Rebuild.State.Switched) OldData(settings, rebuild, state)
    if (free && version.updateImage.isNotEmpty()) PaneRow("Newer image", value = DatabaseImage.change(version.image, version.updateImage), trail = { WorkButton("Update", scale = Scale.Small) { settings.updateImage() } })
    if (open) Dialog({ open = false }, if (state == null && version.heldBack(settings.hasStandby) != null) DialogSize.Medium else DialogSize.Large) { RebuildDialog(settings, version) }
}

private val DatabaseSettings.hasStandby: Boolean get() = project.services.orEmpty().any { it.service.standbyOf == service.id }

/** After a rebuild: the old data is there until it is finished, and can be put back until then. */
@Composable
private fun OldData(settings: DatabaseSettings, rebuild: Rebuild, state: Rebuild.State.Switched) {
    var back by remember { mutableStateOf(false) }
    var finish by remember { mutableStateOf(false) }
    val name = settings.service.name
    PaneRow(
        state.title, note = state.problem ?: state.text, tone = if (state.problem != null) Tone.Danger else null, stacks = true,
        trail = if (!LocalHome.current.session.isWorkspaceAdmin) null else { {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button("Put Back…", scale = Scale.Small) { back = true }
                Button("Finish…", scale = Scale.Small) { finish = true }
            }
        } },
    )
    if (back) Confirm(
        if (rebuild.upgrades) "Put $name Back on ${rebuild.doc.fromVersion ?: rebuild.doc.fromMajor}?" else "Put the Old Data of $name Back?", "Put Back", { back = false },
        "It restarts on the data from before the ${rebuild.what}, ${Format.ago(rebuild.switchedAt)}. What was written since then is lost.",
    ) {
        owner("Put the old data of $name back")
        settings.endRebuild(back = true)
    }
    if (finish) Confirm(
        "Finish the ${rebuild.what.replaceFirstChar(Char::uppercase)}?", "Finish", { finish = false }, "The old data (${Format.bytes(rebuild.doc.sizeBytes)}) is deleted and can no longer be put back.", danger = false,
    ) {
        owner("Finish the ${rebuild.what} of $name")
        settings.endRebuild(back = false)
    }
}

/**
 * Moves a Postgres to another version, image or sorting (ADR 0027). It asks for that first, then stays to show how
 * far it is; closed and opened again it is where the rebuild is.
 */
@Composable
private fun RebuildDialog(settings: DatabaseSettings, version: PostgresVersion) {
    /** One that was started here is told to its end; an older one is the row's to tell. */
    var started by remember { mutableStateOf<String?>(null) }
    val route = LocalHome.current.route
    val dismiss = LocalDismiss.current
    val name = settings.service.name
    val rebuild = version.rebuild
    val state = rebuild?.state()?.takeIf { it is Rebuild.State.Running || started != null && rebuild.id == started }
    val held = version.heldBack(settings.hasStandby)
    if (rebuild != null && state != null) when (state) {
        is Rebuild.State.Running -> DialogFrame("${if (rebuild.upgrades) "Upgrading" else "Rebuilding"} $name", actions = listOf { CancelButton("Close") }) {
            NumberedSteps(Rebuild.steps(rebuild.doc.sizeBytes), state.done, busy = true)
        }
        is Rebuild.State.Switched -> DialogFrame("$name runs PostgreSQL ${rebuild.doc.toMajor}", actions = listOf { CancelButton("Done") }) {
            NumberedSteps(Rebuild.steps(rebuild.doc.sizeBytes, "${Format.plural(rebuild.doc.tables, "table")} and ${Rebuild.rows(rebuild.doc.rows)}, the same on both sides."), 4)
        }
        is Rebuild.State.Failed -> DialogFrame("The ${rebuild.what} failed", state.after, actions = listOf({ CancelButton("Close") }, { MainButton("Try Again") { started = null } })) { Trouble(state.why) }
    } else if (held != null) DialogFrame("${if (version.goesUp) "Upgrade" else "Rebuild"} $name", held.why, actions = listOf({ CancelButton() }, {
        MainButton("Show ${held.show}") {
            dismiss()
            route.settle { it.copy(servicePlace = ServicePlace.Settings, section = null).let { p -> p.asking(p.asked.copy(requests = held.show.lowercase())) } }
        }
    })) else RebuildAsk(settings, version) { started = it }
}

@Composable
private fun RebuildAsk(settings: DatabaseSettings, version: PostgresVersion, onStarted: (String?) -> Unit) {
    var target by remember { mutableStateOf<String?>(null) }
    var own by remember { mutableStateOf(false) }
    var image by remember { mutableStateOf("") }
    var keep by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    val name = settings.service.name
    val picked = target ?: version.targets.firstOrNull()
    val custom = own || picked == null
    val upgrade = !custom && picked != version.major
    val action = if (upgrade) "Upgrade" else "Rebuild"
    DialogFrame(
        "${if (version.goesUp) "Upgrade" else "Rebuild"} $name",
        // Where there is a choice, it says so itself.
        if (version.codePoint || version.keepLocale.isNotEmpty()) null else "It sorts text as ${version.collation} now, and by code point after.",
        actions = listOf({ CancelButton() }, {
            WorkButton(action, Kind.Primary) {
                failure = null
                owner("$action $name")
                try { onStarted(settings.rebuild(if (custom) null else picked, if (custom) image.trim() else null, keep).id) } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = e.said }
            }
        }),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                if (version.targets.isNotEmpty()) Choices(buildList {
                    for (v in version.targets) add {
                        Choice(
                            "PostgreSQL $v", !custom && v == picked, if (v != version.major) "Up from ${version.major}" else if (version.serveraImage) "To sort by code point" else "With Servera’s extensions",
                            if (v == version.major) "Now" else if (v == version.targets.first()) "Newest" else null,
                        ) { own = false; target = v }
                    }
                    add { Choice("Another image", custom, "Citus, ParadeDB or your own") { own = true } }
                })
                if (custom) FormField("Image", hint = "Built on the official PostgreSQL image, with every extension this database uses.", wants = if (image.isBlank()) "Enter an image" else null) {
                    Field("Image", image, { image = it }, "ghcr.io/acme/postgres:18", mono = true, focusesFirst = true)
                }
            }
            if (version.keepLocale.isNotEmpty()) Titled("Sorting") {
                Choices(listOf(
                    { Choice("By code point", !keep, "The same on every server, after every update", "Recommended") { keep = false } },
                    { Choice("As ${version.keepLocale}", keep, "By language; a system update can change it", "Now") { keep = true } },
                ))
            }
            Titled("What happens") { NumberedSteps(Rebuild.steps(version.sizeBytes)) }
            failure?.let { Trouble(it) }
        }
    }
}

@Composable
private fun Titled(title: String, content: @Composable () -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Text(title, Step.Body, Semibold, Inks.Fg, header = true)
    content()
}

/** Two beside each other where there is room. */
@Composable
private fun Choices(all: List<@Composable () -> Unit>) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    val columns = if (LocalWide.current) 2 else 1
    for (row in all.chunked(columns)) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (choice in row) Box(Modifier.weight(1f)) { choice() }
        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
    }
}

// MySQL, MongoDB and Redis

/** MySQL, MariaDB and MongoDB upgrade on the data they have: the newer server opens it. */
@Composable
private fun InPlaceRow(settings: DatabaseSettings, upgrade: InPlaceUpgrade) {
    var open by remember { mutableStateOf(false) }
    val may = LocalHome.current.session.isWorkspaceAdmin && upgrade.upgrades.isNotEmpty() && settings.imageWaits == null
    VersionRow(settings, end = if (!may) null else { { Button("Upgrade…", scale = Scale.Small) { open = true } } })
    if (open) Dialog({ open = false }) { InPlaceDialog(settings, upgrade) }
}

/**
 * After an upgrade MongoDB keeps its data as the older release has it, until it is told that all is well.
 */
@Composable
private fun FinishRow(settings: DatabaseSettings, version: MongoVersion) {
    val to = version.unfinished?.takeIf { settings.imageWaits == null } ?: return
    var asking by remember { mutableStateOf(false) }
    PaneRow(
        "Upgrade to $to", note = "You can go back to ${version.compatibility} until you finish it. Do that once your apps work.", stacks = true,
        trail = if (!LocalHome.current.session.isWorkspaceAdmin) null else { { Button("Finish…", scale = Scale.Small) { asking = true } } },
    )
    if (asking) Confirm(
        "Finish the Upgrade to $to?", "Finish", { asking = false }, "Its data moves to the format of $to, and MongoDB ${version.compatibility} can no longer open it. Nothing restarts.", danger = false,
    ) {
        owner("Finish the upgrade of ${settings.service.name}")
        settings.finishUpgrade()
    }
}

@Composable
private fun InPlaceDialog(settings: DatabaseSettings, upgrade: InPlaceUpgrade) {
    var picked by remember { mutableStateOf<String?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    val dismiss = LocalDismiss.current
    val to = picked ?: upgrade.upgrades.firstOrNull().orEmpty()
    DialogFrame("Upgrade to ${upgrade.product} $to", actions = listOf({ CancelButton() }, {
        WorkButton("Upgrade", Kind.Primary) {
            failure = null
            owner("Upgrade ${settings.service.name}")
            try { settings.updateImage(to); dismiss() } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = e.said }
        }
    })) {
        Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
            if (upgrade.upgrades.size > 1) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (v in upgrade.upgrades) Choice("${upgrade.product} $v", v == to, badge = if (v == upgrade.upgrades.first()) "Newest" else null) { picked = v }
            }
            NumberedSteps(upgrade.steps(to))
            failure?.let { Trouble(it) }
        }
    }
}

@Composable
private fun RedisRows(settings: DatabaseSettings, version: RedisVersion) {
    var asking by remember { mutableStateOf(false) }
    val may = LocalHome.current.session.isWorkspaceAdmin && version.updateImage.isNotEmpty() && settings.imageWaits == null
    VersionRow(settings, end = if (!may) null else { { Button("Update…", scale = Scale.Small) { asking = true } } })
    val modules = version.modules.joinToString(", ", transform = DatabaseImage::module)
    // Several have no room beside the name on a phone.
    val beside = LocalWide.current || version.modules.size < 2
    if (modules.isNotEmpty()) PaneRow("Modules", note = if (beside) null else modules, value = if (beside) modules else null)
    if (asking) Confirm(
        "Update ${settings.service.name} to ${DatabaseImage.name(version.updateImage)}?", "Update", { asking = false },
        "${if (version.bringsModules) "It brings JSON, search and Bloom filters. " else ""}The next deploy restarts it on the new image. If that cannot load the data, it keeps running as it is.", danger = false,
    ) { settings.updateImage() }
}
