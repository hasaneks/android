package build.servera.core.terminal

import build.servera.core.APIClient
import build.servera.core.Demo
import build.servera.core.JSONValue
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.util.Base64
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** What a terminal says to the installation, and what it makes of the answers. */
class TerminalTest {
    private val server = MockWebServer()
    private val service = UUID.randomUUID()
    private val environment = UUID.randomUUID()
    private val states = LinkedBlockingQueue<TermState>()
    private val printed = LinkedBlockingQueue<String>()
    private val heard = LinkedBlockingQueue<String>()
    private lateinit var far: WebSocket
    @Before fun start() = server.start()
    @After fun stop() = server.close()

    private fun <T> LinkedBlockingQueue<T>.next(): T? = poll(5, TimeUnit.SECONDS)

    private fun connect(mode: TermMode = TermMode.Shell, host: String = server.url("/").toString()) =
        TermConnection(APIClient(host, "srv_test"), service, environment, mode, 1, { printed += it.decodeToString() }, { states += it }).apply { start(80, 24) }

    private fun accepts() = server.enqueue(MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) { far = webSocket }
        override fun onMessage(webSocket: WebSocket, text: String) { heard += text }
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { heard += "closed $code"; webSocket.close(1000, null) }
    }).build())

    private fun says(json: String) = far.send(json)
    private fun b64(text: String) = Base64.getEncoder().encodeToString(text.toByteArray())

    @Test fun aSessionFromItsStartToItsEnd() {
        accepts()
        val connection = connect()
        assertEquals(TermState.Connecting, states.next())
        assertEquals(TermState.Open, states.next())
        val asked = server.takeRequest()
        assertEquals("/api/v1/services/$service/exec?cols=80&environment=$environment&mode=shell&replica=1&rows=24&tty=1", asked.target)
        assertEquals("Bearer srv_test", asked.headers["Authorization"])
        assertEquals("""{"type":"resize","cols":80,"rows":24}""", heard.next())
        connection.send("ls\r".toByteArray())
        assertEquals(JSONValue.parse("""{"type":"stdin","data":"${b64("ls\r")}"}"""), JSONValue.parse(heard.next()!!))
        connection.resize(80, 24)
        connection.resize(100, 30)
        assertEquals("""{"type":"resize","cols":100,"rows":30}""", heard.next())
        says("""{"type":"stdout","data":"${b64("a b")}"}""")
        says("""{"type":"news","more":1}""")
        says("""{"type":"stderr","data":"${b64("é")}"}""")
        assertEquals(listOf("a b", "é"), listOf(printed.next(), printed.next()))
        says("""{"type":"exit","code":3}""")
        assertEquals(TermState.Over(TermEnd.Exit(3)), states.next())
        assertNull(states.poll(100, TimeUnit.MILLISECONDS))
    }

    @Test fun closingEndsItsInputFirst() {
        accepts()
        val connection = connect(TermMode.Db)
        states.next(); states.next(); heard.next()
        connection.close()
        assertEquals("""{"type":"eof"}""", heard.next())
        assertEquals("closed 1000", heard.next())
        // Whoever closed it needs not be told.
        assertNull(states.poll(200, TimeUnit.MILLISECONDS))
    }

    /** A shell that is not there ends before anything was typed; one a person ended with such a code was there. */
    @Test fun anImageWithoutAShell() {
        for (typed in listOf(false, true)) {
            accepts()
            val connection = connect()
            states.next(); states.next(); heard.next()
            if (typed) { connection.send(byteArrayOf(13)); heard.next() }
            says("""{"type":"exit","code":127}""")
            assertEquals(TermState.Over(if (typed) TermEnd.Exit(127) else TermEnd.NoShell), states.next())
        }
    }

    @Test fun aBrokenConnectionIsLost() {
        accepts()
        connect()
        states.next(); states.next(); heard.next()
        server.close()
        assertEquals(TermState.Over(TermEnd.Lost), states.next())
    }

    @Test fun whatIsRefusedSaysWhy() {
        fun over(code: Int, body: String): TermEnd {
            server.enqueue(MockResponse(code = code, body = body))
            connect()
            states.next()
            return (states.next() as TermState.Over).end
        }
        assertEquals(TermEnd.Refused("this needs an admin"), over(403, """{"error":"this needs an admin"}"""))
        assertEquals(TermEnd.Failed("the service has no running deployment"), over(409, """{"error":"the service has no running deployment"}"""))
        assertEquals(TermEnd.Failed("A proxy in front of Servera does not let WebSockets through"), over(426, "Upgrade Required"))
        assertEquals(TermEnd.Failed("Servera did not answer"), over(502, "<html>"))
    }

    @Test fun whyItIsOver() {
        fun line(end: TermEnd, running: Boolean = true, replaced: Boolean = false) = end.line("api", running, replaced)
        assertEquals("This image has no shell", line(TermEnd.NoShell, running = false))
        assertEquals("This needs an admin", line(TermEnd.Refused("this needs an admin")))
        assertEquals("api is not running any more", line(TermEnd.Lost, running = false))
        assertEquals("A newer deployment took its place", line(TermEnd.Exit(0), replaced = true))
        assertEquals("The session ended", line(TermEnd.Exit(0)))
        assertEquals("The session ended with exit code 2", line(TermEnd.Exit(2)))
        assertEquals("The connection was lost", line(TermEnd.Lost))
    }

    @Test fun theDemoHasAShell() {
        val connection = connect(host = "https://${Demo.HOST}")
        assertEquals(TermState.Open, states.next())
        assertEquals("/app # ", printed.next())
        connection.send("pwx\u007fd\r".toByteArray())
        assertEquals("pwx\b \bd\r\n/app\r\n/app # ", (1..6).joinToString("") { printed.next()!! })
        connection.send("exit\r".toByteArray())
        assertEquals(TermState.Over(TermEnd.Exit(0)), states.next())
    }
}
