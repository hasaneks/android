package build.servera.app

import build.servera.app.model.Route
import build.servera.app.pages.settings.extensions.ExtensionScreen
import build.servera.core.APIClient
import build.servera.core.Demo
import build.servera.core.JSONValue
import build.servera.core.Tone
import build.servera.core.extensions.ExtUI
import build.servera.core.extensions.ExtensionPress
import build.servera.core.extensions.ExtensionPressing
import build.servera.core.extensions.InstalledExtension
import build.servera.core.extensions.PressBody
import build.servera.design.Toasts
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.UUID

/** What is said where a button of an extension was pressed, and what comes of it once somebody has gone on. */
class ExtensionScreenTest {
    private val errors = UUID.fromString("01a28400-1e55-7a10-8c3e-9b1f2f6f0f3f")
    private fun button(json: String) = ExtUI.Button.of(JSONValue.parse(json))!!
    private val plain = button("""{"action":"a","label":"A","seen":"s"}""")
    private val asks = button("""{"action":"b","label":"B…","seen":"s","confirm":"Really?"}""")
    private fun press(state: String, say: String? = null, open: String? = null, fields: Map<String, String> = emptyMap()) = ExtensionPress("1", state, say, open, fields)
    private fun screen(pressing: ExtensionPressing, patience: Long = 5000) = ExtensionScreen(errors, ExtUI.FIRST, APIClient(Demo.SERVER, null), pressing, patience)
    private fun answering(press: ExtensionPress) = ExtensionPressing({ press }, { press })

    /** Nobody answered: pressed again it is the same press, and with other answers another one. */
    @Test fun `the same press has the same key`() = runBlocking {
        val button = button("""{"action":"a","row":"1","block":"b","label":"A","seen":"s"}""")
        val sent = ArrayList<PressBody>()
        var works = false
        val screen = screen(ExtensionPressing({ sent += it; if (works) press("done") else throw IOException("gone") }, { press("done") }))
        fun on(yes: Boolean) = mapOf("x" to JSONValue.Bool(yes))
        assertTrue(screen.press(button, on(true)) is ExtensionPressing.End.Unheard)
        assertEquals(Tone.Danger, screen.said("b/1")?.tone)
        screen.press(button, on(true)); screen.press(button, on(false))
        works = true
        assertEquals(ExtensionPressing.End.Done(null, null), screen.press(button, on(false)))
        assertTrue(screen.said("b/1") == null && !screen.isWorking)
        screen.press(button, on(false))
        val keys = sent.map { it.key }
        assertTrue(keys.size == 5 && keys[0] == keys[1] && keys[1] != keys[2] && keys[2] == keys[3] && keys[3] != keys[4])
    }

    /** After a while it says that it goes on, and goes on. */
    @Test fun `it says that it is still at work`() = runBlocking {
        val hold = CompletableDeferred<Unit>()
        val screen = screen(ExtensionPressing({ press("waiting") }, { hold.await(); press("done") }), patience = 20)
        val pressed = async { screen.press(plain) }
        while (screen.said("/") == null) delay(5)
        assertTrue(screen.said("/")?.text == "Still working on it" && screen.isWorking(plain))
        // Another button of the same place asks something, and is closed again.
        screen.forget(asks)
        assertEquals("Still working on it", screen.said("/")?.text)
        // Pressed again meanwhile, nothing is sent.
        assertNull(screen.press(plain))
        hold.complete(Unit)
        assertEquals(ExtensionPressing.End.Done(null, null), pressed.await())
        assertNull(screen.said("/"))
    }

    /** An answer about something that is not asked has no field to stand at: it is said in words. */
    @Test fun `what is wrong elsewhere is said`() = runBlocking {
        val button = button("""{"action":"a","label":"A","seen":"s","fields":[{"id":"name","kind":"text","label":"Name"}]}""")
        suspend fun said(vararg fields: Pair<String, String>) = screen(answering(press("failed", fields = mapOf(*fields)))).apply { asking = button; press(button) }.said("/")?.text
        assertNull(said("name" to "Taken"))
        assertEquals("No such zone", said("name" to "Taken", "zone" to "No such zone"))
    }

    /** Somebody who comes back to a page is not told of a press from before. */
    @Test fun `an old failure goes with the page`() = runBlocking {
        val screen = screen(answering(press("failed", "No such zone"))).apply { appears() }
        screen.press(plain)
        assertEquals("No such zone", screen.said("/")?.text)
        // Drawn anew, it is still the same page.
        screen.appears(); screen.leaves()
        assertEquals("No such zone", screen.said("/")?.text)
        screen.leaves(); screen.appears()
        assertNull(screen.said("/"))
    }

    /** Whoever has gone on, or closed what was asked, stays where they are; why it failed is told there. */
    @Test fun `it leads nowhere once somebody has gone on`() = runBlocking {
        suspend fun led(button: ExtUI.Button, press: ExtensionPress, inView: Boolean = true, asking: Boolean = false): Pair<Boolean, List<String>> {
            val screen = screen(answering(press))
            val toasts = Toasts(CoroutineScope(Dispatchers.Unconfined))
            val place = Toasts.Place().also(toasts::show)
            var went = false
            if (inView) screen.appears()
            if (asking) screen.asking = button
            screen.run(button, toasts) { went = true }
            return went to toasts.notes(place, page = true).map { it.text }
        }
        val done = press("done", open = "error.e1")
        val failed = press("failed", "No such zone")
        assertTrue(led(plain, done).first)
        assertFalse(led(plain, done, inView = false).first)
        assertTrue(led(asks, done, asking = true).first)
        assertFalse(led(asks, done).first)
        // A name that is none of a page leads nowhere.
        assertFalse(led(plain, press("done", open = "../../me")).first)
        assertEquals(emptyList<String>(), led(plain, failed).second)
        assertEquals(listOf("Errors: No such zone"), led(plain, failed, inView = false).second)
        // What it says when it is done is told there as well, with whose words they are.
        assertEquals(listOf("Sent"), led(plain, press("done", "Sent")).second)
        assertEquals(listOf("Errors: Sent"), led(plain, press("done", "Sent"), inView = false).second)
    }

    /** The bar of a phone marks the pages under the first one. One that is being removed says it itself, on every page. */
    @Test fun `the bar knows which were not reviewed`() {
        val route = Route()
        fun names(name: String, more: String = "") = route.names(InstalledExtension.of(JSONValue.parse("""{"id":"$errors","name":"$name"$more}"""))!!)
        names("Bare")
        assertTrue(errors in route.unreviewed && route.names[errors] == "Bare")
        names("Bare", ""","state":"leaving"""")
        assertFalse(errors in route.unreviewed)
        names("Bare")
        names("Read", ""","standing":{"reviewed":true,"from":"github.com/a/b"}""")
        assertFalse(errors in route.unreviewed)
    }
}
