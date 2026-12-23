package build.servera.core.settings

import build.servera.core.APIClient
import build.servera.core.Format
import build.servera.core.Id
import build.servera.core.Time
import build.servera.core.project.ProjectToken
import kotlinx.serialization.Serializable
import java.time.Instant
import java.util.UUID

/** An agent that `servera mcp install` configures. `match`: how a name says that it is this one ("Claude Code on alex-macbook", "claude-reviewer"). */
enum class Agent(val id: String, val label: String, match: String, val install: String) {
    Claude("claude", "Claude Code", """\bclaude\b""", "servera mcp install"),
    Cursor("cursor", "Cursor", """\bcursor\b""", "servera mcp install --agent cursor"),
    VSCode("vscode", "VS Code", """\b(vs ?code|copilot)\b""", "servera mcp install --agent vscode --project"),
    Codex("codex", "Codex", """\bcodex\b""", "servera mcp install --agent codex"),
    Gemini("gemini", "Gemini CLI", """\bgemini\b""", "servera mcp install --agent gemini"),
    Windsurf("windsurf", "Windsurf", """\bwindsurf\b""", "servera mcp install --agent windsurf");

    private val match = Regex(match, RegexOption.IGNORE_CASE)

    companion object {
        /** The agent a token is named after, if it is. */
        fun named(name: String): Agent? = entries.firstOrNull { it.match.containsMatchIn(name) }
    }
}

/** What an agent is told, and what one types instead (features/agents/agents.ts). */
object AgentWords {
    private fun installCLI(origin: String) = "curl -fsSL $origin/cli/install.sh | sh"

    /** What any agent needs to be told to set itself up here and deploy what it is working on. */
    fun prompt(origin: String): String = """
        Set up Servera for this project and deploy it:
        1. Install the CLI: `${installCLI(origin)}`
        2. Sign in: `servera login $origin`. Tell me the code it shows; I allow it in the Servera app, with Enter Code under Settings → You → Agents and Tokens.
        3. Add its MCP server for yourself: `servera mcp install` (or `--agent <yours>`), then reload your tools.
        4. With the servera tools: create a project, add the databases this code uses, set its variables, deploy this directory, give it a domain, and tell me the URL.
        Ask me before deleting anything.
    """.trimIndent()

    /** The same by hand, for one agent; without one, up to where its own settings begin. */
    fun commands(origin: String, agent: Agent?): String = listOfNotNull(installCLI(origin), "servera login $origin", agent?.install).joinToString("\n")

    /** Where no browser can approve a sign-in, a token stands in for it. */
    fun withToken(origin: String, agent: Agent?): String =
        listOfNotNull(installCLI(origin), "export SERVERA_URL=$origin", "export SERVERA_TOKEN=srv_…", agent?.install).joinToString("\n")

    /** For an agent that `servera mcp install` does not know. */
    val settings = """
        {
          "mcpServers": {
            "servera": {
              "command": "servera",
              "args": [
                "mcp"
              ]
            }
          }
        }
    """.trimIndent()

    /** Tells whoever works on the repository next how it is deployed. */
    fun file(origin: String): String = """
        ## Deploying
        This project runs on Servera ($origin).
        - `servera up` deploys this directory; `servera logs` shows how it runs.
        - Infrastructure is in servera.ts; change it, then `servera config apply`.
        - Never print or commit secrets; variables hold them.
    """.trimIndent()
}

private val signInNames = listOf("CLI", "Agent") + Agent.entries.map { it.label }

/**
 * `servera login` names what it makes after the computer it runs on, and after the agent that ran it. An
 * agent's may be for one project; a token that a person limits has a role as well, or more than one.
 */
val ProjectToken.isSignIn: Boolean get() = role.isNullOrEmpty() && (projects?.size ?: 1) == 1 && signInNames.any { name.startsWith("$it on ") }

/** Its name, a sign-in's without the ending of a Mac's name on its network. */
val ProjectToken.called: String get() = if (isSignIn) name.removeSuffix(".local") else name

/** What a token may do and how it is used (features/project/settings/tokens.ts). */
object TokenRules {
    data class Access(val role: String, val label: String, val hint: String)

    /** What a token may do at most (ADR 0021's roles). */
    val access = listOf(
        Access("member", "Deploy", "Deploys, and changes services, variables and domains"),
        Access("viewer", "Read only", "Sees services, logs and usage, but not the variables"),
        Access("admin", "Full", "Deletes and changes settings too, never beyond your own role"),
    )
    /** Not limited at all: only for a token that is not made for one project. */
    val unlimited = Access("", "Same as yours", "Everything you can do yourself")

    private val ranks = mapOf("viewer" to 0, "member" to 1, "admin" to 2, "owner" to 3)

    /** What one can give a token: no more than one may do oneself in the best of these roles. */
    fun access(roles: List<String>, inProject: Boolean): List<Access> {
        // Who is in no workspace yet has nothing to look at either, and can still make one.
        val mine = roles.mapNotNull { ranks[it] }.maxOrNull() ?: 0
        // Who may only look gives the same with "Read only".
        return access.filter { ranks.getValue(it.role) <= mine } + if (inProject || mine == 0) emptyList() else listOf(unlimited)
    }

    enum class Way { Token, Terminal, Agent }

    /** A new token as it is, in a shell, or in an agent's settings (its MCP server). */
    fun use(token: String, address: String, way: Way): String = when (way) {
        Way.Token -> token
        Way.Terminal -> "export SERVERA_URL=$address\nexport SERVERA_TOKEN=$token\nservera status"
        Way.Agent -> """
            {
              "mcpServers": {
                "servera": {
                  "command": "servera",
                  "args": [
                    "mcp"
                  ],
                  "env": {
                    "SERVERA_URL": "$address",
                    "SERVERA_TOKEN": "$token"
                  }
                }
              }
            }
        """.trimIndent()
    }
}

@Serializable data class NewToken(val name: String, val role: String, val projects: List<Id>, val expiresInDays: Int)
/** A token as it was just made: the only time it is told. */
@Serializable data class MadeToken(val id: Id, val token: String, val expiresAt: Time? = null) { override fun toString() = "MadeToken($id)" }

suspend fun APIClient.createToken(name: String, role: String, projects: Collection<UUID>, days: Int): MadeToken =
    call("POST", "/tokens", NewToken(name.trim().take(100), role, projects.toList(), days))

/** One row of Agents and Tokens: a token, or every sign-in of the CLI from one computer. */
data class AccountKey(
    val id: UUID, val name: String,
    /** `servera login` made it, not a person. */
    val isSignIn: Boolean,
    /** The agent it is named after. */
    val agent: Agent?,
    /** More than one only for sign-ins: each `servera login` makes its own. */
    val tokens: List<ProjectToken>,
) {
    val lastUsed: Instant? = tokens.mapNotNull { it.lastUsedAt }.maxOrNull()
    /** When the last of its tokens stops working; null: never. */
    val expiresAt: Instant? = if (tokens.any { it.expiresAt == null }) null else tokens.mapNotNull { it.expiresAt }.max()
    /** At least one of its tokens loses data or opens it to strangers without a yes. */
    val doesNotAsk: Boolean = tokens.any { it.doesNotAsk }
    /** The row as one token, which says of itself how it stands. */
    private val whole = tokens[0].copy(lastUsedAt = lastUsed, expiresAt = expiresAt, asks = if (doesNotAsk) false else null, role = if (doesNotAsk) null else tokens[0].role)

    fun state(now: Instant = Instant.now()) = whole.state(now)
    fun note(now: Instant = Instant.now()) = whole.note(now)
    fun used(wide: Boolean, now: Instant = Instant.now()) = whole.used(wide, now)

    /** One that was not used yet stands where it was made: a new one is at the top. */
    private val seen: Instant = maxOf(lastUsed ?: Instant.MIN, tokens.maxOf { it.createdAt })

    /** What tells one from the next, a line each: what it may do and where, since when, until when. */
    fun facts(now: Instant = Instant.now(), project: (UUID) -> String?): List<String> {
        val token = tokens[0]
        val first = tokens.minOf { it.createdAt }
        val until = expiresAt?.let { "${if (state(now) == ProjectToken.State.Expired) "Expired" else "Expires"} ${Format.shortDate(it)}" }
        val projects = token.projects?.joinToString(", ") { project(it) ?: "a deleted project" }
        if (isSignIn) return listOfNotNull(
            projects?.let { "Only $it" }, if (tokens.size > 1) "${tokens.size} sign-ins, the first ${Format.ago(first, now)}" else "Signed in ${Format.ago(first, now)}", until,
        )
        val role = token.role.orEmpty()
        val access = (TokenRules.access + TokenRules.unlimited).firstOrNull { it.role == role }?.label ?: role
        return listOf("${token.prefix}…", "$access · ${projects ?: "all projects"}", "Created ${Format.ago(first, now)}", until ?: "Never expires")
    }

    /** Whether it can be told to ask, and whether it does now; null where the installation does not know of it, or it only reads. */
    val asks: Boolean? get() = if (tokens.all { it.asks != null } && tokens.any { it.role != "viewer" }) tokens.all { it.asks == true } else null

    companion object {
        /** Agents and tokens as rows, by when each was last used; those that ended come last. */
        fun all(tokens: List<ProjectToken>, now: Instant = Instant.now()): List<AccountKey> = tokens
            .groupBy { t -> if (t.isSignIn) (listOf(t.called) + t.projects.orEmpty()).joinToString(" ") else t.id.toString() }.values
            .map { same -> same.maxBy { it.createdAt }.let { AccountKey(it.id, it.called, it.isSignIn, Agent.named(it.name), same) } }
            .sortedWith(compareBy<AccountKey> { it.state(now) == ProjectToken.State.Expired }.thenByDescending { it.seen })
    }
}

/** A terminal that waits for an answer (`GET /cli/login-info`). */
@Serializable
data class WaitingTerminal(
    val approved: Boolean = false, val client: String = "", val createdAt: Time, val ip: String = "", val userCode: String, val requestedFromHere: Boolean? = null,
    /** The coding agent it says it runs under, and the project of the folder it was started in. */
    val agent: String? = null, val project: Project? = null,
) {
    @Serializable data class Project(val id: Id, val name: String)

    /** Which terminal asks: the agent in it, when it says so, and its computer. */
    val who: String get() = if (agent.isNullOrEmpty()) client.ifEmpty { "The Servera CLI" } else if (client.isEmpty()) agent else "$agent on $client"
    val address: String get() = if (ip.isEmpty()) "Not known" else requestedFromHere?.let { "$ip, ${if (it) "this" else "another"} network" } ?: ip

    companion object {
        /** The code as the CLI prints it, however it is typed: upper case, a dash after four characters. */
        fun neat(text: String): String {
            val characters = text.uppercase().filter { it in 'A'..'Z' || it in '0'..'9' }.take(8)
            return if (characters.length > 4) "${characters.take(4)}-${characters.drop(4)}" else characters
        }
    }
}

@Serializable private data class TerminalAnswer(val userCode: String, val approve: Boolean, val projectId: Id?)

suspend fun APIClient.waitingTerminal(code: String): WaitingTerminal = get("/cli/login-info", mapOf("code" to code))
/** `project`: a yes is for this one alone. */
suspend fun APIClient.answerTerminal(waiting: WaitingTerminal, approve: Boolean, project: UUID?) =
    send("POST", "/cli/login/approve", TerminalAnswer(waiting.userCode, approve, project.takeIf { approve }))
