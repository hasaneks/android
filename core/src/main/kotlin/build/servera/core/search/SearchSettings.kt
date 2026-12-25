package build.servera.core.search

import build.servera.core.ProjectGroup
import build.servera.core.ProjectPane
import build.servera.core.ProjectPlace
import build.servera.core.ServicePlace
import build.servera.core.SettingsPane

// Every place and setting by its name, and by what else people call it: the dashboard's list
// (web/src/features/search/settings.ts). A name is written as it stands where it leads.

object SearchSettings {
    /** An admin of the workspace, its owner, or whoever signs in with a second step. */
    enum class Needs { Admin, Owner, TwoStep }

    /** Something found by its name or by one of the other words for it. */
    data class Entry(
        val name: String, val words: String = "",
        /** What it is as good as called. */
        val kind: String? = null,
        /** Who has it: everyone, without it. */
        val needs: Needs? = null,
    ) {
        /** Whether what it leads to is there for this person. */
        fun fits(role: String?, twoStep: Boolean = false): Boolean = when (needs) {
            Needs.Owner -> role == "owner"
            Needs.Admin -> role == "owner" || role == "admin"
            Needs.TwoStep -> twoStep
            null -> true
        }
    }

    /** The panes of Settings: the pane itself, then what is set in it. */
    val installation: Map<SettingsPane, List<Entry>> = mapOf(
        SettingsPane.You to listOf(
            Entry("You", "account profile me"),
            Entry("Name and picture", "display name rename avatar photo image"),
            Entry("Email", "mail address"),
            Entry("Password", "change password reset password"),
            Entry("Two-step sign-in", "2fa two factor mfa totp authenticator otp security"),
            Entry("Recovery codes", "two step backup codes", needs = Needs.TwoStep),
            Entry("Where you are signed in", "sessions browsers devices sign out everywhere"),
            Entry("Connect Phone or Mac", "apps ios iphone ipad android mobile pair qr"),
        ),
        SettingsPane.Agents to listOf(
            Entry("Agents and Tokens", "ai mcp claude cursor codex copilot gemini windsurf api key access token personal token cli ci script"),
        ),
        SettingsPane.Notifications to listOf(
            Entry("Notifications", "alerts channel slack discord telegram email webhook notify"),
            Entry("Email server", "smtp mail sender"),
        ),
        SettingsPane.Backups to listOf(
            Entry("Backups", "restore disaster recovery"),
            Entry("Copies elsewhere", "off site offsite copy destination s3 sftp r2 b2 minio object storage encrypted"),
            Entry("Recovery kit", "recovery key encryption disaster"),
            Entry("Servera’s own backup", "control plane database"),
        ),
        SettingsPane.Domains to listOf(
            Entry("Domains", "domain dns address hostname https certificate tls ssl"),
            Entry("Dashboard", "dashboard address panel domain url own domain"),
            Entry("New services", "addresses of new services base domain wildcard generated domain apps"),
            Entry("Cloudflare", "dns tunnel proxy"),
        ),
        SettingsPane.Sources to listOf(
            Entry("Sources", "git repositories images"),
            Entry("GitHub", "github app organization repositories"),
            Entry("Git servers", "gitlab gitea forgejo bitbucket"),
            Entry("Container registries", "docker hub ghcr registry private images credentials"),
        ),
        SettingsPane.Extensions to listOf(
            Entry("Extensions", "plugins addons add-ons integrations apps errors"),
        ),
        SettingsPane.People to listOf(
            Entry("People", "users workspace", "team"),
            Entry("Members", "team users roles owner admin viewer remove leave"),
            Entry("Invite People", "invitations add member", needs = Needs.Admin),
            Entry("Workspace", "name and picture rename logo icon", needs = Needs.Admin),
            Entry("Delete Workspace…", "remove workspace", needs = Needs.Owner),
        ),
        SettingsPane.Administrators to listOf(
            Entry("Administrators", "admins superuser root installation servers"),
            Entry("Add Administrator…", "make admin promote"),
        ),
        SettingsPane.SignIn to listOf(
            Entry("Sign-In", "login authentication security"),
            Entry("Add Provider", "identity providers sso single sign on oidc saml openid google okta entra azure microsoft keycloak"),
            Entry("Passwords", "disable passwords sso only"),
            Entry("SCIM", "provisioning directory sync groups"),
        ),
        SettingsPane.Activity to listOf(
            Entry("Activity Log", "audit log history"),
        ),
        SettingsPane.Updates to listOf(
            Entry("Updates", "upgrade version release notes changelog about"),
            Entry("Update automatically", "auto update automatic upgrades window"),
        ),
    )

    data class ProjectEntries(val pane: ProjectPane, val group: ProjectGroup?, val entries: List<Entry>)

    /** What is set in a project's Settings: in a pane, or in a group of General. */
    val project: List<ProjectEntries> = listOf(
        ProjectEntries(ProjectPane.General, null, listOf(
            Entry("Project name", "rename project", "name", needs = Needs.Admin),
            Entry("Project icon", "logo picture image", needs = Needs.Admin),
            Entry("Move to workspace", "transfer project", needs = Needs.Admin),
            Entry("Delete Project…", "remove project danger", "delete", needs = Needs.Admin),
        )),
        ProjectEntries(ProjectPane.Variables, null, listOf(
            Entry("Shared Variables", "env environment variables secrets config"),
        )),
        ProjectEntries(ProjectPane.General, ProjectGroup.Environments, listOf(
            Entry("Environments", "staging production rename delete environment"),
            Entry("Pull request previews", "pr preview environments branches"),
            Entry("Build logs on GitHub", "checks pull request public details"),
        )),
        ProjectEntries(ProjectPane.General, ProjectGroup.Tokens, listOf(
            Entry("Tokens", "project access api ci"),
        )),
        ProjectEntries(ProjectPane.General, ProjectGroup.Webhooks, listOf(
            Entry("Webhooks", "events callback http slack discord notify"),
        )),
    )

    val projectPlaces: Map<ProjectPlace, Entry> = mapOf(
        ProjectPlace.Services to Entry("Services", "map canvas"),
        ProjectPlace.Logs to Entry("Logs", "output errors stdout"),
        ProjectPlace.Health to Entry("Health", "metrics observability monitoring usage cpu memory requests traffic latency errors"),
        ProjectPlace.Settings to Entry("Settings", "project preferences configuration"),
    )

    /** What a service is, as far as its places and settings go. */
    data class Kind(
        val kind: String, val template: String = "",
        /** repo, image, code, or nothing yet. */
        val source: String = "",
        val standby: Boolean = false,
        /** It runs on a schedule. */
        val cron: Boolean = false,
        /** A function that keeps running, asked or not. */
        val worker: Boolean = false,
        /** A function that only runs while it is asked. */
        val serverless: Boolean = false,
        /** Two versions of it never run side by side. */
        val volume: Boolean = false,
        /** There is a build server it can be built on, or it is set to use one. */
        val buildServer: Boolean = false,
    )

    /** `section`: the part of its settings it is in, and `row`, its own row there. */
    class ServiceEntry(val section: String, name: String, words: String, val row: String? = null, val fits: (Kind) -> Boolean) {
        val entry = Entry(name, words)
    }

    private fun app(s: Kind) = s.kind != "database" && s.kind != "bucket"
    private fun running(s: Kind) = s.kind != "bucket"
    private fun database(s: Kind) = s.kind == "database" && !s.standby
    private fun bucket(s: Kind) = s.kind == "bucket"
    /** A function starts its code itself, and a request has none. */
    private fun started(s: Kind) = app(s) && s.source != "code" && s.source != "http"
    private fun lasting(s: Kind) = !s.cron && !s.serverless
    private fun from(source: String): (Kind) -> Boolean = { app(it) && it.source == source }
    private fun engine(vararg of: String): (Kind) -> Boolean = { database(it) && it.template in of }

    val service: List<ServiceEntry> = listOf(
        ServiceEntry("general", "Name", "rename service", row = "name", fits = { true }),
        ServiceEntry("general", "Icon", "logo picture image", row = "icon", fits = ::app),
        ServiceEntry("general", "Browser access (CORS)", "cross origin upload signed links", fits = ::bucket),
        ServiceEntry("general", "Keys", "access key secret credentials reset rotate s3", fits = ::bucket),
        ServiceEntry("source", "Repository", "source git github gitlab repo code connect disconnect", row = "source.repo", fits = from("repo")),
        ServiceEntry("source", "Image", "source docker container tag digest registry private", row = "source.image", fits = from("image")),
        ServiceEntry("database", "Image", "docker container tag digest", row = "source.image", fits = ::database),
        ServiceEntry("source", "Source", "repository image connect", row = "source", fits = from("")),
        ServiceEntry("source", "Branch", "git", row = "source.branch", fits = from("repo")),
        ServiceEntry("source", "Deploy on push", "auto deploy automatic deploys git", row = "source.autoDeploy", fits = from("repo")),
        ServiceEntry("source", "Wait for checks", "wait for ci checks github actions tests", row = "source.waitForCI", fits = from("repo")),
        ServiceEntry("source", "Root directory", "monorepo folder path subdirectory", row = "source.rootDir", fits = from("repo")),
        ServiceEntry("source", "Watch paths", "monorepo ignore glob patterns trigger", row = "source.watchPaths", fits = from("repo")),
        ServiceEntry("source", "Builder", "dockerfile railpack nixpacks buildpack static site", row = "build.builder", fits = from("repo")),
        ServiceEntry("source", "Dockerfile path", "docker build file", row = "build.builder", fits = from("repo")),
        ServiceEntry("source", "Build command", "npm run build compile", row = "build.builder", fits = from("repo")),
        ServiceEntry("source", "Directory to serve", "static site public dist spa single page app index static directory", row = "build.builder", fits = from("repo")),
        ServiceEntry("source", "Build on a build server", "builder build node remote builds elsewhere", row = "build.buildServer", fits = { from("repo")(it) && it.buildServer }),
        ServiceEntry("source", "Runtime", "bun node python deno go php version", row = "source.runtimeVersion", fits = from("code")),
        ServiceEntry("source", "Runs", "on request schedule worker mode", row = "source.mode", fits = from("code")),
        ServiceEntry("source", "URL", "http request address call ping webhook endpoint", row = "source.request.url", fits = from("http")),
        ServiceEntry("source", "Method", "http request get post put patch delete", row = "source.request.method", fits = from("http")),
        ServiceEntry("source", "Headers", "http request authorization token", row = "source.request.headers", fits = from("http")),
        ServiceEntry("source", "Body", "http request payload data json", row = "source.request.body", fits = from("http")),
        ServiceEntry("source", "Retries", "http request try again attempts", row = "source.request.retries", fits = from("http")),
        ServiceEntry("source", "Timeout", "http request seconds", row = "source.request.timeoutSeconds", fits = from("http")),
        ServiceEntry("source", "Update automatically", "auto update newest image maintenance window patch", row = "source.autoUpdate", fits = from("image")),
        ServiceEntry("database", "Update automatically", "auto update newest image maintenance window patch", row = "source.autoUpdate", fits = ::database),
        ServiceEntry("networking", "Domains", "public network custom domain address url hostname https tls ssl certificate dns protect team only rate limit cloudflare proxy expose publish", fits = ::app),
        ServiceEntry("networking", "Port", "listen http target port expose", row = "networking.port", fits = ::app),
        ServiceEntry("networking", "TCP Proxy", "public port external connect from outside expose", fits = ::app),
        ServiceEntry("networking", "Public access", "tcp proxy public port external connect from outside internet tls expose publish", row = "public", fits = ::database),
        ServiceEntry("networking", "Private address", "private network internal hostname private dns", row = "private", fits = ::running),
        ServiceEntry("deploy", "Start command", "run cmd entrypoint", row = "deploy.startCommand", fits = { started(it) || database(it) }),
        ServiceEntry("deploy", "Pre-deploy command", "migrate migrations release before deploy", row = "deploy.preDeployCommand", fits = ::started),
        ServiceEntry("deploy", "Health check", "healthcheck ready liveness probe zero downtime timeout path", row = "deploy.healthcheckPath", fits = { app(it) && !it.cron }),
        ServiceEntry("deploy", "Check pages before going live", "first visitor smoke test held back broken page leaked secret key", row = "deploy.pageCheck", fits = { started(it) && !it.cron && !it.volume }),
        ServiceEntry("deploy", "Cron schedule", "cron job periodic timer every hour", row = "deploy.cronSchedule", fits = ::app),
        ServiceEntry("deploy", "Restart policy", "crash always on failure retries", row = "deploy.restartPolicy", fits = { (app(it) || database(it)) && lasting(it) }),
        ServiceEntry("deploy", "Working directory", "workdir cwd", row = "deploy.workingDir", fits = ::started),
        ServiceEntry("deploy", "User", "uid gid run as group", row = "deploy.user", fits = ::started),
        ServiceEntry("deploy", "Shared memory", "shm chrome chromium playwright puppeteer", row = "deploy.shmSizeMB", fits = { app(it) && it.source != "http" }),
        ServiceEntry("deploy", "Overlap", "zero downtime teardown", row = "deploy.overlapSeconds", fits = { app(it) && !it.cron }),
        ServiceEntry("deploy", "Draining", "graceful shutdown sigterm teardown", row = "deploy.drainSeconds", fits = { app(it) && !it.cron }),
        ServiceEntry("scale", "Server", "move to another server node host machine", row = "server", fits = ::running),
        ServiceEntry("scale", "Scale to zero", "serverless sleep idle cold start concurrency instances", row = "deploy.scale", fits = { it.source == "code" && !it.cron && !it.worker }),
        ServiceEntry("scale", "Replicas", "scale instances horizontal scaling", row = "deploy.replicas", fits = { app(it) && lasting(it) }),
        ServiceEntry("scale", "Memory limit", "ram resource limits scale oom gb mb", row = "deploy.resources.memoryMB", fits = ::running),
        ServiceEntry("scale", "CPU limit", "vcpu cores processor resource limits scale", row = "deploy.resources.cpus", fits = ::running),
        ServiceEntry("scale", "Volume", "disk persistent storage data mount attach", row = "volume", fits = ::running),
        ServiceEntry("database", "Password", "reset password rotate credentials", row = "password", fits = ::database),
        ServiceEntry("database", "Version", "upgrade major version", row = "version", fits = engine("postgres", "redis", "valkey", "mysql", "mariadb", "mongo")),
        ServiceEntry("database", "Standby", "high availability ha replica failover takeover", row = "standby", fits = { it.kind == "database" && it.template == "postgres" }),
        ServiceEntry("database", "Connection pooling", "pgbouncer pooler pool max connections", row = "pooling", fits = engine("postgres")),
        ServiceEntry("database", "Extensions", "pgvector vector postgis timescaledb pg_cron", row = "extensions", fits = engine("postgres")),
        // The section has a place of its own, Backups.
        ServiceEntry("backups", "Back up", "backup schedule automatic backups daily hourly", fits = ::database),
        ServiceEntry("backups", "Keep for", "keep backups for retention days", fits = ::database),
        ServiceEntry("backups", "Point-in-time recovery", "pitr wal archive restore", fits = engine("postgres")),
        ServiceEntry("backups", "Test a restore", "drill verify check backups", fits = ::database),
        ServiceEntry("alerts", "Alerts", "monitor threshold notify", fits = ::running),
    )

    /** What else the places of a service or a volume are called. */
    val places: Map<ServicePlace, String> = mapOf(
        ServicePlace.Overview to "metrics status usage cpu memory requests address",
        ServicePlace.Code to "files editor function source",
        ServicePlace.Data to "tables rows query sql browse keys collections",
        ServicePlace.Deployments to "history builds releases rollback roll back previous version",
        ServicePlace.Backups to "restore point in time recovery pitr snapshot dump",
        ServicePlace.Logs to "output errors stdout stderr tail",
        ServicePlace.Variables to "env environment variables secrets config",
        ServicePlace.Settings to "service configuration options",
    )

    /** The first place of these shows other things than that of an app. */
    val first: Map<String, String> = mapOf(
        "database" to "metrics status usage cpu memory address connect connection string url credentials username user login host",
        "bucket" to "endpoint region access key secret credentials connect connection s3 url objects files size",
        "volume" to "overview size space full disk",
    )
    /** What a place is as good as called. */
    val called: Map<ServicePlace, String> = mapOf(ServicePlace.Variables to "env", ServicePlace.Backups to "restore")

    /** A volume's settings, all in its last place. */
    val volume: List<Entry> = listOf(Entry("Mounted at", "mount path folder directory attach"), Entry("Server", "move to another server node machine"))
    /** And in its Backups, which a volume of a database does not have. */
    val volumeBackups: List<Entry> = listOf(
        Entry("Back up", "backup schedule automatic backups daily hourly"),
        Entry("Keep for", "keep backups for retention days"),
        Entry("While copying", "pause while copying stop service during backup consistent"),
    )
}
