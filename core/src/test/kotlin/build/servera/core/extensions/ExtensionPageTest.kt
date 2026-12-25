package build.servera.core.extensions

import build.servera.core.APIClient
import build.servera.core.APIError
import build.servera.core.Demo
import build.servera.core.Deployment
import build.servera.core.Format
import build.servera.core.JSONValue
import build.servera.core.Tone
import build.servera.core.add.requests
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** What an extension's page says, read and drawn from the server's own cases (internal/extui/testdata/pages there, copied to resources/extension-pages/). */
class ExtensionPageTest {
    private fun file(name: String) = javaClass.getResourceAsStream("/extension-pages/$name")!!.use { it.readBytes().decodeToString() }
    private fun page(json: String) = ExtUI.Page.of(JSONValue.parse(json))!!

    /** Everything the server says must be on the screen: the outline is made from the parts the page draws. */
    @Test fun outlines() {
        for (name in listOf("empty", "error.e1", "home.costs", "home.errors", "home.status", "home.tripwire", "long")) assertEquals(name, file("$name.outline.txt"), outline(page(file("$name.view.json"))))
    }

    /** One row, one block or one button this version cannot read costs nothing else. */
    @Test fun oneBadPart() {
        val view = page("""
        {"page":"home","title":"X","state":{"tone":"purple","text":"All right"},"main":{"action":"go"},
         "menu":[{"label":"No action"},{"action":"b","label":"B","seen":"s"}],
         "blocks":[
          {"kind":"rows"},
          {"id":"map","kind":"map","title":"Where"},
          {"id":"r","kind":"rows","rows":[{"title":"No id"},7,{"id":"1","title":"One","value":{"at":5},"open":"?","state":[]},
            {"id":"2","title":"Two","value":{"text":"9","at":"yesterday"},"press":{"action":"p","label":"P","seen":"s","fields":[{"id":"f"}]}}]},
          {"id":"c","kind":"chart","step":"often","series":[{"name":"a","values":[1,null,2.5]},{"values":[]}]},
          {"id":"l","kind":"log","lines":["one",2,"three"]}]}
        """)
        assertEquals(Tone.Neutral to false, view.state!!.tone to view.state!!.busy)
        assertNull(view.main)
        assertEquals(listOf("B"), view.menu.map { it.label })
        assertEquals(listOf("map", "r", "c", "l"), view.blocks.map { it.id })
        assertEquals(ExtUI.Block.Part.Unknown, view.blocks[0].part)
        val rows = view.blocks[1].rows
        assertEquals(listOf("One", "Two"), rows.map { it.title })
        assertEquals(listOf(null, null, null), listOf(rows[0].value, rows[0].open, rows[0].state))
        // A button that lost a field would ask for less than it needs.
        assertEquals("9" to null, rows[1].value!!.says() to rows[1].press)
        assertEquals(listOf(listOf(1.0, null, 2.5)), view.blocks[2].series.map { it.values })
        assertEquals(listOf("one", "three"), view.blocks[3].lines)
    }

    @Test fun installed() {
        val list = JSONValue.parse("""
        [{"id":"01a28400-1e55-7a10-8c3e-9b1f2f6f0f3f","name":"Errors","standing":{"reviewed":true,"from":"github.com/a/b"},"tone":"success","label":"Running","answers":true,"state":"installed","heardAt":null},
         {"name":"No id"},{"id":"01a28400-1e55-7a10-8c3e-9b1f2f6f0f40","name":"Bare","tone":"plaid"},{"id":"01a28400-1e55-7a10-8c3e-9b1f2f6f0f41","name":"Off","answers":true,"state":"leaving"}]
        """).array!!.mapNotNull(InstalledExtension::of)
        assertEquals(listOf("Errors", "Bare", "Off"), list.map { it.name })
        // It still answers while it is removed, and takes no press.
        assertEquals(listOf(false, false, true), list.map { it.isLeaving })
        // What does not say that it was reviewed was not, and what does not say that it answers does not.
        assertTrue(list[0].standing.reviewed && !list[1].standing.reviewed && !list[1].answers && list[1].tone == Tone.Neutral)
        assertEquals("Nobody at Servera has read this code.", list[1].standing.means)
    }

    /** The link of a row leads into the browser; anything that is not one leads nowhere, and no page's name leads out of the extension's pages. */
    @Test fun ways() {
        fun leads(json: String) = ExtUI.Open.of(JSONValue.parse(json))?.way != null
        for (json in listOf("""{"page":"a"}""", """{"page":"error.e1"}""", """{"url":"https://a.example"}""", """{"url":"HTTPS://a.example/list?filter=a|b&left={c}"}""", """{"projectId":"${UUID(0, 1)}"}""")) assertTrue(json, leads(json))
        for (json in listOf("""{"url":"javascript:alert(1)"}""", """{"url":"servera://open"}""", """{"url":"intent://x#Intent;end"}""", """{"page":".."}""", """{"page":"a/b"}""", """{"page":"a?b"}""", "{}")) assertFalse(json, leads(json))
    }

    // Forms

    private fun field(json: String) = ExtUI.Field.of(JSONValue.parse(json))!!

    @Test fun answers() {
        val number = field("""{"id":"n","kind":"number","label":"N","value":30,"least":5,"most":240,"required":true}""")
        assertEquals(listOf("30", JSONValue.Num(7.5), JSONValue.Null), listOf(number.typed, number.answer("7,5"), number.answer("")))
        assertEquals(listOf("Required", "At least 5", "At most 240", "This is not a number", "This is not a number", null), listOf("", "4", "241", "x", "5d", "5").map(number::wants))
        val text = field("""{"id":"t","kind":"text","label":"T","max":3}""")
        assertEquals(listOf(null, "At most 3 letters", null), listOf("", "abcd", "🙂🙂🙂").map(text::wants))
        assertEquals(JSONValue.Null to JSONValue.Str(" a"), text.answer("  ") to text.answer(" a"))
        val on = field("""{"id":"s","kind":"switch","label":"S","value":true}""")
        assertEquals("true" to JSONValue.Bool(false), on.typed to on.answer(""))
        val choice = field("""{"id":"c","kind":"choice","label":"C","required":true,"value":"gone","options":[{"value":"a","label":"A"}]}""")
        assertEquals(listOf("", "Required", JSONValue.Str("a")), listOf(choice.typed, choice.wants(""), choice.answer("a")))
        // A form with something this version cannot ask is not sent where the answer is needed.
        assertNotNull(field("""{"id":"d","kind":"date","label":"D","required":true}""").wants(""))
    }

    /** What the dialog of a row's button is about, and the same button after the page changed. */
    @Test fun aboutItsRow() {
        val view = page("""
        {"page":"home","main":{"action":"go","label":"Go","seen":"s"},"blocks":[
          {"id":"a","kind":"rows","rows":[{"id":"1","title":"First","press":{"action":"x","block":"a","row":"1","label":"X","seen":"s"}}],"add":{"action":"add","block":"a","label":"Add","seen":"s"}},
          {"id":"b","kind":"rows","rows":[{"id":"1","title":"Other","menu":[{"action":"x","block":"b","row":"1","label":"X","seen":"s"}]}]}]}
        """)
        val buttons = listOf(view.blocks[0].rows[0].press!!, view.blocks[1].rows[0].menu[0], view.main!!, view.blocks[0].add!!)
        assertEquals(listOf("First", "Other", null, null), buttons.map(view::rowOf))
        for (button in buttons) assertEquals(button, view.like(button.copy(seen = "older")))
    }

    // Presses

    private val body = PressBody("k", "home", "a", seen = "s")
    private fun press(state: String, say: String? = null, open: String? = null, fields: Map<String, String> = emptyMap()) = ExtensionPress("1", state, say, open, fields)
    private fun failing(e: Exception) = ExtensionPressing({ throw e }, { throw AssertionError("nothing to ask for") })

    /** It is asked for until it is over, also across a connection that breaks, and is pressed once. */
    @Test fun waits() = runBlocking {
        var presses = 0
        val then = ArrayDeque(listOf({ press("taken") }, { throw IOException("gone") }, { press("done", "Resolved", "home") }))
        assertEquals(ExtensionPressing.End.Done("Resolved", "home"), ExtensionPressing({ presses++; press("waiting") }, { then.removeFirst()() }, pause = 1).run(body))
        assertEquals(1 to 0, presses to then.size)
    }

    @Test fun ends() = runBlocking {
        fun failed(why: String, vararg fields: Pair<String, String>) = ExtensionPressing.End.Failed(why, mapOf(*fields))
        assertEquals(failed("No such name", "name" to "Taken"), ExtensionPressing.end(press("failed", "No such name", fields = mapOf("name" to "Taken"))))
        assertEquals(failed("It is not answering. Nothing was done."), ExtensionPressing.end(press("not-taken")))
        // A state of a newer server is not taken for done.
        for (state in listOf("unknown", "parked")) assertEquals(failed("It did not say whether it finished."), ExtensionPressing.end(press(state)))
        val wrong = APIError(422, "some answers are wrong", body = """{"error":"some answers are wrong","fields":{"minutes":"At least 5"}}""")
        assertEquals(failed("Some answers are wrong", "minutes" to "At least 5"), failing(wrong).run(body))
        assertEquals(ExtensionPressing.End.Changed, failing(APIError(409, "x", "changed")).run(body))
        // Nobody can tell whether it has the press: a broken connection, only what stands in front of it, an answer that cannot be read.
        for (e in listOf(IOException("gone"), APIError(502, null), APIError(200, APIError.APART))) assertTrue("$e", failing(e).run(body) is ExtensionPressing.End.Unheard)
        // Signed out or removed meanwhile: how it went cannot be asked any more.
        assertEquals(failed("It did not say whether it finished."), ExtensionPressing({ press("waiting") }, { throw APIError(404, "no") }).run(body))
        assertEquals(failed("It did not say whether it finished."), ExtensionPressing({ press("waiting") }, { throw IOException("gone") }, pause = 1, silence = 20).run(body))
    }

    /** What was left empty is sent as null, and what a button has not is left out. */
    @Test fun sendsAPress() {
        val id = UUID(0, 7)
        val sent = requests(200 to """{"id":"p1","state":"waiting"}""", 200 to """{"id":"p1","state":"done"}""") { client ->
            ExtensionPressing(client, id).run(PressBody("k", "home", "a", "b", null, "s", mapOf("name" to JSONValue.Null, "on" to JSONValue.Bool(true))))
        }
        assertEquals(listOf("""POST /extensions/$id/presses {"key":"k","page":"home","action":"a","block":"b","seen":"s","input":{"name":null,"on":true}}""", "GET /extensions/$id/presses/p1?wait=25"), sent)
    }

    /** Every row of the demo's extension leads to a page the demo has, and every service on those to one it has too. */
    @Test fun demo() = runBlocking {
        val client = APIClient(Demo.SERVER, null)
        val errors = client.extensions().single()
        assertTrue(errors.standing.reviewed && errors.answers)
        assertTrue(Duration.between(errors.heardAt, Instant.now()).abs().seconds < 60)
        for (row in client.extensionPage(errors.id, ExtUI.FIRST).blocks.flatMap { it.rows }) {
            val view = client.extensionPage(errors.id, (row.open!!.way as ExtUI.Way.Page).name)
            assertEquals(row.title, view.title)
            for (way in view.blocks.flatMap { it.rows }.mapNotNull { it.open?.way }) if (way is ExtUI.Way.To)
                client.get<List<Deployment>>("/services/${way.place.service}/deployments", mapOf("environment" to "${way.place.environment}", "limit" to "30"))
        }
    }

    /** The page as text, written from the same parts it is drawn from, in the shape of the server's `extui.Outline`. */
    private fun outline(page: ExtUI.Page): String = buildString {
        fun line(indent: String, vararg parts: String?) { append(indent).append(parts.filter { !it.isNullOrEmpty() }.joinToString(" | ")).append("\n") }
        fun dot(s: ExtUI.State) = if (s.busy) "(${s.raw}, busy)" else "(${s.raw})"
        fun press(b: ExtUI.Button) = "[${b.label}]" + if (b.danger) "!" else ""
        fun menu(menu: List<ExtUI.Button>) = if (menu.isEmpty()) null else "... " + menu.joinToString { it.label + if (it.danger) "!" else "" }
        fun place(open: ExtUI.Open?) = when (val way = open?.way) {
            is ExtUI.Way.Page -> "-> page ${way.name}"
            is ExtUI.Way.Link -> "-> link ${way.address}"
            is ExtUI.Way.To -> if (way.place.deployment != null) "-> deployment" else if (way.place.service != null) "-> service" else "-> project"
            null -> null
        }
        line("", "# ${page.title}", page.under?.let { "< $it" })
        page.state?.let { line("", dot(it), it.text, it.note) }
        if (page.main != null || page.second != null || page.menu.isNotEmpty()) line("", page.main?.let { "[${press(it)}]" }, page.second?.let(::press), menu(page.menu))
        for (block in page.blocks) {
            line("", "## ${block.kind}", block.title)
            when (val part = block.part) {
                is ExtUI.Block.Part.Rows -> {
                    for (r in part.rows) line("  ", r.state?.let(::dot), r.title, r.note?.let { "~ $it" }, r.value?.let { "= ${it.text}" }, place(r.open), r.press?.let(::press), menu(r.menu))
                    if (part.rows.isEmpty() && part.empty != null) line("  ", "~ ${part.empty}")
                    part.add?.let { line("  ", "+ ${it.label}") }
                }
                is ExtUI.Block.Part.Figures -> for (f in part.figures) line("  ", f.label, "= ${f.value.text}")
                is ExtUI.Block.Part.Chart -> for (s in part.series) line("  ", s.name, Format.plural(s.values.size, "value"), Format.plural(s.values.count { it == null }, "gap"))
                is ExtUI.Block.Part.Log -> for (l in part.lines) append("  > $l\n")
                ExtUI.Block.Part.Unknown -> line("  ", "?")
            }
        }
    }
}
