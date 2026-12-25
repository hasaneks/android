package build.servera.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import okio.Source
import okio.Timeout
import okio.buffer
import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.Collections
import java.util.TreeSet
import java.util.UUID

/**
 * The demo: an installation that is not there (docs/demo.md in servera-build/ios). Its address answers
 * from answers recorded on a real installation, bundled with the app, so every screen shows what it would
 * show; anything that would change something says it is a demo. It needs no network, account or server.
 */
object Demo {
    const val HOST = "demo.servera.build"
    const val SERVER = "https://$HOST"
    val installationID: UUID = UUID.fromString("00000000-0000-4000-8000-000000000de0")
    const val REFUSAL = "This is a demo: nothing in it changes. Connect your own installation to deploy."

    val installation: Installation
        get() = Installation(
            id = installationID, server = SERVER, deviceID = UUID.fromString("00000000-0000-4000-8000-000000000de1"),
            userName = "Alex Morgan", userEmail = "alex@acme.example", version = DemoAnswers.version,
        )
}

val Installation.isDemo: Boolean get() = id == Demo.installationID

/**
 * The recorded answers, keyed as the recorder keyed them: method, path, and the query sorted. Ids match in
 * capitals or not, as they do on a real installation.
 */
object DemoAnswers {
    @Serializable
    data class Recorded(val status: Int, val contentType: String, val body: String? = null, val base64: String? = null, val stream: Boolean? = null)

    @Serializable
    private data class File(val recordedAt: Time, val answers: Map<String, Recorded>)

    @Serializable
    private data class Written(val recordedAt: Time, val answers: Map<String, JsonElement>)

    private fun text(name: String) = DemoAnswers::class.java.getResourceAsStream("/$name")!!.use { it.readBytes().decodeToString() }
    private val file: File by lazy { Json.api.decodeFromString(File.serializer(), text("demo.json")) }
    private val answers: Map<String, Recorded> by lazy { file.answers.mapKeys { it.key.lowercase() } + written() }

    /** What no installation could be recorded with: its extension, written by hand by path. Its times are put beside those of the recording. */
    private fun written(): Map<String, Recorded> {
        val file = Json.api.decodeFromString(Written.serializer(), text("demo-extensions.json"))
        val apart = Duration.between(file.recordedAt, this.file.recordedAt)
        return file.answers.entries.associate { (path, body) -> "get /api/v1$path?".lowercase() to Recorded(200, "application/json", moved(body.toString(), apart)) }
    }

    /** Each path's answers with their query, for one the recording did not see (another time range). */
    private val byPath: Map<String, List<Pair<Set<String>, Recorded>>> by lazy {
        answers.entries.sortedBy { it.key }.filter { it.value.status == 200 }.groupBy({ it.key.substringBefore('?') }) {
            it.key.substringAfter('?', "").split("&").toSet() to it.value
        }
    }

    /** How far the recording is in the past: every time in an answer moves forward by it. */
    private val shift: Duration by lazy { Duration.between(file.recordedAt, Instant.now()) }

    val version: String by lazy {
        answers["get /api/v1/system/version?"]?.body?.let { JSONValue.parse(it)["version"].string }.orEmpty()
    }

    /** What pages asked for and the recording does not hold: for the test that walks through all of them. */
    private val missed = Collections.synchronizedSet(TreeSet<String>())
    val missing: List<String> get() = synchronized(missed) { missed.toList() }

    fun answer(request: Request): Recorded? {
        val url = request.url
        val query = (0 until url.querySize).map { url.queryParameterName(it) to url.queryParameterValue(it).orEmpty() }
            .sortedBy { it.first }.map { "${it.first}=${it.second}".lowercase() }
        val path = "${request.method} ${url.encodedPath}".lowercase()
        val key = "$path?${query.joinToString("&")}"
        var answer = answers[key] ?: closest(path, query.toSet())
        if ("/projects/" in path && path.endsWith("/logs")) answer = answer?.let { lines(it, query) }
        if (answer == null) missed += key
        return answer
    }

    /**
     * A project's logs as they are asked for: the lines of some services or with some words, and none before
     * or after what was recorded.
     */
    private fun lines(answer: Recorded, query: List<String>): Recorded {
        val page = answer.body?.let { kotlinx.serialization.json.Json.parseToJsonElement(it) as? JsonObject } ?: return answer
        var entries: List<JsonObject> = (page["entries"] as? JsonArray)?.jsonArray?.map { it.jsonObject } ?: return answer
        fun JsonObject.text(name: String) = (this[name] as? JsonPrimitive)?.jsonPrimitive?.contentOrNull.orEmpty()
        query.firstOrNull { it.startsWith("services=") }?.drop(9)?.split(",")?.let { services ->
            entries = entries.filter { it.text("serviceId").lowercase() in services }
        }
        for (word in query.firstOrNull { it.startsWith("q=") }?.drop(2)?.split(" ")?.filter { it.isNotEmpty() }.orEmpty()) {
            entries = entries.filter {
                if (word.startsWith("@level:")) it.text("level") == word.drop(7) else word in it.text("message").lowercase()
            }
        }
        val out = LinkedHashMap(page)
        if (query.any { it.startsWith("after=") || it.startsWith("before=") }) {
            entries = emptyList()
            out["hasMore"] = JsonPrimitive(false)
        }
        out["entries"] = JsonArray(entries)
        return Recorded(answer.status, answer.contentType, JsonObject(out).toString())
    }

    /** The path's answer that differs least from what is asked, such as another time range. */
    private fun closest(path: String, query: Set<String>): Recorded? =
        byPath[path]?.minByOrNull { (it.first - query).size + (query - it.first).size }?.second

    private val stamp = Regex("""\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d+)?(Z|[+-]\d{2}:\d{2})""")
    private val plain = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'").withZone(ZoneOffset.UTC)
    private val fraction = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC)

    /**
     * The answer's text with every time in it moved to now: a deploy recorded "2 minutes ago" stays two
     * minutes ago, and a chart of the last hour has its points.
     */
    fun shifted(text: String): String {
        if (shift.seconds <= 60) return text
        return moved(text, shift)
    }

    private fun moved(text: String, by: Duration): String = stamp.replace(text) { m ->
        try {
            (if (m.groupValues[1].isEmpty()) plain else fraction).format(OffsetDateTime.parse(m.value).toInstant() + by)
        } catch (_: java.time.DateTimeException) { m.value }
    }
}

/** Serves the demo's address from the recorded answers. */
object DemoInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (request.url.host != Demo.HOST) return chain.proceed(request)
        if (request.method != "GET" && request.method != "HEAD") return respond(request, 403, "application/json", """{"error":"${Demo.REFUSAL}"}""".toByteArray())
        val answer = DemoAnswers.answer(request) ?: return respond(request, 404, "application/json", """{"error":"not in the demo"}""".toByteArray())
        val bytes = answer.body?.let { DemoAnswers.shifted(it).toByteArray() } ?: answer.base64?.let { Base64.getDecoder().decode(it) } ?: ByteArray(0)
        // A stream (live logs) plays what was recorded and stays open, as a quiet one would.
        if (answer.stream == true) return build(request, answer.status, open(chain, bytes, answer.contentType))
        return respond(request, answer.status, answer.contentType, bytes)
    }

    private fun respond(request: Request, status: Int, type: String, bytes: ByteArray) =
        build(request, status, Buffer().write(bytes).asResponseBody(type.toMediaTypeOrNull(), bytes.size.toLong()))

    private fun build(request: Request, status: Int, body: ResponseBody) =
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status).message("").body(body).build()

    private fun open(chain: Interceptor.Chain, bytes: ByteArray, type: String): ResponseBody {
        val recorded = Buffer().write(bytes)
        return object : Source {
            @Volatile private var closed = false
            override fun read(sink: Buffer, byteCount: Long): Long {
                if (!recorded.exhausted()) return recorded.read(sink, byteCount)
                while (!closed && !chain.call().isCanceled()) Thread.sleep(200)
                throw IOException("closed")
            }
            override fun timeout() = Timeout.NONE
            override fun close() { closed = true }
        }.buffer().asResponseBody(type.toMediaTypeOrNull(), -1)
    }
}
