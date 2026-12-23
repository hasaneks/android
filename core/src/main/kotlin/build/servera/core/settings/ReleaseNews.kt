package build.servera.core.settings

/**
 * What an upgrade over some releases brings, newest first, as one list. The notes are the changelog's:
 * sections of entries, most of them led by their gist in bold ("- **Functions.** A service can be…").
 */
class ReleaseNews private constructor(
    /** What has to be done or known first; "Nothing to do" is left out. */
    val before: List<String>,
    /** What is new, what matters most first. */
    val items: List<Item>,
    /** Notes nobody wrote as a list: shown as they are. */
    val text: String,
) {
    /**
     * `text` is Markdown, empty when the title says it all. `security` is the one kind that is said: it is a
     * reason not to wait (ADR 0069).
     */
    data class Item(val id: Int, val title: String, val text: String, val security: Boolean)

    companion object {
        private val order = listOf("security", "added", "changed", "removed", "fixed")
        private const val LONG = 100

        private val heading = Regex("""#{1,4}\s+(.+?)\s*""")
        private val bullet = Regex("""[-*]\s+(.*)""")
        private val inner = Regex("""^\s{2,}\S""")
        private val dash = Regex("""^[-*]\s+""")
        private val bold = Regex("""\*\*(.+?)\*\*\s*""")
        private val ended = Regex("""[.:!?]["”')]*$""")
        private val stop = Regex("""[.!?](?=\s+[A-Z(`"\[])""")
        private val colon = Regex("""[:;]\s""")
        private val code = Regex("""`([^`]+)`""")
        private val link = Regex("""\[([^\]]+)]\([^)]*\)""")
        private val end = Regex("""[.:]$""")
        private val tag = Regex("""(https://[^/]+/[^/]+/[^/]+)/releases/tag/([^/]+)""")
        private val path = Regex("""]\((?!https?:|#)([^)\s]+)\)""")

        fun of(releases: List<Release>): ReleaseNews {
            class Found(val rank: Int, val title: String, val text: String, val security: Boolean)
            val found = mutableListOf<Found>()
            val before = mutableListOf<String>()
            val loose = mutableListOf<String>()
            for (release in releases) {
                val (sections, intro) = sections(linked(release.notes, release.url))
                for ((name, list) in sections) {
                    if (name == "upgrade notes") { before += list.filter { !it.lowercase().startsWith("nothing to do") }; continue }
                    for (entry in list) item(entry).let { (title, text) -> found += Found(order.indexOf(name).let { if (it < 0) 1 else it }, title, text, name == "security") }
                }
                if (sections.isEmpty() && intro.isNotEmpty()) loose += intro
            }
            // Within a kind the newest release stays first, and its own order is kept.
            return ReleaseNews(before, found.withIndex().sortedBy { it.value.rank }.map { (i, f) -> Item(i, f.title, f.text, f.security) }, loose.joinToString("\n\n"))
        }

        /** The entries under each heading, each on one line, and what stands before the first of them. */
        private fun sections(notes: String): Pair<Map<String, List<String>>, String> {
            val sections = linkedMapOf<String, MutableList<String>>()
            val intro = mutableListOf<String>()
            var section = ""
            var last: MutableList<String>? = null
            for (line in notes.replace("\r\n", "\n").split("\n")) {
                val h = heading.matchEntire(line)
                val b = bullet.matchEntire(line)
                val open = last
                if (h != null) { section = h.groupValues[1].lowercase(); last = null }
                else if (b != null) last = sections.getOrPut(section) { mutableListOf() }.apply { add(b.groupValues[1].trim()) }
                // A list inside an entry reads on as part of it.
                else if (open != null && inner.containsMatchIn(line)) open[open.lastIndex] += " " + line.trim().replace(dash, "")
                else if (line.isBlank()) { if (open == null) intro += "" }
                else { last = null; intro += line }
            }
            return sections to intro.joinToString("\n").trim()
        }

        /** The bold gist, or the first sentence when the gist only begins one, or there is none. */
        private fun item(entry: String): Pair<String, String> {
            bold.matchAt(entry, 0)?.takeIf { ended.containsMatchIn(it.groupValues[1]) }?.let { return title(it.groupValues[1]) to entry.drop(it.value.length).trim() }
            val all = entry.replace("**", "")
            val at = stop.find(all)?.range?.last?.plus(1)
            val gist = title(at?.let(all::take) ?: all)
            if (gist.length <= LONG) return gist to at?.let(all::drop)?.trim().orEmpty()
            // A sentence too long for a title gives its first part; the whole of it is then what opens.
            val start = gist.take(LONG)
            val cut = listOf(colon.find(gist)?.range?.first ?: -1, start.lastIndexOf(", "), start.lastIndexOf(" (")).firstOrNull { it in 12..LONG }
            if (cut != null) return gist.take(cut) to all
            return if (gist.length <= LONG * 14 / 10) gist to "" else "${start.substringBeforeLast(' ')}…" to all
        }

        /** A title has no marks in it: no code, no links, no full stop. */
        private fun title(markdown: String) = markdown.replace(code, "$1").replace(link, "$1").trim().replace(end, "")

        /** Links to files of the repository, which the notes write as paths, open that release's copy. */
        private fun linked(notes: String, page: String): String {
            val (repository, version) = tag.matchEntire(page)?.destructured ?: return notes
            return notes.replace(path) { "]($repository/blob/$version/${it.groupValues[1]})" }
        }
    }
}
