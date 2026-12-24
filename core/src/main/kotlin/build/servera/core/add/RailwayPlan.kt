package build.servera.core.add

import build.servera.core.APIClient
import build.servera.core.Id
import build.servera.core.service.listed
import kotlinx.serialization.Serializable
import java.util.UUID

/** A project of a Railway account, as the token sees it. */
@Serializable
data class RailwayProject(val id: String, val name: String, val services: Int = 0, val environments: List<Environment> = emptyList()) {
    @Serializable data class Environment(val id: String, val name: String)
}

/** What the import would make of it (POST /import/railway/plan). */
@Serializable
data class RailwayPlan(val projectName: String, val environments: List<Env> = emptyList(), val domains: List<Domain>? = null) {
    @Serializable data class Env(val railwayId: String, val name: String, val services: List<Service> = emptyList())
    @Serializable
    data class Service(
        val railwayId: String, val name: String, val kind: String, val template: String? = null, val config: Config? = null, val volumeMount: String? = null,
        val warnings: List<String> = emptyList(), val dataCopy: Boolean = false,
        // From here on not every installation says it.
        val becomes: String? = null, val uses: List<String>? = null,
    )
    @Serializable data class Config(val source: Source? = null)
    @Serializable data class Source(val type: String? = null, val repo: String? = null, val image: String? = null)
    @Serializable
    data class Domain(
        val environment: String, val hostname: String, val service: String, val state: String? = null, val provider: String? = null,
        /** A service here has it already. */
        val taken: Boolean? = null,
    )

    val isEmpty: Boolean get() = environments.all { it.services.isEmpty() }
    val remarks: List<String> get() = environments.flatMap { env -> env.services.flatMap { s -> s.warnings.map { "${s.name}: $it" } } }
}

/** What of a Railway project comes over: everything, but for what a person left out (whatComes.ts). */
data class RailwayChoice(
    /** Environments and services by their Railway ID, domains by their name. */
    val environments: Set<String> = emptySet(), val services: Set<String> = emptySet(), val domains: Set<String> = emptySet(),
) {
    companion object {
        private val preview = Regex("""(^|-)pr-\d+$""", RegexOption.IGNORE_CASE)
        /** Everything comes, except the environments Railway made for pull requests. */
        fun of(project: RailwayProject): RailwayChoice {
            val previews = project.environments.filter { preview.containsMatchIn(it.name) }
            return RailwayChoice(if (previews.size == project.environments.size) emptySet() else previews.map { it.id }.toSet())
        }
    }
}

fun <T> Set<T>.toggled(element: T): Set<T> = if (element in this) this - element else this + element

/** What comes, and what stays with what was left out. */
class RailwayComing(plan: RailwayPlan, left: RailwayChoice) {
    /** One service, whichever environments it is in; its settings are those of the first. */
    data class Service(
        val id: String, val plan: RailwayPlan.Service,
        /** The environments it is in, when that is not all of them. */
        val only: List<String>,
        /** What a person has to see to, each thing once. */
        val remarks: List<String>,
        val comes: Boolean,
        /** The services that come and use it. */
        val usedBy: List<String>,
    )
    /** `fixed`: it cannot come: its service stays, or a service here has it already. */
    data class Domain(val plan: RailwayPlan.Domain, val comes: Boolean, val fixed: Boolean)

    private class Seen(val plan: RailwayPlan.Service) { val envs = ArrayList<String>(); val remarks = LinkedHashSet<String>(); val uses = HashSet<String>() }

    val services: List<Service>
    val databases: List<Service>
    val domains: List<Domain>

    init {
        val envs = plan.environments.filter { it.railwayId !in left.environments }
        val seen = LinkedHashMap<String, Seen>()
        for (env in envs) for (s in env.services) seen.getOrPut(s.railwayId) { Seen(s) }.let { it.envs += env.name; it.remarks += s.warnings; it.uses += s.uses.orEmpty() }
        fun comes(id: String) = id in seen && id !in left.services
        val all = seen.map { (id, s) ->
            val files = s.plan.volumeMount?.takeIf { s.plan.kind == "app" }?.let { "The files in $it stay on Railway" }
            Service(id, s.plan, if (s.envs.size < envs.size) s.envs else emptyList(), s.remarks.toList() + listOfNotNull(files), comes(id), seen.filter { it.key != id && comes(it.key) && id in it.value.uses }.map { it.value.plan.name })
        }.sortedWith { a, b -> ImportWords.compare(a.plan.name, b.plan.name) }
        services = all.filter { it.plan.kind != "database" }
        databases = all.filter { it.plan.kind == "database" }
        domains = plan.domains.orEmpty().mapNotNull { d ->
            val service = envs.firstOrNull { it.name == d.environment }?.services?.firstOrNull { it.name == d.service } ?: return@mapNotNull null
            val fixed = d.taken == true || !comes(service.railwayId)
            Domain(d, !fixed && d.hostname !in left.domains, fixed)
        }.sortedBy { it.plan.hostname }
    }

    val coming: List<Service> get() = (services + databases).filter { it.comes }
}

object ImportWords {
    /** "api", "api and web", "api, web and 3 more". */
    fun names(list: List<String>, max: Int = 3): String =
        if (list.size > max) "${list.take(max - 1).joinToString(", ")} and ${list.size - max + 1} more" else listed(list)

    /** Where a domain's name leads now (lib/domainState.ts). */
    fun dns(state: String?, provider: String?): String = when (state) {
        "live" -> "Live"
        "local" -> "On this computer only"
        "ready" -> if (provider == "Cloudflare") "Waiting for Cloudflare" else "Waiting for certificate"
        "proxied" -> "Behind Cloudflare proxy"
        "elsewhere" -> if (provider.isNullOrEmpty()) "Points elsewhere" else "Points to $provider"
        "missing" -> "No DNS record"
        "error" -> "Check failed"
        else -> "Checking…"
    }

    private val runs = Regex("""\d+|\D+""")
    /** As a person sorts names: capitals beside small letters, and "web-2" before "web-10". */
    fun compare(a: String, b: String): Int {
        val x = runs.findAll(a.lowercase()).map { it.value }.toList(); val y = runs.findAll(b.lowercase()).map { it.value }.toList()
        for ((p, q) in x.zip(y)) {
            val m = p.toBigIntegerOrNull(); val n = q.toBigIntegerOrNull()
            (if (m != null && n != null) m.compareTo(n) else p.compareTo(q)).let { if (it != 0) return it }
        }
        return if (x.size != y.size) x.size - y.size else a.compareTo(b)
    }
}

/** What Railway's account answers, and the import. The token goes along each time and is kept nowhere. */
class RailwayCalls(private val client: APIClient, token: String) {
    private val token = token.trim()

    @Serializable private data class Ask(val token: String, val projectId: String? = null)
    @Serializable
    private data class Import(
        val token: String, val projectId: String, val environmentIds: List<String>, val withoutServices: List<String>, val withoutDomains: List<String>, val deploy: Boolean, val copyData: Boolean,
        val workspaceId: Id?,
    )
    @Serializable private data class Answer(val project: CreatedProject.Part, val environment: CreatedProject.Part, val plan: RailwayPlan)
    /** What was made, with what went wrong while it was made, which the plan did not know. */
    data class Made(val project: UUID, val environment: UUID, val remarks: List<String>)

    suspend fun projects(): List<RailwayProject> = client.call("POST", "/import/railway/projects", Ask(token))
    suspend fun plan(project: String): RailwayPlan = client.call("POST", "/import/railway/plan", Ask(token, project))

    suspend fun import(project: String, plan: RailwayPlan, left: RailwayChoice, deploy: Boolean, copiesData: Boolean, workspace: UUID?): Made {
        val what = RailwayComing(plan, left)
        val copies = what.databases.any { it.comes && it.plan.dataCopy }
        val answer: Answer = client.call("POST", "/import/railway", Import(
            token, project, plan.environments.map { it.railwayId }.filter { it !in left.environments },
            (what.services + what.databases).filter { !it.comes }.map { it.id }, what.domains.filter { !it.comes }.map { it.plan.hostname },
            deploy, deploy && copiesData && copies, workspace,
        ))
        val known = plan.remarks.toSet()
        return Made(answer.project.id, answer.environment.id, answer.plan.remarks.filter { it !in known })
    }
}
