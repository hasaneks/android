package build.servera.core.logs

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt

/** How wide letters are: what the screen's own type knows. */
interface LogType {
    /** The width of one letter of the fixed-width face at a size. */
    fun letter(size: Float): Float
    /** How many characters from `start` on stand within a width; at least one whole letter. */
    fun fits(text: String, start: Int, end: Int, size: Float, width: Float): Int

    /** Every letter as wide as any other. */
    object Even : LogType {
        override fun letter(size: Float) = size * 0.6f
        override fun fits(text: String, start: Int, end: Int, size: Float, width: Float) = (width / letter(size) + 0.001f).toInt().coerceIn(1, end - start)
    }
}

/**
 * Where every line of a log stands: which rows its message takes, how high it is, and what it shares with the
 * line before it. The letters are all of one width, so thousands of lines are measured by counting, and the
 * place of each is known exactly before it is drawn. Lengths are the screen's pixels.
 */
class LogLayout(private val type: LogType = LogType.Even) {
    /** How lines are drawn: what is the same for all of them. */
    data class Look(
        val columns: List<LogColumn> = emptyList(),
        /** Off, a line is one row, cut at the end of its place. */
        val wrap: Boolean = true,
        /** The most rows of one message; the whole of it is a press away. */
        val most: Int = Int.MAX_VALUE,
        val fields: Boolean = true,
        /** What was searched for, marked where it stands. */
        val words: List<String> = emptyList(),
        /** The words before the message stand above it, for a page as narrow as a phone. */
        val stacks: Boolean = false,
        val inset: Float = 20f,
        val width: Float = 0f,
        val size: Float = 13f,
        /** Lines that are all of one day that is not today say which. */
        val dated: Boolean = true,
        /** The pixels of one dp. */
        val unit: Float = 1f,
    )

    /** What a line shares with the one before it. */
    @JvmInline
    value class Mark(private val bits: Int) {
        /** It goes on from the line before it: a stack trace, a printed object. */
        val goesOn get() = bits and 1 != 0
        /** It is an error, or part of one. */
        val fails get() = bits and 2 != 0
        /** It was written in the same second, which a line a little above it says. */
        val sameTime get() = bits and 4 != 0
        /** It was written by the same service. */
        val sameService get() = bits and 8 != 0
        /** It was written at the same place, which is one replica of a service. */
        val samePlace get() = bits and 16 != 0
        /** How many lines above it its second was said. */
        internal val ago get() = bits shr 5

        internal companion object {
            /** A second that goes on for longer is said again every so many lines, so that the time is always in sight. */
            const val AGAIN = 8
            fun of(goesOn: Boolean, fails: Boolean, sameTime: Boolean, sameService: Boolean, samePlace: Boolean, ago: Int) =
                Mark((if (goesOn) 1 else 0) or (if (fails) 2 else 0) or (if (sameTime) 4 or (ago shl 5) else 0) or (if (sameService) 8 else 0) or (if (samePlace) 16 else 0))
        }
    }

    /** The part of a line that is a field's name or its value. */
    class Span(val start: Int, val end: Int, val value: Boolean)

    /** A message as rows of letters. `end` of a row is the letter after its last. */
    class Shape(val text: String, private val starts: IntArray, private val ends: IntArray, val spans: List<Span>, /** More was written than the rows hold. */ val cut: Boolean) {
        val rows: Int get() = starts.size
        fun start(row: Int) = starts[row]
        fun end(row: Int) = ends[row]
        /** Every letter is as wide as any other, so a place in a row is a count. */
        val even = text.all { it.code in 0x20..0x7e }

        private var asked: List<String> = emptyList()
        private var hits: List<IntRange> = emptyList()
        /** Where these words stand in what is shown. */
        fun found(words: List<String>): List<IntRange> {
            if (words == asked) return hits
            val end = minOf(text.length, (ends.lastOrNull() ?: 0) + 1)
            hits = words.filter { it.isNotEmpty() }.flatMap { word ->
                generateSequence(text.indexOf(word, 0, true)) { text.indexOf(word, it + word.length, true) }.takeWhile { it in 0..end - word.length }.map { it until it + word.length }
            }
            asked = words
            return hits
        }
    }

    class Item(
        val line: LogLine, val shape: Shape, val mark: Mark,
        /** The day that begins with this line, said above it. */
        val day: Instant?,
        val y: Int, val height: Int,
    ) {
        val bottom get() = y + height
    }

    var look = Look()
        private set
    var letter = 8f
        private set
    var row = 20
        private set
    private val all = ArrayList<Item>()
    val items: List<Item> get() = all
    var height = 0
        private set
    private val shapes = HashMap<Long, Shape>()
    private val index = HashMap<Long, Int>()
    private var several = false

    private val gap get() = 16 * look.unit
    private val top get() = px(8)
    val dayHeight: Int get() = px(40)
    private fun px(points: Int) = (points * look.unit).roundToInt()

    /** Where the time begins, and each column after it. */
    var columnX: List<Float> = emptyList()
        private set
    /** Where the message begins. */
    var textX = 0f
        private set
    private val letters: Int get() = maxOf(8, ((look.width - look.inset - textX) / letter).toInt())

    fun place(line: Long): Int? = index[line]

    private val messages: LogMessages get() = LogMessages(all.size) { all[it].line }

    /** Every line of the message that a line is part of, the first one first. */
    fun message(place: Int): List<Int> = messages.message(place)
    fun messageOf(line: Long?): List<Int>? = line?.let(::place)?.let(::message)
    fun begins(place: Int): Boolean = messages.begins(place)

    /** What a message says, all of its lines, as they were written. */
    fun text(lines: List<Int>): String = lines.joinToString("\n") { written(all[it].line) }

    /** Where a message stands, from its first line to its last, without the day above it. */
    fun span(lines: List<Int>): IntRange {
        val first = all[lines.first()]
        return (first.y + if (first.day == null) 0 else dayHeight)..all[lines.last()].bottom
    }

    /** The part of a message around one of its lines that nobody else wrote into. */
    fun whole(lines: List<Int>, around: Int): List<Int> = lines.filter { line -> (minOf(line, around)..maxOf(line, around)).all(lines::contains) }

    /** The line at a height: the nearest one, when there is none. */
    fun item(at: Int): Int? {
        if (all.isEmpty()) return null
        var low = 0
        var high = all.size - 1
        while (low < high) { val mid = (low + high) ushr 1; if (all[mid].bottom <= at) low = mid + 1 else high = mid }
        return low
    }

    /** Above the message of a line that stacks: its time and its short words. */
    fun head(item: Item): Int = head(item.mark)
    private fun head(mark: Mark) = if (hasHead(mark)) headRows * row else 0
    /** With large text a short word has no room beside the time and stands under it. */
    var headRows = 1
        private set
    /** What stands before the message stands above it: on a phone where there are short words, or the time alone where large text leaves no room beside it. */
    var stacks = false
        private set
    private fun hasHead(mark: Mark): Boolean =
        stacks && !mark.goesOn && !(mark.sameTime && (look.columns.isEmpty() || if (look.columns.any { it.id == "replica" }) mark.samePlace else mark.sameService))

    /** Where the rows of a line's message begin. */
    fun rowsY(item: Item): Int = item.y + (if (item.day == null) 0 else dayHeight) + above(item.mark) + head(item)
    private fun above(mark: Mark) = if (!stacks) (if (mark.goesOn) 0 else px(2)) else if (hasHead(mark)) px(4) else 0

    /** Places the lines. Those that only got more at their end are placed from there on. */
    fun lay(lines: List<LogLine>, look: Look, today: LocalDate = LocalDate.now()) {
        var from = 0
        if (look != this.look || columnX.isEmpty()) {
            val afresh = columnX.isEmpty() || look != this.look.copy(words = look.words)
            this.look = look
            if (afresh) { shapes.clear(); measure(); all.clear() }
        }
        if (shapes.size > lines.size * 2 + 1000) shapes.clear()
        val days = Days()
        val severalNow = lines.isNotEmpty() && (days.of(lines.first().at) != days.of(lines.last().at) || look.dated && days.of(lines.first().at) != today)
        if (severalNow != several) all.clear()
        several = severalNow
        while (from < all.size && from < lines.size && all[from].line == lines[from]) from++
        if (from == lines.size && from == all.size && from > 0) return
        // What is under the last one that stays depends on the next.
        val first = if (from > 0) all[--from] else null
        var next = first?.mark ?: lines.firstOrNull()?.let { mark(it, null, null) }
        var y = first?.y ?: top
        var lastDay = if (from > 0) days.of(all[from - 1].line.at) else null
        // The last line of every place so far; only what was said in the same breath matters.
        val lasts = HashMap<String, Pair<LogLine, Mark>>()
        var back = from - 1
        while (first != null && back >= 0 && all[back].line.isNear(first.line)) { val item = all[back--]; item.line.place?.let { lasts.getOrPut(it) { item.line to item.mark } } }
        while (all.size > from) index.remove(all.removeAt(all.size - 1).line.id)
        if (from == 0) index.clear()
        all.ensureCapacity(lines.size)
        for (i in from until lines.size) {
            val line = lines[i]
            val mark = next!!
            if (line.place != null) lasts[line.place] = line to mark
            next = lines.getOrNull(i + 1)?.let { mark(it, line, mark, it.place?.let(lasts::get)) }
            val shape = shapes.getOrPut(line.id) { form(line) }
            val day = days.of(line.at)
            val heading = several && day != lastDay
            // The lines of a message stand as close as one that is wrapped.
            val below = if (next?.goesOn == true) 0 else if (stacks) px(4) else px(2)
            val height = maxOf(1, shape.rows) * row + above(mark) + head(mark) + below + if (heading) dayHeight else 0
            index[line.id] = i
            all += Item(line, shape, mark, line.at.takeIf { heading }, y, height)
            y += height
            lastDay = day
        }
        height = y
    }

    private fun measure() {
        letter = type.letter(look.size)
        row = (look.size * 20 / 13).roundToInt()
        val time = look.inset + 8 * letter + gap
        val narrow = time + 12 * letter > look.width - look.inset
        stacks = look.stacks && (look.columns.isNotEmpty() || narrow)
        headRows = if (narrow && look.columns.isNotEmpty()) 2 else 1
        var x = time
        columnX = listOf(look.inset) + look.columns.map { column -> x.also { x += column.letters * letter + gap } }
        textX = if (stacks) look.inset else x
    }

    // Rows

    private fun fields(line: LogLine) = if (look.fields || line.text.isEmpty()) line.fields else emptyList()

    private fun written(line: LogLine) = (listOf(line.text).filter { it.isNotEmpty() } + fields(line).map { "${it.name}=${it.value}" }).joinToString("  ")

    private fun form(line: LogLine): Shape {
        val fields = fields(line)
        val spans = ArrayList<Span>(fields.size * 2)
        val text = if (fields.isEmpty()) shown(line.text) else buildString {
            append(shown(line.text))
            for (field in fields) {
                if (isNotEmpty()) append("  ")
                val at = length
                append(shown(field.name)).append('=')
                val named = length
                append(shown(field.value))
                spans += Span(at, named, false)
                spans += Span(named, length, true)
            }
        }
        val most = if (look.wrap) look.most else 1
        val even = text.all { it.code < 0x80 }
        val rows = wrapped(text, letters, most, look.wrap) { s, end -> if (even) minOf(letters, end - s) else type.fits(text, s, end, look.size, letters * letter) }
        // The mark of a cut row stands in its last letter's place: with large text there is no room after it.
        if (rows.cut) {
            val (s, e) = rows.starts.last() to rows.ends.last()
            val full = if (even) e - s >= letters else type.fits(text, s, minOf(text.length, e + 1), look.size, (letters - 1) * letter) < e - s
            if (full && e - s > 1) rows.ends[rows.ends.size - 1] = if (e - s > 2 && text[e - 1].isLowSurrogate()) e - 2 else e - 1
        }
        return Shape(text, rows.starts.toIntArray(), rows.ends.toIntArray(), spans, rows.cut)
    }

    internal class Rows(val starts: ArrayList<Int> = ArrayList(1), val ends: ArrayList<Int> = ArrayList(1), var cut: Boolean = false) {
        fun add(start: Int, end: Int) { starts += start; ends += end }
    }

    companion object {
        /** As it is drawn: a tab is as wide as four letters, and what has no letter of its own is a space. */
        private fun shown(text: String): String {
            if (text.none { it < ' ' && it != '\n' || it == '\u007f' }) return text
            return buildString(text.length + 16) { for (c in text) if (c == '\t') append("    ") else append(if (c < ' ' && c != '\n' || c == '\u007f') ' ' else c) }
        }

        /** Rows of a text: broken at a space, or anywhere in a word that is longer than a row. `fits` says how many characters from a place on stand in one row. */
        internal fun wrapped(text: String, letters: Int, most: Int, words: Boolean, fits: (Int, Int) -> Int): Rows {
            val rows = Rows()
            var start = 0
            while (true) {
                val end = text.indexOf('\n', start).let { if (it < 0) text.length else it }
                var s = start
                while (true) {
                    val room = if (s < end) fits(s, end) else 0
                    if (end - s <= room) { rows.add(s, end); break }
                    var cut = s + room
                    var next = cut
                    if (words) {
                        var k = cut
                        while (k > s && text[k] != ' ') k--
                        if (k > s && (s until k).any { text[it] != ' ' }) {
                            var e = k + 1
                            while (e < end && text[e] != ' ' && e - k <= letters) e++
                            if (e - k <= letters) {
                                cut = k
                                next = k + 1
                                while (next < end && text[next] == ' ') next++
                            }
                        }
                    }
                    rows.add(s, cut)
                    s = next
                    if (s >= end) break
                    if (rows.starts.size == most) return rows.apply { this.cut = true }
                }
                if (end >= text.length) return rows
                if (rows.starts.size == most) return rows.apply { cut = true }
                start = end + 1
            }
        }

        /**
         * What a program writes in one breath over several lines arrives as lines of their own: the ones that go
         * on from the first share its red, also where another program wrote in between. `own` is the last line of
         * the same place, where that is not the one right before.
         */
        internal fun mark(line: LogLine, after: LogLine?, lastMark: Mark?, own: Pair<LogLine, Mark>? = null): Mark {
            if (after == null || lastMark == null) return Mark.of(false, line.fails, false, false, false, 0)
            val placed = line.place != null && after.place != null
            val (ownLine, ownMark) = own ?: (after to lastMark)
            val part = line.goesOn(ownLine)
            val goesOn = part && ownLine.id == after.id
            val ago = lastMark.ago + 1
            return Mark.of(
                goesOn, line.fails || part && ownMark.fails, line.at.epochSecond == after.at.epochSecond && (ago < Mark.AGAIN || goesOn),
                placed && line.cells["service"] == after.cells["service"], placed && line.place == after.place, ago,
            )
        }
    }
}

/** The day of many moments, asked in order: the calendar is asked once for each day. */
private class Days {
    private val zone = ZoneId.systemDefault()
    private var from = Instant.MAX
    private var until = Instant.MIN
    private var day = LocalDate.MIN

    fun of(date: Instant): LocalDate {
        if (date >= from && date < until) return day
        day = date.atZone(zone).toLocalDate()
        from = day.atStartOfDay(zone).toInstant()
        until = day.plusDays(1).atStartOfDay(zone).toInstant()
        return day
    }
}
