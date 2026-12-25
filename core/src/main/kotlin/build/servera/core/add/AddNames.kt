package build.servera.core.add

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** What is made is named after what it is. */
object AddNames {
    private val adjectives = listOf("amber", "brisk", "calm", "clever", "crisp", "gentle", "golden", "lively", "lucky", "mellow", "quiet", "sunny", "swift", "tidy", "vivid", "witty")
    private val nouns = listOf("harbor", "meadow", "orbit", "pine", "river", "summit", "canyon", "comet", "garden", "lantern", "maple", "prairie", "reef", "willow", "voyage", "beacon")
    private val plain = Regex("^[a-z0-9._-]+$")

    /** A project nobody named: "calm-harbor". */
    fun random(): String = "${adjectives.random()}-${nouns.random()}"

    /** The last part of a repository's address, or of the folder its app is in. */
    fun code(repo: String, folder: String? = null): String {
        val of = folder?.ifEmpty { null } ?: repo
        return of.trim('/').removeSuffix(".git").split("/").lastOrNull { it.isNotEmpty() } ?: of
    }

    /** An image's name without its registry, owner, tag and digest. */
    fun image(image: String): String = image.substringBefore('@').substringAfterLast('/').substringBefore(':').ifEmpty { image }

    /** The host an address calls: a request has no other name. */
    fun host(url: String): String = (url.toHttpUrlOrNull()?.host ?: url).lowercase().removeSuffix(".").cut(LONGEST)

    /** The most letters the server takes. A host's name can be longer. */
    private const val LONGEST = 64

    private fun String.cut(most: Int): String = if (length <= most) this else take(most).trimEnd('.', '-', '_', ' ')

    /** The name, or the first one after it that is free: "api", "api-2"; "MySQL", "MySQL 2". */
    fun free(name: String, taken: Collection<String>): String {
        val used = taken.map { it.lowercase() }.toSet()
        val join = if (plain.containsMatchIn(name)) "-" else " "
        var free = name.cut(LONGEST)
        var n = 2
        while (free.lowercase() in used) free = "$join${n++}".let { name.cut(LONGEST - it.length) + it }
        return free
    }
}

object AddPrompt {
    /**
     * What an agent needs to put something online by itself: how to reach this installation, and what to ask
     * before. Without a wish it is for the code the agent already works on.
     */
    fun text(wish: String, origin: String, project: String? = null): String {
        val said = wish.trim()
        val place = project?.let { "open the project \"$it\"" } ?: "create a project"
        val (task, work) = if (said.isEmpty())
            "Set up Servera ($origin) for this code and deploy it." to "With the servera tools $place, add the databases this code uses, set its variables, deploy this directory"
        else "Build this and deploy it on Servera ($origin): $said" to "Write the code, then with the servera tools $place, add the databases it needs, set its variables, deploy it"
        return listOf(
            task, "",
            "1. Install the Servera CLI: `curl -fsSL $origin/cli/install.sh | sh`",
            "2. Sign in: `servera login $origin`. Tell me the code it shows; I allow it in the Servera app, with Enter Code under Settings → You → Agents and Tokens.",
            "3. Add its MCP server for yourself: `servera mcp install` (or `--agent <yours>`), then reload your tools.",
            "4. $work, give it a domain, and tell me the URL.",
            "Ask me before deleting anything.",
        ).joinToString("\n")
    }
}
