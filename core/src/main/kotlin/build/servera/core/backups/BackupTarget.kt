package build.servera.core.backups

import kotlinx.serialization.Serializable

/** Where a copy of every backup goes, as far as a page of backups names it. Its secrets are not read here. */
@Serializable
data class BackupTarget(val type: String = "", val sftp: Host? = null, val s3: Storage? = null) {
    @Serializable data class Host(val host: String = "")
    @Serializable data class Storage(val endpoint: String = "")
    @Serializable data class Answer(val target: BackupTarget? = null)

    /** Whose storage it is. */
    val name: String
        get() {
            if (type == "sftp") return sftp?.host.orEmpty().let { if (it.lowercase().endsWith(".your-storagebox.de")) "Hetzner Storage Box" else it.ifEmpty { "Another SFTP Server" } }
            val endpoint = s3?.endpoint.orEmpty()
            return known.firstNotNullOfOrNull { (name, shape) -> name.takeIf { shape.matches(endpoint) } } ?: endpoint.ifEmpty { "Another S3 Storage" }
        }

    /** The same where there is little room. */
    val short: String get() = when (val name = name) { "Hetzner Storage Box" -> "Hetzner"; "Backblaze B2" -> "Backblaze"; else -> name }

    private companion object {
        val known = listOf(
            "Amazon S3" to Regex("""s3\.[^.]+\.amazonaws\.com"""), "Backblaze B2" to Regex("""s3\.[^.]+\.backblazeb2\.com"""),
            "Cloudflare R2" to Regex("""[^.]+\.r2\.cloudflarestorage\.com"""), "Wasabi" to Regex("""s3\.[^.]+\.wasabisys\.com"""),
        )
    }
}
