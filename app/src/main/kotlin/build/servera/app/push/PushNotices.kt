package build.servera.app.push

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import build.servera.app.MainActivity
import build.servera.app.R
import build.servera.app.model.Store
import build.servera.app.widget.StatusLook
import build.servera.core.push.PushPayload
import build.servera.core.push.PushWords
import kotlinx.coroutines.CompletableDeferred
import java.util.UUID

/** The notifications the phone shows: what an installation sealed for it, in the app's words, and a tap that opens the place. */
object PushNotices {
    private val context: Context get() = Store.context
    private val manager: NotificationManager get() = context.getSystemService(NotificationManager::class.java)

    /** Whether the person lets Servera notify. */
    val allowed: Boolean
        get() = (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) && manager.areNotificationsEnabled()

    private var asks: ActivityResultLauncher<String>? = null
    private var answer: CompletableDeferred<Boolean>? = null

    /** The activity through which the phone asks its owner. */
    fun attach(to: ComponentActivity) { asks = to.registerForActivityResult(ActivityResultContracts.RequestPermission()) { answer?.complete(it) } }

    /** Asks whether Servera may notify; once refused twice, the phone answers no by itself. */
    suspend fun ask(): Boolean {
        if (allowed) return true
        if (Build.VERSION.SDK_INT < 33) return false
        val waits = CompletableDeferred<Boolean>().also { answer = it }
        (asks ?: return false).launch(Manifest.permission.POST_NOTIFICATIONS)
        return waits.await() && allowed
    }

    private enum class Channel(val id: String, val label: String, val importance: Int) {
        Trouble("trouble", "Trouble", NotificationManager.IMPORTANCE_HIGH),
        Question("questions", "Questions of agents", NotificationManager.IMPORTANCE_HIGH),
        News("news", "News", NotificationManager.IMPORTANCE_LOW),
        Deploy("deploys", "Deploys you start", NotificationManager.IMPORTANCE_LOW),
        Download("downloads", "Downloads", NotificationManager.IMPORTANCE_LOW),
    }

    private fun channel(of: Channel): String {
        manager.createNotificationChannel(NotificationChannel(of.id, of.label, of.importance))
        return of.id
    }

    /**
     * A message as the push service delivers it: `e` the sealed bytes, `i` the installation. One that does not
     * open keeps the relay's words, "New notification".
     */
    fun arrived(message: Map<String, String>) {
        // Something happened there: the widget looks too, whether or not the phone may notify.
        StatusLook.now(context)
        if (!allowed) return
        val payload = PushPayload.of(message["e"], message["i"], PushRegistry::key)
        if (payload == null) {
            manager.notify("sealed", 0, builder(Channel.News, "servera://open").setContentTitle("New notification").build())
            return
        }
        val words = PushWords.of(payload.type, payload.title, payload.body, payload.time)
        val channel = if (payload.approval != null) Channel.Question else if (payload.severity == "info") Channel.News else Channel.Trouble
        val note = builder(channel, payload.link).setContentTitle(words.title).setContentText(words.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(words.body)).setGroup("${payload.installation}/${payload.thread}")
        payload.time?.let { note.setWhen(it.toEpochMilli()).setShowWhen(true) }
        // A question is one notification however often it is sent, so that its answer can take it away.
        val tag = payload.approval?.let { question(payload.installation, it) } ?: "${payload.installation}/${UUID.randomUUID()}"
        manager.notify(tag, 0, note.build())
    }

    private fun question(installation: UUID, id: UUID) = "$installation/question/$id"

    /** A question was answered: nobody waits for its notification any more. */
    fun clear(installation: UUID, question: UUID) = manager.cancel(question(installation, question), 0)

    /** The questions of an installation that notifications still ask. */
    fun questions(installation: UUID): List<UUID> = manager.activeNotifications.mapNotNull { it.tag?.takeIf { tag -> tag.startsWith("$installation/question/") }?.substringAfterLast('/')?.let(UUID::fromString) }

    /** An installation this phone is no longer paired with. */
    fun clear(installation: UUID) = manager.activeNotifications.forEach { if (it.tag?.startsWith("$installation/") == true) manager.cancel(it.tag, it.id) }

    internal fun deploy(link: String): NotificationCompat.Builder = builder(Channel.Deploy, link)
    internal fun download(link: String): NotificationCompat.Builder = builder(Channel.Download, link)

    private fun builder(channel: Channel, link: String) = NotificationCompat.Builder(context, channel(channel))
        .setSmallIcon(R.drawable.ic_notification).setAutoCancel(true).setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
        .setContentIntent(open(link))

    private fun open(link: String): PendingIntent = PendingIntent.getActivity(
        context, 0, Intent(Intent.ACTION_VIEW, Uri.parse(link), context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    internal fun show(tag: String, note: Notification) { if (allowed) manager.notify(tag, 0, note) }
}
