package build.servera.core.project

import build.servera.core.Format
import build.servera.core.JSONValue
import build.servera.core.code.Syntax
import kotlin.math.abs
import kotlin.math.floor

/**
 * Change sets in words: a setting's path as Settings names it, and its values as a person reads them
 * (web/src/lib/changes.ts).
 */
object ChangeWords {
    val parts = mapOf("database" to "Extensions loaded at start", "backup" to "Point-in-time recovery")

    private val labels = mapOf(
        "volume" to "Volume", "source.type" to "Source", "source.repo" to "Repository", "source.branch" to "Branch", "source.rootDir" to "Root directory",
        "source.watchPaths" to "Watch paths", "source.autoDeploy" to "Deploy on push", "source.waitForCI" to "Wait for checks", "source.image" to "Image",
        "source.runtime" to "Runtime", "source.runtimeVersion" to "Runtime version", "source.mode" to "Runs", "source.bundle" to "Code",
        "source.request.url" to "URL", "source.request.method" to "Method", "source.request.headers" to "Headers", "source.request.body" to "Body",
        "source.request.retries" to "Retries", "source.request.timeoutSeconds" to "Timeout",
        "build.builder" to "Builder", "build.dockerfilePath" to "Dockerfile path", "build.buildCommand" to "Build command",
        "build.staticDir" to "Directory to serve", "build.spaFallback" to "Single-page app", "build.buildServer" to "Build on a build server",
        "deploy.startCommand" to "Start command", "deploy.user" to "User", "deploy.workingDir" to "Working directory", "deploy.shmSizeMB" to "Shared memory",
        "deploy.preDeployCommand" to "Pre-deploy command", "deploy.healthcheckPath" to "Health check path", "deploy.healthcheckTimeout" to "Health check timeout",
        "deploy.healthcheckCommand" to "Health check command", "deploy.liveness" to "Keep checking", "deploy.restartPolicy" to "Restart policy",
        "deploy.maxRestarts" to "Maximum restarts", "deploy.replicas" to "Replicas", "deploy.cronSchedule" to "Cron schedule",
        "deploy.resources.cpus" to "CPU limit", "deploy.resources.memoryMB" to "Memory limit", "deploy.drainSeconds" to "Draining", "deploy.overlapSeconds" to "Overlap",
        "deploy.pageCheck" to "Check pages before going live", "networking.port" to "Port", "networking.aliases" to "Private names",
        "deploy.scale.minInstances" to "Scale to zero", "deploy.scale.maxInstances" to "At most", "deploy.scale.concurrency" to "Requests per instance",
        "deploy.scale.pauseAfterSeconds" to "Pause after", "deploy.scale.stopAfterSeconds" to "Stop after", "deploy.scale.timeoutSeconds" to "Request timeout",
    )

    private val units = mapOf(
        "deploy.shmSizeMB" to " MB", "deploy.resources.memoryMB" to " MB", "deploy.resources.cpus" to " vCPU", "deploy.healthcheckTimeout" to " s",
        "deploy.drainSeconds" to " s", "deploy.overlapSeconds" to " s", "deploy.scale.pauseAfterSeconds" to " s", "deploy.scale.stopAfterSeconds" to " s",
        "deploy.scale.timeoutSeconds" to " s", "source.request.timeoutSeconds" to " s",
    )

    /** Commands, paths and images: read character by character. */
    val code = setOf(
        "source.rootDir", "source.watchPaths", "source.image", "build.dockerfilePath", "build.buildCommand", "build.staticDir",
        "deploy.startCommand", "deploy.workingDir", "deploy.preDeployCommand", "deploy.healthcheckPath", "deploy.healthcheckCommand", "deploy.cronSchedule",
        "source.request.url", "source.request.headers", "source.request.body",
    )

    /** What a setting is written in, for its colours. */
    fun lang(path: String): Syntax.Lang = when (path) {
        "build.buildCommand", "deploy.startCommand", "deploy.preDeployCommand", "deploy.healthcheckCommand" -> Syntax.Lang.Shell
        "source.request.url", "source.request.body" -> Syntax.Lang.Value
        "source.request.headers" -> Syntax.Lang.HeaderList
        else -> Syntax.Lang.Text
    }

    /** The server sends an unset one as null, which for them means off. */
    private val switches = setOf("source.autoDeploy", "source.waitForCI", "build.spaFallback", "build.buildServer", "deploy.liveness")

    /** What a choice is called where it is set. Where leaving it alone is a choice too, that has a name. */
    private val choices = mapOf(
        "source.type" to mapOf("repo" to "Repository", "image" to "Image", "code" to "Code", "http" to "Request"),
        "source.mode" to mapOf("" to "On requests", "http" to "On requests", "worker" to "Always"),
        "build.builder" to mapOf("" to "Automatic", "railpack" to "Railpack", "dockerfile" to "Dockerfile", "static" to "Static files"),
        "deploy.restartPolicy" to mapOf("on-failure" to "On failure", "always" to "Always", "never" to "Never"),
    )

    /** What Servera does with a setting that is left alone, in the words its empty field has. */
    private val leftAlone = mapOf(
        "source.branch" to "Default branch", "source.rootDir" to "/", "build.builder" to "Automatic", "build.dockerfilePath" to "Dockerfile",
        "build.buildCommand" to "Automatic", "build.staticDir" to "Automatic", "deploy.startCommand" to "Automatic", "deploy.user" to "Automatic",
        "deploy.workingDir" to "Automatic", "deploy.shmSizeMB" to "64 MB", "deploy.preDeployCommand" to "None", "deploy.healthcheckPath" to "None",
        "deploy.healthcheckCommand" to "None", "deploy.restartPolicy" to "On failure", "deploy.maxRestarts" to "10", "deploy.replicas" to "1",
        "deploy.cronSchedule" to "None", "deploy.resources.cpus" to "No limit", "deploy.resources.memoryMB" to "No limit", "deploy.drainSeconds" to "10 s",
        "networking.port" to "Automatic", "source.request.method" to "GET", "source.request.headers" to "None", "source.request.body" to "None",
        "source.request.retries" to "0", "source.request.timeoutSeconds" to "30 s",
    )

    /** What a setting without a value comes to: "No limit", "1", or "Not set" where that is all there is to say. */
    fun unset(path: String): String = leftAlone[path] ?: "Not set"

    /** A setting's name; one this app does not know yet reads as its path. */
    fun label(path: String): String = labels[path] ?: path

    /** As much of a request's setting as is read in a list: a body can be as long as a file. */
    private const val MOST = 300
    /** How much stands before the place where two of them differ. */
    private const val LEAD = 20

    /** A long value of a request cut, and beside another one from shortly before they differ. */
    fun brief(path: String, value: String, beside: String = ""): String {
        val size = value.codePointCount(0, value.length)
        if (!path.startsWith("source.request.") || maxOf(size, beside.codePointCount(0, beside.length)) <= MOST) return value
        val same = if (value.isEmpty() || beside.isEmpty() || value == beside) 0 else value.commonPrefixWith(beside).let { it.codePointCount(0, it.length) }
        val from = if (same < MOST / 2) 0 else same - LEAD
        val start = value.offsetByCodePoints(0, from)
        val end = value.offsetByCodePoints(start, minOf(MOST, size - from))
        return (if (from > 0) "…" else "") + value.substring(start, end) + if (end < value.length) "…" else ""
    }

    /** A setting's value in words; null when it is not set. */
    fun value(path: String, value: JSONValue?): String? = inWords(path, value)?.let { brief(path, it) }

    /** What it was and what it is, where one stands beside the other. */
    fun values(path: String, from: JSONValue?, to: JSONValue?): Pair<String?, String?> {
        val was = inWords(path, from)
        val now = inWords(path, to)
        return was?.let { brief(path, it, now.orEmpty()) } to now?.let { brief(path, it, was.orEmpty()) }
    }

    private fun inWords(path: String, value: JSONValue?): String? {
        // On when it is not set (ADR 0105).
        if (path == "deploy.pageCheck") return if (value?.bool == false) "off" else "on"
        choices[path]?.get(value?.string.orEmpty())?.let { return it }
        value?.double?.takeIf { units[path] == " MB" }?.let { return Format.megabytes(it) }
        // Without a number of instances that always run it does not scale at all: that is the switch.
        if (path == "deploy.scale.minInstances") return value?.double?.let { if (it == 0.0) "on" else "${it.toInt()} always running" } ?: "off"
        if (path in switches) return if (value?.bool == true) "on" else "off"
        return when (value) {
            null, JSONValue.Null -> null
            is JSONValue.Bool -> if (value.value) "on" else "off"
            is JSONValue.Num -> plain(value.value) + units[path].orEmpty()
            is JSONValue.Str -> value.value.ifEmpty { null }
            is JSONValue.Arr -> value.items.joinToString(", ") { it.string ?: it.double?.let(::plain) ?: it.prettyPrinted }.ifEmpty { null }
            is JSONValue.Obj -> value.prettyPrinted
        }
    }

    private fun plain(n: Double) = if (n == floor(n) && abs(n) < 1e15) n.toLong().toString() else n.toString()
}
