package build.servera.design

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.withStyle
import build.servera.core.code.Syntax
import build.servera.core.variables.Reference

/** The colours of code, the same ones wherever it is typed or read. */
val Syntax.Look.ink: Ink get() = when (this) {
    Syntax.Look.Key -> Inks.SyntaxType
    Syntax.Look.String -> Inks.SyntaxString
    Syntax.Look.Number, Syntax.Look.Path -> Inks.SyntaxNumber
    Syntax.Look.Literal -> Inks.SyntaxLiteral
    Syntax.Look.Comment, Syntax.Look.Punct, Syntax.Look.Brace -> Inks.FgSubtle
    Syntax.Look.Variable, Syntax.Look.Broken -> Inks.Warning
}

/**
 * Code to read, in its colours; what has none takes that of the [Text] it is given to:
 * `Text(coloured(command, Syntax.Lang.Shell), Step.Caption, mono = true)`. Never made of a value that is hidden.
 */
@Composable
fun coloured(
    text: String, lang: Syntax.Lang,
    /** A long value goes on in the next line between its parts. Say it whole to a screen reader, and never copy it like this. */
    breaks: Boolean = false,
    /** Its lines after one another, where there is room for one. */
    flat: Boolean = false,
): AnnotatedString {
    val ground = LocalGround.current
    val dark = LocalDark.current
    return remember(text, lang, breaks, flat, ground, dark) {
        val steps = breaks && text.length <= 1000
        buildAnnotatedString {
            // Whether what stands before is a space already, and one more would be the second.
            var spaced = true
            fun piece(from: Int, to: Int, look: Syntax.Look? = null) {
                val said = buildString {
                    for (i in from until to) {
                        val c = text[i]
                        if (flat && c.isWhitespace()) { if (!spaced) append(' '); spaced = true; continue }
                        spaced = false
                        append(c)
                        if (steps && c in STEPS && i + 1 < text.length && text[i + 1] !in STEPS) append('\u200B')
                        // What opens a reference stays with it.
                        if (steps && look == Syntax.Look.Brace && c == '$') append('\u2060')
                    }
                }
                if (look == null) append(said) else withStyle(SpanStyle(look.ink.on(ground, dark))) { append(said) }
            }
            var at = 0
            for (stretch in Syntax.looks(text, lang)) {
                piece(at, stretch.start)
                piece(stretch.start, stretch.end, stretch.look)
                at = stretch.end
            }
            piece(at, text.length)
        }
    }
}

/** Between the parts of an address, and of what is written like one. */
private const val STEPS = "/@:?&=,-"

/** The same colours in a field, as it is typed. Of a field that hides what is in it, never. */
@Composable
fun codeColours(lang: Syntax.Lang): VisualTransformation = if (lang == Syntax.Lang.Text) VisualTransformation.None else CodeInks(lang, LocalGround.current, LocalDark.current)

/**
 * Colours what is typed and changes no letter of it. Of two that are equal the field takes the first, and lays its
 * text out once: so whatever the colours depend on is part of it, and `isBroken` answers by `references`.
 */
data class CodeInks(private val lang: Syntax.Lang, private val ground: Ground, private val dark: Boolean, private val references: Any? = null) : VisualTransformation {
    private var isBroken: (Reference) -> Boolean = { false }

    /** `references`: what tells whether one leads nowhere, which is amber then. */
    constructor(lang: Syntax.Lang, ground: Ground, dark: Boolean, references: Any?, isBroken: (Reference) -> Boolean) : this(lang, ground, dark, references) { this.isBroken = isBroken }

    override fun filter(text: AnnotatedString): TransformedText {
        val looks = Syntax.looks(text.text, lang, isBroken)
        if (looks.isEmpty()) return TransformedText(text, OffsetMapping.Identity)
        val out = AnnotatedString.Builder(text)
        for (stretch in looks) out.addStyle(SpanStyle(stretch.look.ink.on(ground, dark)), stretch.start, stretch.end)
        return TransformedText(out.toAnnotatedString(), OffsetMapping.Identity)
    }
}
