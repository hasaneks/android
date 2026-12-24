package build.servera.core.backups

import build.servera.core.APIClient
import build.servera.core.APIError
import build.servera.core.Http
import kotlinx.coroutines.delay
import okhttp3.OkHttpClient
import okhttp3.RequestBody
import okio.BufferedSink
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.UnknownHostException
import java.time.Instant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Data being brought back, followed by the server's word from the press to its end. No request stays open
 * meanwhile, and none is sent again: data would be put back a second time, over what was written since. The
 * same steps as the dashboard's (web/src/features/backups/restoring.ts).
 */
object Restoring {
    /** Its answer was lost, and the installation is from before it could say whether it runs. */
    class Unsure : Exception()

    /**
     * How often one asks, three seconds apart, whether a restore began whose answer was cut off. It is no
     * span of time: a phone in a pocket asks nothing.
     */
    private const val PATIENCE = 40

    /** The answer did not come through; what was asked for may go on all the same. */
    fun isCut(error: Throwable): Boolean = when (error) {
        is APIError -> error.status == 0 || error.status >= 500
        // These did not reach the server at all.
        is ConnectException, is UnknownHostException, is NoRouteToHostException -> false
        else -> error is IOException
    }

    private fun noAnswer(error: Throwable) = isCut(error) || error is IOException && error !is APIError

    /** The network library sends a request again by itself when its connection breaks, but not a body that can be read only once. */
    private val single: OkHttpClient by lazy {
        Http.client.newBuilder().addInterceptor { chain ->
            val request = chain.request()
            val body = request.body ?: return@addInterceptor chain.proceed(request)
            chain.proceed(request.newBuilder().method(request.method, object : RequestBody() {
                override fun contentType() = body.contentType()
                override fun contentLength() = body.contentLength()
                override fun isOneShot() = true
                override fun writeTo(sink: BufferedSink) = body.writeTo(sink)
            }).build())
        }.build()
    }

    /** The same installation, for a request that must reach it once or not at all. */
    fun once(client: APIClient): APIClient = APIClient(client.server, client.token, single)

    /**
     * `begin` answers null when the server goes on with it, and what came of it when the server, an older one,
     * answered at its end. `before` is when the restore before this one started. `tells`: the server says what
     * it restores, so that no word of one means that none began.
     */
    suspend fun follow(
        begin: suspend () -> RecoveryState.Restore?, last: suspend () -> RecoveryState.Restore?, before: Instant?, tells: Boolean = false,
        pause: suspend (Duration) -> Unit = { delay(it) },
    ): RecoveryState.Restore {
        suspend fun ask(times: Int = Int.MAX_VALUE): RecoveryState.Restore? {
            var left = times
            while (true) {
                try {
                    return last()
                } catch (e: IOException) {
                    if (!noAnswer(e) || --left <= 0) throw e
                    pause(3.seconds)
                }
            }
        }
        try {
            begin()?.let { return it }
        } catch (lost: IOException) {
            if (!isCut(lost)) throw lost
            val now = try { ask(PATIENCE) } catch (e: IOException) { throw if (noAnswer(e)) lost else Unsure() }
            if (now == null) throw if (tells) lost else Unsure()
            if (now.startedAt == before) throw lost
        }
        while (true) {
            // It is held in memory: one that is not known any more ended with the Servera that did it.
            val now = ask()?.takeIf { it.startedAt != before }
                ?: throw APIError(409, "Servera restarted while the data was being restored: restore it again")
            if (!now.error.isNullOrEmpty()) throw APIError(409, now.error)
            if (now.finishedAt != null) return now
            pause(2.seconds)
        }
    }
}
