package build.servera.core.add

import java.net.URLDecoder

/**
 * What a text can only be, by its shape: a repository's address, an image's name, a Compose file or the
 * command that runs an `image`. What it may mean ("wordpress", "postgres 16") is found among what there is to
 * add (AddFind.kt). The dashboard reads the same way (web/src/features/add/understand.ts).
 */
sealed interface AddMeaning {
    data class Repo(val ref: AddRepoRef) : AddMeaning
    data class Image(val name: String) : AddMeaning
    data class Compose(val content: String?, val url: String?, val image: String? = null) : AddMeaning
}

/** A repository as an address or owner/name says it, with the branch and folder its page is open on. */
data class AddRepoRef(val repo: String, val branch: String? = null, val rootDir: String? = null)

object AddUnderstand {
    /** An image's name with its registry, path, tag and digest. */
    private val image = Regex("""^(?:[a-z0-9][a-z0-9.-]*(?::\d+)?/)?[a-z0-9][a-z0-9._-]*(?:/[a-z0-9][a-z0-9._-]*)*(?::[A-Za-z0-9_][A-Za-z0-9_.-]{0,127})?(?:@sha256:[0-9a-f]{64})?$""")
    private val saysMore = Regex("[:/@]")
    /** Hosts that serve images and nothing else. */
    private val registry = Regex("""^(?:docker\.io|ghcr\.io|quay\.io|gcr\.io|[\w-]+\.gcr\.io|[\w-]+-docker\.pkg\.dev|registry\.gitlab\.com|public\.ecr\.aws|mcr\.microsoft\.com|lscr\.io|registry\.[\w.-]+)(?::\d+)?$""")
    /** Hosts, or products in a host's name, that serve repositories. */
    private val gitHost = Regex("""^(?:codeberg\.org|bitbucket\.org|git\..+|(?:.+\.)?(?:gitlab|gitea|forgejo)\..+)(?::\d+)?$""")
    private val yamlFile = Regex("""\.ya?ml$""", RegexOption.IGNORE_CASE)
    private val services = Regex("""^\s*services\s*:""", RegexOption.MULTILINE)
    private val command = Regex("""^(?:\$\s+)?(git\s+clone|gh\s+repo\s+clone|docker\s+pull)\s+(.+)$""")
    private val ssh = Regex("""^(?:ssh://)?git@([^:/\s]+)(?::\d+)?[:/](.+)$""", RegexOption.IGNORE_CASE)
    private val address = Regex("""^(https?:)//([^/\s?#]+)/?([^\s?#]*)""", RegexOption.IGNORE_CASE)
    private val github = Regex("""^(?:www\.)?github\.com$""")
    private val tagged = Regex(""":[\w.-]+$""")
    private val space = Regex("""\s+""")
    private infix fun Regex.fits(text: String) = containsMatchIn(text)

    /** Whether a text is an image's name that says more than one word could: a tag, a digest or a path. */
    fun isImage(text: String): Boolean = image fits text && saysMore fits text

    /** The image a text names where one is asked for: a word is enough. */
    fun readImage(text: String): String? = read(text).firstNotNullOfOrNull { (it as? AddMeaning.Image)?.name } ?: text.trim().takeIf { image fits it }

    /** Every reading of a text's shape, the likeliest first. */
    fun read(text: String): List<AddMeaning> {
        val whole = text.trim()
        if (whole.isEmpty()) return emptyList()
        if (services fits whole) return listOf(AddMeaning.Compose(text, null))
        AddRun.read(whole)?.let { return if (image fits it.image) listOf(AddMeaning.Compose(it.content, null, it.image)) else emptyList() }
        if (whole.any { it == '\n' || it == '\r' }) return emptyList()

        // A command copied from a README says the same as what it is given.
        val command = command.find(whole)?.groupValues
        val given = command?.get(2)?.split(space)?.filter { it.isNotEmpty() && !it.startsWith("-") }
        if (command?.get(1)?.startsWith("docker") == true) return given?.firstOrNull()?.takeIf { image fits it }?.let { listOf(AddMeaning.Image(it)) }.orEmpty()
        val t = if (given != null) given.firstOrNull { "/" in it }.orEmpty() else whole
        if (t.isEmpty() || t.any { it.isWhitespace() }) return emptyList()

        ssh.find(t)?.destructured?.let { (host, path) -> return repo(host.lowercase(), path) }
        address.find(t)?.destructured?.let { (scheme, host, path) -> return from(host.lowercase(), path, t, scheme.lowercase()) }

        val first = (if ("/" in t) t.substringBefore('/') else t.dropLast(1)).lowercase()
        if (github fits first || first == "hub.docker.com" || gitHost fits first && !(registry fits first) && !(tagged fits t)) return from(first, t.drop(first.length + 1), "https://$t")
        val asImage = if (isImage(t)) listOf(AddMeaning.Image(t)) else emptyList()
        // owner/name is GitHub's way to write a repository, and Docker Hub's to write an image.
        if (AddGit.isGitHub(t) && "." !in first) return listOf(AddMeaning.Repo(AddRepoRef(t.removeSuffix(".git")))) + asImage
        return asImage
    }

    private fun pieces(path: String) = path.split("/").filter { it.isNotEmpty() }

    private fun from(host: String, path: String, address: String, scheme: String = "https:"): List<AddMeaning> {
        val parts = pieces(path)
        if (yamlFile fits path) return listOf(AddMeaning.Compose(null, address))
        if (host == "hub.docker.com") return when {
            parts.firstOrNull() == "_" && parts.size > 1 -> listOf(AddMeaning.Image(parts[1]))
            parts.firstOrNull() == "r" && parts.size > 2 -> listOf(AddMeaning.Image("${parts[1]}/${parts[2]}"))
            else -> emptyList()
        }
        if (registry fits host) {
            // quay.io's page of an image has a word more than its name.
            val name = if (host == "quay.io" && parts.firstOrNull() == "repository") parts.drop(1) else parts
            val image = (listOf(host) + name).joinToString("/")
            return if (parts.isNotEmpty() && isImage(image)) listOf(AddMeaning.Image(image)) else emptyList()
        }
        return repo(host, parts.joinToString("/"), scheme)
    }

    /** A repository on a host, with the branch and folder its page is open on. */
    private fun repo(host: String, path: String, scheme: String = "https:"): List<AddMeaning> {
        val parts = pieces(path)
        if (parts.size < 2) return emptyList()
        if (github fits host) return listOf(ref("${parts[0]}/${parts[1]}".removeSuffix(".git"), if (parts.size > 3 && parts[2] == "tree") parts.drop(3) else emptyList()))
        // GitLab's pages are after "/-/", Gitea's and Forgejo's after "/src/branch/".
        val dash = parts.indexOf("-").takeIf { it > 1 }
        val source = 2.takeIf { parts.size > 3 && parts[2] == "src" && parts[3] == "branch" }
        val page = when {
            dash != null -> if (parts.getOrNull(dash + 1) == "tree") parts.drop(dash + 2) else emptyList()
            source != null -> parts.drop(source + 2)
            else -> emptyList()
        }
        return listOf(ref("$scheme//$host/${parts.take(dash ?: source ?: parts.size).joinToString("/").removeSuffix(".git")}", page))
    }

    private fun ref(repo: String, page: List<String>): AddMeaning {
        // A plus stays one: this is a path, not a form.
        fun plain(text: String) = try { URLDecoder.decode(text.replace("+", "%2B"), "UTF-8") } catch (_: IllegalArgumentException) { text }
        return AddMeaning.Repo(AddRepoRef(repo, page.firstOrNull()?.let(::plain), page.drop(1).takeIf { it.isNotEmpty() }?.joinToString("/", transform = ::plain)))
    }
}
