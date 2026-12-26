package build.servera.core.service

import build.servera.core.CanvasService
import build.servera.core.Deployment
import build.servera.core.Format
import build.servera.core.JSONValue
import build.servera.core.Json
import build.servera.core.ServicePlace
import build.servera.core.Tone
import build.servera.core.map.CardFace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.util.UUID

/** How a service and its deployments are told of: what failed and why, and what can be done. */
class ServiceTest {
    private fun deployment(status: String, detail: String = "", more: String = "", id: UUID = UUID.randomUUID()): Deployment =
        Json.api.decodeFromString("""{"id": "$id", "status": "$status", "statusDetail": ${JSONValue.Str(detail).prettyPrinted}, "createdAt": "2026-12-20T10:00:00Z"${if (more.isEmpty()) "" else ", $more"}}""")
    private fun service(json: String): CanvasService =
        Json.api.decodeFromString("""{"service": {"id": "${UUID.randomUUID()}", "name": "api", "kind": "app"}, $json}""")

    private class Case(val detail: String, val title: String, val row: String?, val fix: String?)

    /** Each of the server's sentences: its heading, what a row says, and where it is mended. */
    @Test fun reasons() = listOf(
        Case("deployment failed: the container could not start: exec: \"serve\": executable file not found in \$PATH", "The container could not start", null, null),
        Case("deployment failed: not healthy before timeout: port 9999 is not accepting connections; it last printed: Listening on :80", "Nothing answers on port 9999", null, "Change Port"),
        Case("deployment failed: not healthy before timeout: health check /up returned 500; it last printed: Ready", "It never passed its health check", "It never passed its health check. /up answered 500.", "Change Health Check"),
        Case("deployment failed: container exited with code 1; it last printed: Error: DATABASE_URL is not set", "It stopped while starting", "Error: DATABASE_URL is not set", "Edit Variables"),
        Case("deployment failed: out of memory", "It ran out of memory", "It ran out of memory", "Raise Memory"),
        Case("deployment failed: not healthy before timeout: port 8080 is not accepting connections; it listens on 9000; it last printed: Ready", "Nothing answers on port 8080", "Nothing answers on port 8080. It listens on 9000.", "Use Port 9000"),
        Case("deployment failed: container exited with code 127; it last printed: exec: \"/bin/sh\": stat /bin/sh: no such file or directory", "This image has no shell, so it cannot run a start command", null, "Change Start Command"),
        Case("pre-deploy command exited with code 127; it last printed: exec: \"sh\": executable file not found in \$PATH", "This image has no shell, so it cannot run a pre-deploy command", null, "Change Pre-Deploy Command"),
        Case("the server's disk is full. Make room on it, then deploy again", "The server's disk is full", "The server's disk is full. Make room on it, then deploy again.", "Servers"),
        Case("deployment failed: container exited with code 0; it last printed: done", "It finished at once", "It finished at once. Nothing in it keeps running.", "Set Start Command"),
    ).forEach { case ->
        val d = deployment("failed", case.detail)
        val problem = d.problem!!
        assertEquals(case.title, problem.title)
        assertEquals(case.fix, problem.fix?.label)
        if (case.row != null) assertEquals(case.row, d.reason) else assertTrue("what it printed says nothing of this: ${d.reason}", d.reason!!.startsWith(case.title))
    }

    /** What only an installation with several servers says; a card says the same as the heading. */
    @Test fun reasonsOfSeveralServers() = listOf(
        listOf("fsn1 needs an update before it can build for other servers: update Servera on it (Settings → Updates → Update Servers), then deploy again", "The build server needs an update first", null, "Updates"),
        listOf("fsn1 does not reach hel1: the firewall of hel1 has to let in UDP 51820", "fsn1 does not reach hel1", "The firewall of hel1 has to let in UDP 51820.", null),
        listOf("copy the image from fsn1: the server it runs on is offline", "The image could not be copied from fsn1", "The server it runs on is offline.", null),
        listOf("copy the image from fsn1: it was removed. Deploy again", "The image could not be copied from fsn1", "It was removed. Deploy again.", null),
        listOf("the disk of fsn1 is full. Make room on it, then deploy again", "The disk of fsn1 is full", "Make room on it, then deploy again.", "Servers"),
        listOf("fsn1: the server is offline", "fsn1 does not answer", null, null),
        listOf("fsn1: the agent restarted", "fsn1 does not answer", null, null),
        listOf("fsn1: agent disconnected", "fsn1 does not answer", null, null),
    ).forEach { (said, title, detail, fix) ->
        val problem = deployment("failed", said!!).problem!!
        assertEquals(listOf(title, detail, fix), listOf(problem.title, problem.detail, problem.fix?.label))
        assertEquals(title, CardFace.reason(said))
    }

    /**
     * The one a person stopped the service with is started; one that served before the newest is put back, also
     * one that a person had stopped once and that was followed by another.
     */
    @Test fun stoppedAndPast() {
        val live = """"startedAt": "2026-12-20T10:01:00Z", "liveAt": "2026-12-20T10:01:00Z""""
        val stopped = deployment("removed", "stopped by user", live)
        val replaced = deployment("removed", "replaced by a newer deployment", live)
        val active = deployment("active", "", live)
        fun holds(d: Deployment) = service(""""state": {"is": "none"}, "deployment": {"id": "${d.id}", "status": "${d.status.raw}", "createdAt": "2026-12-20T10:00:00Z"}""")
        val item = holds(stopped)
        val since = holds(active)
        assertEquals("Start", stopped.againLabel(item))
        assertFalse(stopped.isPast(item))
        assertEquals("Stopped", stopped.word(item).label)
        assertEquals("Redeploy", replaced.againLabel(item))
        assertTrue(replaced.isPast(item) && stopped.isPast(since))
        assertEquals("Removed", stopped.word(since).label)
        assertFalse(deployment("failed").isPast(since) || active.isPast(since))
    }

    /** What ends at once is mended where it says what to run: in its code, its command, or its image. */
    @Test fun finishedAtOnce() {
        fun problem(config: String) = deployment("failed", "deployment failed: container exited with code 0", """"config": $config""").problem
        assertEquals("Edit Code", problem("""{"source": {"type": "code"}}""")?.fix?.label)
        assertEquals("Nothing in this image keeps running.", problem("""{"source": {"type": "image", "image": "alpine"}}""")?.detail)
        assertEquals("Change Start Command", problem("""{"source": {"type": "image", "image": "alpine"}, "deploy": {"startCommand": "true"}}""")?.fix?.label)
    }

    /** One that ended without an error is told to start again where that is set; a serverless function has no such row. */
    @Test fun endedWithoutAnError() {
        fun problem(config: String, detail: String = "exited with code 0") = deployment("crashed", detail, """"config": $config""").problem
        val ended = problem("""{"source": {"type": "repo"}}""")
        assertEquals("It stopped by itself", ended?.title)
        assertEquals("It ended without an error, so it was not started again.", ended?.detail)
        assertEquals(DeployProblem.Fix.At("Change Restart Policy", ServicePlace.Settings, "deploy", "deploy.restartPolicy"), ended?.fix)
        assertEquals("Change Restart Policy", problem("""{"source": {"type": "code"}}""")?.fix?.label)
        assertNull(problem("""{"source": {"type": "code"}, "deploy": {"scale": {}}}""")?.fix)
        assertEquals("Exit code 143.", problem("""{"source": {"type": "repo"}}""", "exited with code 143")?.detail)
    }

    /**
     * A deployment is called after what it brought, one that brought nothing after how it came about, and one
     * that puts an older one back after that one, however often it was put back already.
     */
    @Test fun titles() {
        fun changed(setting: String) = deployment("active", "", """"trigger": "manual", "changes": {"settings": [$setting], "variables": [], "code": false}""").title(null)
        assertEquals("Replicas 1", changed("""{"path": "deploy.replicas", "from": 3, "to": null}"""))
        assertEquals("Start command removed", changed("""{"path": "deploy.startCommand", "from": "node a.js", "to": null}"""))
        assertEquals("Restart policy: Never", changed("""{"path": "deploy.restartPolicy", "from": "always", "to": "never"}"""))
        val nothing = """"trigger": "redeploy", "changes": {"settings": [], "variables": [], "code": false}"""
        assertEquals("Redeploy by Ada", deployment("active", "", nothing).title("Ada"))
        assertEquals("Redeploy", deployment("active", "", nothing).title(null))
        val first = deployment("removed", "", """"trigger": "push", "source": {"message": "Take cards"}""")
        val second = deployment("removed", "", """"trigger": "rollback", "source": {"putBack": "${first.id}", "message": "Take cards"}""")
        val third = deployment("active", "", """"trigger": "rollback", "source": {"putBack": "${second.id}", "message": "Take cards"}""")
        assertEquals("Put back: Take cards", third.title(null, listOf(third, second, first)))
        val manual = deployment("active", "", """"trigger": "manual"""")
        assertNull(manual.byWhom(null))
        assertEquals("Deployed by Ada", manual.byWhom("Ada"))
    }

    /**
     * Files sent without a word are called after what they changed, which is no name for putting them back;
     * what a person wrote is.
     */
    @Test fun putBackUploads() = listOf(
        "server.js changed" to true, "Dockerfile added" to true, "price list.csv deleted" to true, "3 files changed" to true, "Uploaded shop" to true, "Uploaded" to true,
        "Fix the price" to false, "The price changed" to false,
    ).forEach { (message, byServera) ->
        val sent = deployment("removed", "", """"trigger": "manual", "source": {"upload": "a1", "message": "$message"}""")
        val back = deployment("active", "", """"trigger": "rollback", "source": {"putBack": "${sent.id}", "upload": "a1", "message": "$message"}""")
        assertEquals(message, sent.title(null))
        assertEquals("Put back: ${if (byServera) Format.dayTime(sent.createdAt) else message}", back.title(null, listOf(back, sent)))
        val pushed = deployment("removed", "", """"trigger": "push", "source": {"message": "$message"}""")
        val again = deployment("active", "", """"trigger": "rollback", "source": {"putBack": "${pushed.id}", "message": "$message"}""")
        assertEquals("a commit's words are a person's", "Put back: $message", again.title(null, listOf(again, pushed)))
    }

    /** Its steps say that it starts, and once it is checked that is over. */
    @Test fun waitsFor() = listOf(
        "starting containers" to null, "port 9999 is not accepting connections" to "Port 9999 does not answer",
        "health check /up returned 503" to "/up answers 503", "waiting for the volume" to "Waiting for the volume",
    ).forEach { (detail, says) -> assertEquals(says, deployment("deploying", detail).waitsFor) }

    /**
     * Only a deployment of what the service is now takes what waits along; an older one deployed again takes
     * some of it, and one that is put back leaves nothing waiting.
     */
    @Test fun whatWaits() = listOf("manual" to 0, "rollback" to 0, "redeploy" to 2).forEach { (trigger, left) ->
        val item = service(""""state": {"is": "online"}, "changes": 2, "deployment": {"id": "${UUID.randomUUID()}", "status": "active", "createdAt": "2026-12-20T10:00:00Z"}""")
        assertEquals(trigger, left, item.started(deployment("queued", "", """"trigger": "$trigger"""")).changes)
    }

    /** Of a first deployment that failed there is something to try again; one that crashed can be stopped. */
    @Test fun downAndActs() {
        val nginx = """"config": {"source": {"type": "image", "image": "nginx"}}"""
        val failed = service("""$nginx, "state": {"is": "down", "lastFailed": true}, "failed": {"id": "${UUID.randomUUID()}", "status": "failed", "createdAt": "2026-12-20T10:00:00Z"}""")
        assertEquals(listOf(ServiceAction.Redeploy, ServiceAction.Delete), ServiceAction.of(failed, admin = true))
        val crashed = service("""$nginx, "state": {"is": "down"}, "deployment": {"id": "${UUID.randomUUID()}", "status": "crashed", "createdAt": "2026-12-20T10:00:00Z"}""")
        assertTrue(ServiceAction.Stop in ServiceAction.of(crashed, admin = false))
    }

    /** An image is pulled, not built; files sent from a computer are built, though its source is an image. */
    @Test fun pulled() {
        val item = service(""""state": {"is": "none"}""")
        val image = """"config": {"source": {"type": "image", "image": "nginx:1.27"}}"""
        assertEquals("Deploying", deployment("building", "", """"source": {"image": "nginx:1.27"}, $image""").word(item).label)
        assertEquals("Building", deployment("building", "", """"source": {"upload": "a1"}, $image""").word(item).label)
        assertEquals("Building", deployment("building", "", """"config": {"source": {"type": "repo", "repo": "acme/shop"}}""").word(item).label)
        assertEquals("Deploying", deployment("building", "", """"config": {"source": {"type": "http", "request": {"url": "https://acme.test"}}}""").word(item).label)
    }

    /** The button of a job whose run goes on stops it, rather than offer a second one that is refused. */
    @Test fun runs() {
        val job = service(""""config": {"source": {"type": "image", "image": "busybox"}, "deploy": {"cronSchedule": "0 3 * * *"}}, "state": {"is": "scheduled"}, "deployment": {"id": "${UUID.randomUUID()}", "status": "active", "createdAt": "2026-12-20T10:00:00Z"}""")
        val rests = ServiceAction.of(job, admin = true)
        val goes = ServiceAction.of(job, admin = true, running = true)
        assertTrue(ServiceAction.Run in rests && ServiceAction.StopRun !in rests)
        assertTrue(ServiceAction.StopRun in goes && ServiceAction.Run !in goes)
        assertFalse(ServiceAction.StopRun in ServiceAction.of(job, admin = false, viewer = true, running = true))
        assertEquals("Stop Run", ServiceAction.StopRun.label(job))
        fun run(status: String, more: String): CronRun =
            Json.api.decodeFromString("""{"id": "${UUID.randomUUID()}", "trigger": "manual", "status": "$status", "startedAt": "2026-12-20T10:00:00Z", "finishedAt": "2026-12-20T10:00:12Z"$more}""")
        val stopped = run("stopped", """, "exitCode": 137""")
        assertEquals("a person stopped it: it did not fail", "Stopped after 12 s" to null, stopped.title to stopped.note)
        assertEquals("It was killed, usually for lack of memory", run("failed", """, "exitCode": 137""").note)
        assertEquals("Missing PORT", run("failed", """, "exitCode": 1, "detail": "exited with code 1; it last printed: Missing PORT"""").note)
    }

    @Test fun schedules() {
        fun next(cron: String) = Schedule.next(cron, Instant.parse("2026-12-20T10:07:30Z"))?.toString()
        assertEquals("2026-12-20T10:15:00Z", next("*/15 * * * *"))
        assertEquals("2026-12-21T03:00:00Z", next("0 3 * * 1"))
        assertEquals("2028-02-29T00:00:00Z", next("0 0 29 2 *"))
        assertEquals("either a day or a weekday", "2026-12-21T00:00:00Z", next("0 0 31 * mon"))
        assertNull(next("0 0 30 2 *"))
        assertEquals(listOf("every 15 minutes", "hourly at :05", "every 6 hours", "daily at 03:17 UTC", "weekdays at 06:30 UTC", "on day 1 of the month at 00:00 UTC", "0 3 1 1 * UTC"),
            listOf("*/15 * * * *", "5 * * * *", "0 */6 * * *", "17 3 * * *", "30 6 * * 1-5", "@monthly", "0 3 1 1 *").map(Schedule::words))
        assertTrue(Schedule.isValid("@every 90m") && Schedule.isValid("0 0 * jan-mar ?"))
        assertFalse(Schedule.isValid("61 * * * *") || Schedule.isValid("* * * *") || Schedule.isValid("a b c d e"))
    }
}

/** A version that was not put live because the first visitor saw something broken (ADR 0105): the cases of the dashboard's deployment.test.ts. */
class HeldBackTest {
    private val ended = "Not switched: /checkout answers 500 on the new version. Visitors still have the version before."
    private fun deployment(status: String = "failed", detail: String = ended, minutes: Long = 0, check: String? = null): Deployment {
        val start = Instant.ofEpochSecond(1_790_000_000 + minutes * 60)
        return Json.api.decodeFromString("""{"id": "${UUID.randomUUID()}", "status": "$status", "statusDetail": ${JSONValue.Str(detail).prettyPrinted}, "createdAt": "$start",
            "buildStartedAt": "${start.plusSeconds(1)}", "startedAt": "${start.plusSeconds(30)}", "finishedAt": "${start.plusSeconds(55)}" ${check?.let { ", \"check\": $it" }.orEmpty()}}""")
    }
    private fun page(path: String, more: String = "") = """{"path": "$path", "before": 200, "after": 200, "ms": 12$more}"""
    private fun leak(name: String, path: String = "/app.js", before: Boolean = false) = """{"name": "$name", "path": "$path"${if (before) ", \"before\": true" else ""}}"""
    private fun held(what: String, pages: List<String> = listOf(page("/")), leaks: List<String> = emptyList()) =
        deployment(detail = "Not switched: $what. Visitors still have the version before.", check = """{"result": "held", "pages": $pages, "leaks": $leaks}""")

    @Test fun saysWhatWasSeen() {
        val broken = """, "broken": true, "lines": ["GET /checkout", "TypeError: total is undefined", "    at render (/app/checkout.js:12:9)"]"""
        val checkout = held("/checkout answers 500 on the new version", listOf(page("/"), page("/checkout", broken)))
        assertEquals(DeployProblem("Held back", "/checkout answers 500 on the new version.", "TypeError: total is undefined", held = true), checkout.problem)
        assertEquals("Held back. /checkout answers 500 on the new version.", checkout.reason)
        assertEquals(Tone.Warning, checkout.problem?.tone)
        assertEquals(DeployStep.State.Held, checkout.steps(emptyList()).last().state)
        assertEquals(DeployStep.State.Failed, deployment(detail = "container exited with code 1").steps(emptyList()).last().state)
        assertEquals(checkout, listOf(checkout).brokenNow)
    }

    @Test fun findsTheLine() = listOf(
        listOf("Traceback (most recent call last):", "  File \"app.py\", line 3", "KeyError: 'total'") to "KeyError: 'total'",
        listOf("java.lang.NullPointerException: total", "\tat shop.Cart") to "java.lang.NullPointerException: total",
        listOf("panic: runtime error: index out of range") to "panic: runtime error: index out of range",
        listOf("GET /a 500") to null, emptyList<String>() to null,
    ).forEach { (lines, says) -> assertEquals(says, telling(lines)) }

    @Test fun goesLiveAllTheSame() = listOf(Triple("active", -1L, true), Triple("active", 1L, false), Triple("building", 1L, false), Triple("failed", 1L, true), Triple("removed", 1L, true), Triple("waiting", 1L, true))
        .forEach { (status, minutes, can) -> val held = deployment(); assertEquals("$status $minutes", can, held.canGoAnyway(listOf(held, deployment(status, "", minutes)))) }

    @Test fun asksAboutSecretsOnlyWhenTheyAreAllOfIt() {
        fun names(vararg leaks: String, broken: Boolean = false) = held("x", listOf(page("/", ", \"broken\": $broken")), leaks.toList()).meantPublic
        assertEquals(listOf("MAPS_KEY"), names(leak("MAPS_KEY"), leak("MAPS_KEY", "/")))
        assertEquals(listOf("A"), names(leak("A"), leak("OLD", "/", before = true)))
        assertEquals(listOf("A", "B"), names(leak("A"), leak("B")))
        assertTrue(names(leak("A"), leak("B"), leak("C")).isEmpty() && names(leak("A"), leak(".git", "/.git/config")).isEmpty() && names(leak("A"), broken = true).isEmpty())
        assertTrue(deployment().meantPublic.isEmpty())
        val check = """{"result": "passed", "pages": [], "leaks": [${leak("A")}, ${leak("B", "/")}]}"""
        assertEquals(listOf("B"), deployment("active", "", check = check).shownSecrets(listOf("A")).map { it.name })
        assertTrue(deployment("removed", "", check = check).shownSecrets(emptyList()).isEmpty())
    }
}
