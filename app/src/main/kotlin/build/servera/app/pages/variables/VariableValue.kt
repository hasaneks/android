package build.servera.app.pages.variables

import android.app.Activity
import android.os.Build
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.ParentDataModifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import build.servera.core.variables.ListedVariable
import build.servera.core.variables.Reference
import build.servera.core.variables.References
import build.servera.core.variables.VariableList
import build.servera.core.variables.VariableProblem
import build.servera.design.Icon
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.Step
import build.servera.design.Text
import java.util.WeakHashMap

/**
 * A value as the list shows it: behind dots, or where it leads. A reference is no secret, so it is never
 * hidden.
 */
@Composable
fun VariableValue(store: VariableStore, list: VariableList, v: ListedVariable) {
    if (v.isSealed) return SealedWord()
    if (v.value.isEmpty()) return QuietWord("Empty")
    val refs = store.refs
    val parts = remember(v.value) { Reference.split(v.value) }
    val resolved = list.resolved[v.key]
    val broken = refs != null && parts.any { p -> p.reference?.let { refs.gap(it, store.own) } != null }
    when {
        parts.none { it.reference != null } -> if (store.shown) ShownValue(v.value) else MaskedValue()
        store.shown && resolved != null && !broken -> Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            // What it is now; the mark still says that it comes from elsewhere.
            parts.singleOrNull()?.reference?.let { if (store.marked(it)) Marked(store, it) }
            if (resolved.isEmpty()) QuietWord("Empty") else ShownValue(resolved)
        }
        else -> Pieces {
            for (part in parts) {
                val r = part.reference
                // A step before a mark and before dots; what only separates stands close.
                if (r != null) ReferencePath(store, r, if (store.marked(r)) Modifier.step(5.dp) else Modifier)
                else {
                    val text = if (store.shown) part.text else VariableList.veiled(part.text)
                    Text(text, Step.Caption, ink = Inks.FgSubtle, mono = true, modifier = if (text.startsWith("•")) Modifier.step(5.dp) else Modifier)
                }
            }
        }
    }
}

@Composable
private fun QuietWord(text: String) = Text(text, Step.Caption, ink = Inks.FgSubtle)

@Composable
internal fun ShownValue(value: String, lines: Int = 4) =
    Text(value.followed, Step.Caption, ink = Inks.FgMuted, mono = true, lines = lines, modifier = Modifier.semantics { contentDescription = value })

private fun VariableStore.scope(r: Reference): References.Scope? = if (r.isShared) null else if (r.scope.isEmpty()) refs?.byId(own) else refs?.service(r.scope)
private fun VariableStore.marked(r: Reference): Boolean = refs != null && (r.isShared || scope(r) != null)

@Composable
private fun Marked(store: VariableStore, r: Reference) = Box(Modifier.height(TypedMetrics.line), Alignment.Center) { ReferenceMark(store.scope(r)) }

/** Whose variable, and which. The part that is not there is amber. */
@Composable
private fun ReferencePath(store: VariableStore, r: Reference, modifier: Modifier) = Row(modifier, Arrangement.spacedBy(6.dp)) {
    val gap = store.refs?.gap(r, store.own)
    if (store.marked(r)) Marked(store, r)
    val scope = (if (gap == References.Gap.Service) Inks.Warning else Inks.FgMuted).color
    val key = (if (gap == null) Inks.Fg else Inks.Warning).color
    Text(buildAnnotatedString {
        if (r.scope.isNotEmpty()) withStyle(SpanStyle(scope)) { append("${r.scope}.\u200B") }
        withStyle(SpanStyle(key)) { append(r.key.splits) }
    }, Step.Caption, mono = true)
}

private val between = Regex("""[/@:?&=,\-](?=[^/@:?&=,\-])""")
/**
 * What a reference leads to, mostly an address: shown, it breaks between its parts, and within one only where
 * that is longer than a line. Never copied like this.
 */
internal val String.followed: String get() = if (length > 1000) this else replace(between) { "${it.value}\u200B" }

@Composable
fun SealedWord() = Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
    Icon(Icons.LockKeyhole, 16.dp, Inks.FgMuted)
    Text("Sealed", Step.Caption, ink = Inks.FgMuted)
}

@Composable
fun MaskedValue() = Text("••••••••", Step.Caption, ink = Inks.FgSubtle, mono = true, lines = 1, modifier = Modifier.clearAndSetSemantics {})

/** What a value that leads elsewhere leads to now, or why it leads nowhere. */
@Composable
fun LeadsTo(list: VariableList, v: ListedVariable, problem: VariableProblem?, modifier: Modifier = Modifier) = Box(modifier) {
    if (!remember(v.value) { VariableList.leads(v.value) }) return@Box
    val resolved = list.resolved[v.key]
    when {
        problem != null -> Text(problem.text, Step.Caption, ink = Inks.Warning)
        v.key in list.unreadable -> Text("Leads to a sealed value", Step.Caption, ink = Inks.FgMuted)
        resolved == null -> {}
        resolved.isEmpty() -> Text("Leads to an empty value", Step.Caption, ink = Inks.FgMuted)
        else -> ShownValue(resolved, 6)
    }
}

private val covers = WeakHashMap<Activity, Int>()

/** Not in the picture the system keeps of an app for its switcher. */
@Composable
fun Modifier.coveredWhileAway(): Modifier {
    val activity = LocalActivity.current
    if (Build.VERSION.SDK_INT >= 33) {
        // There may be two at once, and the last one to go gives the picture back.
        DisposableEffect(activity) {
            if (activity == null) return@DisposableEffect onDispose {}
            covers[activity] = (covers[activity] ?: 0) + 1
            activity.setRecentsScreenshotEnabled(false)
            onDispose {
                val rest = (covers[activity] ?: 1) - 1
                covers[activity] = rest
                if (rest == 0) activity.setRecentsScreenshotEnabled(true)
            }
        }
        return this
    }
    val state by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    return alpha(if (state.isAtLeast(Lifecycle.State.RESUMED)) 1f else 0f)
}

/** More room before a piece, where it does not begin a line. */
private class StepBefore(val by: Dp) : ParentDataModifier { override fun Density.modifyParentData(parentData: Any?): Any = this@StepBefore }
private fun Modifier.step(by: Dp): Modifier = then(StepBefore(by))

/** Pieces close after each other, on a new line where they no longer fit; a line's pieces stand on its middle. */
@Composable
private fun Pieces(content: @Composable () -> Unit) = Layout(content) { parts, room ->
    val pieces = parts.map { it.measure(Constraints(maxWidth = room.maxWidth)) }
    val places = ArrayList<IntOffset>()
    var first = 0
    var x = 0
    var y = 0
    var row = 0
    var widest = 0
    fun close() {
        for (i in first until places.size) places[i] += IntOffset(0, (row - pieces[i].height) / 2)
        first = places.size
    }
    pieces.forEachIndexed { i, piece ->
        val step = if (places.size > first) (parts[i].parentData as? StepBefore)?.by?.roundToPx() ?: 0 else 0
        if (places.size > first && x + step + piece.width > room.maxWidth) {
            close()
            y += row
            x = 0
            row = 0
        }
        if (places.size > first) x += step
        places += IntOffset(x, y)
        x += piece.width
        row = maxOf(row, piece.height)
        widest = maxOf(widest, x)
    }
    close()
    layout(widest.coerceIn(room.minWidth, room.maxWidth), y + row) { pieces.forEachIndexed { i, piece -> piece.place(places[i]) } }
}
