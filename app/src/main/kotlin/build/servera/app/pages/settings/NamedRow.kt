package build.servera.app.pages.settings

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import build.servera.app.frame.WhileSeen
import build.servera.app.model.InstallationHome
import build.servera.app.model.LocalHome
import build.servera.app.model.Session
import build.servera.app.pages.project.settings.MenuFacts
import build.servera.core.Tone
import build.servera.core.said
import build.servera.core.settings.onlyInDashboard
import build.servera.design.Button
import build.servera.design.Ends
import build.servera.design.Icon
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.LocalWide
import build.servera.design.Medium
import build.servera.design.MenuItem
import build.servera.design.PageError
import build.servera.design.RowMenu
import build.servera.design.Scale
import build.servera.design.Size
import build.servera.design.SkeletonRows
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.Tinted
import build.servera.design.breaking
import build.servera.design.ink
import build.servera.design.largeType
import build.servera.design.pressRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// What You, Agents and Tokens, People and Sign-In have in common: rows that are somebody or something with a
// name, and menus that say what one looks up now and then.

/** Without the outside there is no address a browser or another device could reach. */
val Session.isPrivate: Boolean get() = door == "none"

/**
 * A row that is a person, a place or a key. Its name is read whole: on a phone it takes another line rather
 * than being cut. `aside` is a quiet word after the name: "you".
 */
@Composable
fun NamedRow(
    name: String, aside: String? = null, note: String? = null, tone: Tone? = null, value: String? = null, valueTone: Tone? = null, onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier, lead: (@Composable () -> Unit)? = null, trail: (@Composable () -> Unit)? = null,
) = Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    val wide = LocalWide.current
    val large = largeType
    // On a phone what the row has to add takes the width of both, not what the value leaves of it.
    val noteUnderBoth = !wide && note != null && value != null && !large
    @Composable fun worth() = Text(value.orEmpty(), Step.Body, ink = valueTone?.ink ?: Inks.FgMuted, tabular = true, lines = 1, overflow = TextOverflow.MiddleEllipsis)
    @Composable fun words() {
        val quiet = Inks.FgMuted.color
        Text(buildAnnotatedString {
            append(if (wide) name else name.breaking)
            if (aside != null) withStyle(SpanStyle(quiet, fontWeight = FontWeight.Normal)) { append("  $aside") }
        }, Step.Body, Medium, Inks.Fg, lines = if (large) 5 else if (wide) 1 else 3)
    }
    Row(
        Modifier.weight(1f).then(if (onClick == null) Modifier.semantics(mergeDescendants = true) { } else Modifier.pressRow(onClick = onClick))
            .heightIn(min = Size.Row).padding(start = 20.dp, end = if (trail == null) 20.dp else 6.dp, top = 10.dp, bottom = 10.dp),
        Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
    ) {
        lead?.invoke()
        @Composable fun whole() = Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (noteUnderBoth) Ends(16.dp, first = { words() }, second = { worth() }) else words()
            if (note != null) Text(note, Step.Caption, ink = tone?.ink ?: Inks.FgMuted, lines = if (large) 6 else 3)
            if (value != null && large) Text(value, Step.Caption, ink = valueTone?.ink ?: Inks.FgMuted)
        }
        if (value == null || noteUnderBoth || large) Box(Modifier.weight(1f)) { whole() }
        else Ends(16.dp, Modifier.weight(1f), first = { whole() }, second = { worth() })
    }
    if (trail != null) Box(Modifier.padding(end = 12.dp)) { trail() }
}

/** The menu of a plain row, under those of the named rows beside it. */
@Composable
fun PaneMenu(label: String, menu: @Composable ColumnScope.() -> Unit) = Box(Modifier.offset(x = 8.dp)) { RowMenu(label, menu = menu) }

/** What stands before a name, in one width, so that every row's words start at the same place. */
@Composable
fun RowLead(width: Dp = 24.dp, content: @Composable () -> Unit) = Box(Modifier.width(width).clearAndSetSemantics { }, Alignment.Center) { Tinted(Inks.FgMuted, content) }

/** What a named list ends with: "Invite People", "Show 9 More", its mark in the width of the marks above. */
@Composable
fun ListAction(title: String, icon: Icons, width: Dp = 24.dp, enabled: Boolean = true, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().pressRow(enabled, onClick = onClick).heightIn(min = Size.Row).padding(horizontal = 20.dp, vertical = 10.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
) {
    Box(Modifier.width(width), Alignment.Center) { Icon(icon, 20.dp, Inks.FgMuted) }
    Text(title, Step.Body, Medium, Inks.FgMuted)
}

/** A row's menu: first the facts one looks up now and then, a line each, then what it does. */
@Composable
fun FactsMenu(label: String, facts: List<String?>, content: @Composable ColumnScope.() -> Unit) = RowMenu(label) {
    MenuFacts(facts.filterNot { it.isNullOrEmpty() }.filterNotNull())
    content()
}

/** A choice of a menu that cannot be taken now, with why under it. */
@Composable
fun KeptItem(title: String, why: String?, onClick: () -> Unit) = MenuItem(title, danger = true, note = why, enabled = why == null, onClick = onClick)

/** Marks the place of a row that is new, for a moment. */
@Composable
fun Modifier.lit(on: Boolean): Modifier {
    val light = remember { Animatable(0f) }
    LaunchedEffect(on) {
        if (!on) return@LaunchedEffect
        light.snapTo(1f)
        delay(900)
        light.animateTo(0f, tween(1500))
    }
    val ground = Inks.Surface3.color
    return drawBehind { if (light.value > 0) drawRect(ground, alpha = light.value) }
}

/** What stands in a pane until it is known who is signed in, and what they may see. */
@Composable
fun UnknownPerson() {
    val session = LocalHome.current.session
    if (session.user != null) return
    WhileSeen(session) { if (session.failure != null) session.load() }
    val failure = session.failure
    if (failure != null) PageError(failure) { session.load() } else SkeletonRows(3, marks = true)
}

/** Opens an address in the browser, or in the app that is made for it. False where there is none. */
@Composable
fun rememberOpener(): (String) -> Boolean {
    val context = LocalContext.current
    return remember(context) { { address -> runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(address))) }.isSuccess } }
}

/** A page of Settings in the dashboard. */
fun InstallationHome.dashboard(pane: String) = "$origin/settings/$pane"
/** The installation's address as a terminal needs it, without a slash at the end. */
val InstallationHome.origin: String get() = installation.dashboardURL.trimEnd('/')

/** Opens a pane of the dashboard in the browser. */
@Composable
fun DashboardButton(pane: String) {
    val home = LocalHome.current
    val open = rememberOpener()
    Button("Open Dashboard", scale = Scale.Small) { open(home.dashboard(pane)) }
}

/** A small button for what only a browser can do: it goes to the dashboard. */
@Composable
fun InBrowser(title: String, label: String, onClick: () -> Unit) = Button(title, scale = Scale.Small, icon = Icons.ArrowUpRight, modifier = Modifier.semantics { contentDescription = label }, onClick = onClick)

/** What went wrong in a dialog, in the installation's words, with the way on when there is one: `pane` is the dashboard's that can do it instead. */
@Composable
fun ProblemNote(error: Throwable?, pane: String = "you") {
    if (error == null) return
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
        Text(error.said, Step.Caption, ink = Inks.Danger)
        if (error.onlyInDashboard) DashboardButton(pane)
    }
}

/** Work that no button shows: what goes wrong is said in a toast. */
fun InstallationHome.act(work: suspend () -> Unit) {
    scope.launch { try { work() } catch (e: CancellationException) { throw e } catch (e: Exception) { toasts.fail(e) } }
}
