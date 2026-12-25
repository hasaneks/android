package build.servera.core.settings

import build.servera.core.APIClient
import build.servera.core.APIError
import build.servera.core.Id
import build.servera.core.Time
import build.servera.core.words
import kotlinx.serialization.Serializable
import java.util.UUID

/** GET /workspaces/{id}/members. */
@Serializable data class Members(val members: List<Member> = emptyList(), val invites: List<Invite>? = null)

@Serializable
data class Member(
    val userId: Id, val name: String = "", val email: String = "", val role: String = "viewer", val joinedAt: Time, val disabled: Boolean? = null, val managed: Boolean? = null,
    /** Their picture's address (ADR 0084), or null. */
    val avatar: String? = null,
) {
    val who: String get() = name.ifEmpty { email }
}

/** GET /settings/administrators (the server's ADR 0128): who administers the installation, and everybody else who has an account. */
@Serializable data class Administrators(val administrators: List<Person> = emptyList(), val people: List<Person> = emptyList())

@Serializable
data class Person(
    val userId: Id, val name: String = "", val email: String = "", val avatar: String? = null,
    /** The identity provider shut them out. */
    val disabled: Boolean? = null,
    /** Nobody else could sign in without a provider: they stay. */
    val needed: Boolean? = null,
) {
    val who: String get() = name.ifEmpty { email }
}

suspend fun APIClient.administrators(): Administrators = get("/settings/administrators")
suspend fun APIClient.addAdministrator(user: UUID) = send("PUT", "/settings/administrators/$user", body = emptyMap<String, String>())
/** Somebody else may have done it a moment ago. */
suspend fun APIClient.removeAdministrator(user: UUID) = try { delete("/settings/administrators/$user") } catch (e: APIError) { if (e.status != 404) throw e else Unit }

@Serializable
data class Invite(
    val id: Id, val email: String, val role: String = "member", val createdAt: Time, val expiresAt: Time, val invitedBy: String? = null,
    /** Its email could not be sent: the link has to be passed on. */
    val notMailed: Boolean? = null,
)

/** An invitation as it was just made. Its token is the way in, and is not told again. */
@Serializable data class CreatedInvite(val invite: Invite, val token: String, val emailed: Boolean = false, val emailError: String? = null) {
    fun link(server: String): String = "${server.trimEnd('/')}/invite/$token"

    /** Why the link has to be passed on by hand, where it does. */
    val why: String? get() = emailError?.takeIf { it.isNotEmpty() }?.let { "${it.asSaid.trim('.')}. Send the link yourself. " }

    companion object {
        /** What is wrong with the address, rather than with the invitation. */
        fun aboutAddress(error: Throwable): Boolean = error.words.let { "valid email" in it || "already a member" in it }
    }
}

@Serializable private data class NewInvite(val email: String, val role: String)

/** Inviting the same address again replaces its link. */
suspend fun APIClient.invite(workspace: UUID, email: String, role: String): CreatedInvite = call("POST", "/workspaces/$workspace/invites", NewInvite(email, role))

/** Who comes first among people, and who may do what to whom (features/settings/people/people.ts). */
object PeopleRules {
    class Role(val role: String, val label: String, val hint: String)
    val roles = listOf(
        Role("viewer", "Viewer", "Sees projects, logs and usage, not variables; changes nothing"),
        Role("member", "Member", "Deploys, and changes services, variables and domains"),
        Role("admin", "Admin", "Also invites people and changes project settings"),
        Role("owner", "Owner", "Everything, including deleting projects and the workspace"),
    )

    fun label(role: String): String = roles.firstOrNull { it.role == role }?.label ?: role

    /** Owners give every role; admins never make an owner. */
    fun roles(mine: String): List<Role> = roles.filter { mine == "owner" || it.role != "owner" }

    /** Owners manage everyone, admins everyone but owners. */
    fun mayManage(mine: String, theirs: String): Boolean = mine == "owner" || (mine == "admin" && theirs != "owner")

    /** You first, then by what each may do, then by name; accounts that cannot sign in last. */
    fun inOrder(members: List<Member>, me: UUID?): List<Member> {
        fun rank(m: Member) = (if (m.userId == me) 0 else 100) + (if (m.disabled == true) 10 else 0) - maxOf(0, roles.indexOfFirst { it.role == m.role })
        return members.sortedWith(compareBy(::rank).thenBy(String.CASE_INSENSITIVE_ORDER) { it.who })
    }

    /** The names that more than one person has: their rows say the email too. */
    fun sharedNames(members: List<Member>): Set<String> = members.map { it.name }.filter { it.isNotEmpty() }.groupingBy { it }.eachCount().filterValues { it > 1 }.keys

    /** Why an administrator cannot stop being one. */
    fun kept(person: Person, administrators: Int): String? = if (person.needed != true) null else if (administrators == 1) "The only administrator" else "Nobody else has a password or a passkey"
}
