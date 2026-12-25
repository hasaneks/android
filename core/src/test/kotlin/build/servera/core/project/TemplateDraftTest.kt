package build.servera.core.project

import build.servera.core.APIClient
import build.servera.core.Demo
import build.servera.core.Json
import build.servera.core.Me
import build.servera.core.ProjectSummary
import build.servera.core.add.SavedTemplate
import build.servera.core.project.TemplateDraft.Use
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/** Saving a project as a template, as the dashboard does (web/src/features/project/settings/templateDraft.ts). */
class TemplateDraftTest {
    private fun read(json: String) = Json.api.decodeFromString(TemplateDraft.serializer(), json)
    private val draft = read("""{"services":[],"values":[
        {"places":[{"service":"api","key":"JWT_SECRET"},{"service":"worker","key":"JWT_SECRET"}],"secret":true,"suggested":"generate"},
        {"places":[{"service":"","key":"STRIPE_KEY"}],"secret":true,"suggested":"ask"},
        {"places":[{"service":"api","key":"LOG_LEVEL"}],"value":"info","secret":false,"suggested":"keep"}]}""")

    @Test fun whatCanBecomeOfAValue() {
        val values = draft.values
        assertEquals(listOf(listOf("Generate New", "Ask Each Time"), listOf("Generate New", "Ask Each Time"), listOf("Keep", "Ask Each Time")), values.map { v -> v.uses.map { it.label } })
        assertEquals(listOf("JWT_SECRET", "STRIPE_KEY", "LOG_LEVEL"), values.map { it.name })
        assertEquals(listOf("api, worker", "shared", "api · info"), values.map { it.note })
        // It was kept where it was no secret; here it is one.
        assertEquals(Use.Ask, values[1].use(mapOf(values[1].id to Use.Keep)))
        assertEquals(Use.Generate, values[1].use(mapOf(values[1].id to Use.Generate)))
        assertEquals(Use.Keep, values[2].use(emptyMap()))
        assertEquals(Use.Keep, values[2].use(mapOf(values[2].id to Use.Generate)))
    }

    /** Asking saves nothing and makes nothing up. */
    @Test fun anUnknownSuggestionAsks() {
        val (later, wrong) = read("""{"values":[{"places":[{"service":"api","key":"A"}],"secret":false,"suggested":"rotate"},{"places":[{"service":"api","key":"B"}],"secret":true,"suggested":"keep"}]}""").values
        assertEquals(Use.Ask, later.use(emptyMap()))
        assertEquals(Use.Ask, wrong.use(emptyMap()))
    }

    /** Even if a server said it, a secret is not shown. */
    @Test fun aSecretIsNotShown() =
        assertEquals("api", read("""{"values":[{"places":[{"service":"api","key":"TOKEN"}],"value":"hunter2","secret":true,"suggested":"ask"}]}""").values.single().note)

    @Test fun everyPlaceIsDecided() {
        val environment = UUID.randomUUID()
        val body = SaveTemplate.of(environment, " Shop ", "  ", draft, mapOf("api.JWT_SECRET" to Use.Ask))
        assertEquals(
            """{"environmentId":"$environment","name":"Shop","values":[{"service":"api","key":"JWT_SECRET","use":"ask"},{"service":"worker","key":"JWT_SECRET","use":"ask"},""" +
                """{"service":"","key":"STRIPE_KEY","use":"ask"},{"service":"api","key":"LOG_LEVEL","use":"keep"}]}""",
            Json.api.encodeToString(SaveTemplate.serializer(), body),
        )
    }

    @Test fun theDemoHasOne() = runBlocking {
        val client = APIClient(Demo.SERVER, null)
        val saved = client.get<Me>("/me").workspaces.orEmpty().flatMap { client.get<List<SavedTemplate>>("/workspaces/${it.id}/templates") }
        assertEquals(listOf("Shop"), saved.map { it.name })
        assertEquals(listOf(true, false), saved.single().asks.map { it.secret })
        val project = client.get<List<ProjectSummary>>("/projects").first { it.name == "storefront" }
        val environment = client.get<build.servera.core.ProjectDetail>("/projects/${project.id}").environments.first { it.slug == "production" }
        val values = client.get<TemplateDraft>("/projects/${project.id}/template", mapOf("environment" to "${environment.id}")).values
        assertTrue(values.any { it.secret } && values.any { !it.secret })
        assertTrue(values.all { it.secret == (it.value == null) })
    }
}
