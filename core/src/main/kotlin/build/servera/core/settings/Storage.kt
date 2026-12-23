package build.servera.core.settings

import build.servera.core.APIClient
import build.servera.core.JSONValue
import kotlinx.serialization.Serializable

// The storage a copy of every backup goes to: whose it is, and the form that describes it. The same as the
// dashboard's (web/src/features/settings/backups).

/** GET /settings/backup-target. */
@Serializable
data class StorageState(val configured: Boolean = false, val target: JSONValue? = null) { val storage: StorageTarget? get() = target?.takeIf { it.obj != null }?.let(::StorageTarget) }

/** Kept as it was read, so that a save loses nothing this version of the app does not know. */
data class StorageTarget(val raw: JSONValue) {
    val type: String get() = raw["type"].string.orEmpty()
    val prefix: String get() = raw["prefix"].string.orEmpty()
    val sftp: JSONValue? get() = raw["sftp"].takeIf { it.obj != null }
    val s3: JSONValue? get() = raw["s3"].takeIf { it.obj != null }

    private val folder: String get() = prefix.trimStart('/').let { if (it.isEmpty()) "" else "/$it" }

    /** Whose storage it is. */
    val name: String get() = when (val p = StorageProvider.of(this).first) {
        StorageProvider.Sftp -> sftp?.text("host") ?: p.label
        StorageProvider.S3 -> s3?.text("endpoint") ?: p.label
        else -> p.label
    }
    /** The same where there is little room. */
    val short: String get() = when (StorageProvider.of(this).first) { StorageProvider.Hetzner -> "Hetzner"; StorageProvider.Backblaze -> "Backblaze"; else -> name }
    /** Which part of it. */
    val detail: String get() = sftp?.let { "${it.text("user")}@${it.text("host")}$folder" } ?: s3?.let { "${it.text("bucket")}$folder" }.orEmpty()

    override fun toString() = "StorageTarget($name)"
}

private fun JSONValue.text(key: String): String = this[key].string.orEmpty()

/** The places backups are usually copied to. Picking one fills in what it always uses, so only the account's own details are asked for. */
enum class StorageProvider(val label: String, /** For the ones whose name does not say it. */ val note: String? = null) {
    Hetzner("Hetzner Storage Box"), Backblaze("Backblaze B2"), R2("Cloudflare R2"), Aws("Amazon S3"), Wasabi("Wasabi"),
    Sftp("Another SFTP Server", "Any machine you reach over SSH"), S3("Another S3 Storage", "MinIO, Scaleway, DigitalOcean Spaces…");

    val isSFTP: Boolean get() = this == Hetzner || this == Sftp
    /** A Storage Box takes SFTP at a port of its own. */
    val port: Int get() = if (this == Hetzner) 23 else 22

    /** The S3 endpoint a region makes, or Cloudflare's account ID. */
    fun endpoint(value: String): String = value.trim().let {
        when (this) {
            Aws -> "s3.$it.amazonaws.com"
            Backblaze -> "s3.$it.backblazeb2.com"
            R2 -> "$it.r2.cloudflarestorage.com"
            Wasabi -> "s3.$it.wasabisys.com"
            else -> it
        }
    }

    companion object {
        private val box = Regex("""(u\d+(?:-sub\d+)?)\.your-storagebox\.de""")

        /** The one a saved target was most likely made with, and the value its endpoint came from. */
        fun of(target: StorageTarget): Pair<StorageProvider, String> {
            if (target.type == "sftp") return (if (target.sftp?.text("host").orEmpty().lowercase().endsWith(".your-storagebox.de")) Hetzner else Sftp) to ""
            val endpoint = target.s3?.text("endpoint").orEmpty()
            for (p in listOf(Aws, Backblaze, R2, Wasabi)) {
                val (before, after) = p.endpoint("|").split('|')
                if (!endpoint.startsWith(before) || !endpoint.endsWith(after) || endpoint.length <= before.length + after.length) continue
                val value = endpoint.removePrefix(before).removeSuffix(after)
                if ('.' !in value) return p to value
            }
            return S3 to endpoint
        }

        /** A Storage Box's user is its name, the first part of its host. */
        fun boxUser(host: String): String? = box.matchEntire(host.trim().lowercase())?.groupValues?.get(1)
    }
}

/** What is typed, and the target it makes. */
data class StorageDraft(
    val provider: StorageProvider = StorageProvider.Hetzner,
    /** The region, Cloudflare's account ID, or for another S3 storage the endpoint itself. */
    val place: String = "",
    val host: String = "", val port: Int = provider.port, val user: String = "", val usesKey: Boolean = false, val password: String = "", val privateKey: String = "", val hostKey: String = "",
    /** The address `hostKey` was read from: another one is asked again. */
    val keyFor: String = "",
    val bucket: String = "", val region: String = "", val accessKey: String = "", val secretKey: String = "", val pathStyle: Boolean = false, val prefix: String = "servera", val insecure: Boolean = false,
) {
    override fun toString() = "StorageDraft($provider)"

    /** An endpoint as it was pasted: what stands before the address says whether it speaks HTTPS. */
    fun endpoint(typed: String): StorageDraft {
        val found = scheme.find(typed) ?: return copy(place = typed)
        return copy(place = typed.drop(found.value.length).replace(Regex("""/+\s*$"""), ""), insecure = found.groupValues[1].lowercase() == "http")
    }

    /** A Storage Box's user is its name: filled in while the field is empty or still holds the guess. */
    fun host(typed: String): StorageDraft {
        val guess = if (provider == StorageProvider.Hetzner) StorageProvider.boxUser(typed) else null
        return copy(host = typed, user = if (guess != null && (user.isEmpty() || user == StorageProvider.boxUser(host))) guess else user)
    }

    /** Something under Advanced is not as it usually is: it is then open. */
    val unusual: Boolean get() = insecure || pathStyle || prefix !in setOf("servera", "")
    val address: String get() = "${host.trim()}:$port"
    /** The server's key is still to be read from it and trusted, as ssh asks at the first connection. */
    val needsTrust: Boolean get() = provider.isSFTP && !insecure && (hostKey.isEmpty() || keyFor != address)

    /** Whether the stored secret still fits: it is the same account at the same place. */
    fun keepsSecret(current: StorageTarget?): Boolean {
        if (provider.isSFTP) return current?.sftp?.let { it.text("host") == host.trim() && it.text("user") == user.trim() && it.text(if (usesKey) "privateKey" else "password").isNotEmpty() } == true
        return current?.s3?.let { it.text("secretKey").isNotEmpty() && it.text("endpoint") == provider.endpoint(place) && it.text("accessKey") == accessKey.trim() } == true
    }

    /** Whether what is written keeps its copies somewhere else than the target it replaces. */
    fun moves(current: StorageTarget?): Boolean {
        fun place(t: StorageTarget) = listOf(t.type, t.prefix.trim('/'), t.sftp?.let { "${it.text("user")}@${it.text("host").lowercase()}" } ?: "${t.s3?.text("endpoint").orEmpty().lowercase()}/${t.s3?.text("bucket").orEmpty()}")
        return current != null && place(StorageTarget(JSONValue.Obj(target(current)))) != place(current)
    }

    /** Every field of a target, null for one that is not set. */
    fun target(current: StorageTarget?): Map<String, JSONValue> {
        fun some(text: String) = JSONValue.text(text.trim())
        val kept = if (keepsSecret(current)) REDACTED else ""
        fun secret(text: String) = JSONValue.text(text.ifEmpty { kept })
        fun on(value: Boolean) = if (value) JSONValue.Bool(true) else JSONValue.Null
        if (provider.isSFTP) return mapOf(
            "type" to JSONValue.Str("sftp"), "prefix" to some(prefix), "s3" to JSONValue.Null,
            "sftp" to JSONValue.obj(
                "host" to JSONValue.Str(host.trim()), "port" to JSONValue.number(port), "user" to JSONValue.Str(user.trim()), "password" to if (usesKey) JSONValue.Null else secret(password),
                "privateKey" to if (usesKey) secret(privateKey) else JSONValue.Null, "hostKey" to if (insecure) JSONValue.Null else some(hostKey), "insecureIgnoreHostKey" to on(insecure),
            ),
        )
        return mapOf(
            "type" to JSONValue.Str("s3"), "prefix" to some(prefix), "sftp" to JSONValue.Null,
            "s3" to JSONValue.obj(
                "endpoint" to JSONValue.Str(provider.endpoint(place)),
                "region" to when (provider) { StorageProvider.R2 -> JSONValue.Str("auto"); StorageProvider.S3 -> some(region); else -> JSONValue.Str(place.trim()) },
                "bucket" to JSONValue.Str(bucket.trim()), "accessKey" to JSONValue.Str(accessKey.trim()), "secretKey" to JSONValue.Str(secretKey.ifEmpty { kept }),
                "pathStyle" to on(provider == StorageProvider.S3 && pathStyle), "insecure" to on(insecure),
            ),
        )
    }

    companion object {
        /** A stored secret is never sent back: this stands for it, and keeps it. */
        const val REDACTED = "********"
        private val scheme = Regex("""^\s*(https?)://""", RegexOption.IGNORE_CASE)

        fun of(current: StorageTarget?): StorageDraft {
            if (current == null) return StorageDraft()
            val (provider, place) = StorageProvider.of(current)
            val draft = StorageDraft(provider, place, prefix = current.prefix)
            current.sftp?.let { s ->
                return draft.copy(
                    host = s.text("host"), port = s["port"].int?.takeIf { it > 0 } ?: 22, user = s.text("user"), usesKey = s.text("privateKey").isNotEmpty(), hostKey = s.text("hostKey"),
                    insecure = s["insecureIgnoreHostKey"].bool == true,
                ).let { it.copy(keyFor = it.address) }
            }
            val s = current.s3 ?: return draft
            return draft.copy(bucket = s.text("bucket"), region = s.text("region"), accessKey = s.text("accessKey"), pathStyle = s["pathStyle"].bool == true, insecure = s["insecure"].bool == true)
        }
    }
}

/** What an SFTP server shows before anyone signs in. */
@Serializable data class StorageHostKey(val hostKey: String, val type: String = "", val fingerprint: String = "")
@Serializable private data class HostAddress(val host: String, val port: Int)

suspend fun APIClient.storageHostKey(draft: StorageDraft): StorageHostKey = call("POST", "/settings/backup-target/host-key", HostAddress(draft.host.trim(), draft.port))

/** What a newer Servera has set for this storage goes along; at another one it means nothing. */
suspend fun APIClient.saveStorage(draft: StorageDraft, current: StorageTarget?) {
    saveWhole("PUT", "/settings/backup-target", draft.target(current), current?.takeIf { !draft.moves(it) }?.raw?.obj.orEmpty())
}
