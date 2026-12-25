package build.servera.core.service

import build.servera.core.Format
import build.servera.core.ServiceState
import build.servera.core.Time
import kotlinx.serialization.Serializable
import java.time.Instant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** GET /services/{id}/bucket: a bucket's address, its keys, how much is in it, and its backup. */
@Serializable
data class BucketInfo(
    val bucket: String = "", val endpoint: String = "",
    /** Where the services here reach it inside their private network; a server that does not know it leaves it out. */
    val privateEndpoint: String? = null,
    val region: String = "", val accessKeyId: String? = null, val secretAccessKey: String? = null,
    /** Left out when the storage does not answer. */
    val objects: Int? = null,
    val sizeBytes: Double? = null,
    /** The storage no longer has it, as after its disk was lost. */
    val gone: Boolean? = null,
    /** Whether pages in a browser may use it; left out when it has a rule that was not set here. */
    val cors: Boolean? = null,
    val backup: Backup? = null,
) {
    /** Its copy in another storage, made every hour. */
    @Serializable
    data class Backup(
        /** Whether backups have a place at all; a server that does not say so leaves it out. */
        val offsite: Boolean? = null,
        val mirroredAt: Time? = null, val mirrorError: String? = null, val mirroredObjects: Int? = null,
        val restoreState: String? = null, val restoreDetail: String? = null,
        /** Why the last one failed, in words, where the server knows them. */
        val reason: String? = null,
    ) {
        val elsewhere: Boolean get() = offsite ?: (mirroredAt != null || !mirrorError.isNullOrEmpty())
        val kept: Int get() = mirroredObjects ?: 0

        /** " for 3 hr", " since yesterday", " yet": how long it has not been backed up, when that is longer than a moment. */
        fun behind(now: Instant): String {
            val ago = Format.ago(mirroredAt ?: return " yet", now)
            return if (ago == "just now") "" else if (ago.endsWith(" ago")) " for ${ago.removeSuffix(" ago")}" else " since $ago"
        }
    }

    /** One thing an S3 client asks for: its name, its variable, and its value or the reference to it. */
    data class Fact(val name: String, val key: String, val text: String)

    /** What an S3 client asks for: as it is, or as the variables of a service here say it. */
    fun facts(name: String, references: Boolean): List<Fact> = listOf(
        // The private one leads nowhere outside a service's private network, so it is no value for a client elsewhere.
        Fact("Endpoint", "ENDPOINT", endpoint), Fact("Private endpoint", PRIVATE, if (references) privateEndpoint.orEmpty() else ""),
        Fact("Bucket", "BUCKET", bucket), Fact("Region", "REGION", region),
        Fact("Access key ID", "ACCESS_KEY_ID", accessKeyId.orEmpty()), Fact("Secret access key", "SECRET_ACCESS_KEY", secretAccessKey.orEmpty()),
    ).filter { it.text.isNotEmpty() }.map { if (references) it.copy(text = "\${{$name.${it.key}}}") else it }

    /** Nothing is in it while its backup has something: lost, or emptied on purpose. */
    val emptied: Boolean get() = objects == 0 && (backup?.kept ?: 0) > 0
    /** The backup would lose something if the bucket were backed up as it is: its restore broke off. */
    val unfinished: Boolean get() = !emptied && backup?.restoreState == "failed" && backup.kept > 0

    companion object {
        private const val PRIVATE = "PRIVATE_ENDPOINT"

        /** To paste into the variables of a service here, or into a .env file anywhere else. */
        fun lines(facts: List<Fact>): String = (facts.filter { it.key != PRIVATE }.map { "S3_${it.key}=${it.text}" } + "S3_FORCE_PATH_STYLE=true").joinToString("\n")

        /** How soon to ask again. `failed`: the last answer was none, or that it is not created. */
        fun pause(info: BucketInfo?, failed: Boolean): Duration = when {
            info?.backup?.restoreState == "running" -> 2.seconds
            // Not there, or nobody can say: that ends at any moment.
            failed || info != null && info.objects == null -> 3.seconds
            else -> 60.seconds
        }

        /** Whether it is on its way: until the storage has it, or until that failed. */
        fun creating(asking: Boolean, asked: Boolean, state: ServiceState): Boolean = asking || state.doing != null || asked && state.now != "down"
    }
}

/** What the row of a bucket's backup says. */
data class BucketWords(val value: String? = null, val busy: Boolean = false, val problem: String? = null, val mend: Mend? = null) {
    enum class Mend { Backup, Restore }

    companion object {
        /** `running`: a backup was asked for here. `failure`: why the last one asked for here did not begin. */
        fun of(info: BucketInfo, backup: BucketInfo.Backup, running: Boolean, failure: String?, now: Instant): BucketWords {
            val reason = backup.reason?.ifEmpty { null }
            val error = backup.mirrorError?.ifEmpty { null }
            return when {
                backup.restoreState == "running" -> BucketWords("Restoring…", busy = true)
                running -> BucketWords("Backing up…", busy = true)
                backup.restoreState == "failed" -> {
                    // "The restore stopped after 12 objects: <what was answered>"
                    val detail = backup.restoreDetail?.ifEmpty { null } ?: "The restore failed"
                    val halves = detail.split(": ", limit = 2)
                    BucketWords(problem = if (halves.size > 1) "${halves[0]}: ${reason ?: plainError(halves[1])}" else detail, mend = Mend.Restore)
                }
                !backup.elsewhere && failure == null -> BucketWords("None")
                error != null && info.emptied -> BucketWords(problem = "The bucket is empty, but its backup has ${Format.plural(backup.kept, "object")}", mend = Mend.Restore)
                error != null -> BucketWords(problem = "Not backed up${backup.behind(now)}: ${reason ?: plainError(error)}", mend = Mend.Backup)
                failure != null -> BucketWords(problem = "Not backed up: ${plainError(failure)}", mend = Mend.Backup)
                else -> BucketWords(backup.mirroredAt?.let { Format.ago(it, now) } ?: "Within the hour")
            }
        }
    }
}

/** An error page's markup and entities taken out of an answer, cut to a line. */
fun plainError(text: String, max: Int = 160): String {
    val page = Regex("<(!doctype|html|head|body)\\b", RegexOption.IGNORE_CASE).find(text)?.range?.first ?: 0
    val said = if (page > 0) text.take(page).replace(Regex("[\\s:;,-]+$"), "") else text
    val plain = said.replace(Regex("<[^>]*>"), " ").replace(Regex("&[a-z]+;", RegexOption.IGNORE_CASE), " ").replace(Regex("\\s+"), " ").trim()
    return if (plain.length > max) plain.take(max - 1).trim() + "…" else plain
}
