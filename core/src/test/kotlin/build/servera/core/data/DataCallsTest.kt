package build.servera.core.data

import build.servera.core.APIClient
import build.servera.core.APIError
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Every question and every write of the data desk, as it goes over the wire. */
class DataCallsTest {
    private val server = MockWebServer()
    private lateinit var calls: DataCalls
    private val at = "/api/v1/services/01a2835f-a319-7ae6-949e-0fb9034254d2"
    @Before fun start() {
        server.start()
        calls = DataCalls(APIClient(server.url("/").toString(), "srv_test"), UUID.fromString("01A2835F-A319-7AE6-949E-0FB9034254D2"), mapOf("environment" to "e1"))
    }
    @After fun stop() = server.close()

    private fun answer(body: String = "{}", code: Int = 200) = server.enqueue(MockResponse.Builder().code(code).body(body).build())
    private fun sent(method: String, path: String, body: String? = null, query: Map<String, String> = emptyMap()): RecordedRequest {
        val request = server.takeRequest()
        assertEquals(method, request.method)
        assertEquals("$at$path", request.url.encodedPath)
        assertEquals(mapOf("environment" to "e1") + query, request.url.queryParameterNames.associateWith { request.url.queryParameter(it) })
        if (body != null) assertEquals(Json.parseToJsonElement(body), Json.parseToJsonElement(request.body!!.utf8())) else assertTrue(request.body == null || request.body!!.size == 0)
        return request
    }

    @Test fun asksForRows() = runBlocking<Unit> {
        val page = """{"columns":[{"name":"id","type":"bigint","pk":true},{"name":"on","type":"boolean"}],"rows":[["9007199254740993","t"],["2",null]],"cut":[],"total":2,"exact":true}"""
        answer(page)
        assertEquals(listOf(listOf("9007199254740993", "true"), listOf("2", null)), calls.rows("public.orders", 0, null, emptyList()).rows)
        sent("GET", "/database/rows", query = mapOf("table" to "public.orders", "offset" to "0", "limit" to "100"))
        answer(page)
        // A filter's own signs arrive whole.
        calls.rows("public.orders", 2, DataSort("on", true), listOf(DBFilter("a", "eq", "1+1&b=c %20#ü"), DBFilter("b", "null")))
        val request = sent("GET", "/database/rows", query = mapOf("table" to "public.orders", "offset" to "200", "limit" to "100", "count" to "false", "sort" to "on", "desc" to "true",
            "filters" to """[{"c":"a","op":"eq","v":"1+1&b=c %20#ü"},{"c":"b","op":"null"}]"""))
        assertTrue("1%2B1%26b%3Dc" in request.target)
    }

    @Test fun readsARowWhole() = runBlocking<Unit> {
        val stored = listOf("1", "the beg", null)
        val columns = """"columns":[{"name":"id","type":"bigint","pk":true},{"name":"t","type":"text"},{"name":"n","type":"text"}],"total":-1,"exact":false"""
        answer("""{$columns,"rows":[["1","the beginning",null]]}""")
        assertEquals(listOf("1", "the beginning", null), calls.whole("public.a", stored, RowKey(listOf("id"), listOf("1")), 7, DataSort("t", false), emptyList()))
        sent("GET", "/database/rows", query = mapOf("table" to "public.a", "limit" to "1", "full" to "true", "count" to "false", "filters" to """[{"c":"id","op":"eq","v":"1"}]"""))
        // Without a key another row may stand there by now.
        answer("""{$columns,"rows":[["2","the beginning",null]]}""")
        assertNull(calls.whole("public.a", stored, null, 7, DataSort("t", false), emptyList()))
        sent("GET", "/database/rows", query = mapOf("table" to "public.a", "offset" to "7", "limit" to "1", "full" to "true", "count" to "false", "sort" to "t"))
    }

    private val held = TableEdits().edit {
        set(RowKey(listOf("id"), listOf("7")), "note", null, Held(""))
        set(RowKey(listOf("id"), listOf("7")), "big", "9007199254740993", Held(null))
        remove(RowKey(listOf("id"), listOf("8")), true)
        add(mapOf("note" to "", "data" to "{\"a\":1.0}", "gone" to null))
    }

    @Test fun appliesAllOrNothing() = runBlocking<Unit> {
        answer("""{"applied":3}""")
        assertEquals(3, calls.apply("public.orders", held))
        sent("POST", "/database/rows", """{"table":"public.orders","changes":[{"op":"delete","key":{"id":"8"}},
            {"op":"update","key":{"id":"7"},"values":{"note":null,"big":"9007199254740993"},"was":{"note":"","big":null}},
            {"op":"insert","values":{"note":"","data":"{\"a\":1.0}","gone":null}}]}""")
        assertEquals(1, server.requestCount)
    }

    @Test fun meetsSomebodyElsesChange() = runBlocking<Unit> {
        answer("""{"error":"a row was changed","code":"row_changed","rows":[{"change":1,"values":{"note":"theirs"}}]}""", 409)
        try { calls.apply("public.orders", held); fail() } catch (e: DataCalls.Meanwhile) {
            assertEquals(listOf(TableEdits.Met(RowKey(listOf("id"), listOf("7")), values = listOf(TableEdits.Met.Value("note", "theirs", null)))), e.met)
        }
        assertEquals(1, server.requestCount)
        answer("""{"error":"no"}""", 400)
        try { calls.apply("public.orders", held); fail() } catch (e: APIError) { assertEquals("No", e.message) }
    }

    /** A connection that breaks says nothing about the write: it may be in the database already. */
    @Test fun neverSendsAWriteTwice() = runBlocking<Unit> {
        answer("[]")
        calls.tables()
        server.takeRequest()
        server.enqueue(MockResponse.Builder().onRequestBody(SocketEffect.CloseSocket()).build())
        server.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build())
        repeat(2) { answer("""{"applied":3}""") }
        for (n in 1..2) {
            try { calls.apply("public.orders", held.edit { add(mapOf("n" to "$n")) }); fail() } catch (_: java.io.IOException) {}
            assertNotNull(server.takeRequest(5, TimeUnit.SECONDS)) // counted only after the connection is closed
            assertEquals(1 + n, server.requestCount)
        }
    }

    @Test fun runsStatements() = runBlocking<Unit> {
        answer("""{"columns":["a"],"rows":[["1"]]}""")
        calls.query("select 1", write = false)
        sent("POST", "/database/query", """{"query":"select 1","write":false}""")
        answer("""{"result":1}""")
        calls.query("db.a.drop()", write = true, database = "shop")
        sent("POST", "/database/query", """{"query":"db.a.drop()","write":true,"database":"shop"}""")
        answer("""{"columns":["kind","a","b","c","d"],"rows":[["choice","mood","ok","",""]]}""")
        assertEquals(listOf("ok"), calls.catalog("postgres")!!.choices["mood"])
        val text = server.takeRequest().body!!.utf8()
        assertTrue("n.nspname !~ '^pg_'" in text && "\"write\":false" in text)
        assertNull(calls.catalog("mongo"))
    }

    @Test fun writesDocuments() = runBlocking<Unit> {
        answer("""{"documents":[{"_id":1,"n":9007199254740993}],"total":1,"exact":true}""")
        assertEquals("""{"_id":1,"n":9007199254740993}""", calls.documents("shop.users", 30, "{ a: 1 }", "{ b: -1 }").docs[0].text())
        sent("GET", "/database/documents", query = mapOf("table" to "shop.users", "skip" to "30", "limit" to "30", "filter" to "{ a: 1 }", "sort" to "{ b: -1 }"))
        val id = """{"${'$'}oid":"65a1b2c3d4e5f60718293a4b"}"""
        answer("""{"document":{"_id":1}}""")
        assertEquals("""{"_id":1}""", calls.document("shop.users", id).text())
        sent("GET", "/database/document", query = mapOf("table" to "shop.users", "id" to id))
        answer(); calls.replace("shop.users", id, """{"a":1.0}""")
        sent("POST", "/database/documents", """{"table":"shop.users","op":"replace","id":"{\"${'$'}oid\":\"65a1b2c3d4e5f60718293a4b\"}","document":"{\"a\":1.0}"}""")
        answer(); calls.insert("shop.users", """{"a":null}""")
        sent("POST", "/database/documents", """{"table":"shop.users","op":"insert","document":"{\"a\":null}"}""")
        answer(); calls.delete("shop.users", "1")
        sent("POST", "/database/documents", """{"table":"shop.users","op":"delete","id":"1"}""")
    }

    @Test fun writesKeys() = runBlocking<Unit> {
        answer("""{"cursor":"17","total":1,"keys":[{"key":{"kind":"text","bytes":1,"text":"a"},"hex":"61","type":"string","ttl":-1,"size":1,"preview":{"kind":"text","bytes":1,"text":"1"}}]}""")
        assertEquals("17", calls.keys("*a*", "0").cursor)
        sent("GET", "/database/keys", query = mapOf("pattern" to "*a*", "cursor" to "0", "limit" to "300"))
        answer("""{"type":"hash","ttl":-1,"size":1,"memory":10,"partial":false,"fields":[[{"kind":"text","bytes":1,"text":"f"},{"kind":"text","bytes":0,"text":""}]]}""")
        assertEquals(listOf(GridValue.Text("f"), GridValue.Text("")), calls.key("61").table.second[0].cells)
        sent("GET", "/database/key", query = mapOf("key" to "61"))
        answer(); calls.write(KeyWrite("set", "61", value = ""))
        sent("POST", "/database/key", """{"op":"set","key":"61","value":""}""")
        answer(); calls.write(KeyWrite("expire", "61", ttl = 0))
        sent("POST", "/database/key", """{"op":"expire","key":"61","ttl":0}""")
        answer(); calls.write(KeyWrite("delete", "61"))
        sent("POST", "/database/key", """{"op":"delete","key":"61"}""")
        answer(); calls.write(KeyWrite("edit", "61", type = "list", changes = listOf(KeyChange("set", "0", "old", ""), KeyChange("add", value = "x"))))
        sent("POST", "/database/key", """{"op":"edit","key":"61","type":"list","changes":[{"op":"set","name":"0","was":"old","value":""},{"op":"add","value":"x"}]}""")
        answer("""{"error":"json: unknown field \"type\""}""", 400)
        try { calls.write(KeyWrite("create", "61", type = "zset", changes = emptyList())); fail() } catch (e: APIError) { assertEquals("Update Servera to change what a sorted set holds.", e.message) }
    }

    @Test fun actsOnHealth() = runBlocking<Unit> {
        answer("""{"pendingDeploy":true,"message":"On"}""")
        assertTrue(calls.act("enable-statements").pendingDeploy)
        sent("POST", "/database/actions", """{"action":"enable-statements"}""")
        answer("""{"pendingDeploy":false,"message":"Done"}""")
        calls.act("vacuum", "public.a")
        sent("POST", "/database/actions", """{"action":"vacuum","table":"public.a"}""")
        answer(); calls.backUp()
        sent("POST", "/backups", """{"kind":"logical"}""")
    }
}
