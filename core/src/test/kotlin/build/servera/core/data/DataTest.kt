package build.servera.core.data

import build.servera.core.Json
import kotlinx.serialization.builtins.ListSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Changes to rows until they are applied, as the dashboard's edits.test.ts, and values that go through unchanged. */
class DataTest {
    private val seven = RowKey(listOf("id"), listOf("7"))
    private val eight = RowKey(listOf("id"), listOf("8"))

    private fun edits(make: TableEdits.Draft.() -> Unit) = TableEdits().edit(make)
    private fun update(key: RowKey, values: RowValues, was: RowValues) = RowChange("update", key.fields, values, was)

    @Test fun aStoredValueIsKnownUnlessOnlyAPartWasRead() {
        val cells = listOf("1", "Ada", "the beg", null)
        val cut = setOf(2)
        assertEquals(Held("Ada"), held(1, cells, cut, null))
        assertNull(held(2, cells, cut, null))
        assertEquals(Held(null), held(3, cells, cut, null))
        assertEquals(Held("the beginning"), held(2, cells, cut, listOf("1", "Ada", "the beginning", null)))
    }

    @Test fun sendsWhatAColumnHeldWhenItWasRead() {
        var t = edits { set(seven, "status", "paid", Held("open")) }
        assertEquals(listOf(update(seven, mapOf("status" to "paid"), mapOf("status" to "open"))), t.changes)
        // The grid already shows the changed value, so what it was is known from the first change.
        t = t.edit { set(seven, "note", null, Held("late")) }
        t = t.edit { set(seven, "status", "open", Held("paid")) }
        assertEquals(listOf(update(seven, mapOf("note" to null), mapOf("note" to "late"))), t.changes)
        t = t.edit { set(seven, "note", "late", Held(null)) }
        assertEquals(0, t.count)
    }

    @Test fun doesNotSendItWhenOnlyAPartWasRead() {
        val t = edits { set(seven, "body", "short", null) }
        assertEquals(listOf(update(seven, mapOf("body" to "short"), emptyMap())), t.changes)
        assertEquals("""{"op":"update","key":{"id":"7"},"values":{"body":"short"},"was":{}}""", t.changes[0].json.toString())
    }

    @Test fun holdsWhatWasNull() {
        val t = edits { set(seven, "note", "x", Held(null)) }
        assertEquals(listOf(update(seven, mapOf("note" to "x"), mapOf("note" to null))), t.changes)
        assertEquals("""{"op":"update","key":{"id":"7"},"values":{"note":"x"},"was":{"note":null}}""", t.changes[0].json.toString())
    }

    @Test fun tellsNullFromAnEmptyText() {
        val t = edits { set(seven, "note", null, Held("")); set(eight, "note", "", Held(null)) }
        assertEquals(listOf("""{"op":"update","key":{"id":"7"},"values":{"note":null},"was":{"note":""}}""", """{"op":"update","key":{"id":"8"},"values":{"note":""},"was":{"note":null}}"""), t.changes.map { it.json.toString() })
        assertEquals(0, edits { set(seven, "note", null, Held(null)); set(eight, "note", "", Held("")) }.count)
    }

    private fun answered(text: String) = Json.api.decodeFromString(ListSerializer(DBChangedRow.serializer()), text)

    @Test fun settlesWhatOthersChangedMeanwhile() {
        val t = edits {
            set(seven, "paid", "true", Held("false"))
            set(seven, "note", "mine", Held("read"))
            set(eight, "note", "x", Held("y"))
        }
        val sent = t.changes
        val at = sent.indexOfFirst { it.key == seven.fields }
        val met = t.met(answered("""[{"change":$at,"values":{"note":"theirs"}},{"change":${1 - at},"gone":true}]"""), sent)
        assertEquals(listOf(TableEdits.Met(seven, values = listOf(TableEdits.Met.Value("note", "theirs", "mine"))), TableEdits.Met(eight, gone = true)), met)
        assertEquals(listOf(update(seven, mapOf("paid" to "true"), mapOf("paid" to "false"))), t.edit { keepTheirs(met) }.changes)
        assertEquals(listOf(update(seven, mapOf("paid" to "true", "note" to "mine"), mapOf("paid" to "false", "note" to "theirs"))), t.edit { overwrite(met) }.changes)
    }

    /** NULL that somebody else wrote is what the next try is made over. */
    @Test fun settlesOverNull() {
        val t = edits { set(seven, "note", "mine", Held("read")) }
        val met = t.met(answered("""[{"change":0,"values":{"note":null}}]"""), t.changes)
        assertEquals(listOf(update(seven, mapOf("note" to "mine"), mapOf("note" to null))), t.edit { overwrite(met) }.changes)
    }

    @Test fun nothingIsLeftWhenSomebodyWroteTheSame() {
        val t = edits { set(seven, "paid", "true", Held("false")) }
        val met = t.met(listOf(DBChangedRow(0, values = mapOf("paid" to "t"))), t.changes)
        assertEquals("true", met.first().values.first().theirs)
        assertEquals(0, t.edit { overwrite(met) }.count)
    }

    @Test fun freesBeforeItTakes() {
        val t = edits {
            add(mapOf("id" to "1"))
            add(mapOf("id" to "2"))
            set(eight, "a", "1", Held("0"))
            remove(emptyList(), listOf(seven))
        }
        assertEquals(listOf("delete", "update", "insert", "insert"), t.changes.map { it.op })
        assertEquals(listOf("1", "2"), t.changes.drop(2).map { it.values!!["id"] })
        assertEquals("""{"op":"delete","key":{"id":"7"}}""", t.changes[0].json.toString())
        assertEquals("""{"op":"insert","values":{"id":"1"}}""", t.changes[2].json.toString())
        assertEquals(3, t.edit { remove(emptyList(), listOf(seven)) }.count)
    }

    /** What was typed while the rest was being written waits for the next time, over what was written. */
    @Test fun keepsWhatWasChangedWhileItWasWritten() {
        val sent = edits { set(seven, "a", "1", Held("0")); set(seven, "b", null, Held("x")); remove(eight, true); add(mapOf("a" to "new")) }
        val now = sent.edit { set(seven, "a", "2", null); add(mapOf("a" to "later")) }
        val left = now.without(sent)
        assertEquals(listOf(update(seven, mapOf("a" to "2"), mapOf("a" to "1")), RowChange("insert", values = mapOf("a" to "later"))), left.changes)
        assertEquals(0, sent.without(sent).count)
    }

    @Test fun namesARowByItsWholeKey() {
        val columns = listOf(DBColumn("a", pk = true), DBColumn("n"), DBColumn("b", pk = true))
        assertEquals(RowKey(listOf("a", "b"), listOf("1", "")), RowKey.of(columns, listOf("1", "x", "")))
        assertNull(RowKey.of(columns, listOf("1", "x", null)))
        assertNull(RowKey.of(listOf(DBColumn("n")), listOf("1")))
    }

    @Test fun opensTheFirstTableThatIsNotATools() {
        fun table(name: String) = DBTable("public", name)
        assertEquals("orders", firstTable(listOf(table("_prisma_migrations"), table("orders"), table("users")))?.name)
        assertEquals("_prisma_migrations", firstTable(listOf(table("_prisma_migrations")))?.name)
        assertNull(firstTable(emptyList()))
    }

    /** 2^53 + 1 is the first number a Double rounds. */
    @Test fun keepsTheDigitsOfABigNumber() {
        val read = JSONText.parse("""{"n":{"${'$'}numberLong":"9007199254740993"},"plain":9007199254740993}""")!!
        assertEquals("""{"n":{"${'$'}numberLong":"9007199254740993"},"plain":9007199254740993}""", read.text())
        assertEquals("""{"n":{"${'$'}numberLong":"9007199254740993"},"m":{"${'$'}numberLong":"9223372036854775807"}}""", DocumentText.read("""{ n: 9007199254740993, m: NumberLong("9223372036854775807") }"""))
        assertTrue("""NumberLong("9007199254740993")""" in DocumentTable.condition(DBFilter("n", "eq", "9007199254740993"), "long"))
    }

    @Test fun writesADocumentAsItWasRead() {
        val json = """{"_id":{"${'$'}oid":"65a1b2c3d4e5f60718293a4b"},"at":{"${'$'}date":"2026-12-01T10:00:00.000Z"},"old":{"${'$'}date":{"${'$'}numberLong":"-1"}},"price":{"${'$'}numberDecimal":"1.10"},""" +
            """"n":1.0,"e":1e5,"text":"a \"b\" 'c'\n\u0001","b":{"${'$'}binary":{"base64":"AAE=","subType":"04"}},"list":[1,null,true,{}],"a-b":{"x":[]},"re":{"${'$'}regularExpression":{"pattern":"^a\\d","options":"i"}}}"""
        val doc = DBJSON.parse(json)
        assertEquals(json, doc.text())
        assertEquals(doc, DBJSON.parse(DocumentText.read(doc.shell())))
        assertEquals(doc, DBJSON.parse(DocumentText.read(doc.shellLine)))
        assertEquals(doc, DBJSON.parse(DocumentText.read(doc.text(pretty = true))).let { DBJSON.parse(DocumentText.read(it.shell())) })
    }

    @Test fun readsADocumentAsPeopleWriteIt() {
        assertEquals("""{"a":0.5,"b":-3,"c":"x","d":null,"e":[1,2]}""", DocumentText.read("// a note\n{ a: .5, 'b': -03, c: 'x', d: null, e: [1, 2,], }"))
        assertEquals("""{"a":{"${'$'}numberDecimal":"12345678901234567890"}}""", DocumentText.read("{ a: NumberDecimal(12345678901234567890) }"))
        assertEquals("{\"a\":\"\uD83D\uDE00\"}", DocumentText.read("""{ a: "\uD83D\uDE00" }"""))
        fun wrong(text: String): Pair<String, IntRange?> = try { DocumentText.read(text); fail(text); error("") } catch (e: DocumentText.Stop) { e.refusal.text to e.refusal.at }
        assertEquals("A document begins with {" to 0..0, wrong("[]"))
        assertEquals("A comma is missing before this" to 7..7, wrong("{ a: 1 b: 2 }"))
        assertEquals("A text stands in quotes: \"abc\"" to 5..7, wrong("{ a: abc }"))
        assertEquals("There is no Foo here", wrong("{ a: Foo(1) }").first)
        assertEquals("ObjectId does not take this", wrong("{ a: ObjectId(\"1\") }").first)
        assertEquals("{ is not closed", wrong("{ a: 1").first)
        assertEquals("The quote is not closed", wrong("{ a: \"x\n }").first)
        wrong("{ a: ${"[".repeat(5000)}")
    }

    @Test fun writesConditionsIntoAFilter() {
        assertEquals("{ status: \"active\" }", DocumentTable.with("", "status", "\"active\""))
        assertEquals("{ a: 1, n: { \$gt: 5, \$lt: 9 } }", DocumentTable.with("{ a: 1, n: { \$gt: 5 } }", "n", "{ \$lt: 9 }"))
        assertEquals("{ a: 2 }", DocumentTable.with("{ a: 1 }", "a", "2"))
        assertEquals("/a\\.b\\/c/i", DocumentTable.condition(DBFilter("a", "contains", "a.b/c"), "string"))
        assertEquals("{ _id: ObjectId(\"65a1b2c3d4e5f60718293a4b\") }", DocumentTable.filter(" 65a1b2c3d4e5f60718293a4b "))
        assertEquals("{ a: 1 }", DocumentTable.filter("a: 1"))
        assertEquals("", DocumentTable.filter("{ }"))
        assertEquals("ISODate(\"2026-12-01T00:00:00.000Z\")", DocumentTable.condition(DBFilter("a", "eq", "2026-12-01"), "date"))
        assertEquals("{ created: -1 }", DocumentTable.order("-created"))
        assertEquals(DataSort("a-b", true), DocumentTable.sort("{ \"a-b\": -1 }"))
        assertNull(DocumentTable.sort("{ a: 1, b: 1 }"))
    }

    @Test fun showsDocumentsAsRows() {
        val (columns, rows) = DocumentTable.of(listOf(DBJSON.parse("""{"_id":1,"n":1,"x":null}"""), DBJSON.parse("""{"_id":2,"n":1.5,"y":"text"}""")))
        assertEquals(listOf("_id" to "int", "n" to "double", "x" to "null", "y" to "string"), columns.map { it.name to it.type })
        assertEquals(listOf("", "", "null", ""), rows[0].blank)
        assertEquals(listOf(GridValue.Text("2"), GridValue.Text("1.5"), GridValue.None, GridValue.Text("text")), rows[1].cells)
    }

    @Test fun rewritesJSONOnItsLine() {
        assertEquals("""{"a":1.0,"b":9007199254740993}""", JSONText.rewrite("""{"a": 1.0}""", "{\n  \"a\": 1.0,\n  \"b\": 9007199254740993\n}"))
        assertEquals("{ not json", JSONText.rewrite("""{"a":1}""", "{ not json"))
        assertEquals("{ \"a\": 1 }", JSONText.rewrite("plain", "{ \"a\": 1 }"))
        assertTrue(JSONText.same("""{"a":1}""", "{ \"a\" : 1 }"))
        assertFalse(JSONText.same("""{"a":1}""", """{"a":1.0}"""))
    }

    @Test fun readsBytes() {
        assertNull(BinaryValue.of("\\x" + "ab".repeat(32)))
        assertEquals("PNG image · 33 B", BinaryValue.of("\\x89504e470d0a1a0a" + "00".repeat(25))?.text)
        assertEquals("WebP image", BinaryValue.of("0x52494646000000005745425000", cut = true)?.text)
        assertEquals(listOf<Byte>(0, -1, 16), BinaryValue.bytes("\\x00fF10").toList())
    }

    @Test fun copiesAsOtherProgramsRead() {
        assertEquals("a,b\r\n,\"\"\r\n\"x,y\",\" z\"\r\n", RowText.csv(listOf("a", "b"), listOf(listOf(null, ""), listOf("x,y", " z"))))
        val columns = listOf(GridColumn("n", kind = ValueKind.Number), GridColumn("j", kind = ValueKind.Json), GridColumn("t", kind = ValueKind.Text), GridColumn("x"), GridColumn("y"))
        assertEquals("{\n  \"n\": 1.10,\n  \"j\": {\n    \"a\": 1.0\n  },\n  \"t\": \"5\",\n  \"x\": null\n}",
            RowText.json(columns, listOf(GridValue.Text("1.10"), GridValue.Text("{\"a\":1.0}"), GridValue.Text("5"), GridValue.Null, GridValue.None)))
    }

    @Test fun copiesARowWithoutItsKey() {
        val columns = listOf(DBColumn("id", "bigint", false, "nextval()", true), DBColumn("name", "text", false), DBColumn("note", "text", true))
        assertEquals(mapOf("name" to "Ada", "note" to null), copied(columns, listOf(GridValue.Text("1"), GridValue.Text("Ada"), GridValue.Null)))
    }

    @Test fun readsACatalog() {
        val catalog = DataCatalog(listOf(listOf("column", "public.orders", "id", "", ""), listOf("choice", "status", "paid", "", ""), listOf("choice", "status", "sent", "", ""), listOf("ref", "public.orders", "user_id", "public.users", "id")))
        assertEquals(listOf("paid", "sent"), catalog.choices["status"])
        assertEquals(DataCatalog.Reference("public.users", "id"), catalog.references["public.orders.user_id"])
    }

    @Test fun readsTypes() {
        assertEquals("timestamptz", ColumnType.short("timestamp(3) with time zone"))
        assertEquals("varchar(20)", ColumnType.short("character varying(20)"))
        assertEquals("order_status", ColumnType.short("public.order_status"))
        assertEquals("Odd Name[]", ColumnType.short("public.\"Odd Name\"[]"))
        assertEquals("enum", ColumnType.short("enum('a','b')"))
        assertEquals(listOf("a", "it's"), ColumnType.choices("enum('a','it''s')"))
        assertEquals(ValueKind.Number, ValueKind.of(listOf("1", null, "-2.5e3")))
        assertEquals(ValueKind.Other, ValueKind.of(listOf("007")))
        assertEquals(ValueKind.Json, ValueKind.of("jsonb"))
        assertEquals(ValueKind.Other, ValueKind.of("text[]"))
    }

    @Test fun saysWhatADatabaseRefused() {
        assertEquals(Refused.of("column \"nam\" does not exist\nLINE 1: select nam from users", "select nam from users").said, build.servera.core.code.Refusal("Column \"nam\" does not exist", at = 7..9))
        val writes = Refused.of("cannot execute UPDATE in a read-only transaction: turn on Allow Writes to run it", "update a set b = 1")
        assertTrue(writes.writes)
        assertEquals("Cannot execute UPDATE in a read-only transaction", writes.said.text)
        assertEquals(build.servera.core.code.Refusal("There is no statement selct", at = 0..4), Refused.of("selct cannot run read-only: turn on Allow Writes", "selct 1").said)
        assertEquals(build.servera.core.code.Refusal("Duplicate key", "Key (id)=(1) already exists."), Refused.of("duplicate key\nDETAIL: Key (id)=(1) already exists.").said)
    }

    @Test fun saysWhatAStatementDid() {
        assertEquals("3 rows changed", StatusWords.of("UPDATE 3"))
        assertEquals("1 row added", StatusWords.of("INSERT 0 1"))
        assertEquals("Table created", StatusWords.of("CREATE TABLE"))
        assertEquals("Table dropped", StatusWords.of("0 rows affected", "drop table a"))
        assertEquals("1,200 rows changed", StatusWords.of("1,200 rows affected", "update a set b = 1"))
    }

    @Test fun readsWhatWasAnswered() {
        val rows = QueryAnswer.read("""{"columns":["n","t"],"rows":[["1",null],["2","x"]],"cut":[[1,1]],"truncated":true}""", "") as QueryAnswer.Rows
        assertEquals(ValueKind.Number, rows.look[0].kind)
        assertEquals("first 2 rows · 12 ms", rows.words(12.0))
        assertTrue(rows.cutShort)
        assertEquals("n,t\r\n1,\r\n2,x\r\n", rows.csv)
        assertEquals("3 rows deleted", (QueryAnswer.read("""{"columns":[],"rows":[],"status":"DELETE 3"}""", "") as QueryAnswer.Done).words)
        assertEquals("a\nb", (QueryAnswer.read("""{"columns":["QUERY PLAN"],"rows":[["a"],["b"]]}""", "") as QueryAnswer.Plan).text)
        assertEquals(listOf(GridValue.Text("0"), GridValue.Text("9007199254740993")), (QueryAnswer.read("""{"reply":[9007199254740993]}""", "") as QueryAnswer.Rows).rows[0].cells)
        assertEquals("OK", (QueryAnswer.read("""{"reply":"OK","text":"OK"}""", "") as QueryAnswer.Text).text)
        assertEquals(1, (QueryAnswer.read("""{"result":[{"a":1}],"more":false}""", "") as QueryAnswer.Documents).docs.size)
    }

    @Test fun namesKeys() {
        assertEquals("757365723a31", KeyName.hex("user:1"))
        assertEquals("00ff", KeyName.hex("0x00ff"))
        assertEquals("*user*", KeyName.pattern(" user "))
        assertEquals("user:?", KeyName.pattern("user:?"))
        assertEquals("0x3078666600", DBRedisKey(DBRedisValue("binary"), "3078666600", "string").address)
        // A text that looks like bytes is named by its own bytes.
        assertEquals("0x30786666", DBRedisKey(DBRedisValue("text", text = "0xff"), "30786666", "string").address)
        fun key(name: String) = DBRedisKey(DBRedisValue("text", text = name), KeyName.hex(name), "string")
        assertEquals(listOf("user:2", "user:10"), listOf(key("user:10"), key("user:2"), key("user:10")).inOrder().map { it.address })
        assertNull(keyLeft(-1))
        assertEquals("2 hr", keyLeft(7_199_000))
    }

    @Test fun changesWhatAKeyHolds() {
        val item = RowKey(listOf("index", "value"), listOf("3", "old"))
        assertEquals(listOf(KeyChange("set", "3", "old", "new"), KeyChange("add", value = "last")), KeyChange.of("list", edits { set(item, "value", "new", Held("old")); add(mapOf("value" to "last")) }))
        assertEquals(listOf(KeyChange("remove", "a")), KeyChange.of("hash", edits { remove(RowKey(listOf("field"), listOf("a")), true) }))
        try { KeyChange.of("hash", edits { add(mapOf("value" to "x")) }); fail() } catch (e: build.servera.core.APIError) { assertEquals("A new field needs a name.", e.message) }
        try { KeyChange.of("zset", edits { add(mapOf("member" to "x")) }); fail() } catch (e: build.servera.core.APIError) { assertEquals("A new member needs a score.", e.message) }
    }

    @Test fun fitsColumns() {
        assertEquals(listOf(100f, 500f), GridWidths.fit(listOf(100f, 900f), 600f))
        assertEquals(listOf(100f, 320f), GridWidths.fit(listOf(100f, 900f), 300f))
        assertEquals(listOf(100f, 400f), GridWidths.fit(listOf(100f, 400f), 900f))
    }

    @Test fun readsHealth() {
        val redis = DBHealth.read("""{"info":{"memory":{"used_memory":"1048576"},"keyspace":{"db0":"keys=954,expires=804"},"commandstats":{"cmdstat_config|get":"calls=5,usec=100,usec_per_call=20.00"}},"findings":[{"level":"info","title":"b"},{"level":"critical","title":"a"},{"level":"good","title":"c"}]}""")
        assertEquals(listOf("a", "b"), redis.toSee.map { it.title })
        assertEquals("954 · 804 expire", redis.facts.first { it.name == "Keys" }.value)
        assertEquals("CONFIG GET", redis.table(DataPlace.Listing.Commands)!!.rows[0].id)
        val pg = DBHealth.read("""{"cache":0.99,"databaseBytes":10,"tables":[{"schema":"public","name":"a","rows":1,"dead":0,"dataBytes":5,"indexBytes":1},{"schema":"public","name":"b","rows":9,"dead":0,"dataBytes":2,"indexBytes":1,"lastVacuum":"2026-12-01 10:00:00.123456+00:00"}],"unusedIndexes":[{"schema":"public","name":"a\"b","table":"a","bytes":1}]}""") as DBHealth.Postgres
        val table = pg.table(DataPlace.Listing.Tables)!!
        assertEquals(listOf("public.a", "public.b"), table.ordered(table.sort).map { it.id })
        assertEquals(listOf("public.b", "public.a"), table.ordered(DataSort("Rows", true)).map { it.id })
        assertEquals("drop index concurrently \"public\".\"a\"\"b\"", pg.unusedIndexes!![0].drop)
    }

    @Test fun titles() {
        assertEquals("orders", DataPlace.title("public.orders", "browse", "postgres-17"))
        assertEquals("user.1", DataPlace.title("user.1", "browse", "redis"))
        assertEquals("Slowest Queries", DataPlace.title("queries", "health", "postgres"))
    }
}
