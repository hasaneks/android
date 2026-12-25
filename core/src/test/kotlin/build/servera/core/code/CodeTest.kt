package build.servera.core.code

import build.servera.core.APIClient
import build.servera.core.JSONValue
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/** The code of a function, and what editors of code go by. */
class CodeTest {
    private fun code(bundle: String, a: String, b: String) = FnCode("bun", "1.3", bundle, listOf(FnFile("index.ts", a), FnFile("lib.ts", b)))

    /** Two people write one function: what they changed in different files goes together, a file both changed is looked at. */
    @Test fun movesLinesBack() {
        assertEquals("a:\nb:\n  c" to 3..8, CodeText.outdent("a:\n  b:\n    c", 5, 12, 2))
        assertEquals("b" to 0..0, CodeText.outdent(" b", 1, 1, 2))
        assertEquals("b" to 1..1, CodeText.outdent("b", 1, 1, 2))
    }

    @Test fun functionOfTwo() {
        val draft = FnDraft().following(code("1", "a", "b")).with("index.ts", FnEdit.Text("mine"))
        val other = code("2", "a", "theirs")
        val same = code("3", "theirs", "theirs")
        assertTrue(draft.clashes(other).isEmpty())
        assertEquals(listOf("index.ts"), draft.clashes(same))
        val on = draft.following(other)
        assertEquals("2", on.base?.bundle)
        assertEquals(1, on.edits.size)
        assertEquals("it is not settled before somebody chose", "2", on.following(same).base?.bundle)
    }

    @Test fun whatDiffers() {
        assertEquals(listOf("e", "f", "g", "G"), DiffLine.between("a\nb\nc\nd\ne\nf\ng", "a\nb\nc\nd\ne\nf\nG").map { it.text })
        val both = DiffLine.between("x\n1\n2\n3\n4\n5\n6\ny", "X\n1\n2\n3\n4\n5\n6\nY").map { it.kind }
        assertEquals(with(DiffLine.Kind.Same) { listOf(DiffLine.Kind.Theirs, DiffLine.Kind.Mine, this, this, DiffLine.Kind.Gap, this, this, DiffLine.Kind.Theirs, DiffLine.Kind.Mine) }, both)
        assertTrue(DiffLine.between("a\nb", "a\nb").isEmpty())
        assertEquals(listOf("a", "b", "a"), DiffLine.between("a\na", "a\nb\na").map { it.text })
    }

    @Test fun orderAndRules() {
        val saved = listOf(FnFile("v10.ts"), FnFile("v2.ts"), FnFile("index.ts"), FnFile("Lib/a.ts"))
        val draft = FnDraft(mapOf("v2.ts" to FnEdit.Removed, "api.ts" to FnEdit.Text(""), "index.ts" to FnEdit.Text("")))
        assertEquals(listOf("index.ts", "api.ts", "Lib/a.ts", "v10.ts"), draft.files(saved).map { it.path })
        assertEquals("what was typed back is no change", setOf("v2.ts", "api.ts"), draft.changed(saved))
        assertEquals(setOf("v2.ts", "api.ts"), draft.settled(saved).edits.keys)
        assertEquals(listOf("index.ts", "v2.ts", "v10.ts"), FnDraft().files(saved.take(3)).map { it.path })
        assertEquals("There is a file with this name.", FnRules.problem("INDEX.ts", listOf("index.ts")))
        assertEquals("A file and a folder cannot have the same name.", FnRules.problem("lib", listOf("lib/a.ts")))
        assertEquals("At most three folders deep.", FnRules.problem("a/b/c/d/e.ts", emptyList()))
        assertEquals("Use letters, digits, dots, dashes and underscores.", FnRules.problem("a b.ts", emptyList()))
        assertNull(FnRules.problem("lib/db.ts", listOf("index.ts")))
        assertEquals("lib/db.ts", FnRules.clean(" ./lib/db.ts "))
    }

    /** An older installation has a bundle for its code, and does not know the word for the one that new code was made from. */
    @Test fun codeOfAnOlderInstallation() = runBlocking {
        for (knows in listOf(true, false)) MockWebServer().use { server ->
            server.start()
            if (!knows) server.enqueue(MockResponse(code = 422, body = """{"error": "invalid request body: json: unknown field \"base\""}"""))
            server.enqueue(MockResponse(body = """{"runtime": "bun", "runtimeVersion": "1.3", "files": []}"""))
            val id = UUID.randomUUID()
            APIClient(server.url("/").toString(), null).saveCode(listOf(FnFile("index.ts", "a")), "b1", id, emptyMap())
            assertEquals(if (knows) 1 else 2, server.requestCount)
            val first = server.takeRequest()
            assertEquals("PUT /api/v1/services/$id/code", "${first.method} ${first.target}")
            assertEquals(JSONValue.parse("""{"files":[{"path":"index.ts","content":"a"}],"base":"b1"}"""), JSONValue.parse(first.body!!.utf8()))
            if (!knows) assertEquals("""{"files":[{"path":"index.ts","content":"a"}]}""", server.takeRequest().body!!.utf8())
        }
    }

    @Test fun aRequestAsItIsSent() {
        assertEquals(FnInvoke("GET", "/a"), FnRequest("GET", "a", "x").sent)
        assertEquals(FnInvoke("POST", "/", """{"a":1}""", mapOf("content-type" to "application/json")), FnRequest("POST", "/", """{"a":1}""").sent)
        assertEquals(FnInvoke("PUT", "/", "x"), FnRequest("PUT", "/", "x").sent)
    }

    @Test fun printsJSON() {
        assertEquals("{\n  \"b\": [\n    1,\n    \"a, \\\"{\"\n  ],\n  \"a\": {},\n  \"c\": []\n}", FnPretty.body("""{"b":[1,"a, \"{"],"a":{ },"c":[]}"""))
        assertEquals("{not}", FnPretty.body("{not}"))
    }

    @Test fun colours() {
        fun roles(grammar: CodeGrammar, text: String) = grammar.spans(text).map { text.substring(it.start, it.end) to it.role }
        assertEquals(
            listOf("const" to CodeRole.Type, "\"http://x\"" to CodeRole.String, "// Url" to CodeRole.Quiet, "return" to CodeRole.Type, "URL" to CodeRole.Literal, "3" to CodeRole.Number, "null" to CodeRole.Number),
            roles(CodeGrammar.file("lib/a.ts"), "const u = \"http://x\" // Url\nreturn URL + process.env.HOME + 3 ?? null"),
        )
        assertEquals(listOf("SELECT" to CodeRole.Type, "'it''s'" to CodeRole.String, "-1.5" to CodeRole.Number, "true" to CodeRole.Literal, "-- from" to CodeRole.Quiet), roles(CodeGrammar.Sql, "SELECT 'it''s', -1.5, true, a1, t.from -- from"))
        assertEquals(listOf("# a" to CodeRole.Quiet, "HSET" to CodeRole.Type, "\"x\"" to CodeRole.String, "1" to CodeRole.Number), roles(CodeGrammar.Redis, "# a\nHSET k \"x\" 1"))
        assertEquals(listOf("db" to CodeRole.Type, "1" to CodeRole.Number, "/* open" to CodeRole.Quiet), roles(CodeGrammar.Shell, "db.a.find(1) /* open"))
        assertEquals(
            listOf("image" to CodeRole.Type, ":" to CodeRole.Quiet, "\"nginx:" to CodeRole.String, "\${TAG}" to CodeRole.Variable, "\"" to CodeRole.String, "# b" to CodeRole.Quiet),
            roles(CodeGrammar.file("compose.yml"), "image: \"nginx:\${TAG}\" # b").map { it.first.trim() to it.second },
        )
        assertEquals(
            listOf("{" to CodeRole.Quiet, "\"a\"" to CodeRole.Type, ":" to CodeRole.Quiet, "\"b\"" to CodeRole.String, "}" to CodeRole.Quiet), roles(CodeGrammar.file("a.json"), "{\"a\": \"b\"}"),
        )
        assertEquals(listOf("_id" to CodeRole.Type, "ObjectId" to CodeRole.Literal, "'x'" to CodeRole.String), roles(CodeGrammar.Document, "{_id: ObjectId('x')}").filter { it.second != CodeRole.Quiet })
        assertTrue("words are typed in any script", CodeGrammar.value("çay").isPlain && !CodeGrammar.value("{\"a\": 1}").isPlain)
        assertTrue(CodeGrammar.file("Makefile").isPlain)
        for (path in listOf("a.py", "a.go", "a.php", "a.md", "a.css")) assertTrue(path, CodeGrammar.file(path).spans("# 1 'a' `b` \"c\" /* */ color: 2").isNotEmpty())
        assertTrue("typing stays quick", CodeGrammar.Sql.spans("select ".repeat(10_000)).isEmpty())
    }

    @Test fun linesAndIndents() {
        val text = "a {\n  b\n\tc"
        val starts = CodeText.starts(text)
        assertEquals(listOf(0, 4, 8), starts.toList())
        assertEquals(listOf(0, 0, 1, 2, 2), listOf(0, 3, 4, 8, 10).map { CodeText.line(starts, it) })
        assertEquals("  ", CodeText.indent(text, 7))
        assertEquals(" ", CodeText.indent(text, 5))
        assertEquals("", CodeText.indent(text, 0))
        assertEquals(6, CodeText.place(text, 2, 3))
        assertEquals("the end of a line is not the next one", 7, CodeText.place(text, 2, 40))
        assertEquals(text.length, CodeText.place(text, 99, 99))
        assertEquals(1, CodeText.newLine("ab", 1, 1, "a\nb"))
        assertEquals(0, CodeText.newLine("ab", 0, 2, "\n"))
        assertNull("what is pasted is not a new line", CodeText.newLine("ab", 1, 1, "a\n\nb"))
        assertNull(CodeText.newLine("ab", 1, 1, "acb"))
    }

    @Test fun completesVariables() {
        val names = listOf("DATABASE_URL", "DEBUG", "PORT")
        fun offers(text: String) = CodeText.complete(text, text.length, names)
        assertEquals(CodeText.Completion(12, names), offers("process.env."))
        assertEquals(listOf("DATABASE_URL", "DEBUG"), offers("x = os.environ[\"d")?.names)
        assertEquals(listOf("PORT"), offers("\$_ENV['P")?.names)
        assertTrue(offers("process.env.PORT")!!.names.isEmpty())
        assertNull(offers("PORT"))
    }

    /** What is wrong stands under its line and moves the others down; nothing of the text itself changes its place. */
    @Test fun roomUnderALine() {
        val text = "select nothing,\n1 + 1\nfrom mark"
        val note = CodeNote.of(text, Refusal("Column \"nothing\" does not exist", at = 7..13))!!
        assertEquals(15, note.at)
        val shown = note.room(text)
        assertEquals("select nothing,\u200b\u200b1 + 1\nfrom mark", shown.toString())
        for (i in text.indices) if (i != 15) assertEquals(text[i], shown[note.shown(i)])
        for (i in 0..text.length) assertEquals(i, note.original(note.shown(i)))
        assertEquals("the room itself is the end of its line", listOf(15, 15, 16), listOf(15, 16, 17).map(note::original))
        // Under the last line, which no line break ends.
        val last = CodeNote.of("1,\nnothing", Refusal("no", at = 3..9))!!
        assertEquals("1,\nnothing\u200b\u200b", last.room("1,\nnothing").toString())
        assertEquals(10, last.shown(10))
        assertEquals(10, last.original(12))
        assertNull("what is said without a place stands under the field", CodeNote.of(text, Refusal("The database did not answer.")))
        assertNull(CodeNote.of("a", Refusal("gone", at = 7..13)))
        assertNull(CodeNote.of("a", null))
    }

    @Test fun aPrintedLineLeadsToItsCode() {
        val files = setOf("index.ts", "main.py", "index.php")
        val (shown, places) = CodePlaces.of("at f (/fn/app/index.ts:7:41) /fn/app/other.ts:1", files)
        assertEquals("at f (index.ts:7:41) /fn/app/other.ts:1", shown)
        assertEquals(CodePlace("index.ts", 7, 41), places.single().second)
        assertEquals("index.ts:7:41", shown.substring(places.single().first))
        assertEquals(CodePlace("main.py", 12, 1), CodePlaces.of("File \"/fn/app/main.py\", line 12", files).second.single().second)
        assertEquals(CodePlace("index.php", 3, 1), CodePlaces.of("in /fn/app/index.php on line 3", files).second.single().second)
        assertEquals("red", CodePlaces.plain("\u001b[31mred\u001b[0m"))
    }

    @Test fun whereAFolderIs() {
        fun folder(repo: String, dir: String? = null, commit: String? = "abc") = CodeFolder(FnCode(repo = repo, rootDir = dir, commit = commit))
        assertEquals("acme/shop/fn" to "https://github.com/acme/shop/tree/abc/fn", folder("https://github.com/acme/shop.git", "/fn/").let { it.label to it.url })
        assertEquals("https://github.com/acme/shop", folder("acme/shop", commit = null).url)
        assertEquals("https://gitlab.example.com/a/b/-/tree/abc", folder("https://gitlab.example.com/a/b").url)
        assertEquals("https://codeberg.org/a/b/src/commit/abc", folder("https://codeberg.org/a/b").url)
        assertNull(folder("https://git.example.com/a/b").url)
    }
}
