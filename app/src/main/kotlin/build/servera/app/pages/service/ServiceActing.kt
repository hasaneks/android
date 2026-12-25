package build.servera.app.pages.service

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import build.servera.app.frame.browse
import build.servera.app.model.InstallationHome
import build.servera.app.model.LocalHome
import build.servera.app.model.OwnerCheck
import build.servera.app.model.ProjectModel
import build.servera.app.model.Route
import build.servera.app.model.ServiceQuestion
import build.servera.app.model.Session
import build.servera.app.model.client
import build.servera.core.APIError
import build.servera.core.Answer
import build.servera.core.CanvasService
import build.servera.core.Deployment
import build.servera.core.HomePlace
import build.servera.core.Id
import build.servera.core.JSONValue
import build.servera.core.ProjectPlace
import build.servera.core.attempt
import build.servera.core.said
import build.servera.core.service.DeployProblem
import build.servera.core.service.ServiceAction
import build.servera.core.service.againLabel
import build.servera.core.service.going
import build.servera.core.service.isPast
import build.servera.core.service.listed
import build.servera.core.service.person
import build.servera.core.servicesettings.SettingRules
import build.servera.design.Button
import build.servera.design.Clipboard
import build.servera.design.Dialog
import build.servera.design.DialogSize
import build.servera.design.Hairline
import build.servera.design.Icons
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.MenuItem
import build.servera.design.QuestionFrame
import build.servera.design.Toasts
import build.servera.design.WorkButton
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable

// What can be done with a service and its deployments, for its page's ⋯, its card's menu and the rows of its
// deployments (docs/design.md, "Actions"). The words are ServiceAction's.

/** Does it, or asks first where it cannot be taken back at once. */
suspend fun ProjectModel.perform(action: ServiceAction, item: CanvasService, route: Route, toasts: Toasts) {
    val path = "/services/${item.id}"
    val name = item.service.name
    when (action) {
        ServiceAction.Cancel -> {
            val going = item.going ?: return
            if (!OwnerCheck.confirm("Stop the deployment of $name")) return
            client.post("/deployments/${going.id}/cancel")
        }
        ServiceAction.Wake -> {
            client.post("$path/wake", query = query)
            if (!showsCard(route)) toasts.show("$name is waking up")
        }
        ServiceAction.Run -> {
            client.post("$path/cron/run", query = query)
            // Its page says so itself: the run opens in the list as soon as it is recorded.
            if (route.place.service != item.id) toasts.show("A run of $name started")
            waitForRuns(true, item)
        }
        ServiceAction.StopRun -> {
            try { client.post("$path/cron/stop", query = query) } catch (e: APIError) {
                throw if (e.status == 404 && e.said == null) APIError(404, "This installation cannot stop a run yet. Update Servera first.") else e
            }
            waitForRuns(false, item)
        }
        ServiceAction.Deploy -> {
            if (!OwnerCheck.confirm("Deploy $name")) return
            began(client.act<Deployment>("POST", "$path/deployments", query), item)
        }
        ServiceAction.Redeploy, ServiceAction.Start -> {
            val deployment = item.deployment ?: item.failed ?: return
            val starts = action == ServiceAction.Start
            if (!OwnerCheck.confirm("${if (starts) "Start" else "Redeploy"} $name")) return
            began(client.call<Deployment, JSONValue>("POST", "/deployments/${deployment.id}/redeploy", JSONValue.Obj(emptyMap())), item)
            if (!showsCard(route)) toasts.show("${if (starts) "Starting" else "Redeploying"} $name")
        }
        ServiceAction.Terminal -> return route.openTerminal(item.id)
        ServiceAction.Stop -> { route.asking = ServiceQuestion(ServiceQuestion.Kind.Stop, id, item.id); return }
        ServiceAction.Delete -> { route.asking = ServiceQuestion(ServiceQuestion.Kind.Delete, id, item.id); return }
    }
    loadServices()
}

/** A run is recorded a moment after it was asked for. Until then its button waits: it would offer the same again. */
private suspend fun ProjectModel.waitForRuns(going: Boolean, item: CanvasService) {
    asksForRuns()
    withTimeoutOrNull(1500) { while (runs(item) != going) delay(100) }
}

/** The map is in view, and a card tells itself what became of an action. */
internal fun ProjectModel.showsCard(route: Route): Boolean =
    route.place.let { it.project == id && it.projectPlace == ProjectPlace.Services && it.near == null && it.page == null }

/** What a person may do with a service now. */
internal fun InstallationHome.actions(project: ProjectModel, item: CanvasService): List<ServiceAction> =
    ServiceAction.of(item, admin = session.administers(project), viewer = !session.deploys(project), running = project.runs(item))

/** The actions of a service as the items of a menu, the one that ends it apart from the rest. `without`: what has a button of its own beside the menu, or is done elsewhere. */
@Composable
fun ServiceActionItems(project: ProjectModel, item: CanvasService, without: Set<ServiceAction> = emptySet()) {
    val home = LocalHome.current
    val actions = LocalHome.current.actions(project, item).filter { it !in without }
    for (action in actions) {
        if (action.danger && actions.first() != action) Hairline(Modifier.padding(vertical = 4.dp))
        MenuItem(action.label(item), danger = action.danger) { home.does { project.perform(action, item, home.route, home.toasts) } }
    }
}

/** Something a menu began: it goes on when its page is gone, and says what went wrong. */
internal fun InstallationHome.does(work: suspend () -> Unit) = scope.launch {
    try { work() } catch (e: CancellationException) { throw e } catch (e: Exception) { toasts.fail(e) }
}

/** What can be done beside a service's state: what comes before everything else as a button, the rest behind ⋯. Deleting it is in its settings: nothing here can be mistaken for it. */
@Composable
fun ServiceLead(project: ProjectModel, item: CanvasService, between: @Composable () -> Unit = {}) {
    val home = LocalHome.current
    val all = LocalHome.current.actions(project, item)
    val lead = all.firstOrNull { it.leads || it.mayLead }
    if (lead != null) WorkButton(lead.label(item), if (lead.leads) Kind.Primary else Kind.Secondary) { project.perform(lead, item, home.route, home.toasts) }
    between()
    val without = setOfNotNull(ServiceAction.Delete, lead)
    if (all.any { it !in without }) MoreButton("service-menu") { ServiceActionItems(project, item, without) }
}

/** What can be done with a deployment, in one order and with one set of words, for its row and its page. */
enum class DeployAct {
    /** The newest commit of the branch, or the newest image of the tag: what a push would deploy. */
    Latest,
    /** Its code, with the settings the service has now. */
    Redeploy,
    /** Its code, its settings and its variables, as they were. What was changed since goes, also what was never deployed: that is asked first. */
    PutBack,
    /** One that was held back, as it is and without another look (ADR 0105): nothing is built. */
    Anyway,
    Cancel,
}

/** Does it, once the phone's owner has agreed; the deployment it began, when it began one. `asked`: a dialog has just put the question. */
suspend fun ProjectModel.act(act: DeployAct, deployment: Deployment?, item: CanvasService, asked: Boolean = false): Deployment? {
    val name = item.service.name
    val agreed = OwnerCheck.confirm(when (act) {
        DeployAct.Cancel -> "Stop the deployment of $name"
        DeployAct.PutBack -> "Put back a deployment of $name"
        DeployAct.Anyway -> "Deploy $name anyway"
        else -> "Deploy $name"
    }, asked)
    if (!agreed) return null
    if (act == DeployAct.Latest) return begin(item)
    if (deployment == null) return null
    if (act == DeployAct.Cancel) { client.post("/deployments/${deployment.id}/cancel"); loadServices(); return null }
    return shown(again(deployment, when (act) { DeployAct.PutBack -> mapOf("rollback" to "true"); DeployAct.Anyway -> mapOf("unchecked" to "true"); else -> emptyMap() }), item)
}

/** Deploys the newest of it. Whoever calls has asked the phone's owner. */
suspend fun ProjectModel.begin(item: CanvasService): Deployment = shown(client.act("POST", "/services/${item.id}/deployments", query), item)

private suspend fun ProjectModel.again(deployment: Deployment, how: Map<String, String>): Deployment = client.act("POST", "/deployments/${deployment.id}/redeploy", how)

private suspend fun ProjectModel.shown(deployment: Deployment, item: CanvasService): Deployment {
    began(deployment, item)
    loadServices()
    return deployment
}

@Serializable private class PublicNames(val public: List<String>? = null)
@Serializable private class Meant(val name: String, val public: Boolean)

/** The variables of a service that somebody said are meant to be public; null on an installation that is older than that. */
suspend fun ProjectModel.publicVariables(service: UUID): List<String>? = client.get<PublicNames>("/services/$service/variables", query).public

/** Counts how often that was changed here: a page that says something of them looks again. */
internal val ProjectModel.namesAsked: MutableIntState get() = keep("public names") { mutableIntStateOf(0) }

/** Whether variables are meant to be public, in every environment: then nothing is held back for them. */
suspend fun ProjectModel.setPublic(names: List<String>, public: Boolean, service: UUID) {
    try { for (name in names) client.send("POST", "/services/$service/public-variables", Meant(name, public)) } finally { namesAsked.intValue++; loadServices() }
}

/** Says once and for good that everybody may read these, with the way back in the message; what was held back for them goes live. */
suspend fun ProjectModel.publish(names: List<String>, item: CanvasService, held: Deployment?, home: InstallationHome): Deployment? {
    if (held != null && !OwnerCheck.confirm("Deploy ${item.service.name}")) return null
    setPublic(names, true, item.id)
    home.toasts.show("${listed(names)} ${if (names.size > 1) "are" else "is"} meant to be public", action = "Put Back") { home.does { setPublic(names, false, item.id) } }
    return held?.let { shown(again(it, mapOf("unchecked" to "true")), item) }
}

/** Sends requests to the port a service listens on, and deploys that; where other changes wait already, their deployment takes it along. */
suspend fun ProjectModel.usePort(port: Int, item: CanvasService, deploys: Boolean = true): Deployment? = use("networking.port", JSONValue.Num(port.toDouble()), item, deploys)

/** Sets one setting and deploys it. */
suspend fun ProjectModel.use(path: String, value: JSONValue, item: CanvasService, deploys: Boolean = true): Deployment? {
    if (deploys && !OwnerCheck.confirm("Deploy ${item.service.name}")) return null
    client.changeConfig(item.id, query) { it.with(path, value) }
    if (deploys) return begin(item)
    edited += item.id
    loadServices()
    return null
}

/** Leads to where a problem is mended. */
fun Route.open(fix: DeployProblem.Fix, service: UUID) = when (fix) {
    is DeployProblem.Fix.At -> openService(service, fix.place, fix.section, fix.target)
    is DeployProblem.Fix.Pane -> openSettings(fix.pane)
    DeployProblem.Fix.Servers -> home(HomePlace.Servers)
    else -> {}
}

/** The way to what mends a failed deployment: a place, or the one press that does it. `began`: a press here began this deployment. */
@Composable
fun FixButton(fix: DeployProblem.Fix, item: CanvasService, project: ProjectModel, checks: String?, began: (Deployment) -> Unit) {
    val home = LocalHome.current
    val context = LocalContext.current
    if (fix == DeployProblem.Fix.Checks) { if (checks != null) Button(fix.label, Kind.Primary, icon = Icons.ArrowUpRight) { context.browse(checks) }; return }
    if (!home.session.deploys(project)) return
    when (fix) {
        DeployProblem.Fix.Latest -> WorkButton(fix.label, Kind.Primary) { project.act(DeployAct.Latest, null, item)?.let(began) }
        DeployProblem.Fix.OwnServer -> WorkButton(fix.label, Kind.Primary) { project.use(SettingRules.BUILD_SERVER, JSONValue.Bool(false), item)?.let(began) }
        is DeployProblem.Fix.Port -> WorkButton(fix.label, Kind.Primary) { project.usePort(fix.port, item)?.let(began) }
        else -> Button(fix.label, Kind.Primary) { home.route.open(fix, item.id) }
    }
}

/**
 * The items of a deployment's ⋯. `newest`: the latest is deployed from here, the live one, or the newest where
 * none is. `anyway`: it was held back, and can still go live as it is. `beside` stands as a button next to the
 * menu already. `ask`: this one is asked about before it is put back.
 */
@Composable
fun DeploymentItems(
    project: ProjectModel, item: CanvasService, deployment: Deployment, newest: Boolean, anyway: Boolean, beside: DeployAct? = null, ask: (Deployment) -> Unit, began: (Deployment) -> Unit,
) {
    val home = LocalHome.current
    val context = LocalContext.current
    val source = item.config?.source
    @Composable fun line(label: String, act: DeployAct) = MenuItem(label) {
        if (act == DeployAct.PutBack && item.pending > 0) ask(deployment) else home.does { project.act(act, deployment, item)?.let(began) }
    }
    @Composable fun copies(text: String, what: String) = MenuItem("Copy $what") { Clipboard.copy(context, text); home.toasts.show("$what copied") }
    // One act, by how it is. It is not said twice where a button beside the menu does it.
    val does = if (deployment.inProgress) DeployAct.Cancel else if (deployment.isPast(item)) DeployAct.PutBack else DeployAct.Redeploy
    if (home.session.deploys(project)) {
        if (does != beside) line(when (does) { DeployAct.Cancel -> "Cancel"; DeployAct.PutBack -> "Put This One Back"; else -> deployment.againLabel(item) }, does)
        if (anyway && beside != DeployAct.Anyway) line("Deploy Anyway", DeployAct.Anyway)
        // Where a push deploys by itself, the newest commit is the live one.
        if (newest && !deployment.inProgress && source?.type == "repo" && source.autoDeploy != true) line("Deploy Latest Commit", DeployAct.Latest)
    }
    val commit = deployment.source?.commit
    val image = deployment.pulled
    if (!commit.isNullOrEmpty()) copies(commit, "Commit") else if (image != null) copies(image, "Image")
}

/** Asks before a deployment is put back over changes that were never deployed. */
@Composable
fun PutBackQuestion(project: ProjectModel, item: CanvasService, asking: Deployment?, close: () -> Unit, began: (Deployment) -> Unit) = Dialog(asking, close, DialogSize.Small) { deployment ->
    val dismiss = LocalDismiss.current
    QuestionFrame("Put This One Back?", "Put Back", "Changes that are not deployed yet are lost.") {
        project.act(DeployAct.PutBack, deployment, item, asked = true)?.let { dismiss(); began(it) }
    }
}

/** Who asked for a deployment, as the workspace names them; nobody needs to be told what they did themselves. Read only when somebody else did. */
@Stable
class DeployPeople(private val project: ProjectModel, private val session: Session) {
    private var names by mutableStateOf(emptyMap<UUID, String>())
    private var read = false

    @Serializable private class Answer(val members: List<Member> = emptyList())
    @Serializable private class Member(val userId: Id, val name: String = "")

    suspend fun load(deployments: List<Deployment>) {
        val me = session.user?.id ?: return
        val workspace = project.project?.workspaceId ?: return
        if (read || deployments.none { it.triggeredBy != null && it.triggeredBy != me }) return
        val answer = attempt { project.client.get<Answer>("/workspaces/$workspace/members") }
        // Only now: a look that is cut short, as when a deployment begins, asks again.
        read = true
        names = answer?.members?.associate { it.userId to it.name } ?: return
    }

    fun name(deployment: Deployment): String? = deployment.person(names, session.user?.id)
}

@Composable
internal fun rememberPeople(project: ProjectModel): DeployPeople {
    val session = LocalHome.current.session
    return remember(project, session) { DeployPeople(project, session) }
}
