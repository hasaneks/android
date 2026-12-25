package build.servera.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.serializer
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dispatcher
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okio.BufferedSink
import okio.source
import java.io.File
import java.io.IOException
import java.time.Instant
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** A failed request, in the installation's own words when it gave any. */
data class APIError(val status: Int, val said: String?, val code: String? = null, val body: String? = null) : IOException() {
    /** The device token was revoked (unpaired from the dashboard) or has expired. */
    val signedOut: Boolean get() = status == 401

    override val message: String
        get() = said?.takeIf { it.isNotEmpty() }?.replaceFirstChar { it.uppercase() }
            ?: if (status == 0) "The server could not be reached." else "The server answered $status."

    companion object { const val APART = "This app and the installation are too far apart in version. Update the older one." }
}

/** What went wrong, as a page says it. */
val Throwable.words: String
    get() = when (this) {
        is APIError -> message
        is IOException -> "The server could not be reached."
        else -> message ?: "Something went wrong."
    }

@Serializable
internal data class ErrorBody(val error: String? = null, val code: String? = null)

/** An answer as it came. */
class Answer(val status: Int, val headers: Headers, val bytes: ByteArray) {
    val text: String get() = bytes.decodeToString()
}

/** A question that got no answer, told to whoever watches whether anybody answers. */
object Silence {
    /** Only what stands in front of Servera says these. */
    val statuses = setOf(502, 503, 504)
    private val heard = MutableSharedFlow<Pair<String, Instant>>(extraBufferCapacity = 32, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    fun heard(server: String) { heard.tryEmit(server to Instant.now()) }

    /** When each of this server's questions stayed without an answer. */
    fun times(server: String): Flow<Instant> = heard.filter { it.first == server }.map { it.second }
}

/** The app's one HTTP client; the demo's address is answered inside it. */
object Http {
    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            // Streams stay open: with the usual five to a host they would hold up everything else.
            .dispatcher(Dispatcher().apply { maxRequests = 64; maxRequestsPerHost = 32 })
            .addInterceptor(DemoInterceptor)
            .build()
    }

    /** The server sends a keep-alive every 15 seconds; two missed mean the connection is gone. */
    val streams: OkHttpClient by lazy { client.newBuilder().readTimeout(35, TimeUnit.SECONDS).build() }

    /** The databases are backed up once more before anything is deleted, and only then comes the answer. */
    val patient: OkHttpClient by lazy { client.newBuilder().readTimeout(3, TimeUnit.HOURS).build() }

    /** An upload's answer waits until everything has been read. */
    val uploads: OkHttpClient by lazy {
        client.newBuilder().readTimeout(600, TimeUnit.SECONDS).writeTimeout(600, TimeUnit.SECONDS).build()
    }
}

private const val EITHER = "Say which it is: body = … for what is sent, act() or post() for a query."

/**
 * Servera's API (`/api/v1`), as one installation answers it. The contract is the OpenAPI document each
 * release publishes; this client reads only what the app shows.
 */
class APIClient(val server: String, val token: String?, private val http: OkHttpClient = Http.client) {
    /** The same installation, for a question whose answer may take hours. */
    val patient: APIClient get() = APIClient(server, token, Http.patient)

    suspend inline fun <reified T> get(path: String, query: Map<String, String> = emptyMap()): T =
        decode(serializer<T>(), ask("GET", path, query))

    /** A call with no body whose answer is read: an action that returns what it made. */
    suspend inline fun <reified T> act(method: String, path: String, query: Map<String, String> = emptyMap()): T =
        decode(serializer<T>(), ask(method, path, query))

    // A map of strings could be meant as either. Taken for the query, it would write a password into the address,
    // where every log on the way keeps it: so nobody may leave it open.
    @Deprecated(EITHER, level = DeprecationLevel.ERROR)
    @Suppress("unused", "UNUSED_PARAMETER")
    suspend fun <T> call(method: String, path: String, either: Map<String, String>): T = error(EITHER)

    @Deprecated(EITHER, level = DeprecationLevel.ERROR)
    @Suppress("unused", "UNUSED_PARAMETER")
    suspend fun send(method: String, path: String, either: Map<String, String>): Unit = error(EITHER)

    /** Any call with a JSON body and a JSON answer. */
    suspend inline fun <reified T, reified B> call(method: String, path: String, body: B, query: Map<String, String> = emptyMap()): T =
        decode(serializer<T>(), ask(method, path, query, Json.api.encodeToString(serializer<B>(), body)))

    /** Any call with a JSON body whose answer the caller does not need. */
    suspend inline fun <reified B> send(method: String, path: String, body: B, query: Map<String, String> = emptyMap()) {
        ask(method, path, query, Json.api.encodeToString(serializer<B>(), body))
    }

    /** A call with no body whose answer the caller does not need (a DELETE, an action). */
    suspend fun send(method: String, path: String) { ask(method, path) }

    /** An action: what it is about is in its address. `query` is never a place for what someone typed. */
    suspend fun post(path: String, query: Map<String, String> = emptyMap()) { ask("POST", path, query) }
    suspend fun put(path: String) = send("PUT", path)
    suspend fun delete(path: String, query: Map<String, String> = emptyMap()) { ask("DELETE", path, query) }

    /** The answer as it came, for a page that reads it itself. */
    suspend fun raw(path: String, query: Map<String, String> = emptyMap()): Answer = ask("GET", path, query)

    /** Whether the installation has this page, whoever asks: null when nothing says so. Asked with GET, also of one that only takes a POST. */
    suspend fun knows(path: String): Boolean? = try { raw(path); true } catch (e: APIError) { when (e.status) { 405 -> true; 404 -> false; else -> null } } catch (_: IOException) { null }

    fun <T> decode(serializer: KSerializer<T>, answer: Answer): T {
        val text = answer.text.ifBlank { "{}" }
        try {
            return Json.api.decodeFromString(serializer, text)
        } catch (_: SerializationException) {
        } catch (_: IllegalArgumentException) {
        }
        throw APIError(answer.status, APIError.APART)
    }

    fun url(path: String, query: Map<String, String> = emptyMap()): HttpUrl {
        val url = (server.trimEnd('/') + "/api/v1" + path).toHttpUrl().newBuilder()
        for ((name, value) in query.toSortedMap()) url.addQueryParameter(name, value)
        return url.build()
    }

    fun request(url: HttpUrl): Request.Builder = Request.Builder().url(url).apply {
        header("Accept", "application/json")
        token?.let { header("Authorization", "Bearer $it") }
    }

    /** Asks, and gives the answer as it came; a refusal is thrown in the installation's own words. */
    suspend fun ask(method: String, path: String, query: Map<String, String> = emptyMap(), body: String? = null, headers: Map<String, String> = emptyMap()): Answer {
        val url = url(path, query)
        val request = request(url)
        for ((name, value) in headers) request.header(name, value)
        val needsBody = method == "POST" || method == "PUT" || method == "PATCH"
        val sent = if (body != null) Once(body.toByteArray(), JSON) else if (needsBody) Once(ByteArray(0), null) else null
        val made = request.method(method, sent).build()
        if (method == "GET") return answer(made)
        val what = listOf(method, url.toString(), token.orEmpty(), headers.toSortedMap().toString(), body.orEmpty())
        return press.send(what) { answer(made) }
    }

    /** A body that goes out once: when a connection breaks after it, the client would send it again by itself, and the change may have been made already. */
    private class Once(private val bytes: ByteArray, private val type: MediaType?) : RequestBody() {
        override fun contentType() = type
        override fun contentLength() = bytes.size.toLong()
        override fun isOneShot() = true
        override fun writeTo(sink: BufferedSink) { sink.write(bytes) }
    }

    private suspend fun answer(request: Request): Answer = coroutineScope {
        // A question is answered at once; the system waits a minute before it calls that a silence.
        // One that says how long it may be held is not.
        val late = if (request.method == "GET" && request.url.queryParameter("wait") == null) launch { delay(10_000); Silence.heard(server) } else null
        try {
            val answer = try {
                http.newCall(request).await()
            } catch (e: IOException) {
                currentCoroutineContext().ensureActive()
                Silence.heard(server)
                throw e
            }
            if (answer.status in Silence.statuses) Silence.heard(server)
            if (answer.status !in 200..299) throw refusal(answer)
            answer
        } finally {
            late?.cancel()
        }
    }

    private fun refusal(answer: Answer): APIError {
        val body = try { Json.api.decodeFromString(ErrorBody.serializer(), answer.text) } catch (_: Exception) { null }
        return APIError(answer.status, body?.error, body?.code, answer.text)
    }

    /**
     * Changes a service's settings. They are stored whole, so a change is made to what they are at that
     * moment: when somebody else saves in between, the server refuses (412), and the same change is made
     * to what is there then. An installation from before it named their state takes the save as it comes.
     */
    suspend fun changeConfig(service: UUID, query: Map<String, String>, change: (JSONValue) -> JSONValue): JSONValue {
        val path = "/services/$service/config"
        while (true) {
            val now = ask("GET", path, query)
            val config = change(JSONValue.parse(now.text))
            try {
                val state = now.headers[SETTINGS]
                val saved = ask("PUT", path, query, Json.api.encodeToString(JSONValueSerializer, config), state?.let { mapOf(SETTINGS to it) } ?: emptyMap())
                return JSONValue.parse(saved.text)
            } catch (e: APIError) {
                if (e.status != 412) throw e
                currentCoroutineContext().ensureActive()
            }
        }
    }

    /** The bytes at an address the installation gave, such as a project's logo. The token goes only to the installation itself. */
    suspend fun data(address: String): ByteArray {
        val base = server.toHttpUrl()
        val url = base.resolve(address) ?: throw APIError(0, null)
        val request = Request.Builder().url(url)
        if (token != null && url.host == base.host && url.port == base.port && url.scheme == base.scheme) request.header("Authorization", "Bearer $token")
        val answer = http.newCall(request.build()).await()
        if (answer.status !in 200..299) throw APIError(answer.status, null)
        return answer.bytes
    }

    /** Raw bytes up (a logo): the body as given, with its type. */
    suspend fun upload(method: String, path: String, data: ByteArray, type: String) {
        val answer = http.newCall(request(url(path)).method(method, Once(data, type.toMediaType())).build()).await()
        if (answer.status !in 200..299) throw refusal(answer)
    }

    /** A file up, as large as it is, and the answer; `sent` hears how much of it is there, from 0 to 1. */
    suspend fun upload(path: String, query: Map<String, String>, file: File, type: String, headers: Map<String, String> = emptyMap(), sent: (Double) -> Unit): Answer {
        val body = object : RequestBody() {
            override fun contentType(): MediaType = type.toMediaType()
            override fun contentLength() = file.length()
            override fun isOneShot() = true
            override fun writeTo(sink: BufferedSink) {
                val total = file.length().coerceAtLeast(1)
                var done = 0L
                file.source().use { source ->
                    while (true) {
                        val n = source.read(sink.buffer, 64 * 1024)
                        if (n == -1L) break
                        sink.emitCompleteSegments()
                        done += n
                        sent(done.toDouble() / total)
                    }
                }
            }
        }
        val request = request(url(path, query)).post(body)
        for ((name, value) in headers) request.header(name, value)
        val answer = Http.uploads.newCall(request.build()).await()
        if (answer.status !in 200..299) throw refusal(answer)
        return answer
    }

    /**
     * Follows a server-sent event stream (the log routes, the change stream): each message as it arrives,
     * until the server ends the stream or the collector leaves. `onOpen` hears when the server has accepted
     * the stream, before any message.
     */
    fun events(path: String, query: Map<String, String> = emptyMap(), onOpen: (() -> Unit)? = null): Flow<ServerEvent> = callbackFlow {
        val call = Http.streams.newCall(request(url(path, query)).header("Accept", "text/event-stream").build())
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { close(e) }
            override fun onResponse(call: Call, response: Response) {
                try {
                    response.use {
                        if (!it.isSuccessful) throw APIError(it.code, null)
                        onOpen?.invoke()
                        val source = it.body.source()
                        val parser = EventParser()
                        while (true) {
                            val event = parser.line(source.readUtf8Line() ?: break) ?: continue
                            if (trySendBlocking(event).isClosed) break
                        }
                    }
                    close()
                } catch (e: IOException) {
                    close(e)
                }
            }
        })
        awaitClose { call.cancel() }
    }

    companion object {
        /** Which state of a service's settings an answer has, and which one a save was made from. */
        const val SETTINGS = "X-Servera-Settings"
        private val JSON = "application/json".toMediaType()
        private val press = OnePress<Answer>()
    }
}

/** One message of a server-sent event stream: its event name and data. */
data class ServerEvent(val name: String, val data: String)

/** Lines of an event stream into its messages. */
internal class EventParser {
    private var name = "message"
    private val data = mutableListOf<String>()

    fun line(line: String): ServerEvent? {
        when {
            line.isEmpty() -> {
                val event = if (data.isEmpty()) null else ServerEvent(name, data.joinToString("\n"))
                name = "message"
                data.clear()
                return event
            }
            line.startsWith(":") -> {}
            line.startsWith("event:") -> name = line.substring(6).trim()
            line.startsWith("data:") -> data += line.substring(5).removePrefix(" ")
        }
        return null
    }
}

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
internal suspend fun Call.await(): Answer = suspendCancellableCoroutine { c ->
    c.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) { if (!c.isCancelled) c.resumeWithException(e) }
        override fun onResponse(call: Call, response: Response) {
            val answer = try {
                response.use { Answer(it.code, it.headers, it.body.bytes()) }
            } catch (e: IOException) {
                if (!c.isCancelled) c.resumeWithException(e)
                return
            }
            c.resume(answer)
        }
    })
}

/** Runs what asks, and gives null when it fails; a cancelled caller stays cancelled. */
suspend inline fun <T> attempt(block: () -> T): T? = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    null
}
