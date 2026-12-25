package build.servera.core

import build.servera.core.push.PushPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/** Where an address leads, by its names of today and of earlier versions, and the way back from there. */
class PlaceTest {
    private val project = UUID.randomUUID()
    private val service = UUID.randomUUID()
    private val other = UUID.randomUUID()
    private val at = "/projects/$project"
    private fun place(address: String): Place = Place.of(address) ?: throw AssertionError("$address leads nowhere")

    @Test fun everything() {
        for (a in listOf("/", "https://servera.example.com", "/projects")) assertEquals(a, Place(), place(a))
        for (a in listOf("/servers", "/nodes")) {
            assertEquals(Place(home = HomePlace.Servers), place(a))
            assertEquals(Place(home = HomePlace.Servers, server = other), place("$a/$other"))
        }
        assertEquals(Place(home = HomePlace.Settings, pane = SettingsPane.Agents), place("/agents"))
        for (a in listOf("/new", "/welcome")) assertEquals(FullPage.NewProject, place(a).page)
        assertEquals(FullPage.ImportRailway, place("/import/railway").page)
        assertEquals(FullPage.ImportCompose(null), place("/import").page)
        assertEquals(FullPage.ImportCompose(project), place("/import?project=$project").page)
        assertEquals(other, place("/approve/$other").question)
    }

    @Test fun nowhere() = listOf("/nothing", "/projects/shop", "/login", "/approve/x").forEach { assertNull(it, Place.of(it)) }

    @Test fun settings() {
        for (pane in SettingsPane.entries) {
            assertEquals(Place(home = HomePlace.Settings, pane = pane), place("/settings/${pane.raw}"))
            assertEquals(Place(home = HomePlace.Settings, pane = pane), place("/settings#${pane.raw}"))
        }
        val old = mapOf("account" to SettingsPane.You, "audit" to SettingsPane.Activity, "cloudflare" to SettingsPane.Domains, "github" to SettingsPane.Sources,
            "members" to SettingsPane.People, "registries" to SettingsPane.Sources, "signin" to SettingsPane.SignIn, "workspace" to SettingsPane.People,
            "phone" to SettingsPane.Notifications, "cli" to SettingsPane.Agents, "tokens" to SettingsPane.Agents)
        for ((name, pane) in old) assertEquals(name, pane, place("/settings/$name").pane)
    }

    @Test fun projects() {
        assertEquals(Place(project = project), place(at))
        assertEquals(Place(project = project, environment = other), place("$at?env=$other"))
        val logs = place("$at/logs?q=timeout&log=7")
        assertTrue(logs.projectPlace == ProjectPlace.Logs && logs.asked.q == "timeout" && logs.asked.line == 7L)
        for (name in listOf("health", "observability")) assertEquals(ProjectPlace.Health, place("$at/$name").projectPlace)
        for (pane in ProjectPane.entries) {
            val expected = Place(project = project, projectPlace = ProjectPlace.Settings, projectPane = pane)
            assertEquals(expected, place("$at/settings/${pane.raw}"))
            assertEquals(expected, place("$at/settings?section=${pane.raw}"))
        }
        val groups = mapOf("environments" to ProjectGroup.Environments, "previews" to ProjectGroup.Environments, "access" to ProjectGroup.Tokens,
            "tokens" to ProjectGroup.Tokens, "webhooks" to ProjectGroup.Webhooks, "danger" to null)
        for ((name, group) in groups) {
            val expected = Place(project = project, projectPlace = ProjectPlace.Settings, projectPane = ProjectPane.General, section = group?.raw)
            assertEquals(name, expected, place("$at/settings?section=$name"))
            assertEquals(name, expected, place("$at/settings/$name"))
        }
        assertEquals("tokens", place("$at/settings/general#tokens").section)
    }

    @Test fun services() {
        val s = "$at?service=$service"
        assertEquals(Place(project = project, service = service), place(s))
        for (tab in ServicePlace.entries) assertEquals(tab, place("$s&tab=${tab.raw}").servicePlace)
        for ((name, tab) in mapOf("bucket" to ServicePlace.Overview, "files" to ServicePlace.Overview, "database" to ServicePlace.Data, "metrics" to ServicePlace.Overview))
            assertEquals(tab, place("$s&tab=$name").servicePlace)
        val deployment = place("$s&deployment=$other")
        assertTrue(deployment.deployment == other && deployment.servicePlace == ServicePlace.Deployments)
        val section = place("$s&section=networking")
        assertTrue(section.section == "networking" && section.servicePlace == ServicePlace.Settings)
        for (shell in listOf("&tab=terminal", "&terminal=true")) assertTrue(place(s + shell).terminal)
        assertEquals(Place(project = project, volume = other, servicePlace = ServicePlace.Backups), place("$at?volume=$other&tab=backups"))
        val request = place("$s&tab=logs&target=5xx&request=1k2j")
        assertTrue(request.servicePlace == ServicePlace.Logs && request.asked.requests == "5xx" && request.asked.request == "1k2j")
        assertFalse("a shell without a service", place("$at?terminal=true").terminal)
        assertEquals("a page's look is its own", Look(), request.copy(servicePlace = ServicePlace.Overview).asked)
    }

    @Test fun ownLinks() {
        val start = "servera://open?installation=$other"
        fun destination(rest: String) = Destination.of(start + rest)!!
        assertEquals(Place(), Place.of(destination("")))
        assertTrue(destination("&show=state").showsState)
        val deployment = Place.of(destination("&project=$project&service=$service&deployment=$other"))
        assertTrue(deployment.service == service && deployment.deployment == other && deployment.servicePlace == ServicePlace.Deployments)
        val mended = Destination(other, address = "$at?service=$service&tab=settings&section=networking")
        val back = Destination.of(mended.url)!!
        assertEquals(mended.address, back.address)
        assertEquals(Place(project = project, service = service, servicePlace = ServicePlace.Settings, section = "networking"), Place.of(back))
        assertNull(Destination.of("servera://open"))
    }

    @Test fun pairing() {
        val link = PairingLink.of(" servera://pair?url=https%3A%2F%2Fservera.example.com&id=$other&code=abc ")
        assertEquals(PairingLink("https://servera.example.com", other, "abc"), link)
        for (bad in listOf("https://pair?url=https://a.b&id=$other&code=a", "servera://pair?url=ftp://a.b&id=$other&code=a", "servera://pair?url=https://a.b&id=1&code=a",
            "servera://pair?url=https://a.b&id=$other&code=", "servera://open?url=https://a.b&id=$other&code=a", "nonsense", "servera://pair?url=https://x@a.b&id=$other&code=a"))
            assertNull(bad, PairingLink.of(bad))
    }

    @Test fun wayBack() {
        val from = listOf("/settings/tokens", "/settings/activity", "/servers/$other", "/new", "$at/settings/access", "$at/logs", "$at?service=$service&tab=terminal",
            "$at?service=$service&deployment=$other", "$at?service=$service&tab=settings&section=networking", "$at?volume=$other")
        for (address in from) for (back in listOf(Place::farther, Place::fartherOnPhone)) {
            val seen = mutableListOf(place(address))
            while (true) {
                val next = back(seen.last()) ?: break
                assertFalse("$address goes round", next in seen)
                seen += next
            }
            assertTrue("$address has no way back", seen.size > 1)
            assertTrue("$address does not end at the start", seen.last().project == null && seen.last().page == null && seen.last().server == null)
        }
    }

    @Test fun fartherOnPhone() {
        val pane = place("/settings/tokens")
        assertEquals(SettingsPane.You, pane.fartherOnPhone?.pane)
        assertEquals(Place(home = HomePlace.Settings), pane.fartherOnPhone?.fartherOnPhone)
        assertEquals(1, place("$at?service=$service&section=networking").fartherOnPhone?.distance)
        assertEquals(Place(project = project, projectPlace = ProjectPlace.Settings), place("$at/settings/access").fartherOnPhone)
        val step = place("$at?service=$service&deployment=$other").farther
        assertNotNull(step)
        assertTrue(step!!.deployment == null && step.service == service && step.servicePlace == ServicePlace.Deployments)
    }

    /** What says that the administrators changed opens who they are, which stands under People. */
    @Test fun administratorsFromANotification() {
        val link = PushPayload(type = "platform.administrators", title = "", body = "", installation = UUID(0, 1)).link
        assertEquals(SettingsPane.Administrators, Place.of(Destination.of(link)!!).pane)
        assertEquals(SettingsPane.People, SettingsPane.Administrators.parent)
    }

    @Test fun extensionPages() {
        val page = place("https://example.com/settings/extensions/$other/error.e1")
        assertEquals(Place.ofExtension(other, "error.e1"), page)
        assertEquals(HomePlace.Settings to SettingsPane.Extensions, page.home to page.pane)
        // What a row of "Needs You" of an extension leads to.
        assertEquals(Place.ofExtension(other), place("/settings/extensions/$other"))
        val further = page.turning("trace")
        assertEquals(listOf("error.e1", "trace"), further.extensionPages)
        // A page that is on the way already is gone back to.
        assertEquals(listOf("error.e1"), further.turning("error.e1").extensionPages)
        assertEquals(Place.ofExtension(other), further.turning("home"))
        val first = page.farther!!
        assertEquals(Place.ofExtension(other), first)
        assertEquals(Place(home = HomePlace.Settings, pane = SettingsPane.Extensions), first.farther)
        // A name that would lead out of the extension's pages is none.
        for (name in listOf("..", "%2E%2E", "a%2Fb", "a%3Fb")) assertEquals(name, Place.ofExtension(other), place("/settings/extensions/$other/$name"))
        assertNull(place("/settings/extensions/errors").extension)
    }

    /** A page opened by its address goes back to the one it lies under, and that one to its own; one that somebody came to goes back to where they came from. */
    @Test fun extensionPagesUnderAnother() {
        var at = Place.ofExtension(other, "error.e1.trace").lying("error.e1.trace", "error.e1")
        assertEquals(listOf("error.e1", "error.e1.trace"), at.extensionPages)
        // Read again, it says the same.
        assertEquals(at, at.lying("error.e1.trace", "error.e1"))
        at = at.closingExtension().lying("error.e1", "older")
        assertEquals(listOf("older", "error.e1"), at.extensionPages)
        at = at.closingExtension().lying("older", "home")
        assertEquals(listOf("older"), at.extensionPages)
        assertEquals(Place.ofExtension(other), at.closingExtension())
        val came = Place.ofExtension(other).turning("incident.1")
        assertEquals(came, came.lying("incident.1", "past"))
    }

    /** Two pages that lie under each other: the way back still ends. */
    @Test fun extensionPagesUnderEachOther() {
        var at = Place.ofExtension(other, "a").lying("a", "b")
        assertEquals(listOf("b", "a"), at.extensionPages)
        at = at.closingExtension().lying("b", "a")
        assertEquals(listOf("b"), at.extensionPages)
        assertEquals(Place.ofExtension(other), at.closingExtension())
    }

    @Test fun extensionSteps() {
        assertEquals(listOf(Step.Pane, Step.ExtensionHome), Step.to(Place.ofExtension(other)))
        val at = Place.ofExtension(other, "a").lying("a", "list")
        assertEquals(listOf(Step.Pane, Step.ExtensionHome, Step.ExtensionPage, Step.ExtensionPage), Step.to(at))
        assertEquals(listOf("list"), at.fartherOnPhone!!.extensionPages)
        assertEquals(listOf(Step.Pane), Step.to(Place.ofExtension(other).fartherOnPhone!!))
    }
}
