package build.servera.app.push

import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.content.edit
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import build.servera.app.ServeraApp
import build.servera.app.model.ProjectModel
import build.servera.app.model.Store
import build.servera.app.model.client
import build.servera.core.APIError
import build.servera.core.Deployment
import build.servera.core.DeploymentStatus
import build.servera.core.Destination
import build.servera.core.Format
import build.servera.core.Service
import build.servera.core.Words
import build.servera.core.isDemo
import build.servera.core.push.DeployPhase
import build.servera.core.push.FollowPace
import build.servera.core.uuidOrNull
import build.servera.design.Inks
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.Instant
import java.util.UUID

/**
 * A deploy begun on this phone, followed in a notification until it is live or did not make it: the iPhone's
 * Live Activity. The phone asks the installation itself, so it needs no relay. On Android 16 it stands in the
 * status bar as a live update.
 */
class DeployFollower(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val service = inputData.getString("service").orEmpty()
    private val link = inputData.getString("link").orEmpty()
    private val begun = Instant.ofEpochMilli(inputData.getLong("begun", System.currentTimeMillis()))
    private val tag = "${inputData.getString("installation")}/deploy/$id"

    override suspend fun getForegroundInfo() = info(note(service, link, begun, "queued", null).build())

    override suspend fun doWork(): Result {
        val app = (applicationContext as ServeraApp).model
        val installation = app.installations.firstOrNull { it.id == uuidOrNull(inputData.getString("installation")) } ?: return Result.success()
        val deployment = inputData.getString("deployment") ?: return Result.success()
        goes(inputData.getString("phase") ?: "queued")
        val client = withContext(Dispatchers.IO) { installation.client() }
        var shown = ""
        // Signed out meanwhile: nothing is asked any more with the token from before, and nothing is said.
        fun paired() = app.installations.any { it.id == installation.id }
        while (true) {
            if (!paired()) return Result.success()
            try {
                val now: Deployment = client.get("/deployments/$deployment")
                if (!paired()) return Result.success()
                val phase = if (now.status == DeploymentStatus.Failed && Words.held(now.statusDetail) != null) "held" else now.phase
                if (!DeployPhase(phase).working) {
                    val live = DeployPhase(phase).live
                    PushNotices.show(tag, note(service, link, begun, phase, Duration.between(now.createdAt, (if (live) now.liveAt else now.finishedAt) ?: now.updatedAt ?: Instant.now()))
                        .setTimeoutAfter((if (live) Duration.ofMinutes(10) else Duration.ofMinutes(30)).toMillis()).build())
                    return Result.success()
                }
                if (phase != shown) { shown = phase; goes(phase) }
            } catch (e: CancellationException) { throw e } catch (e: APIError) {
                // Deleted, or this phone may no longer ask.
                if (e.status in setOf(401, 403, 404)) return Result.success()
            } catch (_: java.io.IOException) { }
            delay((FollowPace.wait(Duration.between(begun, Instant.now())) ?: break).toMillis())
        }
        // It may still be on its way: the notification says that nobody looks any more, instead of vanishing.
        PushNotices.show(tag, PushNotices.deploy(link).setContentTitle(DeployPhase(shown.ifEmpty { "deploying" }).sentence(service))
            .setContentText("No longer followed here. Open to see how it goes.").setTimeoutAfter(Duration.ofMinutes(30).toMillis()).build())
        return Result.success()
    }

    private suspend fun goes(phase: String) = inFront(note(service, link, begun, phase, null).build())

    companion object {
        private fun following(installation: UUID) = "deploys of $installation"

        /** Follows no deployment of an installation any more: this phone is no longer paired with it. */
        fun stop(installation: UUID) { WorkManager.getInstance(Store.context).cancelAllWorkByTag(following(installation)) }

        /** Follows a deployment this phone has just begun. The first time, the phone asks whether Servera may notify. */
        suspend fun start(deployment: Deployment, of: Service, project: ProjectModel) {
            val installation = project.installation
            if (installation.isDemo) return
            if (!PushNotices.allowed) {
                if (Store.settings.getBoolean("askedToNotify", false)) return
                Store.settings.edit { putBoolean("askedToNotify", true) }
                if (!PushNotices.ask()) return
            }
            val link = Destination(installation.id, project.id, project.environment?.id, of.id, deploymentID = deployment.id).url
            WorkManager.getInstance(Store.context).enqueueUniqueWork(
                "deploy-${of.id}", ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<DeployFollower>().setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST).addTag(following(installation.id)).setInputData(
                    workDataOf("installation" to "${installation.id}", "deployment" to "${deployment.id}", "service" to of.name, "phase" to deployment.phase, "link" to link, "begun" to System.currentTimeMillis()),
                ).build(),
            )
        }

        /** "api is deploying", under it "Building" and a clock that counts by itself; then how long it took. */
        private fun note(service: String, link: String, begun: Instant, name: String, took: Duration?): NotificationCompat.Builder {
            val phase = DeployPhase(name)
            val ink = when { phase.live -> Inks.Success; phase.failed -> Inks.Danger; phase.working || phase.held -> Inks.Warning; else -> Inks.FgSubtle }
            val color = with(ink.on(build.servera.design.Ground.Page, false)) { android.graphics.Color.rgb((red * 255).toInt(), (green * 255).toInt(), (blue * 255).toInt()) }
            val under = phase.note ?: took?.takeIf { it.seconds >= 1 && (phase.live || phase.failed || phase.held) }?.let { (if (phase.live) "" else "After ") + Format.duration(it.seconds.toDouble()) }
            val note = PushNotices.deploy(link).setContentTitle(phase.sentence(service)).setContentText(under).setColor(color).setOnlyAlertOnce(true)
            if (phase.working) note.setOngoing(true).setAutoCancel(false).setWhen(begun.toEpochMilli()).setUsesChronometer(true).setShowWhen(true)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE).setRequestPromotedOngoing(true).setShortCriticalText(phase.word.label)
                .setStyle(NotificationCompat.ProgressStyle().setProgressSegments(listOf(NotificationCompat.ProgressStyle.Segment(100).setColor(color))).setProgress((phase.share * 100).toInt()))
            return note
        }

        /** A deploy in some of its phases, for pictures. */
        internal fun demo() = listOf("building", "active", "failed", "held").forEach {
            PushNotices.show("trial-$it", note("api", "servera://open", Instant.now().minusSeconds(72), it, Duration.ofSeconds(72)).build())
        }
    }
}
