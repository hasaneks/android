package build.servera.app.pages.servers

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size as Area
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import build.servera.core.Tone
import build.servera.design.Chevron
import build.servera.design.Inks
import build.servera.design.Medium
import build.servera.design.Motion
import build.servera.design.Regular
import build.servera.design.Size
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.ink
import build.servera.design.largeType
import build.servera.design.pressRow

/** A row whose title says two things, the second in grey: a service and its project. */
@Composable
fun TextRow(
    title: String, of: String? = null, note: String? = null, tone: Tone? = null, value: String? = null,
    /** The figures of a list stand in one column, also where a row leads nowhere. */
    inLine: Boolean = false,
    onClick: (() -> Unit)? = null, lead: (@Composable () -> Unit)? = null, trail: (@Composable () -> Unit)? = null,
) {
    // Very large type has no room for a value beside its title: it stands under it.
    val large = largeType
    val quiet = Inks.FgMuted.color
    val words = buildAnnotatedString {
        append(title)
        if (!of.isNullOrEmpty()) withStyle(SpanStyle(quiet, fontWeight = Regular)) { append("  $of") }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).then(if (onClick != null) Modifier.pressRow(onClick = onClick) else Modifier).semantics(mergeDescendants = true) { }
                .heightIn(min = Size.Row).padding(horizontal = 20.dp, vertical = 10.dp),
            Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
        ) {
            lead?.invoke()
            Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                Text(words, Step.Body, Medium, Inks.Fg, lines = if (large) 4 else 1)
                if (value != null && large) Text(value, Step.Body, ink = Inks.FgMuted, tabular = true)
                if (note != null) Text(note, Step.Caption, ink = if (tone == null || tone == Tone.Neutral) Inks.FgMuted else tone.ink)
            }
            if (value != null && !large) Text(value, Step.Body, ink = Inks.FgMuted, tabular = true, lines = 1)
            if (trail == null) { if (onClick != null) Chevron() else if (inLine) Spacer(Modifier.width(16.dp)) }
        }
        if (trail != null) Box(Modifier.padding(end = 20.dp)) { trail() }
    }
}

/** How full something is, in percent; nothing is drawn on it where that is not known. */
@Composable
fun Meter(value: Double?, tone: Tone?, height: Dp, modifier: Modifier = Modifier) {
    val full by animateFloatAsState(((value ?: 0.0) / 100).coerceIn(0.0, 1.0).toFloat(), Motion.panel(), label = "meter")
    val ink = (tone?.ink ?: Inks.FgMuted).color
    Box(modifier.fillMaxWidth().height(height).clip(CircleShape).background(Inks.Surface3.color).drawBehind {
        if (value != null && value > 0) drawRoundRect(ink, size = Area(maxOf(full * size.width, 2.dp.toPx()), size.height), cornerRadius = CornerRadius(size.height / 2))
    })
}
