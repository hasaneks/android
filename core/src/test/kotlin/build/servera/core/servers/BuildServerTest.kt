package build.servera.core.servers

import build.servera.core.APIClient
import build.servera.core.HomePlace
import build.servera.core.Json
import build.servera.core.Place
import build.servera.core.ServicePlace
import build.servera.core.Tone
import build.servera.core.servicesettings.ServerChoice
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/** Build servers (ADR 0120), as the dashboard shows them (web/src/features/nodes/node.test.ts, contents.test.ts), and servers that have never heard of them. */
class BuildServerTest {
    private val nobody = ServersTold()
    private val id = UUID.randomUUID()
    private fun node(name: String, online: Boolean = true, schedulable: Boolean = true) = ServerNode(UUID.nameUUIDFromBytes(name.toByteArray()), name, "online", schedulable = schedulable, online = online)
    private fun builder(name: String, online: Boolean = true, canBuild: Boolean = true) = node(name, online, false).copy(buildServer = true, canBuild = canBuild)
    private fun contents(services: Int = 0, reported: Boolean = true, buildsFor: List<String>? = null) =
        ServerContents(reported, List(services) { ServerContents.Service(id, "web", projectId = id, environmentId = id) }, buildsFor = buildsFor)

    @Test fun standing() {
        val one = builder("a").standing(nobody)
        assertTrue(one.word == "Build server" && one.tone == Tone.Success)
        assertEquals("Takes no new services", node("a", schedulable = false).standing(nobody).word)
        val alone = builder("a", canBuild = false).copy(capacity = ServerNode.Capacity(arch = "arm64"))
        assertTrue(alone.standing(nobody).word == "No other server runs what it builds" && alone.standing(nobody).tone == Tone.Warning)
        assertEquals(listOf("It is arm64."), alone.troubles(nobody).map { it.detail })
        assertEquals(listOf(null), builder("a", canBuild = false).troubles(nobody).map { it.detail })
        // That it could not build for another one is no trouble of a server that is not asked to.
        assertTrue(node("a").copy(buildServer = false, canBuild = false).troubles(nobody).isEmpty())
    }

    @Test fun standsAmongTheOthers() {
        val list = listOf(node("fsn1-10"), node("fsn1-2"), builder("fsn1-3"), node("quiet", schedulable = false), builder("stuck", canBuild = false))
        assertEquals(listOf("stuck", "quiet", "fsn1-2", "fsn1-3", "fsn1-10"), list.inOrder(nobody).map { it.name })
    }

    @Test fun away() {
        val one = builder("a", online = false)
        val asked = listOf("api")
        val stuck = "What is built on it cannot be deployed until it is back."
        assertEquals(stuck, one.meanwhile(contents(0, buildsFor = asked), true, listOf(one)))
        // Known also when Servera restarted since.
        assertEquals(stuck, one.meanwhile(contents(reported = false, buildsFor = asked), true, listOf(one)))
        assertEquals("Its services start on your other servers. $stuck", one.meanwhile(contents(1, buildsFor = asked), true, listOf(one)))
        // Another one builds instead, unless it is away too.
        assertEquals("Nothing waits for it.", one.meanwhile(contents(0, buildsFor = asked), true, listOf(one, builder("b"))))
        assertEquals(stuck, one.meanwhile(contents(0, buildsFor = asked), true, listOf(one, builder("b", online = false))))
        assertEquals("Nothing waits for it.", one.meanwhile(contents(0, buildsFor = emptyList()), true, listOf(one)))
        assertNull(one.meanwhile(contents(reported = false), true, listOf(one)))
    }

    @Test fun menu() {
        fun labels(node: ServerNode, several: Boolean = true, lost: String? = null) = node.uses(several, lost).map { it.label }
        val fits = node("a").copy(buildServer = false, canBuild = true)
        assertEquals(listOf("Stop Taking New Services", "Use as Build Server"), labels(fits))
        assertEquals(listOf("Take New Services", "Use as Build Server"), labels(fits.copy(schedulable = false)))
        assertEquals(listOf("Stop Taking New Services"), labels(fits.copy(canBuild = false)))
        // The only server builds for nobody.
        assertEquals(emptyList<String>(), labels(fits, several = false))
        assertEquals(listOf("Take New Services"), labels(fits.copy(schedulable = false), several = false))
        // One item stands for both on a build server, also when it is the only server left.
        assertEquals(listOf("Stop Using as Build Server"), labels(builder("a")))
        assertEquals(listOf("Stop Using as Build Server…"), labels(builder("a", canBuild = false), false, "api is built on it."))
    }

    @Test fun whatEndsWithTheLastOne() {
        val one = builder("a")
        val other = node("b")
        fun lost(vararg names: String, servers: List<ServerNode> = listOf(one, other)) = one.buildsLost(servers, contents(buildsFor = names.toList()))
        val they = "They cannot be deployed until there is another build server."
        assertEquals("api is built on it. It cannot be deployed until there is another build server.", lost("api"))
        assertEquals("api and web are built on it. $they", lost("api", "web"))
        assertEquals("api, web, worker and site are built on it. $they", lost("api", "web", "worker", "site"))
        assertEquals("api, web, worker and 2 others are built on it. $they", lost("api", "web", "worker", "site", "docs"))
        assertNull(lost() ?: lost("api", servers = listOf(one, builder("b"))) ?: other.buildsLost(listOf(one, other), contents(buildsFor = listOf("api"))))
        // Which they are could not be read: it asks all the same.
        assertEquals("What is built on it cannot be deployed until there is another build server.", one.buildsLost(listOf(one, other), null))
        assertNull(one.buildsLost(listOf(one, builder("b")), null) ?: other.buildsLost(listOf(one, other), null))
    }

    @Test fun isNoHomeAndNotEmptied() {
        val home = SystemHome(UUID.randomUUID(), "home")
        assertTrue(node("a").canBeHome(home) && !builder("a").canBeHome(home))
        val gone = contents().copy(emptying = ServerEmptying(id, "b", "done", 1, 1))
        assertNotNull(node("a", schedulable = false).emptied(gone))
        assertNull(builder("a").emptied(gone))
    }

    @Test fun building() {
        fun build(environment: String) = Json.api.decodeFromString<ServerContents>("""{"reported":true,"buildsFor":["api"],"building":[{"deploymentId":"$id","startedAt":"2026-12-24T10:00:00.5Z","projectId":"$id","projectName":"shop",
            "environmentId":"$id","environmentName":"$environment","serviceId":"$id","serviceName":"api","serviceKind":"app","serviceTemplate":"","serviceIcon":"","sourceType":"repo","repo":"acme/shop"}]}""").building!!.first()
        assertEquals(listOf("shop", "shop · staging"), listOf(build("production").of, build("staging").of))
        val place = build("production").open(Place(home = HomePlace.Servers, server = UUID.randomUUID()))
        assertTrue(place.project == id && place.environment == id && place.service == id && place.servicePlace == ServicePlace.Deployments && place.deployment == id)
        assertEquals("Nothing is building", contents(buildsFor = listOf("api")).buildsNothing)
        assertEquals("Turn on “Build on a build server” in a service’s Source settings", contents(buildsFor = emptyList()).buildsNothing)
    }

    @Test fun olderInstallation() {
        val one = Json.api.decodeFromString<ServerNode>("""{"id":"$id","name":"a","status":"online","schedulable":true,"online":true}""")
        val what = Json.api.decodeFromString<ServerContents>("""{"reported":true}""")
        assertFalse(one.builds)
        assertTrue(one.troubles(nobody).isEmpty() && one.standing(nobody).word == null && what.building == null && what.buildsFor == null)
        assertEquals(listOf("Stop Taking New Services"), one.uses(true, one.buildsLost(listOf(one), what)).map { it.label })
        assertEquals("Nothing waits for it.", one.copy(online = false).meanwhile(what, true, listOf(one)))
    }

    @Test fun isNamedWhereAServerIsChosen() {
        val closed = ServerChoice(id, "a", online = true, schedulable = false, public = true)
        val builds = closed.copy(buildServer = true)
        assertEquals(listOf(ServerChoice.About("Build server", false), ServerChoice.About("Takes no new services", false)), listOf(builds.about(true), closed.about(true)))
        assertEquals(ServerChoice.About("Takes no new services", true), builds.about(false))
    }

    @Test fun asksExactlyThis() = MockWebServer().use { server ->
        server.start()
        server.enqueue(MockResponse.Builder().body("{}").build())
        runBlocking { ServerCalls(APIClient(server.url("/").toString(), "t")).build(id, true) }
        val sent = server.takeRequest()
        assertEquals("""PATCH /api/v1/nodes/$id {"buildServer":true}""", "${sent.method} ${sent.target} ${sent.body?.utf8()}")
    }
}
