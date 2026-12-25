package build.servera.core.service

import build.servera.core.CanvasService
import build.servera.core.Deployment
import build.servera.core.JSONValue
import build.servera.core.Json
import build.servera.core.ProjectDetail
import build.servera.core.ServicePlace
import build.servera.core.map.CardFace
import build.servera.core.project.ChangeWords
import build.servera.core.search.SearchSettings
import build.servera.core.servicesettings.ServerChoice
import build.servera.core.servicesettings.SettingPart
import build.servera.core.servicesettings.SettingRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/** A service that is built on a build server (ADR 0120): the setting, and what its deployments say. */
class BuildElsewhereTest {
    private val row = "build.buildServer"
    private val none = JSONValue.Obj(emptyMap())
    private fun set(on: Boolean) = none.with(row, JSONValue.Bool(on))
    private fun choice(builds: Boolean?) = ServerChoice(UUID.randomUUID(), "a", buildServer = builds)

    @Test fun offered() {
        assertFalse(SettingRules.offersBuildServer(none, emptyList()) || SettingRules.offersBuildServer(none, listOf(choice(false), choice(null))))
        assertTrue(SettingRules.offersBuildServer(none, listOf(choice(false), choice(true))))
        // Where an extension adds them for the project, there may be none yet.
        assertTrue(SettingRules.offersBuildServer(none, emptyList(), added = true))
        // It can be turned off when the last build server is gone.
        assertTrue(SettingRules.offersBuildServer(set(true), emptyList()))
        assertTrue(SettingRules.build.any { SettingRules.isSet(set(true), it) } && !SettingRules.isSet(set(false), row))
    }

    @Test fun hasARowOfItsOwn() {
        for (section in listOf("source", "build")) assertEquals(SettingPart.Lead(SettingPart.Source, row), SettingPart.of("app", section, row))
    }

    /** It goes with the other settings of the build when nothing is built any more; a directory that was sent is. */
    @Test fun kept() {
        for ((type, stays) in listOf("repo" to true, "" to true, "image" to false, "code" to false, "http" to false))
            assertEquals(type, if (stays) true else null, SettingRules.clean(set(true).with("source.type", JSONValue.text(type)))[row].bool)
    }

    @Test fun reviewed() {
        assertEquals("Build on a build server", ChangeWords.label(row))
        assertEquals(listOf("on", "off"), listOf(JSONValue.Bool(true), JSONValue.Null).map { ChangeWords.value(row, it) })
    }

    @Test fun isFoundWhereItIsOffered() {
        val entry = SearchSettings.service.first { it.row == row }
        val app = SearchSettings.Kind("app", source = "repo")
        assertTrue(entry.fits(app.copy(buildServer = true)))
        assertFalse(entry.fits(app) || entry.fits(app.copy(source = "image", buildServer = true)))
    }

    private fun deployment(status: String, detail: String, source: String = "repo", build: String = "{}"): Deployment = Json.api.decodeFromString(
        """{"id":"${UUID.randomUUID()}","status":"$status","statusDetail":"$detail","createdAt":"2026-12-24T10:00:00Z","config":{"source":{"type":"$source"},"build":$build}}""",
    )

    /** The server's sentence, the heading, the sentence under it and the button; a card says the heading. */
    @Test fun failures() {
        for ((detail, title, more, fix) in listOf(
            listOf("there is no build server: turn off Build on a build server, or make a server one in Servers", "There is no build server", null, "Build on Its Own Server"),
            listOf("no build server is online: deploy again when one is back", "No build server is online", "Deploy again when one is back.", "Build Settings"),
            listOf("no build server has the processor of hel1 (amd64): turn off Build on a build server, or add one that has it", "No build server fits hel1", "hel1 is amd64.", "Build on Its Own Server"),
            listOf("fsn1 needs an update before it can build for other servers: update Servera on it (Settings → Updates → Update Servers), then deploy again", "The build server needs an update first", null, "Updates"),
            listOf("copy the image from fsn1: the server it runs on is offline", "The image could not be copied from fsn1", "The server it runs on is offline.", null),
            listOf("the disk of fsn1 is full. Make room on it, then deploy again", "The disk of fsn1 is full", "Make room on it, then deploy again.", "Servers"),
        ) + extensions) {
            val problem = deployment("failed", detail!!).problem!!
            assertEquals(listOf(title, more, fix), listOf(problem.title, problem.detail, problem.fix?.label))
            if (detail.startsWith("the disk of fsn1")) continue // A card has no words of its own for this one.
            assertEquals(title, CardFace.reason(detail))
        }
    }

    /** What is said of build servers that an extension adds (ADR 0133). */
    private val extensions = listOf(
        listOf("the disk of the build server cx33-1 is full: choose a larger kind on the page of its extension, then deploy again", "The disk of cx33-1 is full", "Choose a larger kind on the page of its extension, then deploy again.", null),
        listOf("Temporary Build Servers adds no build server: no cx33 is free in nbg1", "Temporary Build Servers adds no build server", "No cx33 is free in nbg1.", "Build on Its Own Server"),
        listOf("Temporary Build Servers did not add a build server within 5 minutes", "Temporary Build Servers did not add a build server", null, "Build on Its Own Server"),
        listOf("the build server of Temporary Build Servers did not connect within 10 minutes", "The build server of Temporary Build Servers did not connect", null, "Build on Its Own Server"),
    )

    @Test fun projectSaysThatTheyAreAdded() {
        fun project(more: String) = Json.api.decodeFromString<ProjectDetail>("""{"project":{"id":"${UUID.randomUUID()}","workspaceId":"${UUID.randomUUID()}","name":"shop","slug":"shop"}$more}""").addsBuildServers
        // A server from before says nothing of it.
        assertEquals(listOf(true, false, false), listOf(""","addsBuildServers":true""", ""","addsBuildServers":false""", "").map(::project))
    }

    /** A directory that was sent has that row too; over an image it has none. */
    @Test fun leadsToTheSetting() {
        fun fix(source: String, detail: String = "no build server is online: deploy again when one is back") = deployment("failed", detail, source).problem?.fix
        val at = DeployProblem.Fix.At("Build Settings", ServicePlace.Settings, "source", row)
        assertEquals(listOf(at, at, null), listOf(fix("repo"), fix(""), fix("image")))
        // The rest of the build's settings are still a repository's alone.
        assertNull(fix("", "railpack: exit status 1"))
    }

    @Test fun waits() {
        val item: CanvasService = Json.api.decodeFromString("""{"service":{"id":"${UUID.randomUUID()}","name":"api","kind":"app"}}""")
        fun says(detail: String) = deployment("building", detail).let { listOf(it.word(item).label, it.waitsFor) }
        assertEquals(listOf("Queued", "Waiting for a build server"), says("Waiting for a build server"))
        assertEquals(listOf("Queued", "Waiting for a server to come online"), says("Waiting for a server to come online"))
        assertEquals(listOf("Building", "Copying the image to hel1"), says("Copying the image to hel1"))
        assertEquals(listOf("Building", null), says(""))
    }

    @Test fun settingsItRanWith() {
        val d = deployment("active", "", build = """{"buildServer":true}""")
        assertEquals(listOf(DeploySetting("Build on a build server", "On")), d.settings(null))
        assertEquals("not set", d.settings(JSONValue.Obj(mapOf("source" to JSONValue.Obj(mapOf("type" to JSONValue.Str("repo")))))).first().now)
    }
}
