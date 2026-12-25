package build.servera.core.variables

import mockwebserver3.MockWebServer
import mockwebserver3.MockResponse
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.ListSerializer
import build.servera.core.APIClient
import build.servera.core.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

// What the dashboard's tests of its variables say (web/src/lib/dotenv.test.ts, references.test.ts and
// features/variables/model.test.ts), said of this app.

class DotenvTest {
    private fun read(text: String) = Dotenv.parse(text).values

    @Test fun readsNamesValuesCommentsAndExport() {
        assertEquals(
            Dotenv.Parsed(mapOf("PORT" to "3000", "NODE_ENV" to "production", "EMPTY" to "")),
            Dotenv.parse("# settings\nPORT=3000\nexport NODE_ENV=production # not test\n\nEMPTY=\n"),
        )
        assertEquals(mapOf("COLOR" to "#fff", "URL" to "https://a.b/#top", "PASS" to "a # b"), read("COLOR=#fff\nURL=https://a.b/#top\nPASS=\"a # b\" # why"))
        assertEquals(mapOf("EMPTY" to "", "WORDS" to "a b"), read("EMPTY= # not set\nWORDS=a b # two"))
        assertEquals(mapOf("A" to "1", "B" to "2", "C" to "3"), read("\uFEFFA=1\r\nB=2\rC=3"))
    }

    @Test fun readsEscapesOnlyBetweenDoubleQuotes() {
        assertEquals(mapOf("A" to """C:\new\table"""), read("""A="C:\\new\\table""""))
        assertEquals(mapOf("A" to "one\ntwo \"three\""), read("""A="one\ntwo \"three\"""""))
        assertEquals(mapOf("A" to """C:\new"""), read("""A='C:\new'"""))
        assertEquals(mapOf("A" to """\d+"""), read("""A="\d+""""))
    }

    @Test fun readsAValueOverSeveralLines() {
        val key = "-----BEGIN KEY-----\n  abc==\ndef\n-----END KEY-----"
        assertEquals(Dotenv.Parsed(mapOf("KEY" to key, "NEXT" to "1")), Dotenv.parse("KEY=\"$key\" # the key\nNEXT=1"))
        assertEquals(mapOf("KEY" to key, "NEXT" to "1"), read("KEY='$key'\nNEXT=1"))
    }

    @Test fun saysWhichLineItCouldNotRead() {
        val env = Dotenv.parse("A=1\nnonsense\n2B=x\nC=\"open\nD=4")
        assertEquals(mapOf("A" to "1", "D" to "4"), env.values)
        assertEquals(listOf(2, 3, 4), env.errors.map { it.line })
        assertEquals(listOf(Dotenv.Refusal(3, "text after the closing quote of A")), Dotenv.parse("\nA=\"x\ny\" z").errors)
    }

    @Test fun writesWhatItReadsBackTheSame() {
        val values = mapOf(
            "PLAIN" to "value", "EMPTY" to "", "SPACES" to "  a  b  ", "HASH" to "#1", "JSON" to """{"a": "b", "c": [1, 2]}""",
            "WINDOWS" to """C:\new\table""", "LINES" to "one\ntwo\r\nthree", "QUOTES" to """it's "so" \ here""", "BACKTICK" to "`x`",
            "REF" to "\${{Postgres.DATABASE_URL}}?ssl=true", "TAB" to "a\tb",
        )
        assertEquals(Dotenv.Parsed(values), Dotenv.parse(Dotenv.write(values)))
        assertEquals("A='{\"x\":1}'\nB=1", Dotenv.write(mapOf("B" to "1", "A" to """{"x":1}""")))
    }

    @Test fun knowsAName() {
        for (name in listOf("DATABASE_URL", "_x1")) assertTrue(Dotenv.isName(name))
        for (name in listOf("1A", "A-B", "", "A".repeat(257))) assertFalse(Dotenv.isName(name))
    }

    @Test fun takesAPasteForVariablesOnlyWhereItIsSome() {
        assertEquals(mapOf("A" to "1", "B" to "2"), Dotenv.pasted("A=1\nB=2")?.values)
        assertEquals(mapOf("API_URL" to "https://a.b/c?d=e"), Dotenv.pasted("API_URL=https://a.b/c?d=e")?.values)
        assertEquals(1, Dotenv.pasted("A=1\nnot a line\nB=2")?.errors?.size)
        for (text in listOf(
            "-----BEGIN PRIVATE KEY-----\nMIIEvQIBADANBgkqhkiG9w0BAQEFAASC\nBKcwggSjAgEAAoIBAQC7VJTUt9Us8cKj==\n-----END PRIVATE KEY-----",
            "https://example.com/?a=1&b=2", "const a = 1", "hello there", "c2VjcmV0cw==", "dGhlIHNlY3JldCBrZXk=\n", "",
        )) assertNull(text, Dotenv.pasted(text))
    }
}

private val domain = listOf("SERVERA_PRIVATE_DOMAIN")
private fun scope(id: String, name: String, slug: String, own: List<String>, provided: List<String> = domain, kind: String = "app", template: String? = null) =
    References.Scope(id, name, slug, kind, template, own = own, provided = provided)

class ReferencesTest {
    private val refs = References(
        listOf("LOG_LEVEL"),
        listOf(
            scope("api", "api", "api", listOf("DATABASE_URL", "JWT_SECRET")),
            scope("pg", "Postgres", "postgres", listOf("DATABASE_URL", "POSTGRES_PASSWORD", "PGHOST"), kind = "database", template = "postgres"),
            scope("mail", "api.example.com", "api-example-com", listOf("URL")),
        ),
    )

    private fun gaps(value: String, own: String? = null) = Reference.split(value).mapNotNull { it.reference }.map { refs.gap(it, own) }

    @Test fun splitsAValue() {
        assertEquals(
            listOf(
                Reference.Part("http://", 0),
                Reference.Part("\${{ api.SERVERA_PRIVATE_DOMAIN }}", 7, Reference("api", "SERVERA_PRIVATE_DOMAIN")),
                Reference.Part(":3000", 40),
            ),
            Reference.split("http://\${{ api.SERVERA_PRIVATE_DOMAIN }}:3000"),
        )
        assertTrue(Reference.split("").isEmpty())
        assertEquals(Reference("api.example.com", "URL"), Reference.whole("\${{\"api.example.com\".URL}}"))
        assertEquals(Reference("My App", "URL"), Reference.whole("\${{ 'My App'.URL }}"))
        assertEquals(Reference("Postgres", "DATABASE_URL"), Reference.whole(" \${{Postgres.DATABASE_URL}} "))
        for (text in listOf("\${{A}}\${{B}}", "x\${{A}}", "text")) assertNull(Reference.whole(text))
    }

    @Test fun knowsWhatLeadsNowhere() {
        val none = null
        val variable = References.Gap.Variable
        assertEquals(listOf(none, none, none), gaps("\${{Postgres.DATABASE_URL}} \${{postgres.DATABASE_URL}} \${{POSTGRES.PGHOST}}", "api"))
        assertEquals(listOf(variable), gaps("\${{Postgres.database_url}}", "api"))
        assertEquals(listOf(none, none), gaps("\${{\"api.example.com\".URL}} \${{api-example-com.URL}}", "api"))
        assertEquals(listOf(none), gaps("\${{postgres.POSTGRES_PASSWORD}}", "pg"))
        assertEquals(listOf(none, none, variable), gaps("\${{JWT_SECRET}} \${{SERVERA_PRIVATE_DOMAIN}} \${{LOG_LEVEL}}", "api"))
        assertEquals(listOf(none, none, variable), gaps("\${{shared.LOG_LEVEL}} \${{Shared.LOG_LEVEL}} \${{shared.GONE}}", "api"))
        assertEquals(listOf(none, References.Gap.Service), gaps("\${{JWT_SECRET}} \${{Mongo.URL}}"))
    }

    @Test fun followsTheListInView() {
        val now = refs.with(listOf("NEW"), "api")
        assertNull(now.gap(Reference("", "NEW"), "api"))
        assertEquals(References.Gap.Variable, now.gap(Reference("", "JWT_SECRET"), "api"))
        assertNull(refs.with(listOf("REGION"), null).gap(Reference("shared", "REGION"), "api"))
    }

    @Test fun saysWhatItMostLikelyMeant() {
        for ((path, meant) in listOf(
            "Postgress.DATABASE_URL" to "Postgres.DATABASE_URL", "Database.PGHOST" to "Postgres.PGHOST", "Mongo.MONGO_URL" to null,
            "Postgres.DATABSE_URL" to "Postgres.DATABASE_URL", "shared.LOGLEVEL" to "shared.LOG_LEVEL", "JWT_SECRT" to "JWT_SECRET", "Postgres.STRIPE_KEY" to null,
        )) assertEquals(path, meant, refs.repair(Reference.whole("\${{$path}}")!!, refs.candidates("api")))
    }

    @Test fun tellsNamesThatAreAlike() {
        assertEquals(1.0, alike("DATABASE_URL", "database-url"), 0.0)
        assertTrue(alike("POSTGRES_PASSWORD", "POSTGRES_PASWORD") > 0.8)
        assertTrue(alike("REDIS_URL", "STRIPE_KEY") < 0.3)
        assertEquals(0.0, alike("", "A"), 0.0)
    }

    @Test fun namesAServiceBySlugWhereItMust() {
        val paths = refs.candidates("api").map { it.path }
        assertTrue("Postgres.DATABASE_URL" in paths && "api-example-com.URL" in paths)
        val twins = References(services = listOf(scope("1", "Web", "web", listOf("A"), emptyList()), scope("2", "web", "web-2", listOf("A"), emptyList())))
        assertEquals(listOf("web.A", "web-2.A"), twins.candidates(null).map { it.path })
        assertFalse(refs.candidates("api", "JWT_SECRET").any { it.path == "JWT_SECRET" })
        assertFalse(refs.candidates(null, "LOG_LEVEL").any { it.path == "shared.LOG_LEVEL" })
        assertTrue(refs.candidates("api", "LOG_LEVEL").any { it.path == "shared.LOG_LEVEL" })
    }

    private fun offered(query: String, name: String = "", except: String? = null) = ReferenceMatch.rank(query, refs.candidates("api", except), name).map { it.candidate.path }

    @Test fun offersWhatSuitsFirst() {
        assertEquals("Postgres.DATABASE_URL", offered("", "DATABASE_URL", "DATABASE_URL").first())
        assertEquals("Postgres.PGHOST", offered("", "PG_HOST").first())
        assertTrue(offered("", "POSTGRES_HOST").first().startsWith("Postgres."))
        assertEquals("shared.LOG_LEVEL", offered("", "LOG_LEVEL").first())
        assertEquals(
            listOf(
                "Postgres.DATABASE_URL", "api-example-com.SERVERA_PRIVATE_DOMAIN", "shared.LOG_LEVEL", "api-example-com.URL", "Postgres.PGHOST",
                "Postgres.POSTGRES_PASSWORD", "DATABASE_URL", "JWT_SECRET", "Postgres.SERVERA_PRIVATE_DOMAIN", "SERVERA_PRIVATE_DOMAIN",
            ),
            offered("", "SOMETHING_ELSE"),
        )
    }

    @Test fun offersABucketsKeysAsWhatItIsReachedBy() {
        val keys = listOf("ACCESS_KEY_ID", "BUCKET", "ENDPOINT", "REGION", "SECRET_ACCESS_KEY")
        val uploads = scope("files", "uploads", "uploads", emptyList(), keys + listOf("SERVERA_BUCKET_NAME", "SERVERA_PRIVATE_DOMAIN"), kind = "bucket")
        val all = References(listOf("REGION"), refs.services + uploads).candidates("api")
        fun offered(name: String) = ReferenceMatch.rank("", all, name).map { it.candidate.path }
        assertEquals(listOf("Postgres.DATABASE_URL", "api-example-com.SERVERA_PRIVATE_DOMAIN") + keys.map { "uploads.$it" }, offered("SOMETHING_ELSE").take(7))
        assertEquals("uploads.ACCESS_KEY_ID", offered("AWS_ACCESS_KEY_ID").first())
        assertEquals("uploads.BUCKET", offered("S3_BUCKET").first())
        assertEquals(listOf("uploads.REGION", "shared.REGION"), offered("AWS_REGION").take(2))
    }

    @Test fun findsOneFromAFewLetters() {
        assertEquals("Postgres.DATABASE_URL", offered("postgres").first())
        assertTrue(offered("pgs").first().startsWith("Postgres."))
        assertEquals("Postgres.PGHOST", offered("pghost").first())
        assertEquals("shared.LOG_LEVEL", offered("log").first())
        assertEquals("Postgres.POSTGRES_PASSWORD", offered("postgres.pass").first())
        assertTrue(offered("zzz").isEmpty())
        assertEquals("Postgres.DATABASE_URL", offered("pgs", "DATABASE_URL").first())
    }

    private data class Typed(val before: String, val after: String, val from: Int, val to: Int, val query: String)

    @Test fun knowsTheOneAtTheCaret() {
        for (t in listOf(
            Typed("$", "", 0, 1, ""), Typed("http://\$ap", "", 7, 10, "ap"), Typed("\${{My App.UR", "", 0, 12, "My App.UR"), Typed("a \${{ ", "", 2, 6, ""),
            Typed("\${{Post", "gres.PGHOST}}/x", 0, 20, "Post"), Typed("\${{pg", "}}", 0, 7, "pg"), Typed("\${{pg", " and \${{B}}", 0, 5, "pg"),
        )) assertEquals(TypedReference(t.from until t.to, t.query), TypedReference.at(t.before.length, t.before + t.after))
    }

    @Test fun knowsWhereThereIsNone() {
        for (text in listOf("\$post ", "text", "pa\$sword", "$$", "\${{A}} and", "\${{A}}")) assertNull(text, TypedReference.at(text.length, text))
    }
}

private fun variable(key: String, value: String, sealed: Boolean = false) = ListedVariable(key, value, sealed)
private fun change(key: String, kind: VariableChange.Kind) = VariableChange(key, kind)
private val added = VariableChange.Kind.Added
private val edited = VariableChange.Kind.Edited
private val removed = VariableChange.Kind.Removed

private fun list(variables: List<ListedVariable>, warnings: List<String>? = emptyList(), changes: Map<String, VariableChange> = emptyMap()) = VariableList(
    variables, variables.filter { !it.isSealed && !VariableList.leads(it.value) }.associate { it.key to it.value },
    variables.filter { it.isSealed }.mapTo(HashSet()) { it.key }, warnings = warnings, changes = changes,
)

class VariableEditTest {
    private val held = list(listOf(variable("B", "1"), variable("S", "", true)))

    @Test fun showsAtOnceByName() {
        val now = held.patched(VariablePatch(mapOf("A" to "x", "B" to "2")), true)
        assertEquals(listOf("A", "B", "S"), now.variables.map { it.key })
        assertEquals(mapOf("A" to "x", "B" to "2"), now.resolved)
        assertEquals(mapOf("A" to change("A", added), "B" to change("B", edited)), now.changes)
        assertTrue(held.patched(VariablePatch(mapOf("A" to "x")), false).changes.isEmpty())
        assertTrue(held.patched(VariablePatch(mapOf("B" to "\${{api.HOST}}")), true).resolved.isEmpty())
    }

    @Test fun keepsASealedOneSealed() {
        val now = held.patched(VariablePatch(mapOf("S" to "new")), true)
        assertEquals(variable("S", "", true), now["S"])
        assertTrue(now.unreadable == setOf("S") && now.resolved["S"] == null)
        val sealed = held.patched(VariablePatch(seal = listOf("B")), true)
        assertEquals(variable("B", "", true), sealed["B"])
        assertTrue(sealed.unreadable == setOf("S", "B") && sealed.resolved.isEmpty())
    }

    @Test fun deletes() {
        val remove = VariablePatch(remove = listOf("B"))
        assertEquals(mapOf("B" to change("B", removed)), held.patched(remove, true).changes)
        assertTrue(held.copy(changes = mapOf("B" to change("B", added))).patched(remove, true).changes.isEmpty())
        val gone = list(emptyList(), changes = mapOf("B" to change("B", removed)))
        assertEquals(mapOf("B" to change("B", edited)), gone.patched(VariablePatch(mapOf("B" to "3")), true).changes)
    }

    @Test fun saysTheSameWhileTheAnswerComesInHalves() {
        val edit = held.edit(VariablePatch(mapOf("A" to "x")), true)
        val waiting = mapOf("A" to change("A", added))
        val values = list(listOf(variable("A", "x"), variable("B", "1")))
        for (half in listOf(values, held.copy(changes = waiting), values.copy(changes = waiting))) assertEquals(waiting, half.with(edit, true).changes)
        val gone = held.edit(VariablePatch(remove = listOf("B")), true)
        assertEquals(mapOf("B" to change("B", removed)), list(listOf(variable("S", "", true))).with(gone, true).changes)
        val quiet = held.with(held.edit(VariablePatch(mapOf("A" to "x"), listOf("B")), false), false)
        assertTrue(quiet.changes.isEmpty() && quiet.variables.map { it.key } == listOf("A", "S"))
    }

    @Test fun isPutBackFromWhatTheListHeld() {
        assertEquals(VariablePatch(mapOf("B" to "1"), listOf("A")), held.inverse(VariablePatch(mapOf("A" to "x", "B" to "2"), emptyList())))
        assertEquals(VariablePatch(mapOf("B" to "1"), emptyList()), held.inverse(VariablePatch(remove = listOf("B"))))
        assertNull(held.inverse(VariablePatch(mapOf("S" to "new"))))
        assertNull(held.inverse(VariablePatch(remove = listOf("S"))))
    }

    /** A null in a PATCH would say more than is meant: what it is not about stays out of it. */
    @Test fun sendsOnlyWhatItIsAbout() {
        assertEquals("""{"set":{"A":""}}""", Json.api.encodeToString(VariablePatch.serializer(), VariablePatch(mapOf("A" to ""))))
        assertEquals("""{"seal":["A"]}""", Json.api.encodeToString(VariablePatch.serializer(), VariablePatch(seal = listOf("A"))))
    }
}

class VariableChangeTest {
    /** A later installation may say what this version does not know: it was changed, and the others stay readable. */
    @Test fun kindUnknown() {
        val read = Json.api.decodeFromString(ListSerializer(VariableChange.serializer()), """[{"key":"A","change":"added"},{"key":"B","change":"rotated","by":"Ada"},{"key":"C","change":"removed"}]""")
        assertEquals(listOf(change("A", added), VariableChange("B", edited, "Ada"), change("C", removed)), read)
    }
}

class VariableListTest {
    private val refs = References(
        listOf("LOG_LEVEL", "REGION"),
        listOf(scope("api", "api", "api", listOf("HOST", "PORT", "URL")), scope("pg", "Postgres", "postgres", listOf("DATABASE_URL", "POSTGRES_PASSWORD"))),
    )

    @Test fun anotherNameTakesAlongWhatLeadsToIt() {
        val own = list(listOf(variable("HOST", "h"), variable("URL", "http://\${{HOST}}:\${{ api.HOST }}/\${{Postgres.HOST}}"), variable("S", "", true)))
        assertEquals(VariablePatch(mapOf("NAME" to "h", "URL" to "http://\${{NAME}}:\${{api.NAME}}/\${{Postgres.HOST}}"), listOf("HOST")), own.renamed("HOST", "NAME", refs, "api"))
        val shared = list(listOf(variable("REGION", "eu"), variable("X", "\${{shared.REGION}}-\${{api.REGION}}")))
        assertEquals(VariablePatch(mapOf("ZONE" to "eu", "X" to "\${{shared.ZONE}}-\${{api.REGION}}"), listOf("REGION")), shared.renamed("REGION", "ZONE", refs, null))
        assertEquals(VariablePatch(mapOf("B" to "\${{B}}"), listOf("A")), list(listOf(variable("A", "\${{A}}"))).renamed("A", "B", refs, "api"))
    }

    @Test fun countsAndSaysWhatWasDone() {
        val held = list(listOf(variable("A", "1"), variable("S", "", true)))
        assertEquals(mapOf("B" to "2", "S" to "x"), held.news(mapOf("A" to "1", "B" to "2", "S" to "x")))
        assertEquals(VariableList.Counts(1, 1, 1), held.counts(VariablePatch(mapOf("A" to "2", "B" to "2"), listOf("S"))))
        assertEquals("5 variables added", VariableList.Counts(added = 5).said)
        assertEquals("1 variable added", VariableList.Counts(added = 1).said)
        assertEquals("1 added, 2 updated, 3 deleted", VariableList.Counts(1, 2, 3).said)
        assertEquals("Nothing changed", VariableList.Counts().said)
        fun lines(vararg n: Int) = n.map { Dotenv.Refusal(it, "expected NAME=value") }
        assertNull(VariableList.leftOut(emptyList()))
        assertEquals("Line 3 was left out: expected NAME=value", VariableList.leftOut(lines(3)))
        assertEquals("Lines 3, 5, 8 and 9 were left out", VariableList.leftOut(lines(3, 5, 8, 9)))
        assertEquals("5 lines were left out", VariableList.leftOut(lines(1, 2, 3, 4, 5)))
    }

    @Test fun holdsTheDeletedOnesAmongTheOthers() {
        val held = list(
            listOf(variable("API_KEY", "secret"), variable("DB", "\${{Postgres.DATABASE_URL}}"), variable("S", "", true)),
            changes = mapOf("OLD" to change("OLD", removed), "API_KEY" to change("API_KEY", edited)),
        )
        val rows = held.rows(true)
        assertEquals(listOf("API_KEY" to false, "DB" to false, "OLD" to true, "S" to false), rows.map { it.key to (it.gone != null) })
        assertEquals(listOf("API_KEY", "DB", "S"), held.rows(false).map { it.key })
        fun found(text: String) = rows.filter { it.found(text) }.map { it.key }
        assertTrue(found("api key") == listOf("API_KEY") && found("postgres") == listOf("DB") && found("old") == listOf("OLD"))
        assertTrue("a hidden value was searched", found("secret").isEmpty())
    }

    @Test fun isEditedAsText() {
        val held = list(listOf(variable("KEY", "a\nb"), variable("S", "", true), variable("A", "1")))
        assertEquals("A=1\nKEY=\"a\\nb\"\n# S is sealed", held.asText)
        assertEquals(VariablePatch(emptyMap()), held.fromText(held.asText).first)
        assertEquals(VariablePatch(mapOf("A" to "2", "NEW" to "3"), listOf("KEY")), held.fromText("A=2\nNEW=3").first)
        assertEquals(VariablePatch(mapOf("S" to "new")), held.fromText(held.asText + "\nS=new").first)
        assertEquals(1, held.fromText("A=1\nwhat").second.size)
    }

    @Test fun isCopiedAsTheAppGetsIt() {
        val held = list(listOf(variable("DB", "\${{Postgres.DATABASE_URL}}"), variable("S", "", true), variable("T", "\${{S}}"), variable("U", "\${{gone.X}}")))
            .copy(resolved = mapOf("DB" to "postgres://x", "U" to ""), unreadable = setOf("S", "T"))
        assertEquals(VariableList.Copy("DB=postgres://x\nU=", 2, 2), held.toCopy)
        assertTrue("\${{api.HOST}}" in list(listOf(variable("X", "\${{api.HOST}}"))).toCopy.text)
    }

    private fun problems(variables: List<ListedVariable>, warnings: List<String>?, own: String? = "api") = VariableProblem.of(list(variables, warnings), refs, own)

    @Test fun saysWhatIsWrongAndWhatMendsIt() {
        val one = problems(listOf(variable("URL", "x\${{Postgress.DATABASE_URL}}y")), listOf("reference to unknown service \"Postgress\""))
        assertEquals(VariableProblem("No service is called Postgress", VariableProblem.Fix("Postgres.DATABASE_URL", "x\${{Postgres.DATABASE_URL}}y"), at = 1 until 28), one.rows["URL"])
        assertTrue(one.rest.isEmpty())
        val three = problems(
            listOf(variable("A", "\${{Postgres.STRIPE_KEY}}"), variable("B", "\${{NOPE}}"), variable("C", "\${{shared.REGON}}")),
            listOf("Postgres.STRIPE_KEY", "api.NOPE", "shared.REGON").map { "reference to unknown variable $it" },
        ).rows
        assertTrue(three["A"]?.text == "Postgres has no variable called STRIPE_KEY" && three["A"]?.fix == null)
        assertEquals("No variable is called NOPE", three["B"]?.text)
        assertTrue(three["C"]?.text == "No shared variable is called REGON" && three["C"]?.fix?.path == "shared.REGION")
        assertTrue("the server did not say so", problems(listOf(variable("A", "\${{nope.X}}")), emptyList()).rows.isEmpty())
        assertEquals("No service is called nope", problems(listOf(variable("A", "\${{nope.X}}")), null, null).rows["A"]?.text)
        val circle = problems(listOf(variable("HOST", "\${{URL}}"), variable("URL", "\${{HOST}}/\${{PORT}}")), listOf("circular variable reference: api.HOST"))
        assertEquals(VariableProblem.Found(mapOf("HOST" to VariableProblem("It leads back to itself", at = 0 until 8))), circle)
    }

    @Test fun saysThatAServiceWasDeletedAndNeverTakesAnotherForIt() {
        val gone = VariableProblem.Gone(UUID.randomUUID(), "PostgreSQL")
        val said = listOf("reference to unknown service \"PostgreSQL\"")
        val one = VariableProblem.of(list(listOf(variable("URL", "\${{PostgreSQL.DATABASE_URL}}")), said), refs, "api", listOf(gone))
        assertEquals(VariableProblem("PostgreSQL was deleted", gone = gone, at = 0 until 28), one.rows["URL"])
        assertEquals(listOf("PostgreSQL was deleted"), VariableProblem.of(list(emptyList(), said), refs, "api", listOf(gone)).rest)
    }

    @Test fun whatIsBrokenFurtherOnBelongsToNoRow() {
        val said = listOf("variable references nested too deeply", "reference to unknown service \"gone\"", "something new")
        val a = listOf(variable("A", "\${{Postgres.DATABASE_URL}}"))
        val rest = listOf("A value leads to a service called gone, which does not exist", "something new", "A value leads on through more than ten references")
        assertEquals(VariableProblem.Found(rest = rest), problems(a, said))
        assertEquals("the lines changed places", rest, problems(a, said.reversed()).rest)
    }

    @Test fun hidesWhatStandsBesideAReference() {
        for ((value, shown) in listOf(
            "https://" to "https://", "jdbc:postgresql://" to "jdbc:postgresql://", "postgres://app:secret@" to "postgres://••••",
            ":" to ":", ", " to ", ", ":5432/app" to "••••", "şifre" to "••••",
        )) assertEquals(shown, VariableList.veiled(value))
    }

    @Test fun isSaidAloudWithoutItsSecret() {
        assertEquals("hidden", VariableList.spoken(variable("A", "x"), false))
        assertEquals("x", VariableList.spoken(variable("A", "x"), true))
        assertEquals("empty", VariableList.spoken(variable("A", ""), false))
        assertEquals("sealed", VariableList.spoken(variable("A", "", true), true))
        assertEquals("http:// api.HOST hidden", VariableList.spoken(variable("A", "http://\${{api.HOST}}/v1"), false))
        assertEquals("pre api.HOST", VariableList.spoken(variable("A", "pre\${{api.HOST}}"), true))
    }

    /** From SameWordsTests: what a service receives that is neither its own nor Servera's, its project shares. */
    @Test fun namesWhatAServiceReceives() {
        assertEquals(
            listOf("SMTP_PASSWORD", "STRIPE_KEY"),
            VariableList.shared(
                listOf(variable("PORT", "80"), ListedVariable("KEY", sealed = true)), mapOf("PORT" to "80", "STRIPE_KEY" to "sk", "SERVERA_PROJECT" to "shop"),
                setOf("KEY", "SMTP_PASSWORD"), listOf("SERVERA_PROJECT"),
            ),
        )
        assertEquals("2 shared, 9 from Servera", VariableList.fromElsewhere(2, 9))
        assertEquals("9 from Servera", VariableList.fromElsewhere(0, 9))
        assertEquals("1 shared", VariableList.fromElsewhere(1, 0))
    }

    @Test fun refusesWhatTheServerWould() {
        assertEquals("my_new_key", VariableList.asName("my new-key"))
        assertEquals("It needs a name", VariableList.refusal("", ""))
        assertEquals("A name starts with a letter", VariableList.refusal("1A", ""))
        assertEquals("A name has only letters, digits and _", VariableList.refusal("A.B", ""))
        assertTrue("256" in VariableList.refusal("A".repeat(257), "").orEmpty())
        assertNull(VariableList.refusal("_a1", ""))
        assertNull(VariableList.refusal("A", "x".repeat(65536)))
        assertTrue("64 KB" in VariableList.refusal("A", "x".repeat(65537)).orEmpty())
        assertTrue("64 KB" in VariableList.refusal("A", "ş".repeat(40000)).orEmpty())
    }

    /** Only what is touched is sent: a list the patch does not name must not empty anything. */
    @Test fun patchOnTheWire() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            repeat(2) { server.enqueue(MockResponse.Builder().body("{}").build()) }
            val client = APIClient(server.url("/").toString().trimEnd('/'), "t")
            client.send("PATCH", "/services/s/variables", VariablePatch(mapOf("A" to "x y")), mapOf("environment" to "e"))
            client.send("PATCH", "/services/s/variables", VariablePatch(remove = listOf("B"), seal = listOf("C")), mapOf("environment" to "e"))
            val set = server.takeRequest()
            assertEquals("PATCH", set.method)
            assertEquals("e", set.url.queryParameter("environment"))
            assertEquals("""{"set":{"A":"x y"}}""", set.body!!.utf8())
            assertEquals("""{"remove":["B"],"seal":["C"]}""", server.takeRequest().body!!.utf8())
        }
    }
}
