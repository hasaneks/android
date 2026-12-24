package build.servera.app

import build.servera.design.breaking
import org.junit.Assert.assertEquals
import org.junit.Test

/** Where a long address may go on in the next line: a zero-width space stands there. */
class HostNameTest {
    private fun parts(name: String) = name.breaking.split("\u200B")

    @Test fun `breaks before what joins its parts, and after a hyphen`() {
        assertEquals(listOf("my-", "shop", ".up", ".acme", ".example"), parts("my-shop.up.acme.example"))
        assertEquals(listOf("api", ".servera", ".internal", ":3000"), parts("api.servera.internal:3000"))
        assertEquals(listOf("STRIPE_", "KEY is empty"), parts("STRIPE_KEY is empty"))
    }

    @Test fun `leaves alone what is no place to break`() {
        assertEquals(listOf("https://acme", ".example"), parts("https://acme.example"))
        assertEquals(listOf("*", ".acme", ".example"), parts("*.acme.example"))
        assertEquals(listOf("The last one failed. Try again."), parts("The last one failed. Try again."))
        assertEquals(listOf(""), parts(""))
    }
}
