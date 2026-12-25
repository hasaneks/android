package build.servera.core.settings

import build.servera.core.APIClient
import build.servera.core.APIError
import build.servera.core.JSONValue
import build.servera.core.Json
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NewEmailTest {
    @Test fun asksExactlyThis() = MockWebServer().use { server ->
        server.start()
        val client = APIClient(server.url("/").toString(), "t")
        listOf("""{"codeSent":true}""", "", """{"codeSent":false}""").forEach { server.enqueue(MockResponse.Builder().body(it).build()) }
        runBlocking {
            assertTrue(client.changeEmail("new@acme.example", Identity("example password", " 123456 ")).codeSent)
            client.confirmEmail(" ABCD-1234 ")
            assertFalse(client.changeEmail("new@acme.example", Identity("example password")).codeSent)
        }
        val sent = List(3) { server.takeRequest() }
        assertEquals(listOf("POST /api/v1/me/email", "POST /api/v1/me/email/confirm", "POST /api/v1/me/email"), sent.map { "${it.method} ${it.target}" })
        assertEquals(JSONValue.parse("""{"email":"new@acme.example","password":"example password","code":"123456"}"""), JSONValue.parse(sent[0].body!!.utf8()))
        assertEquals(JSONValue.parse("""{"code":"ABCD-1234"}"""), JSONValue.parse(sent[1].body!!.utf8()))
    }

    /** Where a refusal is said: at the address, or under the form. */
    @Test fun saysItWhereItIsWrong() {
        fun of(said: String) = APIError(422, said).ofNewAddress
        assertTrue(of("this address is used by someone else"))
        assertFalse(of("the password is not right"))
        assertFalse(of("the email server's address does not answer"))
    }

    /** An older installation does not say whether it can change, and gets no row. */
    @Test fun knowsWhetherItCanChange() {
        fun read(more: String) = Json.api.decodeFromString<AccountSecurity>("""{"twoStep": false$more}""").emailFixed
        assertNull(read(""))
        assertEquals("", read(""", "emailFixed": "" """))
        assertEquals("Your identity provider sets it.", read(""", "emailFixed": "Your identity provider sets it.""""))
    }

    @Test fun keepsThePasswordOutOfWords() = assertEquals("NewEmail", NewEmail("a@b.example", "example password", "1").toString())
}
