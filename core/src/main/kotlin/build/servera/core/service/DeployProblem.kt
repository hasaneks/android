package build.servera.core.service

import build.servera.core.Deployment
import build.servera.core.DeploymentCheck
import build.servera.core.DeploymentStatus
import build.servera.core.ServicePlace
import build.servera.core.SettingsPane
import build.servera.core.Tone
import build.servera.core.Words

/** Why a deployment did not make it, or stopped. */
data class DeployProblem(
    /** What happened, as a heading: "It ran out of memory". */
    val title: String,
    /** What else is known, a sentence. */
    val detail: String? = null,
    /** The app's own words that say why. */
    val line: String? = null,
    val fix: Fix? = null,
    /** Nothing broke: it was not put live, and visitors have the version before (ADR 0105). */
    val held: Boolean = false,
) {
    /** Where it is mended. */
    sealed interface Fix {
        val label: String

        data class At(override val label: String, val place: ServicePlace, val section: String? = null, val target: String? = null) : Fix
        data class Pane(override val label: String, val pane: SettingsPane) : Fix
        data object Servers : Fix { override val label = "Servers" }
        data object Latest : Fix { override val label = "Deploy Latest Commit" }
        /** The port it listens on: a press sets it and deploys. */
        data class Port(val port: Int) : Fix { override val label get() = "Use Port $port" }
        /** Not on a build server: a press turns that off and deploys. */
        data object OwnServer : Fix { override val label = "Build on Its Own Server" }
        data object Checks : Fix { override val label = "View Checks" }
    }

    val tone: Tone get() = if (held) Tone.Warning else Tone.Danger

    /** What happened and what else is known, in one line. */
    val summary: String get() = detail?.let { "$title. $it" } ?: title
}

/**
 * Why it did not make it in one line, for a row: what the app said itself, else what is known. One that kept
 * running and was never ready did not say why: its last line may be "Listening on :80". Of one that was held
 * back, that it is not live comes first.
 */
val Deployment.reason: String? get() {
    val problem = problem ?: return null
    return problem.line?.takeIf { !problem.held && !has("not healthy before timeout: (?!health command)", detail) } ?: problem.summary
}

val Deployment.problem: DeployProblem? get() {
    Words.held(detail)?.let { held ->
        return DeployProblem("Held back", sentence(held), telling(check?.pages?.firstOrNull { it.broken == true }?.lines.orEmpty()), held = true)
    }
    val checks = status == DeploymentStatus.Skipped && has("^(CI |Servera cannot read)", detail)
    if (status != DeploymentStatus.Failed && status != DeploymentStatus.Crashed && !checks) return null
    for ((pattern, say) in rules) parts(pattern, detail)?.let { return inItsPlace(say(it)) }
    parts("""^(\S+\.(?:json|toml|ya?ml)): ([\s\S]+)$""", detail)?.let { return DeployProblem("${it[1]} has a mistake", sentence(it[2])) }
    return DeployProblem(if (status == DeploymentStatus.Crashed) "It stopped by itself" else "The deployment failed", sentence(detail.without("^deployment failed: ")))
}

/** The line that names an error, among what the app printed while a page was opened. */
fun telling(lines: List<String>): String? =
    (lines.firstOrNull { has("""^(?:Uncaught )?[\w$.:]*(?:Error|Exception): .""", it) } ?: lines.firstOrNull { has("(?i)error|exception|panic|fatal", it) })?.trim()

/** Whether it was held back and can still go live as it is: nothing newer is live or on its way. */
fun Deployment.canGoAnyway(all: List<Deployment>): Boolean = Words.held(detail) != null && all.none {
    it.createdAt > createdAt && (it.status == DeploymentStatus.Active || it.status == DeploymentStatus.Crashed || it.inProgress && it.status != DeploymentStatus.Waiting)
}

/**
 * The secrets a person can say are meant to be public, when they are all it was held back for. Three of them
 * at once are a mistake, not a choice, and the source code is no variable.
 */
val Deployment.meantPublic: List<String> get() {
    val names = leakNames(check?.leaks.orEmpty().filter { it.before != true })
    return if (names.size > 2 || ".git" in names || check?.pages?.any { it.broken == true } == true) emptyList() else names
}

/** The secrets everybody can read of the version that serves, but for those meant to be public. */
fun Deployment.shownSecrets(meant: List<String>): List<DeploymentCheck.Leak> =
    if (status == DeploymentStatus.Active) check?.leaks.orEmpty().filter { it.name !in meant } else emptyList()

/** Whose they are, each once. */
fun leakNames(leaks: List<DeploymentCheck.Leak>): List<String> = leaks.map { it.name }.distinct()

/**
 * The failure that is still one: the newest, as long as nothing has been live since. An older one is past,
 * however it ended. They are newest first.
 */
val List<Deployment>.brokenNow: Deployment?
    get() = firstOrNull { it.status == DeploymentStatus.Active || it.status == DeploymentStatus.Removed || it.problem != null }?.takeIf { it.problem != null }

/** A function is mended in its code, and an image has no build. One that ends at once has an image that does, or a command. */
private fun Deployment.inItsPlace(problem: DeployProblem): DeployProblem = when {
    problem.fix === command -> when {
        sourceType == "code" -> problem.copy(fix = code)
        set("deploy.startCommand") != null -> problem.copy(fix = start)
        sourceType == "image" -> problem.copy(detail = "Nothing in this image keeps running.")
        else -> problem
    }
    // Files deployed from a computer have this one of the build's settings too.
    // The image a request is sent with is Servera's own choice, not the service's.
    problem.fix === from && sourceType == "http" -> problem.copy(fix = null)
    // A serverless function has no restart policy: it runs while requests come.
    problem.fix === restart && sourceType == "code" && config?.get("deploy.scale")?.isNull == false -> problem.copy(fix = null)
    problem.fix === builds && sourceType.isEmpty() -> problem
    (problem.fix === builds || (problem.fix as? DeployProblem.Fix.At)?.section == "build") && sourceType != "repo" -> problem.copy(fix = if (sourceType == "code") code else null)
    else -> problem
}

private fun settings(label: String, section: String, target: String? = null) = DeployProblem.Fix.At(label, ServicePlace.Settings, section, target)
private val build = settings("Build Settings", "build")
private val builds = settings("Build Settings", "source", "build.buildServer")
private val from = settings("Source Settings", "source")
private val port = settings("Change Port", "networking")
private val start = settings("Change Start Command", "deploy", "deploy.startCommand")
private val command = settings("Set Start Command", "deploy", "deploy.startCommand")
private val prepare = settings("Change Pre-Deploy Command", "deploy", "deploy.preDeployCommand")
private val restart = settings("Change Restart Policy", "deploy", "deploy.restartPolicy")
private val memory = settings("Raise Memory", "scale")
private val health = settings("Change Health Check", "deploy", "deploy.healthcheckPath")
private val code = DeployProblem.Fix.At("Edit Code", ServicePlace.Code)
private val variables = DeployProblem.Fix.At("Edit Variables", ServicePlace.Variables)
private val access = DeployProblem.Fix.Pane("Give Access", SettingsPane.Sources)
private val registries = DeployProblem.Fix.Pane("Sources", SettingsPane.Sources)

/** What the app printed last often names what it misses: a variable, or the program it was told to start. */
private fun fix(line: String?): DeployProblem.Fix? = when {
    line == null -> null
    has("""(?i)environment variable|\benv(ironment)? var|\bKeyError\b""", line) -> variables
    has("""\b[A-Z][A-Z0-9]*_[A-Z0-9_]+\b""", line) && has("(?i)missing|required|not set|undefined|must be|empty|invalid", line) -> variables
    has("(?i)ECONNREFUSED|ENOTFOUND|connection refused|no such host|authentication failed|access denied for user", line) -> variables
    has("(?i)cannot find module|no such file|command not found|executable file not found|no module named|modulenotfound", line) -> start
    else -> null
}

private fun exit(code: String?) = "Exit code ${code ?: "?"}."

/** A registry that lets nobody without an account pull this often. */
private fun full(registry: String) = DeployProblem("$registry lets no more be pulled for now", "Wait a while, or give it an account.", fix = registries)

/**
 * The sentences a deployment ends with (the server's internal/server/deployer.go and internal/agent), and what
 * each means to a person.
 */
private val rules: List<Pair<String, (List<String?>) -> DeployProblem>> = listOf(
    """^the server's disk is full""" to { DeployProblem("The server's disk is full", "Make room on it, then deploy again.", fix = DeployProblem.Fix.Servers) },
    """^the disk of (\S+) is full""" to { DeployProblem("The disk of ${it[1]} is full", "Make room on it, then deploy again.", fix = DeployProblem.Fix.Servers) },
    """^the disk of the build server (\S+) is full""" to { DeployProblem("The disk of ${it[1]} is full", "Choose a larger kind on the page of its extension, then deploy again.") },
    // What the server says of an extension that adds build servers (ADR 0133).
    """^(.+?) adds no build server: ([\s\S]*)$""" to { DeployProblem("${it[1]} adds no build server", sentence(it[2]), fix = DeployProblem.Fix.OwnServer) },
    """^(.+) did not add a build server within""" to { DeployProblem("${it[1]} did not add a build server", fix = DeployProblem.Fix.OwnServer) },
    """^the build server of (.+) did not connect within""" to { DeployProblem("The build server of ${it[1]} did not connect", fix = DeployProblem.Fix.OwnServer) },
    // What the server says of a cron job's request (internal/server/cronrequest.go).
    """^(the (?:request|header \S+) [\s\S]*)$""" to { DeployProblem("The request cannot be sent", sentence(it[1]), fix = variables) },
    """^there is no build server""" to { DeployProblem("There is no build server", fix = DeployProblem.Fix.OwnServer) },
    """^no build server is online""" to { DeployProblem("No build server is online", "Deploy again when one is back.", fix = builds) },
    """^no build server has the processor of (\S+) \((\w+)\)""" to { DeployProblem("No build server fits ${it[1]}", "${it[1]} is ${it[2]}.", fix = DeployProblem.Fix.OwnServer) },
    """^\S+ needs an update before it can build""" to { DeployProblem("The build server needs an update first", fix = DeployProblem.Fix.Pane("Updates", SettingsPane.Updates)) },
    """^(\S+) does not reach (\S+): ([\s\S]*)$""" to { DeployProblem("${it[1]} does not reach ${it[2]}", sentence(it[3])) },
    """^copy the image from (\S+): ([\s\S]*)$""" to { DeployProblem("The image could not be copied from ${it[1]}", sentence(it[2])) },
    """^(\S+): (?:the server is offline|the agent restarted|agent disconnected)""" to { DeployProblem("${it[1]} does not answer") },
    """^build failed: .*process "(?:/bin/(?:ba)?sh (?:-o pipefail )?-c )?([\s\S]+?)" did not complete successfully: exit code: (\d+)""" to { m ->
        DeployProblem("The build failed", if (m[2] == "137") "“${m[1]}” was killed, usually for lack of memory." else "“${m[1]}” ended with exit code ${m[2]}.", fix = build)
    },
    """^build failed: (?:failed to solve: )?([\s\S]*)$""" to { DeployProblem("The build failed", sentence(it[1]), fix = build) },
    """^railpack could not determine""" to {
        DeployProblem("Servera cannot tell how to build this app", "Add a Dockerfile to it, or set its build and start commands.", fix = build)
    },
    """^railpack: ([\s\S]*)$""" to { DeployProblem("The build could not be planned", sentence(it[1]), fix = build) },
    """^root directory "(.+)" does not exist""" to { DeployProblem("There is no folder ${it[1]} in the repository", fix = from) },
    """^dockerfile "(.+)" not found""" to { DeployProblem("There is no ${it[1]} in the repository", fix = build) },
    """^the directory to serve, "(.+)", does not exist""" to { DeployProblem("There is no folder ${it[1]} to serve", fix = build) },
    """^cannot access (\S+?): """ to {
        val repo = it[1].orEmpty().without("""^https?://(github\.com/)?""").without("""\.git$""")
        DeployProblem("The repository cannot be read", "$repo is private or does not exist.", fix = access)
    },
    """^branch, tag or commit "(.+)" not found""" to { DeployProblem("There is no branch, tag or commit ${it[1]}", fix = from) },
    """^(.+) is now at (\S+), not the commit (\S+?) this deployment builds""" to {
        DeployProblem("${it[1]} has moved on", "Its newest commit is ${it[2]}.", fix = DeployProblem.Fix.Latest)
    },
    """^cannot build \S+: ([\s\S]*)$""" to { DeployProblem("The repository cannot be built", sentence(it[1]), fix = access) },
    """^pull image: (\S+) is private or does not exist""" to { DeployProblem("The image cannot be pulled", "${it[1]} is private or does not exist.", fix = from) },
    """^pull image: the registry refused the saved credentials(?: for (\S+?))?[:.,]?(?:\s|$)""" to {
        DeployProblem("${it[1]?.let(::registry) ?: "The registry"} refused the saved password", fix = registries)
    },
    """^pull image: (\S+) has no build for this server's processor""" to {
        DeployProblem("The image does not run on this server's processor", "${it[1]} has no build for it.", fix = from)
    },
    """^pull image: (?:there is no image|pull) (\S+?):? [\s\S]*(?:: not found|manifest unknown)""" to { DeployProblem("There is no ${imageName(it[1].orEmpty())}", fix = from) },
    """(?i)^pull image: pull (\S+): [\s\S]*(?:toomanyrequests|too many requests|rate limit)""" to { full(registry(it[1].orEmpty())) },
    """^pull image: (.+?) limits how often images can be pulled""" to { full(it[1].orEmpty()) },
    """^pull image: (?:pull \S+: )?(?:Error response from daemon: )?([\s\S]*)$""" to { DeployProblem("The image cannot be pulled", sentence(it[1])) },
    """(?i)^pre-deploy command [\s\S]*exec:? "?(?:/bin/)?sh"?(?: failed)?: .*(?:no such file|not found)""" to {
        DeployProblem("This image has no shell, so it cannot run a pre-deploy command", fix = prepare)
    },
    """^pre-deploy command exited with code (\d+)(?:; it last printed: ([\s\S]+))?""" to { m ->
        DeployProblem("The pre-deploy command failed", if (m[2] == null) exit(m[1]) else null, m[2], fix(m[2]) ?: prepare)
    },
    """^resolve variables: ([\s\S]*)$""" to { DeployProblem("A variable cannot be resolved", sentence(it[1]), fix = variables) },
    """^the service has no source""" to { DeployProblem("There is nothing to deploy yet", "Connect a repository or an image.", fix = from) },
    """^the function has no files yet""" to { DeployProblem("The function has no code yet", fix = DeployProblem.Fix.At("Write It", ServicePlace.Code)) },
    """^preparing the function failed \(exit code (\d+)\)(?:; it last printed: ([\s\S]+))?""" to { m ->
        DeployProblem("The function could not be prepared", if (m[2] == null) exit(m[1]) else null, m[2], code)
    },
    """^this server's agent is older than ([^:]+)""" to { DeployProblem("Its server needs an update first", fix = DeployProblem.Fix.Pane("Updates", SettingsPane.Updates)) },
    """^the previous deployment did not stop within 2 minutes""" to { DeployProblem("The previous deployment did not stop", "Its volume can only be used by one at a time.") },
    """^server offline: the (?:server|node) holding this service's volume is offline""" to {
        DeployProblem("The server its volume is on does not answer", fix = DeployProblem.Fix.Servers)
    },
    """^server offline: ([\s\S]*)$""" to { DeployProblem("No server could take it", sentence(it[1]), fix = DeployProblem.Fix.Servers) },
    """^(?:deployment failed: )?(?:container was killed: )?out of memory""" to { DeployProblem("It ran out of memory", fix = memory) },
    """(?i)^deployment failed: [\s\S]*exec:? "?(?:/bin/)?sh"?(?: failed)?: .*(?:no such file|not found)""" to {
        DeployProblem("This image has no shell, so it cannot run a start command", fix = start)
    },
    """^deployment failed: container exited with code 0\b""" to { DeployProblem("It finished at once", "Nothing in it keeps running.", fix = command) },
    """^deployment failed: container exited with code (\d+)(?:; it last printed: ([\s\S]+))?""" to { m ->
        DeployProblem("It stopped while starting", if (m[2] == null) exit(m[1]) else null, m[2], fix(m[2]) ?: start.takeIf { m[1] == "127" })
    },
    """^(?:deployment failed: )?the container could not start: ([\s\S]*)$""" to { DeployProblem("The container could not start", sentence(it[1])) },
    """^deployment failed: the container crashed (\d+) times while starting(?:; (?:it last printed: ([\s\S]+)|check the deploy logs))?""" to { m ->
        DeployProblem("It keeps stopping while it starts", if (m[2] == null) "${m[1]} times in a row." else null, m[2], fix(m[2]))
    },
    """^deployment failed: not healthy before timeout: health check (\S+) returned (\d+)(?:; it last printed: ([\s\S]+))?""" to {
        DeployProblem("It never passed its health check", "${it[1]} answered ${it[2]}.", it[3], health)
    },
    """^deployment failed: not healthy before timeout: health check \S+ Get [^;]*?:(\d+): connect: connection refused(?:; it last printed: ([\s\S]+))?""" to {
        DeployProblem("Nothing answers on port ${it[1]}", line = it[2], fix = port)
    },
    """^deployment failed: not healthy before timeout: health check (\S+?):? ([\s\S]*?)(?:; it last printed: ([\s\S]+))?$""" to { m ->
        val why = m[2].orEmpty()
        val refused = "refused" in why
        val detail = if (refused) "Nothing listens on its port." else if (has("(?i)timeout|deadline", why)) "It took too long." else sentence(why)
        DeployProblem("Nothing answered at ${m[1]}", detail, m[3], if (refused) port else health)
    },
    """^deployment failed: not healthy before timeout: port (\d+) is not accepting[^;]*(?:; it listens on ([\d, ]+))?(?:; it last printed: ([\s\S]+))?""" to { m ->
        val there = m[2]?.trim()
        DeployProblem("Nothing answers on port ${m[1]}", there?.let { "It listens on $it." }, m[3], there?.takeWhile { it.isDigit() }?.toIntOrNull()?.let(DeployProblem.Fix::Port) ?: port)
    },
    """^deployment failed: not healthy before timeout: health command exited with code (\d+)(?:: ([\s\S]+))?""" to { m ->
        DeployProblem("It never passed its health check", if (m[2] == null) exit(m[1]) else null, m[2], health)
    },
    """^deployment failed: not healthy before timeout: ([\s\S]*?)(?:; it last printed: ([\s\S]+))?$""" to { DeployProblem("It was not ready in time", sentence(it[1]), it[2], health) },
    """^deployment did not become healthy in time""" to { DeployProblem("It was not ready in time", fix = health) },
    """^exited with code 0\b""" to { DeployProblem("It stopped by itself", "It ended without an error, so it was not started again.", fix = restart) },
    """^exited with code (\d+)""" to { DeployProblem("It stopped by itself", exit(it[1])) },
    """^not responding to its health check""" to { DeployProblem("It stopped answering its health check") },
    """^CI failed(?:: ([\s\S]+))?$""" to { m ->
        DeployProblem("Its checks failed", m[1]?.let { "${upper(listed(it.without(""" \([\w ]+\)""").split(", ")))} did not pass." }, fix = DeployProblem.Fix.Checks)
    },
    """^CI did not finish within (.+)$""" to { DeployProblem("Its checks did not finish", "They had ${it[1]}.", fix = DeployProblem.Fix.Checks) },
    """^Servera cannot read this commit's checks:? ?([\s\S]*)$""" to { DeployProblem("Its checks cannot be read", sentence(it[1]), fix = access) },
)
