package build.servera.core.add

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What an installation says stays behind of a Compose file, in the cases of the dashboard's own tests. */
class ComposeLeftBehindTest {
    private val networks = "Networks: every service joins the project’s one private network."

    private fun looks(service: String? = null, vararg notes: String): Boolean =
        AddComposePreview.Plan(listOf(AddComposePreview.Service("web", notCarried = listOfNotNull(service?.let { AddComposePreview.Note(it, "") }))), emptyList(), notes.toList()).needsALook

    @Test fun looksItOverFirst() = listOf("env_file", "extends: common.yml", "privileged", "network_mode: host", "x-servera.protected").forEach { assertTrue(it, looks(it)) }

    @Test fun importsAtOnce() = listOf("container_name", "label_file", "healthcheck", "network_mode: bridge", "PGDATA").forEach { assertFalse(it, looks(it)) }

    @Test fun aFileAsAWhole() {
        assertFalse(looks())
        assertFalse(looks(null, networks))
        assertTrue(looks(null, networks, "x-servera.extension: this file is an extension's. Install it under Extensions."))
    }

    @Test fun onTheCard() {
        fun note(what: String) = ComposeService.Note(what, "")
        assertTrue(note("x-servera.protected").isMissed && note("extends: common.yml").isMissed && note("pre_start").isMissed)
        assertEquals("x-servera.protected stays behind", note("x-servera.protected").short)
        assertEquals("What it takes from common.yml stays behind", note("extends: common.yml").short)
        assertEquals("Check its start command", note("the image's entrypoint").short)
    }

    @Test fun atItsLine() {
        val note = "x-servera.region: this Servera does not know it; a newer one may."
        val file = "x-servera:\n  name: Shop\n  region: eu\nservices:\n  web:\n    image: nginx\n"
        assertEquals(listOf(ComposeRemark(3, note)), ComposeProblem(file).leftOut(ComposePlan(notes = listOf(networks, note))))
    }
}
