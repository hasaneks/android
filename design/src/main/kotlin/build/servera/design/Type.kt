package build.servera.design

import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/** The steps of the type scale, at the sizes the iPhone app has them; the reader's own scale is on top. */
enum class Step(internal val size: Int, internal val line: Int, internal val tracking: Float = 0f) {
    Micro(12, 16), Caption(13, 18), Body(16, 21), Lead(17, 22), Subtitle(17, 22, -0.01f), Title(22, 28, -0.015f),
    Heading(28, 34, -0.025f), Display(34, 41, -0.03f), Hero(34, 41, -0.03f),
}

val Regular = FontWeight.Normal
val Medium = FontWeight.Medium
val Semibold = FontWeight.SemiBold

/** Figures as wide as each other, so that a number that counts does not shake. */
const val TABULAR = "tnum"

fun type(step: Step, weight: FontWeight = Regular, mono: Boolean = false, color: Color = Color.Unspecified): TextStyle = TextStyle(
    color = color, fontSize = step.size.sp, lineHeight = step.line.sp, fontWeight = weight,
    fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
    letterSpacing = if (mono || step.tracking == 0f) 0.sp else step.tracking.em,
)

/** The reader's type is so large that a line has no room for two things. */
val largeType: Boolean @Composable get() = LocalConfiguration.current.fontScale >= 1.5f

/** The step of words that do not set their own (inside a button). */
val LocalStep = compositionLocalOf { Step.Body to Regular }

@Composable
fun Text(
    text: String, step: Step = LocalStep.current.first, weight: FontWeight = LocalStep.current.second, ink: Ink? = null, modifier: Modifier = Modifier,
    mono: Boolean = false, tabular: Boolean = false, lines: Int = Int.MAX_VALUE, align: TextAlign = TextAlign.Unspecified,
    overflow: TextOverflow = TextOverflow.Ellipsis, header: Boolean = false, color: Color = Color.Unspecified, onLayout: ((TextLayoutResult) -> Unit)? = null,
) = Text(AnnotatedString(text), step, weight, ink, modifier, mono, tabular, lines, align, overflow, header, color, onLayout)

@Composable
fun Text(
    text: AnnotatedString, step: Step = LocalStep.current.first, weight: FontWeight = LocalStep.current.second, ink: Ink? = null, modifier: Modifier = Modifier,
    mono: Boolean = false, tabular: Boolean = false, lines: Int = Int.MAX_VALUE, align: TextAlign = TextAlign.Unspecified,
    overflow: TextOverflow = TextOverflow.Ellipsis, header: Boolean = false, color: Color = Color.Unspecified, onLayout: ((TextLayoutResult) -> Unit)? = null,
) {
    val shown = if (color != Color.Unspecified) color else ink?.color ?: LocalInk.current
    val style = type(step, weight, mono, shown).copy(textAlign = align, fontFeatureSettings = if (tabular) TABULAR else null)
    BasicText(text, if (header) modifier.semantics { heading() } else modifier, style, onLayout, overflow, maxLines = lines)
}

private val LINK = Regex("""\[([^\]]+)]\(([^)]+)\)|`([^`]+)`|\*\*([^*]+)\*\*""")

/** Words with a link in them, as Markdown writes it: "Read [the guide](https://…)". */
@Composable
fun LinkedText(markdown: String, step: Step = LocalStep.current.first, ink: Ink? = null, modifier: Modifier = Modifier, align: TextAlign = TextAlign.Unspecified) {
    val fg = Inks.Fg.color
    val text = buildAnnotatedString {
        var at = 0
        for (m in LINK.findAll(markdown)) {
            append(markdown.substring(at, m.range.first))
            val (label, url, code, strong) = m.destructured
            when {
                url.isNotEmpty() -> withLink(LinkAnnotation.Url(url, TextLinkStyles(SpanStyle(fg, textDecoration = TextDecoration.Underline)))) { append(label) }
                code.isNotEmpty() -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append(code) }
                else -> withStyle(SpanStyle(fontWeight = Semibold)) { append(strong) }
            }
            at = m.range.last + 1
        }
        append(markdown.substring(at))
    }
    Text(text, step, ink = ink, modifier = modifier, align = align)
}

private val BREAKS = Regex("""(?<=[^\s/:])(?=[.:/@][\w*])|(?<=\w[-_+])(?=\w)""")

/** A long address goes on in the next line between its parts: before a dot, a colon, a slash or an at sign, and after a hyphen. */
val String.breaking: String get() = replace(BREAKS, "\u200B")
