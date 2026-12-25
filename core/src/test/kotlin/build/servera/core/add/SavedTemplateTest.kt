package build.servera.core.add

import build.servera.core.APIClient
import build.servera.core.Json
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.ListSerializer
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/** Projects saved as templates (the server's ADR 0124), as the dashboard has them. */
class SavedTemplateTest {
    private val id = UUID.randomUUID()
    private val asks = """{"id":"1","key":"LICENSE_KEY","secret":true,"for":[]},{"id":"2","key":"SHOP_NAME","secret":false,"for":["api","web"]}"""
    private fun saved(asks: String = "", name: String = "Shop"): SavedTemplate = Json.api.decodeFromString(
        SavedTemplate.serializer(),
        """{"id":"$id","name":"$name","description":"","createdAt":"2026-12-20T14:05:00Z","services":[{"name":"web","kind":"app"},{"name":"db","kind":"database","template":"postgres"}],"asks":[$asks]}""",
    )
    private val ghost = AddTemplate("ghost", "Ghost", "A blog", "Publishing")
    private val shopware = AddTemplate("shopware", "Shopware", "A shop", "Business")

    @Test fun isRead() {
        val one = saved(asks)
        assertEquals("web, db", one.about)
        assertEquals(listOf(true, false), one.asks.map { it.secret })
        assertEquals(listOf("For every service", "For api, web"), one.asks.map { it.hint })
        assertEquals("Your Templates", one.listed.category)
        assertEquals(one, one.listed.saved)
    }

    /** The installation's own are read as before. */
    @Test fun anOrdinaryOneIsNotSaved() =
        assertNull(Json.api.decodeFromString(ListSerializer(AddTemplate.serializer()), """[{"key":"ghost","name":"Ghost","description":"A blog","category":"Publishing"}]""").single().saved)

    @Test fun everyAskIsAnswered() {
        val key = "-----BEGIN KEY-----\nabc\n-----END KEY-----\n"
        assertEquals(mapOf("1" to "", "2" to ""), saved(asks).answers(emptyMap()))
        assertEquals(mapOf("1" to key, "2" to ""), saved(asks).answers(mapOf("1" to key, "gone" to "x")))
        assertEquals("a\nb\n", SavedTemplate.lines("a\r\nb\r\n"))
        assertEquals("token", SavedTemplate.lines("token\r\n"))
        assertEquals("", SavedTemplate.lines("\n"))
    }

    @Test fun isFoundByItsName() {
        val all = AddCatalogue(templates = listOf(saved().listed, ghost, shopware))
        assertEquals(listOf("Shop", "Shopware"), AddFind.templates(all.templates, "shop").map { it.name })
        assertEquals("Shop", (AddFind.find("shop", all, false).first() as AddFound.Template).template.name)
        // Its key is an ID, which nobody types.
        val typed = "$id".take(4)
        assertFalse(AddFind.isCertain(typed, AddFound.Template(saved().listed)))
        assertTrue(AddFind.isCertain("sho", AddFound.Template(saved().listed)))
    }

    /** One that got another name keeps its key. */
    @Test fun aNewNameIsFound() {
        assertEquals(1, AddFind.templates(listOf(saved().listed), "shop").size)
        assertEquals(1, AddFind.templates(listOf(saved(name = "Bakery").listed), "bakery").size)
    }

    @Test fun sendsAnAnswerToEach() = MockWebServer().use { server ->
        server.start()
        val (project, environment) = UUID.randomUUID() to UUID.randomUUID()
        server.enqueue(MockResponse.Builder().body("[]").build())
        val maker = AddMaker(APIClient(server.url("/").toString(), "t"), AddAt(project, environment), null, { emptyList() }, {})
        runBlocking { maker.saved(saved(asks), mapOf("2" to "Corner")) }
        val asked = server.takeRequest()
        assertEquals("POST /api/v1/projects/$project/templates/$id", "${asked.method} ${asked.target}")
        assertEquals("""{"answers":{"1":"","2":"Corner"}}""", asked.body?.utf8())
    }
}
