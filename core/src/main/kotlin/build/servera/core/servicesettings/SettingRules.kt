package build.servera.core.servicesettings

import build.servera.core.Deployment
import build.servera.core.JSONValue
import build.servera.core.JSONValue.Bool
import build.servera.core.JSONValue.Null
import build.servera.core.JSONValue.Num
import build.servera.core.JSONValue.Obj
import build.servera.core.JSONValue.Str
import build.servera.core.JSONValue.Arr
import build.servera.core.project.ChangeWords

/**
 * The parts of an app's settings, in their order down the page, by the names their addresses have. A
 * database's page has its own.
 */
enum class SettingPart(val key: String) {
    Source("source"), Networking("networking"), Deploy("deploy"), Scale("scale"), Alerts("alerts");

    /** Not Deploy: that is what the button beside it does. */
    val label: String get() = if (this == Deploy) "Running" else name

    /** Where an address leads: the part, or none for the page itself, and the row to light. */
    data class Lead(val part: SettingPart?, val row: String?)

    companion object {
        /** Where a database's one page has what is a part of its own for an app. */
        private val inDatabase = mapOf("database" to "version", "networking" to "public", "scale" to "server", "storage" to "volume", "alerts" to "alerts")

        /** Settings that are changed together, in a dialog behind one row or as one choice. */
        private val together = mapOf(
            "deploy.healthcheckCommand" to "deploy.healthcheckPath", "deploy.healthcheckTimeout" to "deploy.healthcheckPath", "deploy.liveness" to "deploy.healthcheckPath",
            "deploy.scale.minInstances" to "deploy.scale", "deploy.scale.maxInstances" to "deploy.scale", "deploy.scale.concurrency" to "deploy.scale",
            "deploy.scale.timeoutSeconds" to "deploy.scale", "deploy.scale.pauseAfterSeconds" to "deploy.scale", "deploy.scale.stopAfterSeconds" to "deploy.scale",
            "deploy.maxRestarts" to "deploy.restartPolicy", "build.dockerfilePath" to "build.builder", "build.buildCommand" to "build.builder",
            "build.staticDir" to "build.builder", "build.spaFallback" to "build.builder",
        )

        /** `?section=networking&target=private`. What the parts were called before leads there too. */
        fun of(kind: String, section: String?, target: String? = null): Lead {
            val row = target?.let { together[it] ?: it }
            return when {
                section == "danger" -> Lead(null, row ?: "delete")
                kind == "database" -> Lead(null, row ?: inDatabase[section])
                section == "storage" -> Lead(Scale, row ?: "volume")
                section == "build" -> Lead(Source, row ?: "build.builder")
                else -> Lead(entries.firstOrNull { it.key == section }, row)
            }
        }
    }
}

/** How settings are written, and what the server does with one that is not set. */
object SettingRules {
    /** Where a set value says the same as none. */
    private val defaults: Map<String, JSONValue> = mapOf(
        "deploy.replicas" to Num(1.0), "deploy.restartPolicy" to Str("on-failure"), "deploy.maxRestarts" to Num(10.0),
        "deploy.healthcheckTimeout" to Num(300.0), "deploy.drainSeconds" to Num(10.0), "deploy.shmSizeMB" to Num(64.0),
        "backup.retentionDays" to Num(14.0), "source.mode" to Str("http"), "deploy.pageCheck" to Bool(true),
        "source.request.method" to Str("GET"), "source.request.timeoutSeconds" to Num(30.0),
    )

    /** How it is built: rows that stand together, open as soon as one of these is set. */
    val build = listOf("build.builder", "build.buildCommand", "build.dockerfilePath", "build.staticDir", "build.spaFallback", BUILD_SERVER)
    const val BUILD_SERVER = "build.buildServer"

    /** Whether building on a build server is offered: there is one, an extension adds them for the project, or it is set. */
    fun offersBuildServer(config: JSONValue, servers: List<ServerChoice>, added: Boolean = false): Boolean =
        added || isOn(BUILD_SERVER, config[BUILD_SERVER]) || servers.any { it.buildServer == true }

    private fun onByItself(path: String) = defaults[path] == Bool(true)

    private fun unset(path: String, value: JSONValue): Boolean = when (value) {
        Null -> true
        // One that is on by itself says something when it is off.
        is Bool -> !value.value && !onByItself(path)
        is Str -> value.value.isEmpty()
        // No overlap at all is a choice; any other zero is none.
        is Num -> value.value == 0.0 && path != "deploy.overlapSeconds"
        is Arr -> value.items.isEmpty()
        // A function that scales to zero says so with an object, however little is in it.
        is Obj -> value.fields.isEmpty() && path != "deploy.scale"
    }

    /** Whether a switch is on; one that is on by itself needs nobody to say so. */
    fun isOn(path: String, value: JSONValue): Boolean = value.bool ?: onByItself(path)

    /** Whether a setting has a value of its own: a default someone wrote down is not one. */
    fun isSet(config: JSONValue, path: String): Boolean = config[path].let { !unset(path, it) && it != defaults[path] }

    fun same(a: JSONValue, b: JSONValue, path: String): Boolean = !isSet(a, path) && !isSet(b, path) || a[path] == b[path]

    /**
     * For settings that are saved and not deployed yet, what the mark beside them says. Before the first
     * deployment everything waits, so nothing stands out.
     */
    fun waiting(config: JSONValue?, deployed: JSONValue?, vararg paths: String): String? {
        if (config == null || deployed == null) return null
        val waiting = paths.filter { !same(config, deployed, it) }
        val first = waiting.firstOrNull() ?: return null
        return notDeployed(if (waiting.size == 1) ChangeWords.values(first, deployed[first], config[first]).first else null)
    }

    /** What the mark of a change says, with what runs now where that is one value. */
    fun notDeployed(runs: String?): String = if (runs == null) "Not deployed yet" else "Not deployed yet · now $runs"

    /** What is sent: the settings without what means nothing, as the deployment has what is not changed. */
    fun written(config: JSONValue, deployed: JSONValue?): JSONValue = putBack(clean(config), deployed)

    /**
     * A default that was edited and put back is written as the deployment has it (set to 10, or not set), so
     * that it is no change. A switch that is on by itself is said to be on: the server takes silence for
     * "leave it as it is".
     */
    fun putBack(config: JSONValue, deployed: JSONValue?): JSONValue {
        if (deployed == null) return config
        // One that is the same already is left alone: writing a method where there is no request would make one.
        return defaults.keys.filter { same(config, deployed, it) && config[it] != deployed[it] && (!it.startsWith("source.request.") || !config["source.request"].isNull) && (!onByItself(it) || config[it].isNull) }.fold(config) { c, path -> c.put(path, deployed[path]) }
    }

    /**
     * Whether it only sends a request (ADR 0118): nothing of it listens or takes memory. A directory deployed
     * over it runs like any other.
     */
    fun onlySends(config: JSONValue, deployment: Deployment?): Boolean =
        config["source.type"].string == "http" && deployment?.source?.upload.isNullOrEmpty()

    /** Drops what is empty or has no meaning for the source, and keeps the rest. */
    fun clean(config: JSONValue): JSONValue {
        var c = config
        fun empty(path: String) = c[path].string.isNullOrBlank()
        fun drop(vararg paths: String, unless: Boolean) {
            for (path in paths) if (!unless || unset(path, c[path])) c = c.put(path, Null)
        }
        val type = c["source.type"].string.orEmpty()
        // A function can be a folder of a repository too (ADR 0067), and an upload is built like one.
        val fromRepo = type == "repo" || type == "code" && !empty("source.repo")
        val built = type == "repo" || type.isEmpty()
        drop("source.repo", "source.branch", "source.watchPaths", unless = fromRepo)
        drop("source.rootDir", unless = fromRepo || built)
        // What keeps an image up to date goes with the image: the next one was not asked about.
        drop("source.image", "source.autoUpdate", unless = type == "image")
        drop("source.request", unless = type == "http")
        val pushes = fromRepo && c["source.autoDeploy"].bool == true
        c = c.with("source.autoDeploy", Bool(pushes))
        drop("source.waitForCI", unless = pushes)
        drop("build.builder", "build.dockerfilePath", "build.buildCommand", BUILD_SERVER, unless = built)
        drop("build.staticDir", "build.spaFallback", unless = built && c["build.builder"].string == "static")
        drop(
            "deploy.startCommand", "deploy.preDeployCommand", "deploy.user", "deploy.workingDir", "deploy.shmSizeMB", "deploy.cronSchedule",
            "deploy.healthcheckPath", "deploy.healthcheckCommand", "deploy.healthcheckTimeout", "deploy.restartPolicy", "deploy.maxRestarts", "deploy.drainSeconds",
            "deploy.resources.cpus", "deploy.resources.memoryMB", "networking.port", "backup.schedule", "backup.retentionDays", unless = true,
        )
        // Without a check of its own a new version is still waited for, until its port answers; nothing looks at it afterwards.
        drop("deploy.liveness", unless = !empty("deploy.healthcheckPath") || !empty("deploy.healthcheckCommand"))
        for (section in listOf("build", "networking", "backup", "deploy", "deploy.resources")) if (c[section].isNull) c = c.with(section, Obj(emptyMap()))
        return c
    }

    /** Taking away what is not there leaves no empty sections behind. */
    private fun JSONValue.put(path: String, value: JSONValue) = if (value.isNull && this[path].isNull) this else with(path, value)
}
