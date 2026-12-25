package build.servera.core.service

import build.servera.core.Deployment
import build.servera.core.DeploymentLogLine
import build.servera.core.DeploymentStatus
import build.servera.core.Format
import build.servera.core.JSONValue
import build.servera.core.Words
import build.servera.core.code.Syntax
import build.servera.core.project.ChangeWords
import java.time.Instant

/** A step of a deployment, and how far it is. */
data class DeployStep(
    val id: Kind, val label: String, val state: State,
    /** How long it took, in seconds, once it is over. */
    val took: Double? = null,
    /** Its first line in the log. */
    val seq: Int? = null,
) {
    enum class Kind { Move, Build, Prepare, Start, Check, Live }
    enum class State { Done, Now, Later, Failed, Held, Stopped }
}

private class Part(val id: DeployStep.Kind, val label: String, val from: Instant?, val to: Instant?, val seq: Int?)

/**
 * The steps and how long each took. The server records when it was built, started and live; what lies between
 * (the command before it starts, the check) is where the log says it began. While it is under way the steps
 * to come are there too; once it is over, only those it took.
 */
fun Deployment.steps(lines: List<DeploymentLogLine>): List<DeployStep> {
    fun first(from: Instant?, test: (DeploymentLogLine) -> Boolean) = from?.let { lines.firstOrNull { line -> line.ts >= it && test(line) } }
    val over = if (inProgress) null else liveAt ?: finishedAt ?: updatedAt

    // The build ends at the deploy's first words; the lines a deployment ends with are not among them.
    val next = first(buildStartedAt) { it.stream == "deploy" && !it.line.startsWith("✖") && !it.line.startsWith("Cancelled") && !it.line.startsWith("Superseded") }
    val prepare = first(buildStartedAt) { it.line.startsWith("Running pre-deploy command") }
    val check = first(startedAt) { it.line.startsWith("Checking ") }
    val start = if (prepare == null) next else first(prepare.ts) { it.stream == "deploy" && it.line.startsWith("Starting ") }
    val built = next?.ts ?: if (startedAt != null || liveAt != null) buildFinishedAt else null

    val all = buildList {
        if (trigger == "move" && status == DeploymentStatus.Moving) add(Part(DeployStep.Kind.Move, "Move", createdAt, null, lines.firstOrNull()?.seq))
        add(Part(DeployStep.Kind.Build, if ((sourceType == "image" || sourceType == "http") && source?.upload.isNullOrEmpty()) "Pull" else "Build", buildStartedAt, built, if (buildStartedAt == null) null else lines.firstOrNull()?.seq))
        if (set("deploy.preDeployCommand") != null && (over == null || prepare != null)) add(Part(DeployStep.Kind.Prepare, "Pre-Deploy", prepare?.ts, start?.ts ?: startedAt, prepare?.seq))
        if (set("deploy.cronSchedule") == null) {
            add(Part(DeployStep.Kind.Start, "Start", if (prepare == null) built else start?.ts ?: startedAt, check?.ts ?: liveAt, start?.seq))
            add(Part(DeployStep.Kind.Check, "Check", check?.ts, liveAt, check?.seq))
        }
    }
    // The step it is in, or where it ended: the last one that began.
    val last = all.lastOrNull { it.from != null }?.id
    if (!inProgress) {
        val end = when {
            Words.held(detail) != null -> DeployStep.State.Held
            status == DeploymentStatus.Failed -> DeployStep.State.Failed
            status == DeploymentStatus.Cancelled -> DeployStep.State.Stopped
            else -> DeployStep.State.Done
        }
        return all.mapNotNull { part ->
            val from = part.from ?: return@mapNotNull null
            DeployStep(part.id, part.label, if (part.id == last && liveAt == null) end else DeployStep.State.Done, maxOf(0.0, seconds(from, part.to ?: over ?: from)), part.seq)
        }
    }
    return all.map { part ->
        when {
            part.from == null -> DeployStep(part.id, part.label, DeployStep.State.Later, seq = part.seq)
            part.id == last -> DeployStep(part.id, part.label, DeployStep.State.Now, seq = part.seq)
            else -> DeployStep(part.id, part.label, DeployStep.State.Done, maxOf(0.0, seconds(part.from, part.to ?: part.from)), part.seq)
        }
    } + DeployStep(DeployStep.Kind.Live, "Live", DeployStep.State.Later)
}

/**
 * How far around its ring is, 0 to 1; null while there is no end in sight. One that ended before it was live
 * stopped where it was.
 */
fun Deployment.reach(steps: List<DeployStep>): Double? {
    if (inProgress) return if (status == DeploymentStatus.Moving) copied(detail) else null
    if (problem == null && (status == DeploymentStatus.Active || wasLive)) return 1.0
    return when (steps.lastOrNull()?.id) {
        DeployStep.Kind.Check -> 0.8
        DeployStep.Kind.Start -> 0.6
        DeployStep.Kind.Prepare -> 0.5
        DeployStep.Kind.Build -> 0.35
        else -> 0.12
    }
}

/** A setting a deployment ran with, and what it is today where that is something else. */
data class DeploySetting(val name: String, val value: String, val now: String? = null, val lang: Syntax.Lang = Syntax.Lang.Text)

/** The settings it ran with that were not left to Servera, or are not today. */
fun Deployment.settings(now: JSONValue?): List<DeploySetting> {
    val then = named(config ?: JSONValue.Null)
    val current = named(now ?: config ?: JSONValue.Null)
    return then.zip(current).mapNotNull { (a, b) ->
        val name = ChangeWords.label(a.first)
        val lang = ChangeWords.lang(a.first)
        if (a.second == b.second) return@mapNotNull if (a.second.isEmpty()) null else DeploySetting(name, ChangeWords.brief(a.first, a.second), lang = lang)
        val unset = ChangeWords.unset(a.first)
        val was = ChangeWords.brief(a.first, a.second, b.second)
        val today = ChangeWords.brief(a.first, b.second, a.second)
        DeploySetting(name, was.ifEmpty { unset }, today.ifEmpty { unset.replaceFirstChar { it.lowercase() } }, lang)
    }
}

private fun named(c: JSONValue): List<Pair<String, String>> {
    fun text(path: String) = c[path].string ?: c[path].int?.toString().orEmpty()
    fun count(path: String, over: Int = 0, unit: String = "") = c[path].int?.takeIf { it > over }?.let { "$it$unit" }.orEmpty()
    fun size(path: String, say: (Double) -> String) = c[path].double?.takeIf { it > 0 }?.let(say).orEmpty()
    val type = text("source.type")
    return listOf(
        "source.image" to if (type == "image") text("source.image") else "",
        "source.branch" to if (type == "repo") text("source.branch") else "",
        "source.rootDir" to text("source.rootDir"),
        "source.request.url" to text("source.request.url"),
        "source.request.method" to text("source.request.method"),
        "source.request.headers" to c["source.request.headers"].array.orEmpty().mapNotNull { it.string }.joinToString(", "),
        "source.request.body" to text("source.request.body"),
        "source.request.retries" to count("source.request.retries"),
        "source.request.timeoutSeconds" to count("source.request.timeoutSeconds", unit = " s"),
        "source.watchPaths" to c["source.watchPaths"].array.orEmpty().mapNotNull { it.string }.joinToString(", "),
        "source.runtime" to listOf(text("source.runtime"), text("source.runtimeVersion")).filter { it.isNotEmpty() }.joinToString(" "),
        "build.builder" to mapOf("railpack" to "Railpack", "dockerfile" to "Dockerfile", "static" to "Static files")[text("build.builder")].orEmpty(),
        "build.dockerfilePath" to text("build.dockerfilePath"),
        "build.staticDir" to text("build.staticDir"),
        "build.buildCommand" to text("build.buildCommand"),
        "build.buildServer" to if (c["build.buildServer"].bool == true) "On" else "",
        "deploy.preDeployCommand" to text("deploy.preDeployCommand"),
        "deploy.startCommand" to text("deploy.startCommand"),
        "networking.port" to count("networking.port"),
        "deploy.healthcheckPath" to text("deploy.healthcheckPath"),
        "deploy.healthcheckCommand" to text("deploy.healthcheckCommand"),
        "deploy.healthcheckTimeout" to count("deploy.healthcheckTimeout", unit = " s"),
        "deploy.cronSchedule" to text("deploy.cronSchedule"),
        "deploy.replicas" to count("deploy.replicas", over = 1),
        "deploy.resources.cpus" to size("deploy.resources.cpus", Format::cores),
        "deploy.resources.memoryMB" to size("deploy.resources.memoryMB", Format::megabytes),
        "deploy.restartPolicy" to mapOf("always" to "Always", "never" to "Never")[text("deploy.restartPolicy")].orEmpty(),
        "deploy.maxRestarts" to count("deploy.maxRestarts"),
        "deploy.user" to text("deploy.user"),
        "deploy.workingDir" to text("deploy.workingDir"),
    )
}

/** A clock that runs while something is under way: "0:42", "12:05", "1:02:05". */
fun stopwatch(seconds: Double): String {
    val s = maxOf(0, seconds.toInt())
    fun two(n: Int) = n.toString().padStart(2, '0')
    return if (s >= 3600) "${s / 3600}:${two(s % 3600 / 60)}:${two(s % 60)}" else "${s / 60}:${two(s % 60)}"
}
/** How long since then, on such a clock. */
fun stopwatch(since: Instant, now: Instant): String = stopwatch(seconds(since, now))
