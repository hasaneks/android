package build.servera.app.pages.servicesettings

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import build.servera.core.Deployment
import build.servera.core.DeploymentStatus
import build.servera.core.Format
import build.servera.core.JSONValue
import build.servera.core.Tone
import build.servera.core.said
import build.servera.core.servicesettings.Check
import build.servera.core.servicesettings.ServerChoice
import build.servera.core.servicesettings.SettingCheck
import build.servera.core.servicesettings.SettingRules
import build.servera.core.servicesettings.instanceWords
import build.servera.core.servicesettings.moveProgress
import build.servera.core.words
import build.servera.design.Dialog
import build.servera.design.DialogSize
import build.servera.design.FieldRow
import build.servera.design.Icon
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.LocalDismiss
import build.servera.design.Medium
import build.servera.design.Motion
import build.servera.design.Pane
import build.servera.design.QuestionFrame
import build.servera.design.Size
import build.servera.design.Skeleton
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.UnreadRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.drop

/** Where it runs, how many of it, how much of the server each may take, and the volume it has there. */
@Composable
fun ScaleSettings() {
    val settings = LocalSettings.current
    var servers by remember { mutableStateOf<List<ServerChoice>?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    suspend fun load() {
        try { servers = settings.client.get("/nodes"); failure = null } catch (e: CancellationException) { throw e } catch (e: Exception) { if (servers == null) failure = e.words }
    }
    LaunchedEffect(settings.item.deployment?.nodeId) { load() }
    val cron = settings.isSet("deploy.cronSchedule")
    val answers = settings["source.type"].string == "code" && settings["source.mode"].string != "worker" && !cron
    Pane {
        ServerSetting(servers, failure, ::load)
        if (answers) ScaleToZeroSetting()
        // A database has standbys instead, a schedule runs one at a time, and a function that scales by itself needs no number.
        if (settings.item.service.kind == "app" && (!cron || settings.isSet("deploy.replicas")) && (!answers || settings["deploy.scale"].isNull)) {
            if (!settings.item.volumes.isNullOrEmpty()) SettingRow("Replicas", hint = "A volume belongs to one replica at a time.", value = "1, because of its volume", modifier = Modifier.anchored("deploy.replicas"))
            else NumberSetting("deploy.replicas", SettingCheck.whole(1..50), prompt = "1", steps = 1..50)
        }
        // A request takes next to nothing and keeps nothing: what is set is only there to be taken away.
        if (!settings.onlySends || settings.isSet("deploy.resources.memoryMB") || settings.isSet("deploy.resources.cpus")) Limits(servers.orEmpty())
        if (!settings.onlySends || !settings.item.volumes.isNullOrEmpty()) VolumeSetting()
    }
}

/** The most a replica may take of its server. What it takes now, and what there is, stands over the choices. */
@Composable
private fun Limits(servers: List<ServerChoice>) {
    val item = LocalSettings.current.item
    val replicas = item.replicas.orEmpty()
    val server = servers.firstOrNull { it.id == (item.next ?: item.deployment)?.nodeId }
    val who = if (replicas.size > 1) "A replica uses up to" else "It uses"
    val memory = server?.memory
    val cpus = server?.processors
    val memoryNow = replicas.mapNotNull { it.memoryBytes }.maxOrNull() ?: 0.0
    val cpuNow = (replicas.mapNotNull { it.cpuPercent }.maxOrNull() ?: 0.0) / 100
    val memoryThere = memory?.let { "${server.name} has ${Format.bytes(it)}." }
    val cpusThere = cpus?.let { "${server.name} has ${SettingCheck.plain(it)} vCPU." }
    val hint = "For each replica. Without a limit it may use what the server has."
    fun upTo(most: Double?, why: String?, check: Check, read: (String) -> Double?): Check = { text -> check(text) ?: if (most != null && (read(text) ?: 0.0) > most) why else null }
    fun facts(vararg parts: String?) = parts.filterNotNull().joinToString(" ").ifEmpty { null }
    NumberSetting(
        "deploy.resources.memoryMB", upTo(memory?.let { it / 1_048_576 }, memoryThere, SettingCheck::memoryLimit, SettingCheck::memory), hint, "No limit",
        offers = listOf("256 MB", "512 MB", "1 GB", "2 GB", "4 GB", "8 GB", "16 GB", "32 GB").filter { memory == null || SettingCheck.memory(it)!! * 1_048_576 <= memory },
        offersNote = facts(if (memoryNow > 0) "$who ${Format.bytes(memoryNow)} now." else null, memoryThere), keys = Keys.Code, read = SettingCheck::memory, write = SettingCheck::memoryText,
    )
    NumberSetting(
        "deploy.resources.cpus", upTo(cpus, cpusThere, SettingCheck::processorLimit, SettingCheck::processors), hint, "No limit",
        offers = listOf("0.25 vCPU", "0.5 vCPU", "1 vCPU", "2 vCPU", "4 vCPU", "8 vCPU", "16 vCPU").filter { cpus == null || SettingCheck.processors(it)!! <= cpus },
        offersNote = facts(if (replicas.isEmpty()) null else "$who ${Format.cores(cpuNow)} now.", cpusThere), keys = Keys.Code, read = SettingCheck::processors, write = SettingCheck::processorText,
    )
}

/** The server it runs on. Another one is a move, which asks first and shows here how far it is (ADR 0090). */
@Composable
private fun ServerSetting(servers: List<ServerChoice>?, failure: String?, reload: suspend () -> Unit) = Column(Modifier.anchored("server")) {
    val latest = LocalSettings.current.item.let { it.next ?: it.deployment }
    when {
        failure != null -> UnreadRow("Server", failure, reload)
        servers == null -> SettingRow("Server") { Skeleton(96.dp) }
        latest?.status == DeploymentStatus.Moving -> Moving(ServerChoice.names(latest, servers).ifEmpty { "another server" }, latest.statusDetail)
        else -> Resting(latest, servers)
    }
}

@Composable
private fun Resting(latest: Deployment?, servers: List<ServerChoice>) {
    val settings = LocalSettings.current
    val item = settings.item
    val admin = settings.home.session.isAdmin
    var to by remember { mutableStateOf<ServerChoice?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    val now = ServerChoice.names(latest, servers)
    val before = if (item.next != null && item.next?.nodeId != item.deployment?.nodeId) ServerChoice.names(item.deployment, servers) else ""
    val note = if (before.isEmpty()) null else "It runs on $before until the new deployment is live"
    val here = latest?.nodeId
    // With more than one volume it stays where it is.
    val others = if (item.volumes.orEmpty().size > 1) emptyList() else servers.filter { it.id != here && !it.about(admin).disabled }
    if (!settings.isAdmin || others.isEmpty()) return SettingRow(
        "Server", problem = problem, note = note, value = now.ifEmpty { "Chosen when it is deployed" }, onClick = if (admin && here != null) { { settings.home.route.openServer(here) } } else null,
    )
    ChoiceRow(
        "Server", here?.toString().orEmpty(), servers.map { val about = it.about(admin); SettingChoice(it.id.toString(), it.name, about.hint, about.disabled) }, problem = problem, note = note,
        shown = now.ifEmpty { null }, dot = servers.firstOrNull { it.id == here }?.let { if (it.online == false) Tone.Neutral else Tone.Success }, prompt = "Chosen when it is deployed",
    ) { id ->
        problem = null
        to = servers.firstOrNull { it.id.toString() == id && it.id != here }
    }
    Dialog(to, { to = null }, DialogSize.Small) { server -> ScaleMove(server, now, latest != null) { problem = it } }
}

/** What refuses it, a takeover or a port on the internet, is said under the setting. */
@Composable
private fun ScaleMove(server: ServerChoice, from: String, deployed: Boolean, refused: (String) -> Unit) {
    val settings = LocalSettings.current
    val dismiss = LocalDismiss.current
    // One that was never deployed has nothing to copy.
    val volume = settings.item.volumes.orEmpty().any { it.nodeId != null }
    val what = if (volume) "It stops while its volume is copied${if (settings.isDatabase) ", after a backup," else ""} and checked, then starts on ${server.name}. The old copy stays on ${from.ifEmpty { "the server it was on" }}."
    else if (deployed) "It is deployed again there, and runs here until that is live." else "It starts there when it is deployed."
    val router = if (server.isBehindRouter) " ${server.name} is behind a router: while it is off, ${settings.name} is down, and it does not move by itself." else ""
    QuestionFrame(if (deployed) "Move ${settings.name} to ${server.name}?" else "Run ${settings.name} on ${server.name}?", if (deployed) "Move" else "Choose", what + router, danger = false) {
        try {
            settings.client.send("POST", "${settings.path}/move", body = mapOf("nodeId" to server.id.toString()), settings.query)
            // Nothing is deployed that could show where it went.
            if (!deployed) settings.home.toasts.show("${settings.name} will run on ${server.name}")
            settings.project.loadServices()
        } catch (e: CancellationException) { throw e } catch (e: Exception) { refused(e.said) }
        dismiss()
    }
}

/** The step a move is at, and how much of the volume is copied. */
@Composable
private fun Moving(to: String, detail: String?) {
    // Most steps name the server themselves.
    SettingRow("Server", note = detail, value = if (detail != null && to in detail) "Moving" else "Moving to $to")
    val share = moveProgress(detail)?.toFloat() ?: return
    val shown by animateFloatAsState(share, Motion.panel(), label = "copied")
    Box(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 14.dp).height(4.dp).clip(CircleShape).background(Inks.Surface3.color).semantics { contentDescription = "Copied"; stateDescription = Format.percent(share * 100.0) }) {
        Box(Modifier.fillMaxWidth(shown).fillMaxHeight().background(Inks.Fg.color, CircleShape))
    }
}

// Scale to zero

/** A function that runs only while someone calls it, and how many of it (ADR 0067). */
@Composable
private fun ScaleToZeroSetting() {
    val settings = LocalSettings.current
    var open by remember { mutableStateOf(false) }
    val scale = settings["deploy.scale"]
    val before = settings.deployed?.get("deploy.scale") ?: JSONValue.Null
    val waits = settings.waiting("deploy.scale") != null
    val turned = before.isNull != scale.isNull
    SwitchControlRow(
        "Scale to zero", !scale.isNull, "An instance starts with a request and stops when nobody calls it. Otherwise it runs all the time.",
        if (waits && turned) SettingRules.notDeployed(if (before.isNull) "off" else "on") else null, modifier = Modifier.anchored("deploy.scale"),
    ) { settings.save("deploy.scale", if (it) JSONValue.obj("minInstances" to JSONValue.number(0)) else JSONValue.Null) }
    if (scale.isNull) return
    val words = instanceWords(scale)
    val runs = instanceWords(before)
    SettingRow("Instances", waiting = if (waits && !turned) SettingRules.notDeployed(if (runs == words) null else runs.lowercase()) else null, value = words, onClick = { open = true })
    if (open) Dialog({ open = false }) { InstancesDialog(scale) }
}

private class InstanceEntry(val key: String, val label: String, val prompt: String, val range: IntRange, val unit: String? = null)

private val instanceEntries = listOf(
    listOf(InstanceEntry("minInstances", "Always running", "0", 0..10), InstanceEntry("maxInstances", "At most", "3", 1..10)),
    listOf(InstanceEntry("concurrency", "Requests per instance", "50", 1..1000), InstanceEntry("timeoutSeconds", "Request timeout", "60", 1..900, "s")),
    listOf(InstanceEntry("pauseAfterSeconds", "Pause after", "60", 1..86_400, "s"), InstanceEntry("stopAfterSeconds", "Stop after", "900", 1..604_800, "s")),
)

@Composable
private fun InstancesDialog(scale: JSONValue) {
    val settings = LocalSettings.current
    val dismiss = LocalDismiss.current
    // −1 is never.
    val text = remember { mutableStateMapOf<String, String>().apply { for ((key, value) in scale.obj.orEmpty()) value.double?.let { put(key, if (it == -1.0) "Never" else if (it == 0.0) "" else SettingCheck.plain(it)) } } }
    // Only how many of them is asked at once.
    var more by remember { mutableStateOf(instanceEntries.drop(1).flatten().any { !text[it.key].isNullOrEmpty() }) }
    fun check(entry: InstanceEntry): Check {
        val whole = SettingCheck.whole(entry.range)
        return when (entry.key) {
            "pauseAfterSeconds" -> { it -> if (it.lowercase() == "never") null else whole(it) }
            "maxInstances" -> { it -> whole(it) ?: if ((it.toIntOrNull() ?: Int.MAX_VALUE) < (text["minInstances"]?.trim()?.toIntOrNull() ?: 0)) "Fewer than always run." else null }
            else -> whole
        }
    }
    SettingForm("Instances", "Another one starts when each that runs has as many requests as it takes.", save = {
        val fields = text.mapValues { (_, typed) -> typed.trim().let { if (it.lowercase() == "never") -1.0 else it.toDoubleOrNull() } }
        val numbers = LinkedHashMap<String, JSONValue>()
        for ((key, n) in fields) if (n != null) numbers[key] = JSONValue.Num(n)
        numbers["minInstances"] = JSONValue.Num(fields["minInstances"] ?: 0.0)
        // What this version of the app does not know stays.
        settings.save { config -> config.with("deploy.scale", JSONValue.Obj(config["deploy.scale"].obj.orEmpty().filterValues { it.double == null } + numbers)) }
        dismiss()
    }) {
        for (row in if (more) instanceEntries else instanceEntries.take(1)) FieldRow(fields = Array(row.size) { i -> { modifier: Modifier ->
            val entry = row[i]
            // "Never" is typed too.
            val keys = if (entry.key == "pauseAfterSeconds") Keys.Code else Keys.Number
            FormInput(entry.label, text[entry.key].orEmpty(), { text[entry.key] = it }, entry.prompt, entry.unit, keys = keys, check = check(entry), modifier = modifier)
        } })
        if (more) Text("A paused instance keeps its memory and answers at once, a stopped one starts anew. “Never” keeps one from pausing.", Step.Caption, ink = Inks.FgMuted)
        else Row(Modifier.clickable(role = Role.Button) { more = true }.heightIn(min = Size.Target), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            Text("Advanced", Step.Body, Medium, Inks.FgMuted)
            Icon(Icons.ChevronDown, 16.dp, Inks.FgSubtle)
        }
    }
}
