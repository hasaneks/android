package build.servera.core.settings

import build.servera.core.APIClient
import build.servera.core.Id
import build.servera.core.JSONValue
import build.servera.core.Json.api
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import java.net.URI
import java.util.UUID

/** How people sign in here besides a password (`GET /settings/sign-in`). */
@Serializable
data class SignInSettings(
    val providers: List<SignInProvider> = emptyList(), val policy: Policy = Policy(), val redirectUri: String = "", val samlEntityId: String? = null, val samlAcsUrl: String? = null,
) {
    @Serializable data class Policy(val providersOnly: Boolean = false)

    companion object {
        fun of(json: JSONValue): SignInSettings {
            val read = api.decodeFromJsonElement(serializer(), json.element())
            val raw = json["providers"].array.orEmpty()
            return read.copy(providers = read.providers.mapIndexed { i, p -> p.keeping(raw[i]) })
        }
    }
}

@Serializable data class GroupMapping(val group: String, val workspaceId: Id, val role: String)

@Serializable
data class SignInProvider(
    val id: Id, val kind: String, val name: String, val issuer: String? = null, val clientId: String? = null, val hasSecret: Boolean? = null, val samlMetadataUrl: String? = null,
    val hasSamlMetadata: Boolean? = null, val allowedDomains: List<String> = emptyList(), val trustEmail: Boolean? = null, val joinWorkspaceId: Id? = null, val joinRole: String = "member",
    val groupsClaim: String? = null, val groupMappings: List<GroupMapping> = emptyList(), val requireGroup: Boolean? = null, val scim: Boolean = false,
    /** What it has that this version of the app does not know. */
    @Transient val unknown: Map<String, JSONValue> = emptyMap(),
) {
    internal fun keeping(raw: JSONValue) = copy(unknown = raw.obj.orEmpty().filterKeys { it !in known })

    /** Where it is, for telling two of a kind apart: "acme.okta.com". */
    val place: String get() {
        if (kind == "github") return "This Servera’s GitHub App"
        val address = (if (kind == "saml") samlMetadataUrl else issuer)?.ifEmpty { null } ?: return "SAML, from pasted metadata"
        return runCatching { URI(address).host }.getOrNull() ?: address
    }

    /** Whom it is for, when it is not for everyone. */
    val people: String? get() = allowedDomains.firstOrNull()?.let { "@$it${if (allowedDomains.size > 1) " and ${allowedDomains.size - 1} more" else ""}" }

    companion object {
        private val known = setOf(
            "id", "kind", "name", "issuer", "clientId", "hasSecret", "samlMetadataUrl", "hasSamlMetadata", "allowedDomains", "trustEmail", "joinWorkspaceId", "joinRole", "groupsClaim",
            "groupMappings", "requireGroup", "scim", "createdAt",
        )
    }
}

/** What is saved: a whole provider, except its secret and its metadata, which stay when left out. */
@Serializable
data class SaveProvider(
    val kind: String, val name: String, val issuer: String? = null, val clientId: String? = null, val clientSecret: String? = null, val samlMetadataUrl: String? = null, val samlMetadata: String? = null,
    val allowedDomains: List<String>, val trustEmail: Boolean, val joinWorkspaceId: Id? = null, val joinRole: String, val groupsClaim: String? = null, val groupMappings: List<GroupMapping>,
    val requireGroup: Boolean,
) {
    override fun toString() = "SaveProvider($name)"

    companion object {
        /** As it is saved now, to change one thing of it. */
        fun of(p: SignInProvider) = SaveProvider(
            p.kind, p.name, p.issuer, p.clientId, allowedDomains = p.allowedDomains, trustEmail = p.trustEmail == true, joinWorkspaceId = p.joinWorkspaceId, joinRole = p.joinRole,
            groupsClaim = p.groupsClaim, groupMappings = p.groupMappings, requireGroup = p.requireGroup == true,
        )

        fun of(preset: ProviderPreset, f: ProviderForm, p: SignInProvider?): SaveProvider {
            fun filled(text: String) = text.trim().ifEmpty { null }
            val kind = if (preset == ProviderPreset.GitHub || preset == ProviderPreset.Saml) preset.raw else "oidc"
            val domains = f.domainList
            return SaveProvider(
                kind, f.name.trim(),
                issuer = if (kind == "oidc") f.issuer(preset) else null, clientId = if (kind == "oidc") f.clientId.trim() else null, clientSecret = if (kind == "oidc") filled(f.secret) else null,
                samlMetadataUrl = if (kind == "saml" && !f.pasted) filled(f.metadataUrl) else null, samlMetadata = if (kind == "saml" && f.pasted) filled(f.metadata) else null,
                allowedDomains = domains,
                // Entra never says that an address was checked; the addresses of one tenant are the tenant's own.
                trustEmail = preset == ProviderPreset.Microsoft || (preset == ProviderPreset.Oidc && f.trust),
                // Only people of a domain can come without an invitation.
                joinWorkspaceId = if (domains.isEmpty()) null else f.join, joinRole = f.role,
                groupsClaim = p?.groupsClaim, groupMappings = p?.groupMappings.orEmpty(), requireGroup = p?.requireGroup ?: false,
            )
        }
    }
}

/** Adds a provider, or saves `of` as it is now meant to be. */
suspend fun APIClient.saveProvider(body: SaveProvider, of: SignInProvider?): SignInProvider {
    val fields = JSONValue.from(api.encodeToJsonElement(SaveProvider.serializer(), body)).obj.orEmpty()
    val answer = saveWhole(if (of == null) "POST" else "PATCH", "/settings/sign-in/providers${of?.let { "/${it.id}" }.orEmpty()}", fields, of?.unknown.orEmpty())
    return decode(SignInProvider.serializer(), answer)
}

/** The token a provider adds people with, shown once. */
@Serializable data class ScimToken(val token: String, val url: String) { override fun toString() = "ScimToken" }

/**
 * The providers the dialog knows by name: each asks for what that provider calls it (a tenant, an Okta
 * domain, a Keycloak realm) and makes the issuer from it. Any other is a plain OpenID Connect issuer, or SAML
 * metadata.
 */
enum class ProviderPreset(val raw: String, val label: String) {
    Google("google", "Google"), Microsoft("microsoft", "Microsoft Entra ID"), Okta("okta", "Okta"), Keycloak("keycloak", "Keycloak"), GitHub("github", "GitHub"),
    Oidc("oidc", "OpenID Connect"), Saml("saml", "SAML");

    companion object {
        internal const val GOOGLE = "https://accounts.google.com"
        internal val microsoft = Regex("""^https://login\.microsoftonline\.com/([^/]+)/v2\.0/?$""")
        internal val keycloak = Regex("""^(https?://.+)/realms/([^/]+)/?$""")
        internal val okta = Regex("""^https://([^/]+\.(?:okta|oktapreview|okta-emea)\.com)/?$""")

        /** What a saved provider was made as, read back from its issuer. */
        fun of(p: SignInProvider): ProviderPreset {
            val issuer = p.issuer.orEmpty()
            return when {
                p.kind == "github" -> GitHub
                p.kind == "saml" -> Saml
                issuer == GOOGLE || issuer == "$GOOGLE/" -> Google
                microsoft.matches(issuer) -> Microsoft
                okta.matches(issuer) -> Okta
                keycloak.matches(issuer) -> Keycloak
                else -> Oidc
            }
        }
    }
}

/** What the dialog asks for; the secret of a saved provider is never read back. */
data class ProviderForm(
    val name: String, val tenant: String = "", val okta: String = "", val keycloak: String = "", val realm: String = "", val issuer: String = "", val clientId: String = "", val secret: String = "",
    val metadataUrl: String = "", val metadata: String = "",
    /** The metadata is pasted, not fetched from its URL. */
    val pasted: Boolean = false,
    val domains: String = "", val trust: Boolean = false,
    /** The workspace that people of the domains join by themselves; null: only with an invitation. */
    val join: UUID? = null,
    val role: String = "member",
) {
    override fun toString() = "ProviderForm($name)"

    val domainList: List<String> get() = domains.lowercase().split(' ', ',', ';', '\n', '\t').map { it.removePrefix("@") }.filter { it.isNotEmpty() }.distinct()

    /** A tenant that anyone with a Microsoft account is in would let everyone in. */
    val sharedTenant: Boolean get() = tenant.trim().lowercase() in setOf("common", "organizations", "consumers")

    /** The address the provider answers OpenID Connect on. */
    fun issuer(preset: ProviderPreset): String {
        fun bare(text: String) = text.trim().replace(Regex("^https?://"), "").trimEnd('/')
        return when (preset) {
            ProviderPreset.Google -> ProviderPreset.GOOGLE
            ProviderPreset.Microsoft -> "https://login.microsoftonline.com/${tenant.trim()}/v2.0"
            ProviderPreset.Okta -> "https://${bare(okta)}"
            ProviderPreset.Keycloak -> "${if (keycloak.trim().startsWith("http://")) "http" else "https"}://${bare(keycloak)}/realms/${realm.trim()}"
            else -> issuer.trim()
        }
    }

    companion object {
        fun of(preset: ProviderPreset, p: SignInProvider?): ProviderForm {
            val saved = p?.issuer.orEmpty()
            val cloak = ProviderPreset.keycloak.find(saved)?.groupValues
            return ProviderForm(
                name = p?.name ?: when (preset) { ProviderPreset.Oidc, ProviderPreset.Saml -> ""; ProviderPreset.Microsoft -> "Microsoft"; else -> preset.label },
                tenant = ProviderPreset.microsoft.find(saved)?.groupValues?.get(1).orEmpty(), okta = ProviderPreset.okta.find(saved)?.groupValues?.get(1).orEmpty(),
                keycloak = cloak?.get(1).orEmpty(), realm = cloak?.get(2).orEmpty(), issuer = saved, clientId = p?.clientId.orEmpty(), metadataUrl = p?.samlMetadataUrl.orEmpty(),
                pasted = p?.hasSamlMetadata == true && p.samlMetadataUrl.isNullOrEmpty(), domains = p?.allowedDomains.orEmpty().joinToString(", "), trust = p?.trustEmail ?: false,
                join = p?.joinWorkspaceId, role = p?.joinRole ?: "member",
            )
        }
    }
}

/** The marks of those that have one, on a grid of 24. Google's and Keycloak's from Simple Icons (CC0-1.0), Microsoft's squares and Okta's ring drawn. */
val ProviderPreset.outline: String? get() = when (this) {
    ProviderPreset.Google -> "M12.48 10.92v3.28h7.84c-.24 1.84-.853 3.187-1.787 4.133-1.147 1.147-2.933 2.4-6.053 2.4-4.827 0-8.6-3.893-8.6-8.72s3.773-8.72 8.6-8.72c2.6 0 4.507 1.027 5.907 2.347l2.307-2.307C18.747 1.44 16.133 0 12.48 0 5.867 0 .307 5.387.307 12s5.56 12 12.173 12c3.573 0 6.267-1.173 8.373-3.36 2.16-2.16 2.84-5.213 2.84-7.667 0-.76-.053-1.467-.173-2.053H12.48z"
    ProviderPreset.Microsoft -> "M1 1h10.4v10.4H1zM12.6 1H23v10.4H12.6zM1 12.6h10.4V23H1zM12.6 12.6H23V23H12.6z"
    ProviderPreset.Okta -> "M12 1a11 11 0 1 0 0 22 11 11 0 0 0 0-22zm0 16.5a5.5 5.5 0 1 1 0-11 5.5 5.5 0 0 1 0 11z"
    ProviderPreset.Keycloak -> "m18.742 1.182-12.493.002C4.155 4.784 2.079 8.393 0 12.002c2.071 3.612 4.162 7.214 6.252 10.816l12.49-.004 3.089-5.404h2.158v-.002H24L23.996 6.59h-2.168zM8.327 4.792h2.081l1.04 1.8-3.12 5.413 3.117 5.403-1.035 1.81H8.327a2047.566 2047.566 0 0 1-4.168-7.204C5.547 9.606 6.937 7.2 8.327 4.792Zm6.241 0 2.086.003c1.393 2.405 2.78 4.813 4.166 7.222l-4.167 7.2h-2.08c-.382-.562-1.038-1.808-1.038-1.808l3.123-5.405-3.124-5.413z"
    else -> null
}
