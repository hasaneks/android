package build.servera.core.code

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The dashboard's own cases (web/src/lib/syntax.test.ts), and how the parts look. */
class SyntaxTest {
    private val samples = listOf(
        "",
        "\n\n",
        "node server.js --port=3000 && PORT=80 exec \"a b\" | tee \$LOG # note",
        "{\"a\": [1, -2.5e3, true], \"b\": \"x\\\"y\", \"c\": \${{COUNT}}}",
        "{\"open\": \"never closed",
        "services:\n  web:\n    image: \"nginx:\${TAG}\" # note\n    ports: [80, *a]\n  - - x",
        "# note\nexport A=1\nB=\"two\nlines\" # after\nC='x'\nD: 4\nnonsense\nE=\${{Postgres.DATABASE_URL}}?a=\${{A}}\${{B}}",
        "Authorization: Bearer \${{TOKEN}}\nX-Retry: 3\nbroken",
        "select id, 'it''s' from users where a = 1 -- note",
        "<a href=\"x\">text</a><!-- note",
        "…, \"name\": \"Item 1\" }, { \"id\": 2, \"na…",
        "A: b, c, X-Team: shop",
        "## Title\n- `a` b https://x.y/z",
        "postgres://user:p@ss@host:5432/db?sslmode=disable&x=1#y",
        "-----BEGIN KEY-----\nabc==\n-----END KEY-----\n\\",
        "emoji 👩‍👩‍👧 = \"ü \${A} 👋\" # 🎉",
        "\uFEFFecho 🎉\"x\" \${{A}}",
    )

    /** The coloured parts, as kind:text. */
    private fun read(text: String, lang: Syntax.Lang) = Syntax.parts(text, lang).map { "${it.kind.name.lowercase()}:${text.substring(it.start, it.end)}" }

    /** In order, apart, and within the text. */
    private fun holds(text: String, lang: Syntax.Lang) {
        var at = 0
        for (part in Syntax.parts(text, lang)) {
            assertTrue("$lang: $text", part.start >= at && part.end > part.start && part.end <= text.length)
            at = part.end
        }
    }

    /** Text as it is while it is typed: cut anywhere, and in any order. */
    @Test fun staysInTheText() {
        val all = samples.joinToString("\n")
        for (lang in Syntax.Lang.entries) {
            samples.forEach { holds(it, lang) }
            for (i in all.indices step 9) holds(all.substring(i, minOf(i + 90, all.length)), lang)
        }
    }

    @Test fun keepsAReferenceWhole() {
        for (lang in Syntax.Lang.entries) for (text in listOf("x \${{Postgres.DATABASE_URL}} y", "\"\${{A}}\${{B}}\"", "A=\${{ shared.KEY }}", "{\"a\": \${{N}}}", "'\${{A}}"))
            assertEquals("$lang: $text", Regex("""\$\{\{.*?\}\}""").findAll(text).map { "reference:${it.value}" }.toList(), read(text, lang).filter { it.startsWith("reference:") })
    }

    @Test fun readsACommand() {
        assertEquals(listOf<String>("key:sudo", "key:npm", "literal:--mode", "punct:=", "punct:&&", "literal:PORT", "punct:=", "number:80", "key:node", "string:\"my app.js\""), read("sudo npm run build --mode=prod && PORT=80 node \"my app.js\"", Syntax.Lang.Shell))
        assertEquals(listOf<String>("key:curl", "literal:-fsS", "key:http", "punct:://", "punct::", "number:3000"), read("curl -fsS http://localhost:3000/health", Syntax.Lang.Shell))
        assertEquals(listOf<String>("key:echo", "variable:\$HOME", "comment:# note"), read("echo \$HOME/a#b # note", Syntax.Lang.Shell))
        assertEquals(listOf<String>("key:a", "key:c"), read("a \\\n  b\nc", Syntax.Lang.Shell))
        assertEquals(listOf<String>("key:a", "punct:&&", "key:b"), read("a && \\\n  b", Syntax.Lang.Shell))
        assertEquals(listOf<String>("literal:A", "punct:=", "key:b", "literal:--c"), read("A=x \\\r\n  b \\\n--c", Syntax.Lang.Shell))
        // Where output goes is no command, and neither is what is said to sudo.
        assertEquals(listOf<String>("key:node", "punct:>", "number:2", "punct:>&", "number:1"), read("node a.js > log 2>&1", Syntax.Lang.Shell))
        assertEquals(listOf<String>("key:sudo", "literal:-u", "literal:-E", "key:php"), read("sudo -u www-data -E php artisan", Syntax.Lang.Shell))
        assertEquals(listOf<String>("key:sudo", "literal:-u", "string:\"\$U\"", "key:php"), read("sudo -u \"\$U\" php", Syntax.Lang.Shell))
        assertEquals(listOf<String>("key:env", "literal:-i", "literal:A", "punct:=", "number:1", "key:node"), read("env -i A=1 node", Syntax.Lang.Shell))
        assertEquals(listOf<String>("literal:--port", "number:80", "literal:-v"), read("--port 80 -v", Syntax.Lang.Shell))
    }

    @Test fun readsAComposeFile() {
        assertEquals(listOf<String>("key:a", "punct::", "comment: # note\r"), read("a: don't # note\r", Syntax.Lang.Yaml))
        assertEquals(listOf<String>("key:url", "punct::"), read("url: http://x/?a=1&b=2*c", Syntax.Lang.Yaml))
        assertEquals(listOf<String>("key:note", "punct::"), read("note: Turn off the light, 5 times", Syntax.Lang.Yaml))
        assertEquals(listOf<String>("punct:- ", "key:image", "punct::", "variable:\${TAG}", "comment: # x"), read("- image: nginx:\${TAG} # x", Syntax.Lang.Yaml))
        assertEquals(listOf<String>("key:a", "punct::", "literal: &one", "string:\"x y\"", "comment: # z", "key:<<", "punct::", "literal: *one", "key:b", "punct::", "number: 5"), read("a: &one \"x y\" # z\n<<: *one\nb: 5", Syntax.Lang.Yaml))
        assertEquals(listOf<String>("punct:[", "number:80", "punct:,", "string:\"a\"", "punct:,", "literal:*b", "punct:,", "punct:]"), read("[80, \"a\", *b, it's]", Syntax.Lang.Yaml))
    }

    @Test fun readsTheRest() {
        assertEquals(listOf<String>("key:<p>", "key:<a", "literal:href", "string:'x'", "key:>", "key:</a></p>"), read("<p>Don't worry, it's <a href='x'>fine</a></p>", Syntax.Lang.Output))
        assertEquals(listOf<String>("punct:{", "key:a", "punct::", "number:1.5e3", "punct:}"), read("{a: 1.5e3}", Syntax.Lang.Mongo))
        assertEquals(listOf<String>("punct:!=", "number:1", "comment:-- x", "punct:->>", "string:'c'", "punct:,", "comment:-- d"), read("a != 1 -- x\nb->>'c',-- d", Syntax.Lang.Sql))
    }

    @Test fun readsAnEnvFile() {
        assertEquals(read("# all\nPORT=3000\nexport KEY=\"a\nB=c\"\nCOLOR=#fff # white\nON=true", Syntax.Lang.Env), listOf(
            "comment:# all", "key:PORT", "punct:=", "number:3000", "literal:export ", "key:KEY", "punct:=", "string:\"a\nB=c\"", "key:COLOR", "punct:=", "comment: # white", "key:ON", "punct:=", "literal:true",
        ))
        assertEquals(read("A='{\"on\": true}'\nB=\${{Db.URL}}?ssl=1", Syntax.Lang.Env), listOf(
            "key:A", "punct:='{", "key:\"on\"", "punct::", "literal:true", "punct:}'", "key:B", "punct:=", "reference:\${{Db.URL}}", "punct:?", "literal:ssl", "punct:=",
        ))
        assertEquals(listOf<String>("key:A", "punct:=", "comment: # note", "key:B", "punct:=  "), read("A= # note\nB=  x", Syntax.Lang.Env))
        // A dollar in a password is a dollar: only \${{…}} leads elsewhere.
        assertEquals(listOf<String>("key:PASS", "punct:="), read("PASS=pa\$\$word", Syntax.Lang.Env))
    }

    @Test fun tellsWhatOneValueIs() {
        assertEquals(listOf<String>("punct:{", "key:\"job\"", "punct::", "string:\"x\"", "punct:}"), read("{\"job\": \"x\"}", Syntax.Lang.Value))
        assertEquals(listOf<String>("number:42"), read(" 42 ", Syntax.Lang.Value))
        assertEquals(listOf<String>(), read("just some text", Syntax.Lang.Value))
        assertEquals(listOf<String>("key:https", "punct:://", "reference:\${{HOST}}", "punct:?", "literal:q", "punct:="), read("https://\${{HOST}}/jobs?q=1", Syntax.Lang.Value))
    }

    @Test fun readsWhatAListShowsOfARequest() {
        assertEquals(listOf<String>("key:X-Key", "punct::", "punct:, ", "key:X-Team", "punct::"), read("X-Key: a, b, X-Team: shop", Syntax.Lang.HeaderList))
        // A long body begins where it was cut, within a string or outside one.
        assertEquals(listOf<String>("string:em 1\"", "punct:,", "key:\"id\"", "punct::", "number:2", "punct:}"), read("…em 1\", \"id\": 2 }", Syntax.Lang.Value))
        assertEquals(listOf<String>("punct:,", "key:\"id\"", "punct::", "number:2", "punct:,", "string:\"na…"), read("…, \"id\": 2, \"na…", Syntax.Lang.Value))
        assertEquals(listOf<String>("key:\"id\"", "punct::", "number:2"), read("…\"id\": 2", Syntax.Lang.Value))
        assertEquals(listOf<String>(), read("…and so on, he said", Syntax.Lang.Value))
    }

    @Test fun readsTheJSONInWhatAProgramPrinted() {
        assertEquals(listOf<String>(), read("[INFO] started\n[2026-01-02 10:00] ok", Syntax.Lang.Output))
        assertEquals(listOf<String>("punct:{", "key:\"sent\"", "punct::", "number:3", "punct:}"), read("200 OK\n{\n  \"sent\": 3\n}", Syntax.Lang.Output))
    }

    /** What Windows writes may begin with a byte order mark, which counts as a letter. */
    @Test fun countsAByteOrderMark() = assertEquals(listOf(0..2, 2..3, 3..4), Syntax.parts("\uFEFFA=1", Syntax.Lang.Env).map { it.start..it.end })

    @Test fun readsLongTextQuickly() {
        val began = System.nanoTime()
        for (lang in Syntax.Lang.entries) for (c in listOf("a", " ", "a ", "a\\\n", "\"", "'", "\\", "1", "-", "- ", "=", "&x", "&x ", "! ", "<", "<!--", "/", "/*", ":", "[", "{", "#", "\${", "\$(", "\r", "\n", " \n"))
            Syntax.parts(c.repeat(50_000 / c.length), lang)
        val took = (System.nanoTime() - began) / 1_000_000
        assertTrue("$took ms", took < 20_000)
        // What is longer still is left as it is.
        assertTrue(Syntax.parts("{\"a\":1}".repeat(10_000), Syntax.Lang.Json).isEmpty())
    }

    @Test fun aReferenceStepsBackFromItsName() {
        fun looks(broken: Boolean) = Syntax.looks("a \${{ Db.URL }}", Syntax.Lang.Value) { broken }.map { it.look }
        assertEquals(listOf(Syntax.Look.Brace, Syntax.Look.Path, Syntax.Look.Brace), looks(false))
        assertEquals(listOf(Syntax.Look.Brace, Syntax.Look.Broken, Syntax.Look.Brace), looks(true))
        assertEquals(listOf(0..4, 4..10, 10..13), Syntax.looks("\${{ Db.URL }}", Syntax.Lang.Value).map { it.start..it.end })
    }
}
