package build.servera.app.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.edit
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import build.servera.app.MainActivity
import build.servera.app.R
import build.servera.app.ServeraApp
import build.servera.app.model.AppModel
import build.servera.app.model.Store
import build.servera.app.model.Vault
import build.servera.core.Format
import build.servera.core.Installation
import build.servera.core.Json
import build.servera.core.Tone
import build.servera.core.Unread
import build.servera.core.attempt
import build.servera.core.glance.Glance
import build.servera.core.glance.Look
import build.servera.core.glance.Seen
import build.servera.design.Ground
import build.servera.design.Ink
import build.servera.design.Inks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.Instant

private val small = DpSize(110.dp, 90.dp)
private val medium = DpSize(250.dp, 110.dp)
private val large = DpSize(250.dp, 220.dp)

/** How everything is, as the state control says it: the state in words, or what is wrong itself, with a lamp in its colour. */
class StatusWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Responsive(setOf(small, medium, large))
    override val previewSizeMode = sizeMode

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        StatusLook.stand(app(context))
        // Read inside: for a while after it drew, Glance only draws again and does not come back here.
        provideContent { StatusLook.standing.collectAsState().value?.let { Status(it.glance, it.at) } }
    }

    override suspend fun providePreview(context: Context, widgetCategory: Int) = provideContent { Status(Glance(Glance.State.Fine, facts = Glance.demo), null) }
}

private suspend fun app(context: Context) = withContext(Dispatchers.Main) { (context.applicationContext as ServeraApp).model }

class StatusWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget = StatusWidget()
    override fun onEnabled(context: Context) { super.onEnabled(context); StatusLook.keep(context) }

    /** The system's own round, every half hour: a second way to a new look where the phone holds work back. */
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        super.onUpdate(context, appWidgetManager, appWidgetIds)
        StatusLook.round(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == StatusLook.OLD) StatusLook.redraw(context) else super.onReceive(context, intent)
    }

    override fun onDisabled(context: Context) { super.onDisabled(context); StatusLook.stop(context) }
}

/**
 * Looks again now and then, while there is a widget to show it, and keeps what it saw with its time. Where the
 * next look does not come, an alarm has the widget say so after two hours; where a phone stops even that, the
 * time on the widget still tells how old it is.
 */
class StatusLook(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = app(applicationContext)
        if (inputData.getBoolean(ASKS, true) && (!inputData.getBoolean(RESTS, false) || kept(app.current)?.due(Instant.now()) != false)) look(app)
        stand(app)
        // Without a network it looks as soon as there is one, instead of a quarter of an hour later.
        if (Unread.isOffline() && !inputData.getBoolean(WAITED, false)) whenOnline(applicationContext)
        StatusWidget().updateAll(applicationContext)
        return Result.success()
    }

    companion object {
        /** The alarm: what the widget shows is too old to be claimed. */
        const val OLD = "build.servera.app.widget.OLD"
        /** Whether the work asks the installation, and whether it leaves out a look that is not due. */
        private const val ASKS = "asks"
        private const val RESTS = "rests"
        /** It waited for a network. */
        private const val WAITED = "waited"
        /** The version whose look the system has. */
        private const val PREVIEWED = "widget-previewed"

        /** What the widget says, and when that was seen; no time where it says so itself or there was nothing to see. */
        class Standing(val glance: Glance, val at: Instant?)
        val standing = MutableStateFlow<Standing?>(null)

        suspend fun stand(app: AppModel) {
            val seen = kept(app.current) ?: look(app)
            val glance = seen.shown(Instant.now())
            standing.value = Standing(glance, seen.at.takeIf { glance == seen.glance && glance.state != Glance.State.NotConnected })
        }

        /** Forgotten with the installation: AppModel drops every setting that has its id in the name. */
        private fun key(of: Installation) = "glance-${of.id}"

        fun kept(of: Installation?): Seen? = of?.let { Store.settings.getString(key(it), null) }?.let { runCatching { Json.api.decodeFromString(Seen.serializer(), it) }.getOrNull() }

        /** Asks the installation the app shows, and keeps the answer. */
        suspend fun look(app: AppModel): Seen {
            val shown = app.current
            val token = withContext(Dispatchers.IO) { shown?.let { Vault.token(it.id) } }
            val kept = kept(shown)
            val seen = Look.take(kept) { Glance.load(shown, app.installations.size > 1, token) }
            // Nothing new was seen: the time and the alarm of the last look go on.
            if (seen === kept) return seen
            withContext(Dispatchers.Main) {
                // It may have been unpaired meanwhile.
                if (shown != null && app.installations.any { it.id == shown.id }) Store.settings.edit { putString(key(shown), Json.api.encodeToString(Seen.serializer(), seen)) }
            }
            alarm(Store.context)
            return seen
        }

        private fun old(context: Context) = PendingIntent.getBroadcast(context, 0, Intent(OLD, null, context, StatusWidgetReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        /** Within ten minutes, the narrowest Android gives without a permission. A sleeping phone gets it on waking. */
        private fun alarm(context: Context) = context.getSystemService(AlarmManager::class.java)
            .setWindow(AlarmManager.ELAPSED_REALTIME, SystemClock.elapsedRealtime() + Seen.HOLDS.toMillis(), Duration.ofMinutes(10).toMillis(), old(context))

        /** Without a network too: what was seen before is not claimed any longer than that. */
        fun keep(context: Context) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("status", ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<StatusLook>(Seen.WAKES).setInputData(workDataOf(RESTS to true)).build())
        }
        fun stop(context: Context) {
            for (name in listOf("status", "status-online")) WorkManager.getInstance(context).cancelUniqueWork(name)
            context.getSystemService(AlarmManager::class.java).cancel(old(context))
        }

        /** Looks again if it is time to. */
        fun round(context: Context) = once(context, "status-round", ASKS to true, RESTS to true)
        /** Draws what is known by its age, without asking anyone. */
        fun redraw(context: Context) = once(context, "status-old", ASKS to false)

        private fun whenOnline(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork("status-online", ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<StatusLook>().setInputData(workDataOf(WAITED to true))
                .setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED)).build())
        }

        /**
         * How it looks where a widget is chosen, for the home screen and for a lock screen that has them. Android
         * keeps it, so each version hands it over once; one that was refused, as it takes only a few an hour, is
         * handed over at the next start.
         */
        suspend fun preview(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return
            val version = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
            if (Store.settings.getLong(PREVIEWED, 0) == version) return
            val taken = attempt { GlanceAppWidgetManager(context).setWidgetPreviews(StatusWidgetReceiver::class) }
            if (taken == GlanceAppWidgetManager.SET_WIDGET_PREVIEWS_RESULT_SUCCESS) Store.settings.edit { putLong(PREVIEWED, version) }
        }

        private fun once(context: Context, name: String, vararg how: Pair<String, Boolean>) {
            WorkManager.getInstance(context).enqueueUniqueWork(name, ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<StatusLook>().setInputData(workDataOf(*how)).build())
        }

        /** Something changed that the widget shows: another installation, or another state. */
        fun now(context: Context) {
            val widgets = AppWidgetManager.getInstance(context)
            if (widgets.getAppWidgetIds(android.content.ComponentName(context, StatusWidgetReceiver::class.java)).isEmpty()) return
            WorkManager.getInstance(context).enqueueUniqueWork("status-now", ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<StatusLook>().setInitialDelay(Duration.ofSeconds(1)).build())
        }
    }
}

// Drawing

private fun ink(ink: Ink) = ColorProvider(day = ink.on(Ground.Page, false), night = ink.on(Ground.Page, true))
private fun style(size: TextUnit, ink: Ink, weight: FontWeight = FontWeight.Normal) = TextStyle(ink(ink), size, weight)
private fun open(link: String): Action = actionStartActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link), Store.context, MainActivity::class.java))

private fun lamp(tone: Tone) = when (tone) { Tone.Success -> Inks.Success; Tone.Warning -> Inks.Warning; Tone.Danger -> Inks.Danger; else -> Inks.FgSubtle }

@Composable
private fun Status(glance: Glance, at: Instant?) = Column(
    GlanceModifier.fillMaxSize().appWidgetBackground().cornerRadius(24.dp).background(ink(Inks.Bg)).clickable(open(glance.link)).padding(16.dp),
) {
    val size = LocalSize.current
    // Several things at once are a list; one alone is said large.
    val listed = glance.state == Glance.State.Needs && glance.needs.size > 1 && size.width >= medium.width
    val tall = size.height >= large.height
    Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Image(ImageProvider(R.drawable.ic_notification), null, GlanceModifier.size(20.dp), colorFilter = ColorFilter.tint(ink(Inks.Fg)))
        Spacer(GlanceModifier.width(8.dp))
        // Too narrow for the name between the mark and the lamp: it has the line over the words.
        Box(GlanceModifier.defaultWeight()) { glance.name?.takeIf { size.width >= medium.width }?.let { Text(it, style = style(12.sp, Inks.FgSubtle, FontWeight.Medium), maxLines = 1) } }
        // When this was seen: true even where the phone lets nothing run that could say it is old.
        at?.let {
            Text(if (size.width >= medium.width) Format.dayTime(it) else Format.time(it, false), style = style(11.sp, Inks.FgSubtle), maxLines = 1)
            Spacer(GlanceModifier.width(8.dp))
        }
        if (listed) Text(glance.headline, style = style(13.sp, Inks.FgMuted, FontWeight.Medium), maxLines = 1) else Lamp(glance.word.tone, 10)
    }
    if (listed) {
        // Three have room for what they are, two also for why.
        val why = tall || glance.needs.size < 3
        Spacer(GlanceModifier.height(if (tall) 16.dp else 10.dp))
        glance.needs.take(if (tall) 5 else 3).forEach { need ->
            Row(GlanceModifier.fillMaxWidth().padding(vertical = if (tall) 6.dp else 3.dp).clickable(open(glance.link(need)))) {
                Box(GlanceModifier.padding(top = 6.dp)) { Lamp(if (need.broken) Tone.Danger else Tone.Warning, 8) }
                Spacer(GlanceModifier.width(10.dp))
                Column(GlanceModifier.defaultWeight()) {
                    Text(need.title, style = style(15.sp, Inks.Fg, FontWeight.Medium), maxLines = 1)
                    need.line?.takeIf { why }?.let { Text(it, style = style(13.sp, Inks.FgMuted), maxLines = 1) }
                }
            }
        }
        return@Column
    }
    Spacer(GlanceModifier.defaultWeight())
    if (size.width < medium.width) glance.name?.let { Text(it, style = style(12.sp, Inks.FgSubtle, FontWeight.Medium), maxLines = 1) }
    Text(glance.headline, style = style(20.sp, Inks.Fg, FontWeight.Bold), maxLines = if (glance.count == 1) 2 else 1)
    glance.lines.take(if (size.width >= medium.width || glance.count > 1) 2 else 1).forEach { Text(it, style = style(13.sp, Inks.FgMuted), maxLines = 1) }
    // What makes "All fine" true.
    if (glance.state == Glance.State.Fine && size.width >= medium.width) {
        Spacer(GlanceModifier.height(if (tall) 12.dp else 4.dp))
        glance.facts.take(if (tall) 4 else 2).forEach { fact ->
            Row(GlanceModifier.padding(vertical = if (tall) 3.dp else 1.dp), verticalAlignment = Alignment.CenterVertically) {
                Image(ImageProvider(R.drawable.ic_check), null, GlanceModifier.size(14.dp), colorFilter = ColorFilter.tint(ink(Inks.Success)))
                Spacer(GlanceModifier.width(8.dp))
                Text(fact, style = style(if (tall) 15.sp else 13.sp, Inks.FgMuted), maxLines = 1)
            }
        }
    }
}

@Composable
private fun Lamp(tone: Tone, size: Int) = Box(GlanceModifier.size(size.dp).cornerRadius((size / 2).dp).background(ink(lamp(tone)))) {}
