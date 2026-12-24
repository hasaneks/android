package build.servera.core.servicesettings

import build.servera.core.backups.BackupTime
import build.servera.core.service.Schedule
import build.servera.core.service.upper
import java.time.Instant

/** A common schedule's name; one that says an hour says whose. */
fun Schedule.preset(schedule: String): String? = presets.firstOrNull { it.second == schedule.trim() }?.first?.let { if (":" in it) "$it UTC" else it }

/** A preset's name, or the words for one's own; null for one that has none and is told as it is written. */
fun Schedule.said(schedule: String): String? {
    preset(schedule)?.let { return it }
    val words = words(schedule)
    return if (schedule.isEmpty() || words.startsWith(schedule)) null else upper(words)
}

/** The next two times it runs: "Next at 18:00, then tomorrow at 06:00, in your time." */
fun Schedule.nextRuns(schedule: String, now: Instant): String? {
    val first = next(schedule, now) ?: return null
    val second = next(schedule, first)?.let { ", then ${BackupTime.ahead(it, now)}" }.orEmpty()
    return "Next ${BackupTime.ahead(first, now)}$second, in your time."
}
