package build.servera.app.pages.code

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import build.servera.app.pages.service.act
import build.servera.design.Icon
import build.servera.design.IconButton
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.Medium
import build.servera.design.Size
import build.servera.design.Step
import build.servera.design.Text
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The row of keys over a phone's keyboard, with the way to put the keyboard away. */
@Composable
fun KeyRow(hide: () -> Unit, modifier: Modifier = Modifier, keys: @Composable RowScope.() -> Unit) {
    // Over the keyboard there is no room for large type.
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, minOf(density.fontScale, 1f))) {
        Row(modifier.fillMaxWidth().background(Inks.Surface.color).height(52.dp).padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            // Tight enough that the narrowest phone shows all four arrows of a terminal.
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically, keys)
            // It takes no focus: the keyboard belongs to what is typed in.
            IconButton(Icons.ChevronDown, "Hide Keyboard", 20.dp, onClick = hide)
        }
    }
}

/** One key: a word on a cap, or what it `shows` instead. `repeats`: held, it goes on. `on`: it is held down for the next key. */
@Composable
fun KeyCap(title: String, modifier: Modifier = Modifier, on: Boolean? = null, mono: Boolean = false, icon: Icons? = null, shows: String = title, repeats: Boolean = false, press: () -> Unit) {
    val act by rememberUpdatedState(press)
    var down by remember { mutableStateOf(false) }
    val lit = on == true
    Box(
        modifier.height(Size.Target).pointerInput(repeats) {
            detectTapGestures(onPress = {
                down = true
                if (!repeats) { if (tryAwaitRelease()) act() } else coroutineScope {
                    act()
                    val going = launch { delay(400); while (true) { act(); delay(60) } }
                    tryAwaitRelease()
                    going.cancel()
                }
                down = false
            })
        }.semantics(mergeDescendants = true) {
            contentDescription = title
            role = Role.Button
            if (on != null) selected = on
            onClick { act(); true }
        },
        Alignment.Center,
    ) {
        Box(Modifier.alpha(if (down) 0.5f else 1f).background((if (lit) Inks.Accent else Inks.Surface2).color, CircleShape).defaultMinSize(40.dp, 38.dp).padding(horizontal = 10.dp), Alignment.Center) {
            val ink = if (lit) Inks.AccentFg else Inks.Fg
            if (icon != null) Icon(icon, 18.dp, ink) else Text(shows, if (mono) Step.Caption else Step.Body, Medium, ink, mono = mono, lines = 1, modifier = Modifier.clearAndSetSemantics {})
        }
    }
}
