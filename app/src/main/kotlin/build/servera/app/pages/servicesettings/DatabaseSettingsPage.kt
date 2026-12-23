package build.servera.app.pages.servicesettings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import build.servera.app.frame.WhileSeen
import build.servera.app.pages.database.AvailabilityRows
import build.servera.app.pages.database.DatabaseSettings
import build.servera.app.pages.database.ExtensionsRow
import build.servera.app.pages.database.PasswordRow
import build.servera.app.pages.database.PoolingRows
import build.servera.app.pages.database.PrimaryLost
import build.servera.app.pages.database.VersionRows
import build.servera.core.JSONValue
import build.servera.design.Clipboard
import build.servera.design.Dialog
import build.servera.design.Groups
import build.servera.design.MenuItem
import build.servera.design.Pane
import build.servera.design.RowMenu

/**
 * A database's settings, on one page: how it is reached, what it runs, what stands in for it, and where. What
 * hardly anyone touches is behind one row at the end.
 */
@Composable
fun DatabaseSettingsPage() {
    val settings = LocalSettings.current
    val database = remember(settings) { DatabaseSettings(settings.project, settings.item) }
    val addresses = remember(settings) { ServiceAddresses(settings) }
    val newer = remember(settings) { NewerImage(settings) }
    // A standby is a copy (ADR 0032): its version, its password and the rest are its database's.
    val own = !database.isStandby
    val postgres = database.engine == "postgres"
    LaunchedEffect(addresses) { addresses.load() }
    LaunchedEffect(settings.item.deployment?.id) { newer.load() }
    if (settings.canEdit) WhileSeen(database.reads) { database.follow() }
    WhileSeen(database) { database.followStandby() }
    LaunchedEffect(database) { database.loadPooling() }
    WhileSeen(database.asked) { database.followPassword() }
    CompositionLocalProvider(LocalAddresses provides addresses) {
        Groups {
            if (own && database.standby?.primaryLost == true) PrimaryLost(database)
            Pane {
                NameSetting()
                PublicAccess()
                if (own) PasswordRow(database)
                if (own && postgres) PoolingRows(database)
            }
            if (own) Pane {
                VersionRows(database)
                if (postgres && settings.canEdit) ExtensionsRow(database)
                ImageUpdateSetting(newer)
                AutoUpdateSetting()
            }
            if (postgres) Pane { AvailabilityRows(database) }
            ScaleSettings()
            AlertSettings()
            Pane { if (own) DatabaseAdvanced(newer) else PrivateAddress() }
            DeleteSetting()
        }
    }
}

@Composable
private fun DatabaseAdvanced(newer: NewerImage) {
    val settings = LocalSettings.current
    // A database is made to start again whenever it stops: Always is its default.
    val restarts = settings["deploy.restartPolicy"].string.orEmpty() !in setOf("", "always") || settings.isSet("deploy.maxRestarts")
    // Servera writes the start command, so it always has one.
    Advanced(listOf(
        AdvancedRow("private", false), AdvancedRow("source.image", settings.waiting("source.image") != null), AdvancedRow("deploy.restartPolicy", restarts), AdvancedRow("deploy.startCommand", false),
    )) {
        when (it) {
            "private" -> PrivateAddress()
            "source.image" -> ImageRow(newer)
            "deploy.restartPolicy" -> RestartSetting()
            else -> TextSetting(it, prompt = "Automatic", mono = true, long = true, locked = !settings.isAdmin)
        }
    }
}

/** The image it runs, which only someone who knows why gives it another one for. */
@Composable
private fun ImageRow(newer: NewerImage) {
    val settings = LocalSettings.current
    val context = LocalContext.current
    var changing by remember { mutableStateOf(false) }
    val running = newer.running
    SettingRow("Image", waiting = settings.waiting("source.image"), value = settings["source.image"].string, mono = true, modifier = Modifier.anchored("source.image"), control = if (running == null && !settings.isAdmin) null else { {
        RowMenu("More about the image") {
            if (running != null) MenuItem("Copy Digest") { Clipboard.copy(context, running) }
            if (settings.isAdmin) MenuItem("Use Another Image…") { changing = true }
        }
    } })
    if (changing) Dialog({ changing = false }) {
        ImageForm(
            "Use Another Image", "${if (settings.item.service.template == "postgres") "It has to be built on the official PostgreSQL image. " else ""}${newer.dataCheck}",
            settings["source.image"].string.orEmpty(),
        ) { settings.save("source.image", JSONValue.text(it)) }
    }
}
