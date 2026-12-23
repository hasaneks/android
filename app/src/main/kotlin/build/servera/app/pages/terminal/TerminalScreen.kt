package build.servera.app.pages.terminal

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationSource
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import build.servera.app.frame.browse
import build.servera.app.pages.code.KeyCap
import build.servera.app.pages.code.KeyRow
import build.servera.app.pages.service.open
import build.servera.core.terminal.TermState
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.LocalDark
import build.servera.design.MenuItem
import build.servera.design.MenuPopup
import kotlinx.coroutines.delay
import org.connectbot.terminal.Terminal
import org.connectbot.terminal.VTermKey

// The terminal's colours: the dashboard's ground and text; red, green and yellow its own status colours, the
// rest from the same palette, each readable on its ground. Black, red, green, yellow, blue, magenta, cyan,
// white, then the bright eight.
private val DARK = intArrayOf(
    0x8E8E93, 0xFF453A, 0x30D158, 0xFF9F0A, 0x409CFF, 0xBF5AF2, 0x64D2FF, 0xD1D1D6,
    0x98989D, 0xFF6961, 0x4AE36F, 0xFFD60A, 0x70B4FF, 0xDA8FFF, 0x8BE4FF, 0xF5F5F7,
)
private val LIGHT = intArrayOf(
    0x1D1D1F, 0xD70015, 0x1F7A35, 0xA65F00, 0x0040DD, 0x8944AB, 0x00668F, 0x58585D,
    0x636366, 0xB0000F, 0x1B6B2E, 0x875000, 0x0034B8, 0x7A2F9A, 0x005878, 0x48484A,
)

/** A session on screen: its emulator, filling the space above the keyboard, larger or smaller type with a pinch, and the keys a phone's keyboard lacks. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TerminalScreen(session: TermSession, modifier: Modifier, inset: PaddingValues) {
    val dark = LocalDark.current
    val context = LocalContext.current
    val focus = remember { FocusRequester() }
    val fg = Inks.Fg.color
    val bg = Inks.Bg.color
    LaunchedEffect(session, fg, bg) { session.emulator.applyColorScheme((if (dark) DARK else LIGHT).map { it or (0xFF shl 24) }.toIntArray(), fg.toArgb(), bg.toArgb()) }
    // One laid out at the size it was made with is told of no change.
    LaunchedEffect(session) { delay(400); session.laidOut() }
    // Ready to type the moment it opens.
    LaunchedEffect(session, session.state) { if (session.state == TermState.Open) { session.typing = true; runCatching { focus.requestFocus() } } }
    val density = LocalDensity.current
    val shown = WindowInsets.ime.getBottom(density) > 0
    // While the keyboard slides, the program is not told of every step of it.
    val slides = WindowInsets.imeAnimationSource.getBottom(density) != WindowInsets.imeAnimationTarget.getBottom(density)
    var was by remember { mutableStateOf(false) }
    LaunchedEffect(shown) { if (was && !shown) session.typing = false; was = shown }
    Column(modifier) {
        // The size is this page's own, not the system's: a terminal is counted in columns.
        CompositionLocalProvider(LocalDensity provides Density(density.density, 1f)) {
            key(session) {
                Terminal(
                    session.emulator,
                    Modifier.weight(1f).fillMaxWidth().padding(inset).testTag("terminal").semantics { contentDescription = "Terminal" }.pointerInput(session) {
                        // The emulator shows the pinch itself; at its end the type has the size it was brought to.
                        awaitEachGesture {
                            awaitFirstDown(false, PointerEventPass.Initial)
                            var zoom = 1f
                            do {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                if (event.changes.size > 1) zoom *= event.calculateZoom()
                            } while (event.changes.any { it.pressed })
                            if (zoom != 1f) session.setFontSize(session.fontSize * zoom)
                        }
                    },
                    initialFontSize = session.fontSize.sp, minFontSize = 9.sp, maxFontSize = 24.sp, backgroundColor = bg, foregroundColor = fg,
                    selectionBackgroundColor = if (dark) Color.White.copy(alpha = 0.22f) else Color.Black.copy(alpha = 0.16f), selectionForegroundColor = fg,
                    keyboardEnabled = true, showSoftKeyboard = session.typing, focusRequester = focus, onTerminalTap = { session.typing = true; runCatching { focus.requestFocus() } },
                    modifierManager = session, onHyperlinkClick = { link -> if (link.startsWith("https://") || link.startsWith("http://")) context.browse(link) },
                    resizeSuspended = slides,
                )
            }
        }
        if (shown) TerminalKeys(session)
    }
}

/** Esc, Tab, Ctrl and the arrows; then what shells use most and the function keys. A key that is held goes on being pressed. */
@Composable
private fun TerminalKeys(session: TermSession) = KeyRow({ session.typing = false }) {
    // The emulator knows which form of an arrow the program asked for.
    fun press(key: Int) = session.emulator.dispatchKey(0, key)
    KeyCap("Esc") { press(VTermKey.ESCAPE) }
    KeyCap("Tab") { press(VTermKey.TAB) }
    KeyCap("Ctrl", on = session.ctrl) { session.ctrl = !session.ctrl }
    KeyCap("Left", icon = Icons.ArrowLeft, repeats = true) { press(VTermKey.LEFT) }
    KeyCap("Down", icon = Icons.ArrowDown, repeats = true) { press(VTermKey.DOWN) }
    KeyCap("Up", icon = Icons.ArrowUp, repeats = true) { press(VTermKey.UP) }
    KeyCap("Right", icon = Icons.ArrowRight, repeats = true) { press(VTermKey.RIGHT) }
    for (text in listOf("|", "/", "-", "~")) KeyCap(text) { session.typed(text.toByteArray()) }
    var open by remember { mutableStateOf(false) }
    Box {
        KeyCap("Function Keys", shows = "F1…") { open = true }
        MenuPopup(open, { open = false }) { for (n in 1..10) MenuItem("F$n") { press(VTermKey.FUNCTION_0 + n) } }
    }
}
