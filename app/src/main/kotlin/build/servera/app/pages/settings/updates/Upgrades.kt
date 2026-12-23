package build.servera.app.pages.settings.updates

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import build.servera.core.APIClient
import build.servera.core.Unread
import build.servera.core.attempt
import build.servera.core.said
import build.servera.core.settings.RunningVersion
import build.servera.core.settings.UpgradeState
import build.servera.core.settings.Version
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant

/**
 * The version and the upgrade, watched through Servera's own restart (ADR 0070): while it is away the same
 * questions are asked until the new version answers.
 */
@Stable
class Upgrades(private val client: APIClient) {
    var version by mutableStateOf<RunningVersion?>(null)
        private set
    /** How it upgrades. */
    var upgrade by mutableStateOf<UpgradeState?>(null)
        private set
    var failure by mutableStateOf<String?>(null)
        private set
    /** Servera does not answer: it restarts on the new version. */
    var away by mutableStateOf(false)
        private set
    /** There is an upgrade to greet: decided when none is under way any more, before it counts as seen. */
    var greets by mutableStateOf(false)
        private set
    /** Said while it goes on, when it was asked for or nothing is known yet. */
    var checking by mutableStateOf(false)
        private set
    /** Why Servera did not answer the last check. */
    var unanswered by mutableStateOf<String?>(null)
        private set

    private var decided = false
    private var checked = false
    private var misses = 0
    private val underWay: Boolean get() = upgrade?.underWay == true

    /** `changed`: the rest of the app hears of the new version. */
    suspend fun watch(changed: suspend () -> Unit) {
        while (true) {
            read()
            follow(changed)
            delay(if (underWay) 2000 else 60_000)
        }
    }

    suspend fun read() {
        try {
            val (v, u) = coroutineScope {
                val v = async { client.get<RunningVersion>("/system/version") }
                val u = async { client.get<UpgradeState>("/system/upgrade") }
                v.await() to u.await()
            }
            version = v
            upgrade = u
            away = false
            failure = null
            misses = 0
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            misses += 1
            if (underWay) { if (misses > 1) away = true } else if (version == null) failure = Unread.why(e)
        }
    }

    private suspend fun follow(changed: suspend () -> Unit) {
        val v = version ?: return
        val u = upgrade ?: return
        if (misses > 0) return
        if (underWay) { decided = false; return }
        if (!decided) {
            decided = true
            greets = v.justUpgraded(u)
            if (!v.updateAvailable && v.upgradedAt != null && !Version.same(v.notice?.seen, v.current)) {
                attempt { client.call<RunningVersion, Map<String, String>>("POST", "/system/version/notice", body = mapOf("seen" to v.current)) }?.let { version = it }
            }
            if (greets) changed()
        }
        if (!checked && v.checkEnabled && Version.isRelease(v.current) && v.checkedAt?.let { it < Instant.now().minusSeconds(FRESH) } != false) {
            checked = true
            attempt { check(byHand = false) }
        }
    }

    /** Looks for a newer release now. */
    suspend fun check(byHand: Boolean = true) {
        checking = byHand || version?.checkedAt == null
        try {
            var now: RunningVersion? = null
            coroutineScope {
                // Long enough to be seen when the answer comes at once.
                launch { delay(600) }
                now = client.act("POST", "/system/version/check")
            }
            val other = now?.latest?.version != version?.latest?.version
            version = now
            unanswered = null
            // Whether Servera can go to a release is asked again once the release is known.
            if (other) read()
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            unanswered = e.said
            if (byHand) throw e
        } finally { checking = false }
    }

    /** A check older than this many seconds is made again when the page opens. */
    private companion object { const val FRESH = 10L * 60 }
}
