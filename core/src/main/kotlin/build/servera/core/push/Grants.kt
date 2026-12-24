package build.servera.core.push

import build.servera.core.APIClient
import build.servera.core.Http
import build.servera.core.APIError
import build.servera.core.JSONValue
import build.servera.core.await
import kotlinx.serialization.Serializable
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * The relay's grants (servera-build/push, ADR 0077): one for each installation that may notify this phone.
 * `address` is what the phone's push service gave it, as the relay takes it (docs/push.md).
 */
class Grants(relay: String, private val http: OkHttpClient = Http.client) {
    private val url = "${relay.trimEnd('/')}/v1/grants"

    suspend fun create(address: Map<String, String>): String {
        val answer = http.newCall(Request.Builder().url(url).post(body(address)).build()).await()
        val said = runCatching { JSONValue.parse(answer.text) }.getOrNull()
        return said?.get("grant")?.string?.takeIf { answer.status == 201 } ?: throw APIError(answer.status, said?.get("error")?.string ?: "The notification relay did not answer.")
    }

    /** False when the relay forgot the grant: it is replaced then. */
    suspend fun update(grant: String, address: Map<String, String>): Boolean = http.newCall(asked(grant).put(body(address)).build()).await().status != 410

    suspend fun drop(grant: String) { http.newCall(asked(grant).delete().build()).await() }

    private fun asked(grant: String) = Request.Builder().url(url).header("Authorization", "Bearer $grant")
    private fun body(address: Map<String, String>) = JSONValue.Obj(address.mapValues { JSONValue.Str(it.value) }).element().toString().toRequestBody("application/json".toMediaType())
}

/** Tells an installation where to send this phone's notifications, what it may send, and the key to seal them to. */
suspend fun APIClient.notifyPhone(relay: String, grant: String, publicKey: String, events: List<String>?): PhoneNotifications {
    // `answers`: this app can answer an agent's question (ADR 0108).
    val body = PhoneRequest(relay, grant, publicKey, events, answers = true)
    return try { call("PUT", "/devices/current/notifications", body) } catch (e: APIError) {
        // An installation from before agents asked refuses a field it does not know.
        if (!isFromBefore(e)) throw e
        call("PUT", "/devices/current/notifications", body.copy(answers = null))
    }
}

internal fun isFromBefore(error: APIError) = error.status in setOf(400, 422) && error.message.contains("unknown field \"answers\"", ignoreCase = true)

@Serializable
private data class PhoneRequest(val relayUrl: String, val grant: String, val publicKey: String, val events: List<String>?, val answers: Boolean?)
