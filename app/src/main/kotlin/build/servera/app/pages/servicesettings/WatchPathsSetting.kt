package build.servera.app.pages.servicesettings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import build.servera.core.JSONValue
import build.servera.core.servicesettings.RepositoryTree
import build.servera.design.Button
import build.servera.design.Dialog
import build.servera.design.Field
import build.servera.design.Icon
import build.servera.design.IconButton
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.LocalDismiss
import build.servera.design.MenuButton
import build.servera.design.MenuItem
import build.servera.design.MenuSection
import build.servera.design.Size
import build.servera.design.Step
import build.servera.design.Text

/** Which files a push has to change to be deployed: gitignore patterns, set in a dialog. */
@Composable
fun WatchPathsSetting() {
    val settings = LocalSettings.current
    var open by remember { mutableStateOf(false) }
    val paths = settings["source.watchPaths"].array.orEmpty().mapNotNull { it.string }
    val root = RepositoryTree.root(settings["source.rootDir"].string)
    // Without a pattern it is the directory that is built.
    val only = if (paths.isEmpty()) (if (root.isEmpty()) null else "/$root") else paths.singleOrNull()
    SettingRow(
        "Watch paths", waiting = settings.waiting("source.watchPaths"), value = only ?: if (paths.isEmpty()) "Everything" else "${paths.size} patterns", mono = only != null,
        modifier = Modifier.anchored("source.watchPaths"), onClick = if (settings.canEdit || paths.size > 1) { { open = true } } else null,
    )
    if (open) Dialog({ open = false }) { WatchPathsDialog(paths, root) }
}

@Composable
private fun WatchPathsDialog(now: List<String>, root: String) {
    val settings = LocalSettings.current
    val dismiss = LocalDismiss.current
    val tree = rememberTree()
    var paths by remember { mutableStateOf(now) }
    var text by remember { mutableStateOf("") }
    val typed = text.trim()
    fun with(pattern: String) = if (pattern.isEmpty() || pattern in paths) paths else paths + pattern
    fun add(pattern: String) { paths = with(pattern.trim()); text = "" }
    val patterns = remember(tree) { tree.patterns(root) }
    val offers = remember(patterns, typed, paths) { if (typed.isEmpty()) emptyList() else RepositoryTree.filter(patterns, typed, paths).take(6) }
    SettingForm(
        "Watch Paths", "A push is deployed only when it changes a file that matches. Without a pattern, ${if (root.isEmpty()) "every push is" else "every push that changes /\u2060$root is"}.",
        save = {
            val all = with(typed)
            settings.save("source.watchPaths", if (all.isEmpty()) JSONValue.Null else JSONValue.Arr(all.map(JSONValue::text)))
            dismiss()
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (settings.canEdit) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Field("Pattern", text, { text = it }, "Add a pattern, like /apps/api/**", mono = true, modifier = Modifier.weight(1f)) { add(text) }
                if (patterns.isNotEmpty()) MenuButton("Patterns from the repository", menu = {
                    MenuSection(tree.note, first = true) { for (it in RepositoryTree.filter(patterns, "", paths).take(80)) MenuItem(it) { add(it) } }
                }) { Box(Modifier.size(Size.Target), Alignment.Center) { Icon(Icons.Folder, 16.dp, Inks.FgMuted) } }
                if (typed.isNotEmpty()) Button("Add") { add(text) }
            }
            if (offers.isNotEmpty()) Column {
                for (it in offers) PickRow(action = { add(it) }) { Text(it, Step.Caption, ink = Inks.Fg, mono = true, lines = 1, overflow = TextOverflow.MiddleEllipsis) }
                tree.note?.let { Text(it, Step.Caption, ink = Inks.FgSubtle, modifier = Modifier.padding(vertical = 6.dp)) }
            }
            for (path in paths) key(path) {
                Row(Modifier.fillMaxWidth().heightIn(min = Size.Target).padding(start = 14.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    Text(path, Step.Caption, ink = Inks.Fg, mono = true, lines = 1, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.weight(1f))
                    if (settings.canEdit) IconButton(Icons.X, "Remove $path", 16.dp) { paths = paths - path }
                }
            }
        }
    }
}
