package build.servera.core

import build.servera.core.data.DataPlace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.UUID

/** Where the app comes back to after Android ended it. */
class ComingBackTest {
    private val installation = UUID.randomUUID()
    private val other = UUID.randomUUID()
    private val project = UUID.randomUUID()
    private val service = UUID.randomUUID()
    private val deployment = UUID.randomUUID()
    private val at = "/projects/$project"
    private fun back(place: Place, names: Boolean = true) = KeptPlace.read(KeptPlace.of(installation, place, names).text)!!.on(installation)

    @Test fun pages() {
        for (address in listOf(
            "/", "/servers/$other", "/settings/tokens", "/settings/extensions/$other", "/settings/extensions/$other/error.e1", at, "$at?env=$other", "$at/settings/variables", "$at/health",
            "$at?service=$service", "$at?service=$service&tab=variables", "$at?service=$service&deployment=$deployment", "$at?volume=$other&tab=backups",
        )) Place.of(address)!!.let { assertEquals(address, it, back(it, names = false)) }
    }

    /** What was going on there is over: a question, a page with something begun, a shell, a search. */
    @Test fun notWhatWasGoingOn() {
        val page = Place(project = project, service = service, servicePlace = ServicePlace.Logs)
        for (over in listOf(FullPage.Question(other), FullPage.NewProject, FullPage.ImportRailway, FullPage.ImportCompose(project))) assertEquals(page, back(page.copy(page = over)))
        assertEquals(page, back(page.copy(terminal = true)))
        assertEquals(page, back(Place.of("$at?service=$service&tab=logs&q=password&log=7")!!))
        assertEquals(Place(project = project, projectPlace = ProjectPlace.Logs), back(Place.of("$at/logs?q=password")!!))
        // It does not ask again whether Servera moves.
        assertEquals(Place(home = HomePlace.Servers, server = other), back(Place.of("/servers/$other#${Place.MOVE_HOME}")!!))
        assertNull(back(Place.of("$at?service=$service&section=networking")!!)!!.section)
    }

    /** The name of a table is kept; that of a key may be a secret, and a new document was being written. */
    @Test fun whatIsOpenInADatabase() {
        val table = Place(project = project, service = service, servicePlace = ServicePlace.Data, section = "browse", open = "public.orders")
        assertEquals(table, back(table))
        assertEquals(table.copy(open = null), back(table, names = false))
        assertEquals(false, "public.orders" in KeptPlace.of(installation, table, names = false).text)
        assertNull(back(table.copy(open = DataPlace.NEW_DOCUMENT + "orders"))!!.open)
    }

    @Test fun anotherInstallation() = assertNull(KeptPlace.of(installation, Place(project = project), true).on(other))

    /** Left by another version, or not what it should be: the start is an ordinary one. */
    @Test fun unreadable() {
        for (text in listOf(null, "", "[]", "nonsense", "{}", """{"installation":"1","home":"projects","projectPlace":"services","servicePlace":"overview"}""")) assertNull(text, KeptPlace.read(text))
        assertNull(KeptPlace.read("""{"installation":"$installation","home":"galaxies","projectPlace":"services","servicePlace":"overview"}""")!!.on(installation))
    }

    /** What this version leaves is read by every later one: a field that is new has to be optional. */
    @Test fun readLater() =
        assertEquals(Place(home = HomePlace.Servers), KeptPlace.read("""{"installation":"$installation","home":"servers","projectPlace":"services","servicePlace":"overview","tomorrow":1}""")!!.on(installation))
}
