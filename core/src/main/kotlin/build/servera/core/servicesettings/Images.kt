package build.servera.core.servicesettings

import build.servera.core.Id
import build.servera.core.JSONValue
import build.servera.core.Time
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/** Which registries the workspace may pull from (GET /workspaces/{id}/registries). */
@Serializable
data class Registries(val registries: List<Credential>? = null) {
    @Serializable data class Credential(val registry: String, val username: String = "")

    /** Which of them pulls an image: the longest registry prefix (lib/registries.ts). */
    fun credential(image: String): Credential? {
        var name = image.trim().lowercase().substringBefore("@")
        val colon = name.lastIndexOf(':')
        if (colon > name.lastIndexOf('/')) name = name.take(colon)
        val parts = name.split("/").filter { it.isNotEmpty() }.toMutableList()
        var domain = "docker.io"
        if (parts.size > 1 && ("." in parts[0] || ":" in parts[0] || parts[0] == "localhost")) domain = parts.removeAt(0)
        if (domain in setOf("index.docker.io", "registry-1.docker.io", "registry.hub.docker.com")) domain = "docker.io"
        var path = parts.joinToString("/")
        if (path.isEmpty()) return null
        if (domain == "docker.io" && "/" !in path) path = "library/$path"
        val repo = "$domain/$path"
        return registries.orEmpty().filter { repo == it.registry || repo.startsWith("${it.registry}/") }.maxByOrNull { it.registry.length }
    }
}

/** A newer image of the tag a service runs (GET /projects/{id}/image-updates). */
@Serializable
data class ImageUpdate(
    val serviceId: Id, val image: String, val currentDigest: String? = null, val currentVersion: String? = null,
    val latestDigest: String? = null, val latestVersion: String? = null, val foundAt: Time? = null,
) {
    val change: String get() =
        if (!currentVersion.isNullOrEmpty() && !latestVersion.isNullOrEmpty() && currentVersion != latestVersion) "$currentVersion → $latestVersion"
        else if (!latestVersion.isNullOrEmpty()) latestVersion else shortDigest(latestDigest)

    companion object {
        /** "sha256:bed062421302": a digest as people read it. */
        fun shortDigest(digest: String?): String {
            val hash = digest.orEmpty().substringAfter(":", "")
            return if (hash.length > 12) "${digest!!.substringBefore(":")}:${hash.take(12)}" else digest.orEmpty()
        }
    }
}

/**
 * When a newer image is taken by itself (ADR 0053), as the settings have it: hours in UTC, and the days,
 * 0 for Sunday; none for every day.
 */
data class UpdateWindow(val start: Int = 2, val end: Int = 5, val days: List<Int> = emptyList()) {
    /** A day of the window; the numbers are the server's. */
    data class Day(val number: Int, val letter: String, val name: String)

    val value: JSONValue get() {
        val hours = JSONValue.obj("startHour" to JSONValue.number(start), "endHour" to JSONValue.number(end))
        return if (days.isEmpty()) hours else hours.with("days", JSONValue.Arr(days.map { JSONValue.number(it) }))
    }

    /** The days in as few words as they take: "Weekdays", "Mon–Sat", "Mon, Wed, Fri". */
    private val dayWords: String get() {
        val at = all.indices.filter { all[it].number in days }
        fun name(i: Int) = all[i].name.take(3)
        return when {
            at.isEmpty() || at.size == 7 -> "Every day"
            at == listOf(0, 1, 2, 3, 4) -> "Weekdays"
            at == listOf(5, 6) -> "Weekends"
            at.size > 2 && at.last() - at.first() == at.size - 1 -> "${name(at.first())}–${name(at.last())}"
            else -> at.joinToString(", ") { name(it) }
        }
    }

    /** "Every day, 02:00–05:00 UTC"; without the hours when it is open all day. */
    val words: String get() = if (start == end) dayWords else "$dayWords, ${hour(start)}–${hour(end)} UTC"

    /** What the hours mean where that is not plain. */
    fun note(zone: ZoneId = ZoneId.systemDefault(), now: Instant = Instant.now()): String? {
        if (start == end) return "Any time of the day."
        return listOfNotNull(if (start > end) "Past midnight, into the next day." else null, here(zone, now)?.let { "$it." }).joinToString(" ").ifEmpty { null }
    }

    /** "05:00–08:00 your time", when the device's clock differs from UTC. */
    private fun here(zone: ZoneId, now: Instant): String? {
        val offset = zone.rules.getOffset(now).totalSeconds / 60
        if (offset == 0) return null
        fun at(h: Int) = Math.floorMod(h * 60 + offset, 24 * 60).let { "%02d:%02d".format(it / 60, it % 60) }
        return "${at(start)}–${at(end)} your time"
    }

    /** When it opens next: "now", or "Wednesday 02:00 UTC". */
    fun next(now: Instant = Instant.now()): String {
        for (i in 0L until 8 * 24) {
            val t = now.plusSeconds(i * 3600).atOffset(ZoneOffset.UTC)
            val h = t.hour
            val weekday = t.dayOfWeek.value % 7
            val day = if (start > end && h < end) (weekday + 6) % 7 else weekday
            val inHours = if (start == end) true else if (start < end) h in start until end else h >= start || h < end
            if (inHours && (days.isEmpty() || day in days)) return if (i == 0L) "now" else "${all.first { it.number == weekday }.name} ${hour(h)} UTC"
        }
        return "never"
    }

    /** With a day more or less. No day chosen means every day, so the first press leaves all but that one. */
    fun toggled(day: Int): UpdateWindow {
        val now = days.ifEmpty { all.map { it.number } }
        val next = if (day in now) now - day else (now + day).sorted()
        return copy(days = if (next.size == 7) emptyList() else next)
    }

    companion object {
        /** Monday first. */
        val all = listOf(
            Day(1, "M", "Monday"), Day(2, "T", "Tuesday"), Day(3, "W", "Wednesday"), Day(4, "T", "Thursday"), Day(5, "F", "Friday"),
            Day(6, "S", "Saturday"), Day(0, "S", "Sunday"),
        )

        fun hour(h: Int): String = "%02d:00".format(h)

        fun of(value: JSONValue): UpdateWindow? =
            if (value.isNull) null else UpdateWindow(value["startHour"].int ?: 2, value["endHour"].int ?: 5, value["days"].array.orEmpty().mapNotNull { it.int })
    }
}
