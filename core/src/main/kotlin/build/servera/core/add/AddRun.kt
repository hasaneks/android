package build.servera.core.add

/**
 * A `docker run` command, as a README gives it, written as the Compose file that starts the same: the import
 * then carries its ports, volumes and variables, and names what it cannot (web/src/features/add/dockerRun.ts).
 */
object AddRun {
    /** Options that stand alone; any other is followed by its value. */
    private val alone = setOf("detach", "init", "interactive", "no-healthcheck", "oom-kill-disable", "privileged", "publish-all", "quiet", "read-only", "rm", "sig-proxy", "tty")
    private val short = mapOf(
        'd' to "detach", 'e' to "env", 'h' to "hostname", 'i' to "interactive", 'l' to "label", 'm' to "memory", 'p' to "publish", 'P' to "publish-all", 'q' to "quiet", 't' to "tty",
        'u' to "user", 'v' to "volume", 'w' to "workdir",
    )

    /** Stands for what the shell would have worked out: "$(openssl rand -hex 32)". */
    private const val WORKED_OUT = "\uE000"
    private fun known(value: String) = WORKED_OUT !in value

    private val goesOn = Regex("""\s*\\\s*\n\s*""")
    private val command = Regex("""^\s*(?:\$\s+|sudo\s+)*((?:docker|podman)\s+(?:container\s+)?run\s.+)$""", RegexOption.MULTILINE)
    private val upToRun = Regex("""^.*?\srun\s+""")
    private val here = Regex("""\$\(\s*pwd\s*\)|\$\{?PWD\}?""", RegexOption.IGNORE_CASE)
    private val shell = Regex("""\$\([^()]*\)|`[^`]*`""")
    private val long = Regex("""^--([\w-]+)(?:=(.*))?$""", RegexOption.DOT_MATCHES_ALL)
    private val named = Regex("""^\w[^:]*:""")
    private val beforeName = Regex("^[^a-z0-9]+")
    private val notInName = Regex("[^a-z0-9_-]+")
    private val ofThatMachine = Regex("^[^:]*[$\uE000][^:]*")

    /** The command in one line, wherever in a text it stands: a line that ends in "\" goes on in the next. */
    fun line(text: String): String? = command.find(goesOn.replace(text, " "))?.groupValues?.get(1)

    data class Read(val image: String, val content: String)

    fun read(text: String): Read? {
        val line = line(text) ?: return null
        val words = split(shell.replace(here.replace(upToRun.replace(line, ""), "."), WORKED_OUT))

        val options = ArrayList<Pair<String, String>>()
        var i = 0
        fun next() = words.getOrNull(++i).orEmpty()
        while (i < words.size && words[i].startsWith("-")) {
            val match = long.find(words[i])
            if (match != null) {
                val name = match.groupValues[1]
                options += name to (match.groups[2]?.value ?: if (name in alone) "true" else next())
            } else {
                // "-it", "-p80:80", "-dp 80:80"
                val letters = words[i].drop(1)
                val at = letters.indexOfFirst { (short[it] ?: "$it") !in alone }
                if (at >= 0) {
                    val value = letters.substring(at + 1).removePrefix("=")
                    options += (short[letters[at]] ?: "${letters[at]}") to value.ifEmpty { next() }
                }
            }
            i++
        }
        val image = words.getOrNull(i)?.ifEmpty { null } ?: return null

        fun given(name: String) = options.filter { it.first == name }.map { it.second }
        fun every(name: String) = given(name).filter(::known)
        fun one(name: String) = every(name).lastOrNull()
        fun list(name: String) = Yaml.Many(every(name))
        fun said(name: String) = one(name)?.let(Yaml::Text)
        val mounts = given("volume").map(::bind) + given("mount").mapNotNull(::mounted)
        val volumes = mounts.filter { named.containsMatchIn(it) }.map { it.substringBefore(':') }
        val network = one("network") ?: one("net")
        val name = notInName.replace(beforeName.replace((one("name") ?: AddNames.image(image)).lowercase(), ""), "-")

        val service = listOf(
            "image" to Yaml.Text(image),
            "entrypoint" to said("entrypoint"),
            "command" to Yaml.Many(words.drop(i + 1).filter(::known)),
            "ports" to list("publish"),
            "expose" to list("expose"),
            "volumes" to Yaml.Many(mounts),
            "environment" to Yaml.Tree(once(given("env").map(::variable))),
            "env_file" to list("env-file"),
            "user" to said("user"),
            "working_dir" to said("workdir"),
            "restart" to said("restart"),
            "cpus" to said("cpus"),
            "mem_limit" to said("memory"),
            "shm_size" to said("shm-size"),
            "healthcheck" to Yaml.Tree(listOf("test" to Yaml.Many(one("health-cmd")?.let { listOf("CMD-SHELL", it) }.orEmpty()))),
            // Not carried over, and said so in the import.
            "network_mode" to if (network == "host") Yaml.Text("host") else null,
            "privileged" to if (one("privileged") == "true") Yaml.Yes else null,
            "cap_add" to list("cap-add"),
            "devices" to list("device"),
            "gpus" to one("gpus")?.takeIf { it.isNotEmpty() }?.let { Yaml.Text("all") },
        )
        return Read(image, Yaml.Tree(listOf("services" to Yaml.Tree(listOf(name to Yaml.Tree(service))), "volumes" to Yaml.Tree(once(volumes.map { it to Yaml.Nothing })))).written())
    }

    /**
     * The words of a command, as a shell tells them apart, up to where the next one begins. A "$" that it
     * would leave alone is doubled, as Compose writes one.
     */
    private fun split(command: String): List<String> {
        val words = ArrayList<String>()
        var word: StringBuilder? = null
        var quote: Char? = null
        fun add(text: String) { word = (word ?: StringBuilder()).append(text) }
        var i = 0
        while (i < command.length) {
            val c = command[i]
            if (c == '\\' && quote != '\'' && (quote == null || command.getOrNull(i + 1).let { it != null && it in "\"\\$" })) {
                i++
                add(command.getOrNull(i)?.let { if (it == '$') "$$" else "$it" }.orEmpty())
            } else if (quote != null) {
                if (c == quote) quote = null else add(if (quote == '\'' && c == '$') "$$" else "$c")
            } else if (c == '"' || c == '\'') { quote = c; add("") }
            else if (c.isWhitespace()) { word?.let { words += it.toString() }; word = null }
            else if (c in ";&|<>" || c == '#' && word == null) break
            else add("$c")
            i++
        }
        word?.let { words += it.toString() }
        return words
    }

    /** "KEY=value"; a key alone, or a value the shell would have worked out, is asked for. */
    private fun variable(text: String): Pair<String, Yaml?> {
        val at = text.indexOf('=')
        if (at < 0) return text to Yaml.Text("\${$text}")
        val key = text.substring(0, at); val value = text.substring(at + 1)
        return key to Yaml.Text(if (known(value)) value else "\${$key}")
    }

    /** Each key once, where it was first said, with what was said last. */
    private fun once(pairs: List<Pair<String, Yaml?>>): List<Pair<String, Yaml?>> = pairs.toMap(LinkedHashMap()).toList()

    /** A folder of the machine is one wherever it is; its path may be one that only that machine knows. */
    private fun bind(volume: String): String = ofThatMachine.replace(volume, ".")

    /** "type=volume,source=data,target=/data" as "data:/data". */
    private fun mounted(mount: String): String? {
        val parts = mount.split(",").map { it.split("=") }.filter { it.size > 1 }.associate { it[0] to it[1] }
        val target = parts["target"] ?: parts["destination"] ?: parts["dst"]
        if (target == null || parts["type"] == "tmpfs") return null
        return (parts["source"] ?: parts["src"])?.let { bind("$it:$target") } ?: target
    }
}

/** YAML with every text in quotes, as JSON writes them; what is not there is left out. */
private sealed interface Yaml {
    data class Text(val text: String) : Yaml
    data object Yes : Yaml
    data object Nothing : Yaml
    data class Many(val values: List<String>) : Yaml
    data class Tree(val pairs: List<Pair<String, Yaml?>>) : Yaml {
        fun written(indent: String = ""): String = pairs.joinToString("") { (key, value) ->
            val name = "$indent$key:"
            when (value) {
                null -> ""
                Nothing -> "$name\n"
                Yes -> "$name true\n"
                is Text -> "$name ${quoted(value.text)}\n"
                is Many -> if (value.values.isEmpty()) "" else "$name\n" + value.values.joinToString("") { "$indent  - ${quoted(it)}\n" }
                is Tree -> value.written("$indent  ").let { if (it.isEmpty()) "" else "$name\n$it" }
            }
        }
    }

    companion object {
        private fun quoted(text: String) = buildString {
            append('"')
            for (c in text) when {
                c == '"' -> append("\\\"")
                c == '\\' -> append("\\\\")
                c == '\n' -> append("\\n")
                c == '\t' -> append("\\t")
                c < ' ' -> append("\\u%04x".format(c.code))
                else -> append(c)
            }
            append('"')
        }
    }
}
