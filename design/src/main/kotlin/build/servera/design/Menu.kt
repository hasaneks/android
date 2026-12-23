package build.servera.design

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import build.servera.core.Tone

private val LocalClose = compositionLocalOf<() -> Unit> { {} }

/** What opens a menu when it is pressed. */
@Composable
fun MenuButton(label: String, modifier: Modifier = Modifier, enabled: Boolean = true, menu: @Composable ColumnScope.() -> Unit, content: @Composable () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        Box(Modifier.clickable(null, null, enabled, role = Role.DropdownList) { open = true }.semantics { contentDescription = label }.alpha(if (enabled) 1f else 0.5f)) { content() }
        MenuPopup(open, { open = false }, menu)
    }
}

/** The menu itself, hung on what it is beside. */
@Composable
fun MenuPopup(open: Boolean, close: () -> Unit, menu: @Composable ColumnScope.() -> Unit) {
    val over = Inks.Surface.on(Ground.Over, LocalDark.current)
    DropdownMenu(open, close, shape = RoundedCornerShape(Corner.Menu.dp), containerColor = over, shadowElevation = 12.dp) {
        On(Ground.Over) { CompositionLocalProvider(LocalClose provides close) { Column(Modifier.widthIn(min = 200.dp, max = 320.dp)) { menu() } } }
    }
}

/** One line of a menu. With `checked` it is a choice, and says whether it is the one in force. */
@Composable
fun MenuItem(
    title: String, icon: Icons? = null, checked: Boolean? = null, danger: Boolean = false, note: String? = null, noteTone: Tone? = null, enabled: Boolean = true, onClick: () -> Unit,
) {
    val close = LocalClose.current
    Tinted(if (danger) Inks.Danger else Inks.Fg) {
        Row(
            Modifier.fillMaxWidth().pressRow(enabled) { close(); if (checked != true) onClick() }.semantics { if (checked != null) selected = checked }
                .heightIn(min = 46.dp).padding(horizontal = 16.dp, vertical = 8.dp),
            Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
        ) {
            if (checked != null) Box(Modifier.size(16.dp)) { if (checked) Icon(Icons.Check, 16.dp) }
            Column(Modifier.weight(1f)) {
                Text(title, Step.Body, lines = 2)
                if (note != null) Text(note, Step.Caption, ink = noteTone?.ink ?: Inks.FgMuted, lines = 2)
            }
            if (icon != null) Icon(icon, 18.dp, if (danger) Inks.Danger else Inks.FgMuted)
        }
    }
}

/** Lines of a menu that belong together, under a line that parts them from those before. */
@Composable
fun MenuSection(title: String? = null, first: Boolean = false, content: @Composable () -> Unit) {
    if (!first) Hairline(Modifier.padding(vertical = 4.dp))
    if (!title.isNullOrEmpty()) Text(title, Step.Caption, ink = Inks.FgMuted, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 2.dp))
    content()
}

/** Everything else that can be done with a row, behind ⋯. */
@Composable
fun RowMenu(label: String = "More", enabled: Boolean = true, menu: @Composable ColumnScope.() -> Unit) = MenuButton(label, enabled = enabled, menu = menu) {
    Box(Modifier.size(Size.Target), Alignment.Center) { Icon(Icons.Ellipsis, ink = Inks.FgMuted) }
}
