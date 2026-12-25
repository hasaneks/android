package build.servera.core.code

import build.servera.core.variables.Reference
import java.util.regex.Matcher
import java.util.regex.Pattern

/**
 * Code told apart by its parts, so that it can be coloured where it is written and where it is shown: the
 * dashboard's web/src/lib/syntax.ts, with the same languages and the same rules. Each language is read closely
 * enough for a field or a snippet: nothing here is checked, and what no part names is only text.
 */
object Syntax {
    enum class Lang {
        Shell, Json, Yaml, Env, Headers,
        /** Headers side by side, a comma between them, as a list of changes shows them. */
        HeaderList,
        Sql,
        /** A document or a filter as mongosh writes it. */
        Mongo,
        Xml, Markdown,
        /** One value: an address, a number, JSON, or just text. */
        Value,
        /** What a program or a server printed: JSON in it is read, the rest is text. */
        Output,
        /** No code: nothing in it is coloured but references. */
        Text,
    }

    enum class Kind { Key, String, Number, Literal, Comment, Punct, Variable, Reference }

    /** Counted as an editor counts (UTF-16). */
    data class Part(val start: Int, val end: Int, val kind: Kind)

    /** Longer than this it is shown as it is: nobody reads colours in it, and each letter typed would wait for them. */
    const val MOST = 60_000

    /** The parts of a text that have a colour, in order. */
    fun parts(text: String, lang: Lang): List<Part> {
        if (text.isEmpty() || text.length > MOST) return emptyList()
        // A ${{reference}} is one part wherever it stands: the language reads over it, and it is put back.
        val refs = if ("\${{" in text) Reference.split(text).filter { it.reference != null } else emptyList()
        if (refs.isEmpty()) return Reader(text).read(lang)
        val masked = StringBuilder(text)
        for (r in refs) for (i in r.range) masked[i] = HIDDEN
        return buildList {
            var next = 0
            for (part in Reader(masked.toString()).read(lang)) {
                var at = part.start
                while (next < refs.size && refs[next].at < part.end) {
                    val r = refs[next++]
                    val end = r.at + r.text.length
                    if (r.at > at) add(Part(at, r.at, part.kind))
                    add(Part(r.at, end, Kind.Reference))
                    at = maxOf(at, end)
                }
                if (part.end > at) add(Part(at, part.end, part.kind))
            }
            while (next < refs.size) refs[next++].let { add(Part(it.at, it.at + it.text.length, Kind.Reference)) }
        }
    }

    /** Whether it is written as JSON, as far as it goes: a line that begins with [time] is not. */
    fun looksJSON(text: String): Boolean = Reader(text).has(Patterns.jsonStart, 0, text.length)

    /** How a stretch of code looks. Of a reference the braces step back and the name stays; one that leads nowhere is underlined, as a mistake is. */
    enum class Look { Key, String, Number, Literal, Comment, Punct, Variable, Brace, Path, Broken }
    data class Stretch(val start: Int, val end: Int, val look: Look)

    /** The parts of a text as they look, in order; between them it is only text. */
    fun looks(text: String, lang: Lang, isBroken: (Reference) -> Boolean = { false }): List<Stretch> = parts(text, lang).flatMap { part ->
        if (part.kind != Kind.Reference) return@flatMap listOf(Stretch(part.start, part.end, look(part.kind)))
        var from = part.start + 3
        var to = part.end - 2
        while (from < to && text[from].isWhitespace()) from++
        while (to > from && text[to - 1].isWhitespace()) to--
        val broken = Reference.whole(text.substring(part.start, part.end))?.let(isBroken) == true
        listOf(Stretch(part.start, from, Look.Brace), Stretch(from, to, if (broken) Look.Broken else Look.Path), Stretch(to, part.end, Look.Brace))
    }

    private fun look(kind: Kind) = when (kind) {
        Kind.Key -> Look.Key
        Kind.String -> Look.String
        Kind.Number -> Look.Number
        Kind.Literal -> Look.Literal
        Kind.Comment -> Look.Comment
        Kind.Punct, Kind.Reference -> Look.Punct
        Kind.Variable -> Look.Variable
    }
}

/** A letter no language knows, in place of each of a reference. */
private const val HIDDEN = '\uE000'

/**
 * The dashboard's own, written for this engine: a `$` here also stands before a last line's end, so the end of a
 * text is `\z`. What repeats never gives back (`++`): the engine would keep a step for every letter of a long text,
 * and nothing here needs one back.
 */
private object Patterns {
    /** Letters of a name; on a phone `\w` would be those of every script. */
    private const val W = "A-Za-z0-9_"
    private fun made(pattern: String, flags: Int = 0): Pattern = Pattern.compile(pattern, flags)
    private const val ANY = Pattern.CASE_INSENSITIVE

    val filled = made("""(\$\{[^}]*+\}?)""")

    val json = made("""("(?:[^"\\\n]++|\\.)*+"(?=\s*+:))|("(?:[^"\\\n]++|\\.)*+"?)|(-?\b[0-9]+(?:\.[0-9]+)?(?:[eE][+-]?[0-9]+)?\b)|\b(true|false|null)\b|([{}\[\],:])""")
    // Where a pattern begins is looked for this far back only: the engine has to know how far.
    val mongo = made("""((?:"[^"\n]*+"|'[^'\n]*+'|(?<![$W$.])[$W$.]++)(?=\s*+:))|("(?:[^"\\\n]++|\\.)*+"?|'(?:[^'\\\n]++|\\.)*+'?|(?=/)(?<=[:,\[(]\s{0,40})/(?:[^/\\\n]|\\.)++/[$W]*+)|(-?\b[0-9]+(?:\.[0-9]+)?(?:[eE][+-]?[0-9]+)?\b)|\b(true|false|null|undefined|[A-Z][$W]*+(?=\())|([{}\[\](),:])""")

    val jsonStart = made("""^\s*+(?:\{\s*+(?:"|\}|\z)|\[\s*+(?:["{\[\]]|-?[0-9]+(?:\.[0-9]+)?\s*+[,\]]|(?:true|false|null)\b|\z))""")
    val xmlStart = made("""^\s*+<(?:[A-Za-z][$W:.-]*+[\s/>]|[?!])""")

    val number = made("""^-?[0-9]+(?:\.[0-9]+)?\z""")
    val literal = made("""^(?:true|false|null)\z""", ANY)
    val address = made("""^([a-z][a-z0-9+.-]*+)(://)([^/?#\s]*+)([^?#\s]*+)(\?[^#\s]*+)?(#\S*+)?\z""", ANY)
    /** One that begins with a reference: ${{Postgres.DATABASE_URL}}?sslmode=require. */
    val after = made("""^($HIDDEN[^?#\s]*+)(\?[^#\s]*+)\z""")
    val port = made("""(:)([0-9]+)\z""")
    val query = made("""((?<=[?&])[^?&=]++(?==))|([?&=])""")
    val middle = made("""^…([^"]*+"(?=\s*+(?:[,:}\]]|\z)))?+([\s\S]*+)\z""")
    val named = made(""""\s*+:""")

    val env = made("""(^[ \t]*+#.*$)|(^[ \t]*+)(export[^\S\n]++)?([^\s=#:]++)([^\S\n]*+(?:=|:(?=\s))(?:[^\S\n]*+(?!#))?+)("(?:[^"\\]++|\\[\s\S])*+"|'[^']*+'|`[^`]*+`|(?:(?![^\S\n]#).)*+)""", Pattern.MULTILINE)
    val rest = made("""([^\S\n]#.*+)""")

    /** A line that goes on with a \ is only space. */
    val word = made("""((?:\s++|\\\r?\n)++)|(#.*+)|('[^']*+'?|"(?:[^"\\]++|\\[\s\S])*+"?)|(\|\||&&|[|;&<>()]++)|(\$\{[^}]*+\}?|\$[$W]++|\$\([^)]*+\)?)|((?:[^\s'"|;&<>()$\\]++|\\[\s\S]|\$(?![$W{(]))++)""")
    val assigned = made("""^[$W]++=""")
    val before = made("""^(?:sudo|exec|env|export|time|nohup|then|do|else|if|while)\z""")
    val option = made("""^--?[A-Za-z]""")
    val redirect = made("""[<>]&?\z""")
    /** Options that take the next word, of what stands before a command. */
    val takes = mapOf("sudo" to made("""^-[ughpCDRT]\z"""), "env" to made("""^-[uC]\z"""), "exec" to made("""^-a\z"""), "time" to made("""^-[fo]\z"""))

    val header = made("""^(\s*+[^\s:]++)(\s*+:)([^\n]*+)\z""")
    val headerStart = made("""(?<=, )(?=[$W-]++: )""")

    val sql = made("""(--.*+|/\*[\s\S]*?(?:\*/|\z))|('(?:[^']++|'')*+'?|"[^"]*+"?|`[^`]*+`?)|\b([0-9]+(?:\.[0-9]+)?)\b|\b(true|false|null)\b|\b(select|from|where|and|or|not|in|is|as|on|join|left|right|inner|outer|full|cross|lateral|group|order|by|having|limit|offset|union|all|distinct|insert|into|values|update|set|delete|create|alter|drop|table|index|view|if|exists|primary|foreign|key|references|unique|default|returning|with|recursive|case|when|then|else|end|like|ilike|between|asc|desc|begin|commit|rollback|explain|analyze|vacuum|using|over|partition|for|do|nothing|conflict|show|grant|revoke|to|cascade|constraint|add|column|truncate|copy|interval)\b|((?:[(),;=<>*+%|!]|-(?!-)|/(?!\*))++)""", ANY)

    val xml = made("""(<!--[\s\S]*?(?:-->|\z))|(<[?!][^>]*+>?)|(</?[$W:.-]++|/?>)|((?<![$W:.-])[$W:.-]++(?==["']))|((?<==)(?:"[^"<>]*+"|'[^'<>]*+'))""")

    val heading = made("""^#{1,6}\s""")
    val point = made("""^\s*+(?:[-*]|[0-9]++\.)\s""")
    val inline = made("""(`[^`]++`)|(https?://[^\s`)]++)""")

    val jsonLine = made("""^\s*+(?:"(?:[^"\\]++|\\.)*+"\s*+(?::.*+|,)?|[}\]],?)\s*+\z""")

    val yamlKey = made("""^("[^"]*+"\s*+|'[^']*+'\s*+|[^\s#'"\-\[\]{},][^:#]*+|-(?=\S)[^:#]*+)(:)(?=\s|\z)""")
    /** A value in quotes, or a list or map on one line: quotes, & and * mean something where one begins. */
    val yamlFlow = made("""(\s#[^\n]*+\z)|(?:^|(?<=[\s,\[{:]))("(?:[^"\\]++|\\.)*+"?|'(?:[^']++|'')*+'?)|(\$\{[^}]*+\}?)|(?:^|(?<=[\s,\[{:]))([&*][$W.-]++)|(?:^|(?<=[\s,\[{]))(-?[0-9]+(?:\.[0-9]+)?(?=[\s,\]}]|\z))|(?:^|(?<=[\s,\[{]))(true|false|null|yes|no|on|off|~)(?=[\s,\]}]|\z)|([\[\]{},])""", ANY)
    /** An &anchor, an *alias or a !tag before a value. */
    val yamlName = made("""^\s*+(?:[&*][^\s,\[\]{}]++|!\S*+)(?=\s|\z)""")
    val yamlOpens = made("""^\s*+["'\[{]""")
    val yamlNote = made("""\s#""")
    val yamlWord = made("""^(?:true|false|null|yes|no|on|off|~)\z""", ANY)
}

/** Reads a text or a stretch of it, and keeps the parts it finds. `^` and `\z` are the ends of the stretch, so each can be read as if it were alone. */
private class Reader(private val text: String) {
    private val out = ArrayList<Syntax.Part>()

    fun read(lang: Syntax.Lang): List<Syntax.Part> {
        val end = text.length
        when (lang) {
            Syntax.Lang.Shell -> shell(0, end)
            Syntax.Lang.Json -> json(0, end)
            Syntax.Lang.Yaml -> eachLine(0, end, ::yaml)
            Syntax.Lang.Env -> env(0, end)
            Syntax.Lang.Headers -> eachLine(0, end, ::header)
            Syntax.Lang.HeaderList -> headerList(0, end)
            Syntax.Lang.Sql -> by(Patterns.sql, sqlKinds, 0, end)
            Syntax.Lang.Mongo -> by(Patterns.mongo, jsonKinds, 0, end)
            Syntax.Lang.Xml -> xml(0, end)
            Syntax.Lang.Markdown -> eachLine(0, end, ::markdown)
            Syntax.Lang.Value -> value(0, end)
            Syntax.Lang.Output -> output(0, end)
            Syntax.Lang.Text -> {}
        }
        return out
    }

    // Its tools

    /** Neighbours of one kind are one part. */
    private fun add(from: Int, to: Int, kind: Syntax.Kind) {
        if (from < 0 || to <= from) return
        val last = out.lastOrNull()
        if (last != null && last.kind == kind && last.end == from) out[out.size - 1] = last.copy(end = to) else out += Syntax.Part(from, to, kind)
    }
    private fun add(m: Matcher, group: Int, kind: Syntax.Kind) = add(m.start(group), m.end(group), kind)

    private fun over(pattern: Pattern, from: Int, to: Int): Matcher = pattern.matcher(text).region(from, maxOf(from, to))
    private fun first(pattern: Pattern, from: Int, to: Int): Matcher? = over(pattern, from, to).takeIf { it.find() }
    fun has(pattern: Pattern, from: Int, to: Int): Boolean = over(pattern, from, to).find()

    private fun trimmed(from: Int, to: Int): Pair<Int, Int> {
        var start = from
        var end = to
        while (start < end && text[start].isWhitespace()) start++
        while (end > start && text[end - 1].isWhitespace()) end--
        return start to end
    }

    /** Reads by a pattern whose groups are kinds, in the order given; what it leaves out is text. */
    private fun by(pattern: Pattern, kinds: List<Syntax.Kind>, from: Int, to: Int) {
        if (to <= from) return
        val m = over(pattern, from, to)
        while (m.find()) kinds.indices.firstOrNull { m.start(it + 1) >= 0 }?.let { add(m.start(), m.end(), kinds[it]) }
    }

    private fun eachLine(from: Int, end: Int, read: (Int, Int) -> Unit) {
        var at = from
        while (at < end) {
            val stop = text.indexOf('\n', at).let { if (it < 0 || it > end) end else it }
            if (stop > at) read(at, stop)
            at = stop + 1
        }
    }

    /** A string whose ${VARIABLES} are filled in. */
    private fun string(from: Int, to: Int) {
        var at = from
        val m = over(Patterns.filled, from, to)
        while (m.find()) {
            add(at, m.start(), Syntax.Kind.String)
            add(m.start(), m.end(), Syntax.Kind.Variable)
            at = m.end()
        }
        add(at, to, Syntax.Kind.String)
    }

    // JSON and a value

    private fun json(from: Int, to: Int) = by(Patterns.json, jsonKinds, from, to)
    private fun xml(from: Int, to: Int) = by(Patterns.xml, xmlKinds, from, to)
    private fun query(from: Int, to: Int) { if (from >= 0) by(Patterns.query, listOf(Syntax.Kind.Literal, Syntax.Kind.Punct), from, to) }

    private fun address(from: Int, to: Int) {
        first(Patterns.after, from, to)?.let { return query(it.start(2), it.end(2)) }
        val m = first(Patterns.address, from, to) ?: return
        add(m, 1, Syntax.Kind.Key)
        add(m, 2, Syntax.Kind.Punct)
        first(Patterns.port, m.start(3), m.end(3))?.let { add(it, 1, Syntax.Kind.Punct); add(it, 2, Syntax.Kind.Number) }
        query(m.start(5), m.end(5))
        add(m, 6, Syntax.Kind.Comment)
    }

    /** The middle of a long JSON text, from the "…" it was cut at: that may have been within a string. */
    private fun middle(from: Int, to: Int): Boolean {
        if (to <= from || text[from] != '…') return false
        val m = first(Patterns.middle, from, to) ?: return false
        if (!has(Patterns.named, from, to)) return false
        add(m, 1, Syntax.Kind.String)
        json(m.start(2), m.end(2))
        return true
    }

    private fun value(from: Int, to: Int) {
        if (to <= from || middle(from, to)) return
        if (has(Patterns.jsonStart, from, to)) return json(from, to)
        if (has(Patterns.xmlStart, from, to)) return xml(from, to)
        val (start, end) = trimmed(from, to)
        if (end <= start) return
        if (has(Patterns.number, start, end)) add(start, end, Syntax.Kind.Number)
        else if (has(Patterns.literal, start, end)) add(start, end, Syntax.Kind.Literal)
        else address(start, end)
    }

    // .env

    /** The lines of a .env file; a value in quotes may go on over several. */
    private fun env(from: Int, to: Int) {
        var last = from
        val m = over(Patterns.env, from, to)
        while (m.find()) {
            // What follows a value on its line: a comment.
            by(Patterns.rest, listOf(Syntax.Kind.Comment), last, m.start())
            last = m.end()
            if (m.start(1) >= 0) { add(m, 1, Syntax.Kind.Comment); continue }
            add(m, 3, Syntax.Kind.Literal)
            add(m, 4, Syntax.Kind.Key)
            add(m, 5, Syntax.Kind.Punct)
            if (m.end(6) <= m.start(6)) continue
            when (text[m.start(6)]) {
                '"' -> add(m, 6, Syntax.Kind.String)
                '\'', '`' -> quoted(m.start(6), m.end(6))
                else -> value(m.start(6), m.end(6))
            }
        }
        by(Patterns.rest, listOf(Syntax.Kind.Comment), last, to)
    }

    /** JSON stands in quotes there, to keep its own. */
    private fun quoted(from: Int, to: Int) {
        if (to - from <= 2 || !has(Patterns.jsonStart, from + 1, to - 1)) return add(from, to, Syntax.Kind.String)
        add(from, from + 1, Syntax.Kind.Punct)
        json(from + 1, to - 1)
        add(to - 1, to, Syntax.Kind.Punct)
    }

    // A shell command

    /** Whether a line ends in the space between two words, and not only goes on after a \. */
    private fun ends(from: Int, to: Int): Boolean = (from until to).any { at ->
        if (text[at] != '\n') return@any false
        val back = if (at > from && text[at - 1] == '\r') at - 1 else at
        back == from || text[back - 1] != '\\'
    }

    private fun shell(from: Int, to: Int) {
        // Where a command begins: at the start, after an operator or a line's end, and after what stands before one.
        var begins = true
        var apart = true
        // sudo and the like, while the command after it has not come; and whether the next word belongs to an option of that.
        var led = ""
        var taken = false
        val m = over(Patterns.word, from, to)
        while (m.find()) {
            val start = m.start()
            val end = m.end()
            fun took(group: Int) = m.start(group) >= 0
            if (took(1)) {
                if (ends(start, end)) { begins = true; led = ""; taken = false }
                apart = true
                continue
            }
            val free = apart && begins && !taken
            var next = apart && taken // the command comes after it
            if (apart) taken = false
            val name = if (free && took(6)) first(Patterns.assigned, start, end)?.end() else null
            if (took(2) && apart) add(start, end, Syntax.Kind.Comment)
            else if (took(3)) { if (text[start] == '"') string(start, end) else add(start, end, Syntax.Kind.String) }
            else if (took(4)) {
                add(start, end, Syntax.Kind.Punct)
                begins = !has(Patterns.redirect, start, end)
                led = ""
                taken = false
                apart = true
                continue
            } else if (took(5)) add(start, end, Syntax.Kind.Variable)
            else if (name != null) {
                add(start, name - 1, Syntax.Kind.Literal)
                add(name - 1, name, Syntax.Kind.Punct)
                value(name, end)
                apart = false
                continue // the command comes after it
            } else if (free && text[start] != '-') {
                add(start, end, Syntax.Kind.Key)
                begins = has(Patterns.before, start, end)
                led = if (begins) text.substring(start, end) else ""
                apart = false
                continue
            } else if (apart && has(Patterns.option, start, end)) {
                val sign = text.indexOf('=', start).takeIf { it in start until end }
                add(start, sign ?: end, Syntax.Kind.Literal)
                if (sign != null) {
                    add(sign, sign + 1, Syntax.Kind.Punct)
                    value(sign + 1, end)
                }
                if (free && led.isNotEmpty()) next = true
                taken = next && Patterns.takes[led]?.let { has(it, start, end) } == true
            } else if (apart) value(start, end)
            // A word that goes on, as in a"b", changes nothing about what comes.
            if (apart) begins = next
            apart = false
        }
    }

    // The others

    private fun header(from: Int, to: Int) {
        val m = first(Patterns.header, from, to) ?: return
        add(m, 1, Syntax.Kind.Key)
        add(m, 2, Syntax.Kind.Punct)
        value(m.start(3), m.end(3))
    }

    private fun headerList(from: Int, to: Int) {
        var at = from
        val starts = buildList { val m = over(Patterns.headerStart, from, to); while (m.find()) add(m.start()); add(to) }
        for (start in starts) {
            val ends = start - at >= 2 && text.startsWith(", ", start - 2)
            if (start > at) header(at, if (ends) start - 2 else start)
            if (ends) add(start - 2, start, Syntax.Kind.Punct)
            at = start
        }
    }

    private fun markdown(from: Int, to: Int) {
        if (has(Patterns.heading, from, to)) return add(from, to, Syntax.Kind.Key)
        val point = first(Patterns.point, from, to)?.end() ?: from
        add(from, point, Syntax.Kind.Punct)
        by(Patterns.inline, listOf(Syntax.Kind.String, Syntax.Kind.Number), point, to)
    }

    private fun output(from: Int, to: Int) {
        if (has(Patterns.xmlStart, from, to)) return xml(from, to)
        // A line that is JSON, or a line of JSON spread over several.
        eachLine(from, to) { a, b -> if (has(Patterns.jsonStart, a, b) || has(Patterns.jsonLine, a, b)) json(a, b) }
    }

    private fun yaml(from: Int, end: Int) {
        fun space(i: Int) = text[i].isWhitespace()
        var at = from
        while (at < end && space(at)) at++
        if (at >= end) return
        if (text[at] == '#') return add(at, end, Syntax.Kind.Comment)
        // A list item: "- ", or one in another, "- - ".
        while (at < end && text[at] == '-' && (at + 1 == end || space(at + 1))) {
            val dash = at++
            while (at < end && space(at)) at++
            add(dash, at, Syntax.Kind.Punct)
        }
        if (at >= end) return
        first(Patterns.yamlKey, at, end)?.let { m ->
            trimmed(m.start(1), m.end(1)).let { (a, b) -> add(a, b, Syntax.Kind.Key) }
            add(m, 2, Syntax.Kind.Punct)
            at = m.end()
        }
        yamlValue(at, end)
    }

    /** What stands after a key or a dash. Without quotes it is one value up to a comment, whatever is in it. */
    private fun yamlValue(whole: Int, to: Int) {
        var from = whole
        while (true) {
            val name = first(Patterns.yamlName, from, to) ?: break
            add(name.start(), name.end(), Syntax.Kind.Literal)
            from = name.end()
        }
        if (!has(Patterns.yamlOpens, from, to)) {
            val note = first(Patterns.yamlNote, from, to)?.start() ?: to
            val (a, b) = trimmed(from, note)
            if (has(Patterns.number, a, b)) add(from, note, Syntax.Kind.Number)
            else if (has(Patterns.yamlWord, a, b)) add(from, note, Syntax.Kind.Literal)
            else by(Patterns.filled, listOf(Syntax.Kind.Variable), from, note)
            return add(note, to, Syntax.Kind.Comment)
        }
        val start = out.size
        by(Patterns.yamlFlow, flowKinds, from, to)
        // The strings among them are read once more, for the ${VARIABLES} in them.
        val found = out.subList(start, out.size).toList()
        if (found.none { it.kind == Syntax.Kind.String }) return
        while (out.size > start) out.removeAt(out.size - 1)
        for (part in found) if (part.kind == Syntax.Kind.String) string(part.start, part.end) else add(part.start, part.end, part.kind)
    }

    private companion object {
        val jsonKinds = listOf(Syntax.Kind.Key, Syntax.Kind.String, Syntax.Kind.Number, Syntax.Kind.Literal, Syntax.Kind.Punct)
        val sqlKinds = listOf(Syntax.Kind.Comment, Syntax.Kind.String, Syntax.Kind.Number, Syntax.Kind.Literal, Syntax.Kind.Key, Syntax.Kind.Punct)
        val xmlKinds = listOf(Syntax.Kind.Comment, Syntax.Kind.Comment, Syntax.Kind.Key, Syntax.Kind.Literal, Syntax.Kind.String)
        val flowKinds = listOf(Syntax.Kind.Comment, Syntax.Kind.String, Syntax.Kind.Variable, Syntax.Kind.Literal, Syntax.Kind.Number, Syntax.Kind.Literal, Syntax.Kind.Punct)
    }
}
