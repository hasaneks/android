package build.servera.app.pages.service

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import build.servera.app.frame.WhileSeen
import build.servera.app.frame.browse
import build.servera.app.model.InstallationHome
import build.servera.app.model.LocalHome
import build.servera.app.model.ProjectModel
import build.servera.app.model.client
import build.servera.app.pages.database.ConnectButton
import build.servera.app.pages.database.ConnectionString
import build.servera.app.pages.database.LostTables
import build.servera.app.pages.database.RestoredFrom
import build.servera.core.Attention
import build.servera.core.CanvasService
import build.servera.core.Deployment
import build.servera.core.DeploymentStatus
import build.servera.core.DomainSummary
import build.servera.core.FirstSignIn
import build.servera.core.Format
import build.servera.core.HTTPMetrics
import build.servera.core.Id
import build.servera.core.JSONValue
import build.servera.core.NodeSummary
import build.servera.core.Replica
import build.servera.core.ResourceMetrics
import build.servera.core.ServicePlace
import build.servera.core.Time
import build.servera.core.Tone
import build.servera.core.Word
import build.servera.core.Words
import build.servera.core.attempt
import build.servera.core.code.FnActivity
import build.servera.core.held
import build.servera.core.ordered
import build.servera.core.primary
import build.servera.core.serverless
import build.servera.core.service.DeployProblem
import build.servera.core.service.ONLY_BY_HAND
import build.servera.core.service.Schedule
import build.servera.core.service.checksURL
import build.servera.core.service.going
import build.servera.core.service.onlyByHand
import build.servera.core.service.problem
import build.servera.core.service.runningSince
import build.servera.core.service.schedule
import build.servera.core.service.silentPort
import build.servera.core.service.stopwatch
import build.servera.core.service.title
import build.servera.core.service.waitsFor
import build.servera.core.service.word
import build.servera.core.word
import build.servera.core.words
import build.servera.design.ActionRow
import build.servera.design.Button
import build.servera.design.CopyButton
import build.servera.design.Dot
import build.servera.design.Groups
import build.servera.design.HostName
import build.servera.design.Icon
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalGround
import build.servera.design.LocalStep
import build.servera.design.LocalWide
import build.servera.design.Medium
import build.servera.design.On
import build.servera.design.Page
import build.servera.design.Pane
import build.servera.design.PaneRow
import build.servera.design.Reading
import build.servera.design.Scale
import build.servera.design.Semibold
import build.servera.design.Size
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.Trend
import build.servera.design.WorkButton
import build.servera.design.asSentence
import build.servera.design.ink
import build.servera.design.largeType
import build.servera.design.now
import build.servera.design.onPane
import build.servera.design.path
import java.time.Duration
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

/** What a service shows first: how it is, what happened when something did, how to reach it, and how much it uses. Everything else has a place of its own. */
@Composable
fun ServiceOverviewPage(project: ProjectModel, item: CanvasService) {
    // What is only worth doing is in the one list; but without a source this row is the only way on.
    // A domain that does not lead here says so in its own row, and tables that are gone in theirs.
    val attention = item.attention.orEmpty().filter { (it.idea != true || it.kind == "source") && it.kind !in setOf("domain", "tables") }
    val serves = item.condition.serves
    Page {
        Groups {
            ServiceHead(project, item)
            ServiceFailure(project, item)
            if (attention.isNotEmpty()) Pane { for (a in attention) Needs(project, item, a) }
            if (item.service.losesTables) LostTables(project, item)
            if (item.service.restoredFrom != null || item.service.restoringTo != null) RestoredFrom(project, item)
            if (item.service.kind == "database") ConnectionString(project, item) { ServiceReach(project, item) } else ServiceReach(project, item)
            // Nothing measures the runs of a cron job.
            if (serves && item.schedule == null) ServiceUsage(project, item)
            if (item.schedule != null) CronRunsPane(project, item)
            if (item.serverless && serves) FunctionRequests(project, item)
            UnwellReplicas(project, item)
        }
    }
}

@Composable
private fun Needs(project: ProjectModel, item: CanvasService, a: Attention) {
    val home = LocalHome.current
    val open = {
        // A secret is shown by a deployment, whose page says where it was read.
        val deployment = if (a.kind == "secret") runCatching { UUID.fromString(a.target) }.getOrNull() else null
        if (deployment != null) home.route.openDeployment(deployment)
        else home.route.openService(item.id, ServicePlace.of(a.tab) ?: ServicePlace.Overview, a.section, a.target)
    }
    val dot: @Composable () -> Unit = { Dot(Tone.Warning) }
    val gone = a.deleted
    val port = a.ports?.firstOrNull()
    val deploys = home.session.deploys(project)
    val unasked = item.domains.orEmpty().firstOrNull { it.hostname == a.target }
    when {
        // What it misses comes back from here; everything else is mended where it is set.
        gone != null && home.session.administers(project) -> PaneRow(a.title, lead = dot, note = a.detail, whole = true) {
            WorkButton("Put Back", scale = Scale.Small) { home.model.putBack(gone.id, gone.name, home.toasts); project.loadServices() }
        }
        // Nothing takes the requests it gets, and it listens somewhere else: one press sends them there. Its button says where; of several, all are told.
        a.kind == "port" && deploys && port != null && item.domains.orEmpty().any { it.targetPort == null } ->
            PaneRow(a.title, lead = dot, note = if (a.ports?.size == 1) null else a.detail, whole = true) {
                WorkButton("Use Port $port", scale = Scale.Small, goesOn = item.next != null) { project.usePort(port, item, deploys = item.pending == 0) }
            }
        // An address nothing had asked for, which an earlier version opened by itself: a person says whether it stays.
        a.kind == "open" && deploys && unasked != null -> PaneRow(a.title, lead = dot, note = a.detail, whole = true) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                WorkButton("Keep", Kind.Ghost, Scale.Small) { project.client.send("PATCH", "/domains/${unasked.id}", body = mapOf("keep" to true)); project.loadServices() }
                WorkButton("Remove", scale = Scale.Small) { project.client.delete("/domains/${unasked.id}"); project.loadServices() }
            }
        }
        // A viewer has no variables to be taken to.
        a.tab == "variables" && !deploys -> PaneRow(a.title, lead = dot, note = a.detail, whole = true)
        a.idea == true -> PaneRow(a.title, note = a.detail, value = a.place, onClick = open)
        else -> PaneRow(a.title, lead = dot, note = a.detail, value = a.place, whole = true, onClick = open)
    }
}

// How it is

/** Its server, while that does not answer and nobody can say how the service is. Only an admin of the installation is told more about a server than its name. */
@Serializable private class SilentServer(val id: Id, val name: String = "", val lastSeenAt: Time? = null)

/** What stands beside the state; `open` leads to where it is seen to. */
private class Aside(val says: String, val open: (() -> Unit)? = null)

/** The service in one word, large, how long it has been so, and what can be done about it. */
@Composable
fun ServiceHead(project: ProjectModel, item: CanvasService) {
    val home = LocalHome.current
    val away = home.model.away
    val word = if (away) Words.service("unknown") else item.condition.word
    /** How many of a serverless function run now, from its gateway (ADR 0067). */
    var activity by remember(item.id) { mutableStateOf<FnActivity?>(null) }
    var silent by remember { mutableStateOf<SilentServer?>(null) }
    val node = if (item.condition.now == "unknown") item.deployment?.nodeId else null
    WhileSeen(node) {
        if (node == null) silent = null
        while (node != null) {
            silent = attempt { project.client.get<List<SilentServer>>("/nodes") }?.firstOrNull { it.id == node } ?: silent
            delay(30_000)
        }
    }
    if (item.serverless) WhileSeen(item.id, project.environmentID) {
        while (true) {
            activity = attempt { project.client.get<FnActivity>("/services/${item.id}/function-activity", project.query) } ?: activity
            delay(5000)
        }
    }
    StateHead(word.tone, word.busy, word.label, aside = {
        val now = now(Duration.ofSeconds(if (word.busy) 1 else if (away) 5 else 30), item.going?.runningSince)
        val aside = aside(item, project.environment?.preview != null, word, now, home, activity, silent)
        if (aside != null) Text(aside.says, Step.Lead, ink = Inks.FgMuted, tabular = true, modifier = aside.open?.let { Modifier.clickable(null, null, onClick = it) } ?: Modifier)
    }) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            item.going?.let { going -> Button("View Log") { home.route.openDeployment(going.id) } }
            ServiceLead(project, item) { if (item.service.kind == "database" && item.condition.serves) ConnectButton(project, item) }
        }
    }
}

/** Beside the state: how long it has been so, or what there is to know instead. */
private fun aside(item: CanvasService, preview: Boolean, word: Word, now: Instant, home: InstallationHome, activity: FnActivity?, silent: SilentServer?): Aside? {
    if (home.model.away) return Aside("Servera last answered ${Format.ago(home.model.answeredAt, now)}")
    fun held(since: Instant?) = since?.let { Aside(Format.ago(it, now).removeSuffix(" ago")) }
    val state = item.condition
    val d = item.deployment
    if (word.busy) {
        val going = item.going ?: return null
        val waits = going.waitsFor
        return when {
            waits != null -> Aside(waits, if (going.silentPort == null) null else ({ home.route.openService(item.id, ServicePlace.Settings, "networking") }))
            going.buildStartedAt == null -> null
            else -> Aside(stopwatch(going.runningSince, now))
        }
    }
    if (state.now == "unknown") return silent?.let { server ->
        Aside(server.lastSeenAt?.let { "${server.name} last answered ${Format.ago(it, now)}" } ?: "${server.name} does not answer", if (home.session.isAdmin) ({ home.route.openServer(server.id) }) else null)
    }
    val schedule = item.schedule
    if (schedule != null && state.serves) return Aside(if (item.onlyByHand(preview)) ONLY_BY_HAND else Schedule.words(schedule))
    // A function comes and goes with its requests: how long its deployment is live is not how long it runs.
    if (item.serverless && state.serves) return activity?.takeIf { it.running > 1 }?.let { Aside(Format.plural(it.running, "instance")) }
    return when (state.now) {
        "online" -> held(d?.liveAt ?: d?.startedAt)
        "down", "stopped" -> held(d?.finishedAt ?: d?.updatedAt)
        else -> null
    }
}

// What happened

/** Why it is down, or why its newest deployment did not take over, with the button to what mends it. */
@Composable
private fun ServiceFailure(project: ProjectModel, item: CanvasService) {
    val route = LocalHome.current.route
    val down = item.condition.now == "down"
    val failed = !down && item.condition.lastFailed == true && item.condition.doing == null
    if (!down && !failed) return
    fun Deployment.broke() = status == DeploymentStatus.Failed || status == DeploymentStatus.Crashed
    var newest by remember(item.id) { mutableStateOf<Deployment?>(null) }
    val own = item.deployment?.takeIf { it.broke() }
    LaunchedEffect(item.id) {
        if (item.failed == null && own == null) newest = attempt { project.client.get<List<Deployment>>("/services/${item.id}/deployments", project.query) }?.firstOrNull { it.broke() }
    }
    val deployment = (if (down) own else null) ?: item.failed ?: newest ?: item.deployment
    val problem = if (down && item.replicas.orEmpty().any { it.oomKilled == true }) DeployProblem("It ran out of memory", fix = DeployProblem.Fix.At("Raise Memory", ServicePlace.Settings, "scale"))
    else deployment?.problem ?: DeployProblem("It stopped by itself")
    Column(Modifier.fillMaxWidth().onPane().testTag("service-failure")) {
        On(LocalGround.current.withPane) {
            Column(Modifier.padding(20.dp)) {
                SelectionContainer {
                    Column {
                        if (failed) Text("The last deployment ${if (problem.held) "was held back" else "failed"}", Step.Body, Semibold, Inks.Fg, Modifier.padding(bottom = 4.dp), header = true)
                        Text(problem.detail?.takeIf { problem.held } ?: problem.summary, Step.Lead, ink = Inks.Fg)
                        problem.line?.let { Text(it, Step.Caption, mono = true, ink = Inks.Fg, modifier = Modifier.padding(top = 6.dp)) }
                    }
                }
                FlowRow(Modifier.padding(top = 12.dp), Arrangement.spacedBy(8.dp)) {
                    problem.fix?.let { fix -> FixButton(fix, item, project, deployment?.checksURL) { route.openDeployment(it.id) } }
                    // What a running one printed is in the service's log, not in its deployment's.
                    if (deployment?.status == DeploymentStatus.Failed) Button("View Log") { route.openDeployment(deployment.id) }
                    else Button("View Logs") { route.openService(item.id, ServicePlace.Logs) }
                }
            }
        }
    }
}

// How to reach it

/** A port the outside reaches (GET /services/{id}/tcp-proxies). */
@Serializable data class PublicPort(val id: Id? = null, val domain: String = "", val publicPort: Int = 0, val applicationPort: Int = 0)

@Serializable private class HeldVariables(val resolved: Map<String, String>? = null, val sealed: List<String>? = null)
private class Account(val user: String?, val password: String)

/** Its addresses, each to open and to copy. The private one shows only where nothing is public. */
@Composable
fun ServiceReach(project: ProjectModel, item: CanvasService) {
    val home = LocalHome.current
    val context = LocalContext.current
    val domains = item.domains.orEmpty().ordered
    var proxies by remember(item.id) { mutableStateOf(emptyList<PublicPort>()) }
    var all by remember { mutableStateOf(false) }
    val open = domains.isNotEmpty() || proxies.isNotEmpty()
    val deploys = home.session.deploys(project)
    LaunchedEffect(item.id, project.environmentID) { proxies = attempt { project.client.get<List<PublicPort>>("/services/${item.id}/tcp-proxies", project.query) } ?: proxies }
    // A cron job answers nobody, and what never ran has no address yet.
    if (!open && (item.schedule != null || item.condition.now == "none")) return
    // What is said of an address stands under it, where it would leave the address no room.
    val under = largeType || !LocalWide.current
    Pane {
        for (domain in if (all) domains else domains.take(3)) {
            val state: (@Composable () -> Unit)? = domain.word?.let { word -> {
                Box(
                    Modifier.clickable(null, null) { home.route.openService(item.id, ServicePlace.Settings, "networking", domain.hostname) }.heightIn(min = if (under) 0.dp else Size.Target),
                    Alignment.CenterStart,
                ) { Text(word.label, if (under) Step.Caption else Step.Body, ink = word.tone.ink, lines = if (largeType) 3 else 1) }
            } }
            val url = project.installation.url(domain.shown)
            Address(state, under, copy = if (domain.localHostname == null) domain.hostname else url, label = "Copy ${domain.shown}") {
                if (domain.openable) Opens(domain.shown) { context.browse(url) } else HostName(domain.hostname, step = Step.Body, ink = Inks.Fg)
            }
        }
        if (domains.size > 3 && !all) ActionRow("Show ${domains.size - 3} More") { all = true }
        val signIn = item.signIn
        if (signIn != null && deploys) FirstSignInRow(project, item, signIn, domains.primary)
        for (proxy in proxies) {
            val address = "${proxy.domain}:${proxy.publicPort}"
            Address({
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.ArrowRight, 14.dp, Inks.FgSubtle, Modifier.semantics { contentDescription = "to port" })
                    Text(proxy.applicationPort.toString(), Step.Body, ink = Inks.FgMuted, tabular = true)
                }
            }, under, address, "Copy") { HostName(address, step = Step.Body, ink = Inks.Fg) }
        }
        if (!open) {
            val host = "${item.service.slug ?: item.service.name}.servera.internal${item.config?.networking?.port?.let { ":$it" }.orEmpty()}"
            val generate: (@Composable () -> Unit)? = if (item.service.kind != "app" || !deploys) null else { {
                WorkButton("Generate Domain", scale = Scale.Small) {
                    project.client.call<DomainSummary, JSONValue>("POST", "/services/${item.id}/domains", JSONValue.Obj(emptyMap()), project.query)
                    project.loadServices()
                }
            } }
            Column {
                Address({ Text("Private", if (under) Step.Caption else Step.Body, ink = Inks.FgMuted, lines = 1) }, under, host, "Copy", if (LocalWide.current) generate else null) { HostName(host, step = Step.Body, ink = Inks.Fg) }
                if (!LocalWide.current && generate != null) Box(Modifier.padding(start = 20.dp, bottom = 10.dp)) { generate() }
            }
        }
    }
}

/** One address: its name, what is to say of it, and the way to copy it. */
@Composable
private fun Address(state: (@Composable () -> Unit)?, under: Boolean, copy: String, label: String, more: (@Composable () -> Unit)? = null, name: @Composable () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = Size.Row).padding(start = 20.dp, end = 10.dp, top = 10.dp, bottom = 10.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) { CompositionLocalProvider(LocalStep provides (Step.Body to Medium), content = name); if (under) state?.invoke() }
    if (!under) state?.invoke()
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { more?.invoke(); CopyButton(copy, label) }
}

/** An address that opens. */
@Composable
private fun Opens(name: String, open: () -> Unit) = Box(Modifier.clickable(null, null, onClickLabel = "Open", role = Role.Button, onClick = open).heightIn(min = Size.Target), Alignment.CenterStart) {
    HostName(name, opens = true, step = Step.Body, ink = Inks.Fg)
}

/** Who to sign in as the first time, where the template made an account: nobody else would say. */
@Composable
private fun FirstSignInRow(project: ProjectModel, item: CanvasService, signIn: FirstSignIn, domain: DomainSummary?) {
    val context = LocalContext.current
    /** The first account's name and password, once they are read. */
    var account by remember(signIn) { mutableStateOf<Account?>(null) }
    /** Its password is sealed, or was taken away since: nobody is told of an account they cannot use. */
    var none by remember(signIn) { mutableStateOf(false) }
    LaunchedEffect(signIn) {
        val held = attempt { project.client.get<HeldVariables>("/services/${item.id}/variables", project.query) } ?: return@LaunchedEffect
        val values = held.resolved.orEmpty()
        val password = values[signIn.passwordVariable]
        if (signIn.passwordVariable in held.sealed.orEmpty() || password.isNullOrEmpty()) none = true
        else account = Account(signIn.userVariable?.let(values::get) ?: signIn.user, password)
    }
    if (none) return
    val wide = LocalWide.current
    val path = signIn.path
    @Composable fun title() {
        if (path != null && domain != null) Box(Modifier.clickable(null, null) { context.browse(project.installation.url(domain.shown) + "/" + path.trimStart('/')) }.heightIn(min = Size.Target), Alignment.CenterStart) {
            Text("First sign-in at $path", Step.Body, Medium, Inks.Fg, lines = if (largeType) 2 else 1)
        } else Text("First sign-in", Step.Body, Medium, Inks.Fg, lines = if (largeType) 2 else 1)
    }
    @Composable fun who() = account?.let {
        Text(listOfNotNull(it.user, DOTS).joinToString("  "), if (wide) Step.Body else Step.Caption, ink = Inks.FgMuted, lines = if (largeType) 2 else 1, overflow = TextOverflow.MiddleEllipsis,
            modifier = Modifier.semantics { contentDescription = it.user.orEmpty() })
    }
    Row(Modifier.fillMaxWidth().heightIn(min = Size.Row).padding(start = 20.dp, end = 10.dp).testTag("first-sign-in"), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        // On a phone the two are too long for one line.
        if (wide) { Box(Modifier.weight(1f)) { title() }; who() } else Column(Modifier.weight(1f).padding(bottom = 10.dp)) { title(); who() }
        account?.let { CopyButton(it.password, "Copy Password", secret = true) }
    }
}

/** A password that is there and not shown. */
internal const val DOTS = "••••••••"

/** What is in the way, when it does not serve yet; nothing when it does. */
val DomainSummary.word: Word? get() = when (dns?.state) {
    "live", "local", "unchecked", null -> null
    "ready" -> Word(if (dns?.provider == "Cloudflare") "Waiting for Cloudflare" else "Waiting for certificate", Tone.Warning, busy = true)
    "proxied" -> Word("Behind Cloudflare proxy", Tone.Warning)
    "elsewhere" -> Word(if (dns?.provider.isNullOrEmpty()) "Points elsewhere" else "Points to ${dns?.provider}", Tone.Warning)
    "missing" -> Word("No DNS record", Tone.Warning)
    "error" -> Word("Check failed", Tone.Danger)
    else -> Word("Checking…", Tone.Neutral, busy = true)
}

// How much it uses

/** Requests, CPU and memory over the last day: a word, its figure and its line. */
@Composable
fun ServiceUsage(project: ProjectModel, item: CanvasService) {
    val answers = item.service.kind != "database" && !item.domains.isNullOrEmpty()
    var resources by remember(item.id) { mutableStateOf<ResourceMetrics?>(null) }
    var http by remember(item.id) { mutableStateOf<HTTPMetrics?>(null) }
    var failed by remember(item.id) { mutableStateOf(false) }
    var until by remember { mutableStateOf(Instant.now()) }
    WhileSeen(item.id, answers, project.environmentID) {
        while (true) {
            val query = project.query + ("since" to "24h")
            coroutineScope {
                launch { resources = attempt { project.client.get<ResourceMetrics>("/services/${item.id}/metrics", query) } ?: resources }
                if (answers) launch {
                    val read = attempt { project.client.get<HTTPMetrics>("/services/${item.id}/http-metrics", query) }
                    failed = read == null
                    http = read ?: http
                }
            }
            until = Instant.now()
            delay(60_000)
        }
    }
    val window = remember(until) { until.minusSeconds(86_400)..until }
    val rate = remember(http) { http?.rate.orEmpty() }
    val cpus = remember(resources) { resources?.points.orEmpty().map { Reading(it.ts, it.cpuPercent) } }
    val bytes = remember(resources) { resources?.points.orEmpty().map { Reading(it.ts, it.memoryBytes / 1_048_576) } }
    val limits = item.config?.deploy?.resources
    val requests: @Composable (Modifier) -> Unit = {
        Trend("Requests", rate.lastOrNull()?.let { Format.perMinute(it.value) } ?: if (http == null && !failed) null else "—", rate, window, modifier = it, format = Format::perMinute)
    }
    val cpu: @Composable (Modifier) -> Unit = {
        Trend("CPU", item.cpuPercent?.let(Format::percent) ?: "—", cpus, window, limits?.cpus?.takeIf { it > 0 }?.times(100), it, Format::percent)
    }
    val memory: @Composable (Modifier) -> Unit = {
        Trend("Memory", item.memoryMB?.let(Format::megabytes) ?: "—", bytes, window, limits?.memoryMB?.takeIf { it > 0 }, it, Format::megabytes)
    }
    @Composable fun beside(vararg charts: @Composable (Modifier) -> Unit) = Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { charts.forEach { it(Modifier.weight(1f)) } }
    Box(Modifier.semantics { contentDescription = "Usage over the last day" }) {
        if (LocalWide.current) { if (answers) beside(requests, cpu, memory) else beside(cpu, memory) }
        else Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (answers) requests(Modifier)
            if (largeType) { cpu(Modifier); memory(Modifier) } else beside(cpu, memory)
        }
    }
}

/** Requests a minute, by the steps they were counted in. The newest step is still being counted, so it says less than there is and is left out. */
val HTTPMetrics.rate: List<Reading> get() {
    if (points.size < 2) return emptyList()
    val minutes = Duration.between(points[0].ts, points[1].ts).toMillis() / 60_000.0
    return points.dropLast(1).map { Reading(it.ts, it.requests / minutes) }
}

// Replicas

/** Only the replicas that are not well, while the others keep it online. */
@Composable
private fun UnwellReplicas(project: ProjectModel, item: CanvasService) {
    if (item.serverless || !item.condition.serves || item.replicas.orEmpty().size < 2) return
    // In order, by the number their container's name ends in.
    val unwell = item.replicas.orEmpty().mapIndexed { i, replica -> (replica.name?.substringAfterLast('-')?.toIntOrNull() ?: i) to replica }
        .filter { (_, it) -> it.oomKilled == true || it.state !in setOf("healthy", "idle") }.sortedBy { it.first }
    if (unwell.isEmpty()) return
    var nodes by remember { mutableStateOf(emptyList<NodeSummary>()) }
    LaunchedEffect(Unit) { nodes = attempt { project.client.get<List<NodeSummary>>("/nodes") }.orEmpty() }
    Pane {
        for ((index, replica) in unwell) {
            val starting = replica.state == "starting"
            val server = (item.deployment?.replicaNodes?.getOrNull(index) ?: item.deployment?.nodeId)?.let { id -> nodes.firstOrNull { it.id == id }?.name }
            PaneRow(
                "Replica ${index + 1}${server?.let { " on $it" }.orEmpty()}", lead = { Dot(if (starting) Tone.Warning else Tone.Danger) },
                note = listOf(if (replica.oomKilled == true) "Out of memory" else replica.state?.asSentence, replica.detail).filter { !it.isNullOrEmpty() }.joinToString(": "),
                value = if (starting) null else Format.bytes(replica.memoryBytes),
            )
        }
    }
}
