package build.servera.app.widget

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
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
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import build.servera.app.MainActivity
import build.servera.app.R
import build.servera.app.ServeraApp
import build.servera.app.model.Store
import build.servera.app.model.Vault
import build.servera.core.Tone
import build.servera.core.glance.Glance
import build.servera.design.Ground
import build.servera.design.Ink
import build.servera.design.Inks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Duration

private val small = DpSize(110.dp, 90.dp)
private val medium = DpSize(250.dp, 110.dp)
private val large = DpSize(250.dp, 220.dp)

/** How everything is, as the state control says it: the state in words, or what is wrong itself, with a lamp in its colour. */
class StatusWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Responsive(setOf(small, medium, large))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val glance = look(context)
        provideContent { Status(glance) }
    }

    override suspend fun providePreview(context: Context, widgetCategory: Int) = provideContent { Status(Glance(Glance.State.Fine, facts = Glance.demo)) }

    private suspend fun look(context: Context): Glance {
        val app = withContext(Dispatchers.Main) { (context.applicationContext as ServeraApp).model }
        val shown = app.current
        val token = withContext(Dispatchers.IO) { shown?.let { Vault.token(it.id) } }
        return Glance.load(shown, app.installations.size > 1, token)
    }
}

class StatusWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget = StatusWidget()
    override fun onEnabled(context: Context) { super.onEnabled(context); StatusLook.keep(context) }
    override fun onDisabled(context: Context) { super.onDisabled(context); StatusLook.stop(context) }
}

/** Looks again now and then, while there is a widget to show it. */
class StatusLook(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result { StatusWidget().updateAll(applicationContext); return Result.success() }

    companion object {
        /** Without a network too: what was seen before is not claimed any longer than that. */
        fun keep(context: Context) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("status", ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<StatusLook>(Duration.ofMinutes(15)).build())
        }
        fun stop(context: Context) { WorkManager.getInstance(context).cancelUniqueWork("status") }

        /** Something changed that the widget shows: another installation, or another state. */
        fun now(context: Context) {
            val widgets = android.appwidget.AppWidgetManager.getInstance(context)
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
private fun Status(glance: Glance) = Column(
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
