package build.servera.core.settings

import build.servera.core.Format
import build.servera.core.Id
import build.servera.core.JSONValue
import build.servera.core.Time
import build.servera.core.service.upper
import kotlinx.serialization.Serializable
import java.util.UUID

/** Who did what to what, and when (ADR 0054). */
@Serializable data class ActivityPage(val entries: List<LogEntry> = emptyList(), val actors: List<LogActor>? = null, val next: String? = null)

@Serializable
data class LogActor(
    val id: Id? = null, val kind: String = "", val name: String? = null, val email: String? = null, val avatar: String? = null,
    /** The token's or the device's name, when one of them did it. */
    val token: String? = null,
    /** The agent that said its name while it used the token. */
    val agent: String? = null,
) {
    /** What the marks and the names in the list tell apart. */
    val whose: String get() = if (kind == "token") "token ${token.orEmpty()}" else id?.toString() ?: kind
    val person: String get() = listOfNotNull(name, email).firstOrNull { it.isNotEmpty() } ?: "Someone"
}

@Serializable
data class LogEntry(
    val id: Id, val at: Time, val actor: LogActor, val action: String, val targetKind: String = "", val targetId: String? = null, val targetName: String? = null, val project: String? = null,
    /** Whom it was done to. */
    val person: String? = null,
    val data: JSONValue? = null,
) {
    /** A person, an agent or a script by the name of its token, or Servera itself. */
    val who: String get() = if (actor.kind == "system") "Servera" else if (actor.kind != "token") actor.person else actor.token?.ifEmpty { null } ?: "${actor.person}’s token"
    /** Where it was, when its sentence does not say. */
    val inProject: String get() = if (project.isNullOrEmpty() || targetKind == "project" || targetKind == "approval") "" else " in $project"
}

/** What the log can be narrowed to: the first parts of the actions behind a word. `installation`: only its administrator sees those. */
data class LogKind(val id: String, val label: String, val actions: String, val installation: Boolean = false) {
    companion object {
        val all = listOf(
            LogKind("deployments", "Deployments", "deployment,changes,cron"),
            LogKind("services", "Services", "service,compose,stack"),
            LogKind("variables", "Variables", "variables,shared_variables"),
            LogKind("domains", "Domains and ports", "domain,tcp_proxy"),
            LogKind("data", "Databases and backups", "database,backup,bucket,volume"),
            LogKind("projects", "Projects", "project,environment,dashboard,preview,previews,migration"),
            LogKind("alerts", "Alerts and webhooks", "monitor,webhook"),
            LogKind("people", "People", "workspace"),
            LogKind("signins", "Sign-ins and accounts", "auth,user,device,scim,setup", true),
            LogKind("tokens", "Agents and tokens", "token,approval"),
            LogKind("servers", "Servers", "node", true),
            LogKind("settings", "Settings and updates", "settings,system,installation,control_plane,notification_channel,signin,git,github,registry,extension"),
        )
    }
}

/** The values an entry recorded, read without minding what is there. */
private class Recorded(data: JSONValue?) {
    val values = data?.obj.orEmpty()

    fun text(key: String): String = values[key]?.string.orEmpty()
    fun texts(key: String): List<String> = values[key]?.array.orEmpty().mapNotNull { it.string }
    fun number(key: String): Int = values[key]?.int ?: 0
    fun on(key: String): Boolean = when (val v = values[key]) {
        null, JSONValue.Null -> false
        is JSONValue.Bool -> v.value
        is JSONValue.Num -> v.value != 0.0
        is JSONValue.Str -> v.value.isNotEmpty()
        else -> true
    }
    fun has(key: String): Boolean = values[key]?.isNull == false
}

/** The activity log's entries as sentences: "created the service api", "restarted worker" (lib/auditLog.ts). */
object LogWords {
    /**
     * What was done, as it reads after who did it. "{t}" is the name of what it was done to; "{service}" is
     * that after the word, or "a service" when the log has no name for it.
     */
    private val says = mapOf(
        "deployment.create" to "deployed {t}",
        "deployment.push" to "deployed {t} after a push",
        "deployment.upload" to "deployed {t} from a directory",
        "deployment.redeploy" to "redeployed {t}",
        "deployment.rollback" to "put back an older deployment of {t}",
        "deployment.restart" to "restarted {t}",
        "deployment.cancel" to "cancelled a deployment of {t}",
        "cron.run" to "started a run of {t}",
        "cron.stop" to "stopped a run of {t}",
        "service.create" to "created {service}",
        "service.restore" to "put back {service}",
        "service.purge" to "deleted {service} for good",
        "service.config.update" to "changed the settings of {t}",
        "service.changes.discard" to "discarded the changes to {t}",
        "domain.create" to "added {domain}",
        "domain.delete" to "removed {domain}",
        "domain.keep" to "kept {t} open to everyone",
        "domain.cloudflare.apply" to "set up {t} at Cloudflare",
        "domain.cloudflare.revert" to "put back the Cloudflare records of {t}",
        "volume.delete" to "deleted {volume}",
        "volume.restore" to "put back {volume}",
        "volume.purge" to "deleted {volume} for good",
        "backup.create" to "backed up {t}",
        "backup.base.create" to "made a base backup of {t}",
        "backup.restore" to "restored a backup",
        "backup.download" to "downloaded a backup of {t}",
        "backup.delete" to "deleted a backup of {t}",
        "backup.drill" to "tested a restore of {t}",
        "bucket.cors" to "changed the CORS rules of {t}",
        "bucket.credentials.reset" to "made new keys for {t}",
        "bucket.mirror" to "copied {t} elsewhere",
        "bucket.restore" to "restored {t}",
        "database.import" to "imported data into {t}",
        "database.password_rotate" to "gave {t} a new password",
        "database.query.write" to "ran a query that changes {t}",
        "database.key.create" to "added a key to {t}",
        "database.key.set" to "changed a key in {t}",
        "database.key.delete" to "deleted a key from {t}",
        "database.key.expire" to "changed when a key of {t} expires",
        "database.reopen" to "opened the lost tables of {t} again",
        "database.bring_back" to "brought the lost tables back into {t}",
        "database.loss_dismissed" to "said that the lost tables of {t} were meant to go",
        "database.rebuild.finish" to "finished the rebuild of {t}",
        "database.rebuild.rollback" to "put {t} back to before its rebuild",
        "database.standby.add" to "added a standby to {t}",
        "database.standby.remove" to "removed the standby of {t}",
        "database.standby.promote" to "made the standby of {t} take over",
        "database.takeover.on" to "turned on automatic takeover for {t}",
        "database.takeover.off" to "turned off automatic takeover for {t}",
        "project.create" to "created {project}",
        "project.delete" to "deleted {project}",
        "project.restore" to "put back {project}",
        "project.purge" to "deleted {project} for good",
        "project.arrange" to "arranged the map of {t}",
        "project.logo" to "changed the picture of {t}",
        "project.logo.delete" to "removed the picture of {t}",
        "project.move" to "moved {t} to another workspace",
        "project.import.railway" to "imported {t} from Railway",
        "project.import.dokploy" to "imported {t} from Dokploy",
        "environment.create" to "created {environment}",
        "environment.rename" to "renamed an environment to {t}",
        "environment.delete" to "deleted {environment}",
        "environment.restore" to "put back {environment}",
        "environment.purge" to "deleted {environment} for good",
        "environment.sync" to "copied another environment into {t}",
        "dashboard.update" to "changed the charts of {t}",
        "previews.update" to "changed the previews of {t}",
        "previews.seed" to "changed the data that previews of {t} start with",
        "migration.copy" to "copied data into {t}",
        "migration.cutover.start" to "started switching {t} over",
        "migration.cutover.done" to "switched {t} over",
        "migration.cutover.fail" to "could not switch {t} over",
        "migration.cutover.cancel" to "cancelled switching {t} over",
        "migration.move-back" to "moved {t} back",
        "migration.finish" to "finished moving {t} here",
        "migration.token.forget" to "removed the Railway token of {t}",
        "monitor.create" to "added {alert}",
        "monitor.update" to "changed {alert}",
        "monitor.delete" to "removed {alert}",
        "webhook.update" to "changed a webhook",
        "webhook.delete" to "removed a webhook",
        "workspace.create" to "created {workspace}",
        "workspace.delete" to "deleted {workspace}",
        "workspace.logo" to "changed the workspace’s picture",
        "workspace.logo.delete" to "removed the workspace’s picture",
        "workspace.github" to "changed the GitHub accounts of the workspace",
        "workspace.invite.accept" to "joined the workspace",
        "workspace.invite.decline" to "declined an invitation",
        "auth.two_step.enable" to "turned on two-step sign-in",
        "auth.two_step.disable" to "turned off two-step sign-in",
        "auth.recovery_codes.renew" to "made new recovery codes",
        "auth.password.change" to "changed their password",
        "auth.session.end" to "signed out a browser",
        "auth.device.confirm" to "confirmed their password in the app",
        "setup.complete" to "set up this installation",
        "user.avatar" to "changed their picture",
        "user.avatar.delete" to "removed their picture",
        "device.pairing" to "made a code to connect an app",
        "device.notifications" to "changed their notifications in the app",
        "token.revoke" to "revoked {token}",
        "node.create" to "added {server}",
        "node.delete" to "removed {server}",
        "node.drain" to "moved the services of {t} to other servers",
        "node.token.rotate" to "made a new join command for {t}",
        "notification_channel.update" to "changed where notifications go",
        "notification_channel.delete" to "removed a notification channel",
        "settings.smtp" to "changed the email server",
        "settings.smtp.delete" to "removed the email server",
        "settings.backup_target.update" to "changed where backups are copied",
        "settings.backup_target.delete" to "stopped copying backups elsewhere",
        "settings.offsite_notice" to "dismissed the reminder to copy backups elsewhere",
        "settings.recovery_key.reveal" to "looked at the recovery key",
        "settings.recovery_kit.saved" to "saved the recovery kit",
        "settings.cloudflare.save" to "connected Cloudflare",
        "settings.cloudflare.delete" to "disconnected Cloudflare",
        "control_plane.backup" to "backed up Servera itself",
        "system.image_gc" to "cleaned up unused images",
        "system.volume_gc" to "cleaned up unused volumes",
        "installation.domains.cancel" to "gave up moving this installation",
        "installation.domains.move_back" to "moved this installation back",
        "github.app.manifest" to "started setting up the GitHub App",
        "github.app.create" to "connected the GitHub App",
        "github.app.disconnect" to "disconnected the GitHub App",
        "extension.development" to "connected the extension {t} in development",
        "extension.change" to "changed the extension {t}",
        "extension.leave" to "asked the extension {t} to clean up and leave",
        "extension.remove" to "removed the extension {t}",
        "extension.restore" to "put back the extension {t}",
        "extension.purge" to "deleted the extension {t} for good",
    )

    /** What depends on what the entry recorded; null: the table above has it. */
    private fun says(e: LogEntry): String? {
        val d = Recorded(e.data)
        val services = Format.plural(d.number("services"), "service")
        val role = d.text("role").let { if (it == "owner" || it == "admin") "an $it" else "a $it" }
        val pull = "pull request #${d.number("number")}"
        val person = e.person?.ifEmpty { null }
        fun text(key: String, other: String) = d.text(key).ifEmpty { other }
        fun after(word: String, name: String) = if (name.isEmpty()) "" else "$word$name"
        val git = when (d.text("kind")) { "gitlab" -> "GitLab"; "gitea" -> "Gitea"; else -> "a Git server" }
        return when (e.action) {
            "changes.deploy" -> "deployed the changes of $services in {t}"
            "service.update" -> "renamed a service to ${text("name", "{t}")}"
            "service.delete" -> if (d.text("with").isEmpty()) "deleted {service}" else "deleted {service} with ${d.text("with")}"
            "service.image_update" -> "updated {t} to ${text("image", "a newer image")}"
            "service.public_variable" -> "said that ${text("name", "a variable")} of {t} ${if (d.on("public")) "is meant to be public" else "is a secret again"}"
            "service.exec" -> d.texts("cmd").joinToString(" ").let { if (d.text("mode") == "db") "opened the database shell of {t}" else if (it.isEmpty()) "opened a shell in {t}" else "ran ${if (it.length > 48) "${it.take(47)}…" else it} in {t}" }
            "service.invoke" -> "sent ${d.text("method")} ${d.text("path")} to {t}"
            "service.move" -> "moved {t} to ${text("node", "another server")}"
            "compose.import" -> "added $services from a Compose file"
            "stack.create" -> "added the template ${d.text("stack")}"
            "variables.update" -> variables(d)
            "shared_variables.update" -> variables(d, "shared ")
            "domain.protect" -> if (d.on("protected")) "put {t} behind a sign-in" else "opened {t} to everyone"
            "domain.rate_limit" -> if (d.on("rateLimit")) "limited the requests to {t}" else "lifted the request limit of {t}"
            "domain.cloudflare.proxy" -> "turned ${if (d.on("proxied")) "on" else "off"} Cloudflare’s proxy for {t}"
            "tcp_proxy.create" -> "opened port ${d.number("publicPort")} to the internet"
            "tcp_proxy.update" -> if (d.on("requireTls")) "made a public port require TLS" else "let a public port go without TLS"
            "tcp_proxy.delete" -> "closed port ${d.number("publicPort")}"
            "volume.create" -> if (d.text("mountPath").isEmpty()) "added a volume" else "added a volume at ${d.text("mountPath")}"
            "database.action" -> if (d.text("action") == "vacuum") "vacuumed ${if (d.text("table").isEmpty()) "{t}" else "${d.text("table")} in {t}"}" else databaseActions[d.text("action").substringBefore(':')] ?: "changed {t}"
            "database.extension" -> if (d.on("install")) "installed ${d.text("name")} in {t}" else "removed ${d.text("name")} from {t}"
            "database.pitr" -> "restored {t} to how it was on ${Version.date(d.text("targetTime"))?.let(Format::dayTime) ?: "another day"}"
            "database.tables_gone" -> d.text("title").let { if (it.isEmpty()) "noticed that tables disappeared from {t}" else "noticed that ${if (it.startsWith("The ")) "the ${it.drop(4)}" else it}" }
            "database.pooling" -> "turned ${if (d.on("enabled")) "on" else "off"} connection pooling for {t}"
            "database.rows.change" -> "changed ${Format.plural(d.number("changes"), "row")} of ${d.text("table")} in {t}"
            "database.document.insert" -> "added a document to ${d.text("collection")} in {t}"
            "database.document.replace" -> "changed a document of ${d.text("collection")} in {t}"
            "database.document.delete" -> "deleted a document of ${d.text("collection")} in {t}"
            "database.rebuild" -> "started rebuilding {t} on ${d.text("to")}"
            "database.update_image" -> "updated {t} to ${d.text("image")}"
            "project.update" -> if (!d.has("name")) "changed the description of {t}" else if (!d.has("description")) "renamed a project to ${d.text("name")}" else "changed {project}"
            "project.github_build_logs" -> if (d.on("on")) "let GitHub show the build logs of {t}" else "took the build logs of {t} off GitHub"
            "preview.create" -> "made a preview of $pull"
            "preview.approve" -> "ran the fork's $pull"
            "preview.delete" -> "removed the preview of $pull"
            "preview.seed" -> if (d.text("state") == "failed") "could not fill a preview with data" else "filled a preview with data"
            "webhook.create" -> if (d.text("url").isEmpty()) "added a webhook" else "added a webhook to ${d.text("url")}"
            "workspace.rename" -> "renamed the workspace to ${d.text("name")}"
            "workspace.invite" -> "invited ${d.text("email")} as $role"
            "workspace.invite.revoke" -> person?.let { "withdrew the invitation of $it" } ?: "withdrew an invitation"
            "workspace.member.role" -> "made ${person ?: "a former member"} $role"
            "workspace.member.remove" -> if (d.text("user").lowercase() == e.actor.id?.toString().orEmpty()) "left the workspace" else "removed ${person ?: "a member"}"
            "template.save" -> "saved the project as the template ${text("name", "of an unknown name")}"
            "template.use" -> "added the template ${text("name", "of an unknown name")}"
            "template.delete" -> "deleted the template ${text("name", "of an unknown name")}"
            "auth.email.change" -> "changed their email address from ${d.text("from")} to ${d.text("to")}"
            "registry.create" -> "added the registry ${d.text("registry")}"
            "registry.update" -> "changed the registry ${d.text("registry")}"
            "registry.delete" -> "removed the registry ${d.text("registry")}"
            "auth.login" -> if (d.text("provider").isNotEmpty()) "signed in with ${d.text("provider")}" else if (d.text("passkey").isNotEmpty()) "signed in with a passkey" else "signed in"
            "auth.passkey.add" -> "added the passkey ${d.text("passkey")}"
            "auth.passkey.rename" -> "renamed the passkey ${d.text("was")} to ${d.text("passkey")}"
            "auth.passkey.remove" -> "removed the passkey ${d.text("passkey")}"
            "auth.passkey.refused" -> "was not let in with the passkey ${d.text("passkey")}, which may have been copied"
            "auth.two_step.reset" -> "turned off two-step sign-in for ${person ?: "someone"}"
            "auth.password.reset" -> "gave ${person ?: "someone"} a new password"
            "auth.sso.connect" -> "connected ${d.text("provider")} to their account"
            "auth.sso.refused" -> "turned away ${text("email", "someone")}, who came with ${d.text("provider")}"
            "scim.user.provision" -> "added ${d.text("email")}, who came with ${d.text("provider")}"
            "scim.user.activate" -> "let ${person ?: "someone"} in again, as ${d.text("provider")} said"
            "scim.user.deactivate" -> "shut ${person ?: "someone"} out, as ${d.text("provider")} said"
            "device.pair" -> "connected the app on ${d.text("name")}"
            "device.revoke" -> if (d.text("name").isEmpty()) "signed out an app" else "signed out the app on ${d.text("name")}"
            "token.create" -> if (d.text("via").startsWith("cli-login")) "signed in ${d.text("name")}" else "created {token}"
            "token.update" -> if (d.on("asks")) "made {token} ask first" else "let {token} go ahead without asking"
            "approval.ask" -> "asked to ${d.text("what")}"
            "approval.allow" -> "allowed ${d.text("asker")} to ${d.text("what")}"
            "approval.refuse" -> "did not allow ${d.text("asker")} to ${d.text("what")}"
            "approval.revoke" -> "took back the yes for ${d.text("asker")} to ${d.text("what")}"
            "approval.expire" -> "did not allow ${d.text("asker")} to ${d.text("what")}, because nobody answered"
            "node.update" -> when {
                d.values["schedulable"]?.bool == false -> "closed {t} to new services"
                // One that takes new services again is no build server any more: that needs no words of its own.
                d.values["schedulable"]?.bool == true || d.values["buildServer"]?.bool == null -> "opened {t} to new services"
                d.on("buildServer") -> "made {t} a build server"
                else -> "made {t} an ordinary server"
            }
            "extension.variables" -> if (d.on("removed")) "took ${d.text("key")} of ${d.text("extension")} out of {t}" else "gave {t} ${d.text("key")} for ${d.text("extension")}"
            "extension.press" -> "pressed ${d.text("button")}${after(" on ", d.text("row"))} in {t}"
            "extension.install" -> "installed the extension {t}${after(" ", d.text("version"))}"
            "extension.update" -> "updated the extension {t}${after(" to ", d.text("version"))}"
            "extension.back" -> "went back to ${text("version", "the version before")} of the extension {t}"
            "extension.server.add" -> "added the build server ${d.text("server")} for {t}"
            "extension.server.remove" -> "removed the build server ${d.text("server")} of {t}"
            "notification_channel.create" -> "turned on notifications by ${d.text("kind").let { if (it == "email" || it == "webhook") it else upper(it) }}"
            "system.upgrade" -> "updated Servera to ${d.text("to")}"
            "system.upgrade_nodes" -> "updated the servers to ${d.text("to")}"
            "system.auto_upgrade" -> if (d.on("on")) "let Servera update itself" else "stopped Servera from updating itself"
            "installation.domains.stage" -> "prepared a move to ${d.text("panel")}"
            "installation.domains.move" -> "moved this installation to ${d.text("panel")}"
            "installation.domains.retire" -> "let go of ${d.text("panel")}"
            "git.connection.create" -> "connected $git"
            "git.connection.token" -> "replaced the token of $git"
            "git.connection.delete" -> "disconnected $git"
            "github.account.approve" -> "let ${d.text("account")} use the GitHub App"
            "signin.administrator.add" -> "made ${person ?: "someone"} an administrator of the installation"
            "signin.administrator.remove" ->
                if (e.targetId != null && e.targetId.equals("${e.actor.id}", ignoreCase = true)) "stopped being an administrator of the installation" else "removed ${person ?: "someone"} as an administrator of the installation"
            "signin.policy" -> if (d.on("providersOnly")) "left passwords to administrators" else "let everyone use a password"
            "signin.provider.save" -> if (d.on("new")) "added ${d.text("name")} for signing in" else "changed how people sign in with ${d.text("name")}"
            "signin.provider.delete" -> if (d.text("name").isEmpty()) "removed a way to sign in" else "removed ${d.text("name")} from signing in"
            "signin.scim.token" -> "made a SCIM token for ${d.text("provider")}"
            "signin.scim.token.delete" -> if (d.text("provider").isEmpty()) "turned off SCIM" else "turned off SCIM for ${d.text("provider")}"
            else -> null
        }
    }

    private val databaseActions = mapOf(
        "enable-statements" to "turned on query statistics for {t}", "reset-statements" to "reset the query statistics of {t}",
        "enable-binlog" to "turned on the binary log of {t}", "cancel" to "stopped a query in {t}",
    )

    /** One variable by its name, several by how many. */
    private fun variables(d: Recorded, kind: String = ""): String {
        val set = d.texts("set")
        val removed = d.texts("remove")
        val all = set + removed + d.texts("seal").filter { it !in set }
        if (all.isEmpty()) return "changed the ${kind}variables of {t}"
        if (all.size > 1) return "changed ${Format.plural(all.size, "${kind}variable")} of {t}"
        return "${if (set.isNotEmpty()) "set" else if (removed.isNotEmpty()) "removed" else "sealed"} the ${kind}variable ${all[0]} of {t}"
    }

    /** What stands in for a name the log does not know (any more), by what the entry was about. */
    private val nameless = mapOf(
        "deployment" to "a deleted service", "service" to "a deleted service", "project" to "a deleted project", "environment" to "a deleted environment", "node" to "a removed server",
    )
    private val slot = Regex("""\{(\w+)\}""")

    /** "created the service api": what an entry says after who did it. */
    fun sentence(e: LogEntry): String {
        val name = e.targetName?.ifEmpty { null }
        return (says(e) ?: says[e.action] ?: byRule(e.action)).replace(slot) { found ->
            val word = found.groupValues[1]
            if (word == "t") name ?: nameless[e.targetKind] ?: "something" else name?.let { "the $word $it" } ?: "${if (word[0] in "aeiou") "an" else "a"} $word"
        }
    }

    /** An entry where everyone knows who it was: "Changed the password". */
    fun alone(e: LogEntry): String = upper(sentence(e).replaceFirst(" their ", " the "))

    private val verbs = mapOf("create" to "created", "add" to "added", "update" to "changed", "delete" to "deleted", "remove" to "removed", "restore" to "put back")

    /** An action this app has no words for yet: "widget.create" is "created the widget". */
    private fun byRule(action: String): String {
        val parts = action.replace("_", " ").split(".").filter { it.isNotEmpty() }
        val last = parts.lastOrNull().orEmpty()
        val thing = parts.dropLast(1).joinToString(" ")
        return verbs[last]?.let { "$it the $thing {t}" } ?: "did $thing $last on {t}"
    }

    private val labels = mapOf(
        "ip" to "IP address", "twoStep" to "Second step", "cmd" to "Command", "set" to "Set", "remove" to "Removed", "seal" to "Sealed", "url" to "Address", "baseUrl" to "Address",
        "sha" to "Commit", "expiresInDays" to "Expires", "targetTime" to "Restored to", "bytes" to "Size", "with" to "Together with", "requireTls" to "Requires TLS", "asks" to "Asks first",
    )
    private val values = mapOf(
        "twoStep app" to "A code from their app", "twoStep recovery-code" to "A recovery code", "via cli-login" to "The dashboard",
        "via cli-login-phone" to "A connected phone", "via webhook" to "A webhook", "via server" to "The server’s own command",
    )
    /** Yes or no of these is what the sentence says. */
    private val said = setOf(
        "approval.ask asker", "approval.ask token", "token.update asks", "automatic", "buildServer", "dismissed", "install", "new", "on", "protected", "providersOnly", "proxied", "schedulable",
    )

    data class Details(val facts: List<Pair<String, String>>, val more: String?)

    /**
     * What else an entry recorded: a line for each fact its sentence does not say, and what is no line (a
     * service's settings) as it is stored.
     */
    fun details(e: LogEntry): Details {
        val sentence = sentence(e)
        val facts = mutableListOf<Pair<String, String>>()
        val more = linkedMapOf<String, JSONValue>()
        for ((key, value) in Recorded(e.data).values.toSortedMap()) {
            if (value.isNull || value == JSONValue.Str("") || key in said || "${e.action} $key" in said) continue
            if (value is JSONValue.Obj || value.array.orEmpty().any { it is JSONValue.Obj || it is JSONValue.Arr }) more[key] = value
            // What a token may do, in the words it was made with.
            else if (key == "role" && e.targetKind == "api_token" && value is JSONValue.Str) facts += "Access" to (TokenRules.access.firstOrNull { it.role == value.value }?.label ?: value.value)
            else fact(key, value).let { if (it.isNotEmpty() && it !in sentence) facts += (labels[key] ?: label(key)) to it }
        }
        return Details(facts, if (more.isEmpty()) null else JSONValue.Obj(more).prettyPrinted)
    }

    private fun fact(key: String, value: JSONValue): String {
        if (value is JSONValue.Arr) return value.items.map(::plain).filter { !isID(it) }.joinToString(if (key == "cmd") " " else if (key == "facts") " · " else ", ")
        if (value is JSONValue.Bool) return if (value.value) "Yes" else "No"
        if (value is JSONValue.Num && key == "bytes") return Format.bytes(value.value)
        if (value is JSONValue.Num && key == "expiresInDays") return if (value.value > 0) "After ${Format.plural(value.value.toInt(), "day")}" else "Never"
        val text = plain(value)
        if (key == "commit" || key == "sha") return text.take(7)
        if (key == "targetTime" || key.endsWith("At")) Version.date(text)?.let { return Format.dateTime(it) }
        return if (isID(text)) "" else values["$key $text"] ?: text
    }

    private fun plain(value: JSONValue): String = value.string ?: value.prettyPrinted
    private fun isID(text: String): Boolean = text.length == 36 && runCatching { UUID.fromString(text) }.isSuccess

    /** "poolSize": "Pool size". */
    private fun label(key: String): String = upper(key.take(1)) + key.drop(1).map { if (it.isUpperCase()) " ${it.lowercase()}" else "$it" }.joinToString("")
}
