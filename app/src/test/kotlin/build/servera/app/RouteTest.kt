package build.servera.app

import build.servera.app.model.Route
import build.servera.core.FullPage
import build.servera.core.Place
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.UUID

/** An agent's question stands over the page it arrives at. */
class RouteTest {
    private val asked = UUID.randomUUID()
    private val question = Place(page = FullPage.Question(asked))
    private val writing = Place(page = FullPage.NewProject)

    @Test fun `a question leaves the page and what was begun on it`() {
        val route = Route(writing)
        route.work("add page") { "shop" }
        route.follow(question)
        assertEquals(asked, route.question)
        assertEquals(writing, route.place)
        assertEquals("shop", route.work["add page"])
        route.question = null
        assertEquals(writing, route.place)
        assertEquals("shop", route.work["add page"])
        assertNull(route.previous)
    }

    @Test fun `another link closes the question`() {
        val route = Route()
        route.follow(question)
        route.follow(writing)
        assertNull(route.question)
        assertEquals(writing, route.place)
    }
}
