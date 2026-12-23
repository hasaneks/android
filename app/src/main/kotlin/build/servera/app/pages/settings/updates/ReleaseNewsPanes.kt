package build.servera.app.pages.settings.updates

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import build.servera.core.settings.Release
import build.servera.core.settings.ReleaseNews
import build.servera.core.settings.Version
import build.servera.design.ActionRow
import build.servera.design.DialogFrame
import build.servera.design.FoldRow
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.LinkedText
import build.servera.design.Pane
import build.servera.design.PaneRow
import build.servera.design.PaneRows
import build.servera.design.Step
import build.servera.design.layoutWider

/** As many entries as are read at a glance; the rest are asked for. */
private const val MANY = 6

/** What releases bring, on the page: first what has to be done or known, then one line for each new thing. */
@Composable
fun NewsPanes(releases: List<Release>, before: Boolean = true) {
    val news = remember(releases) { ReleaseNews.of(releases) }
    var all by remember { mutableStateOf(false) }
    val items = if (all || news.items.size <= MANY + 2) news.items else news.items.take(MANY)
    if (before && news.before.isNotEmpty()) Pane("Before you update") { for (text in news.before) NewsText(text, Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) }
    if (items.isNotEmpty() || news.text.isNotEmpty()) Pane("What’s new") {
        for (item in items) NewsRow(item)
        if (items.size < news.items.size) ActionRow("Show ${news.items.size - items.size} More", Icons.ChevronDown) { all = true }
        if (news.text.isNotEmpty()) NewsText(news.text, Modifier.padding(horizontal = 20.dp, vertical = 16.dp))
    }
}

/** One new thing in a line, and the rest of what its notes say when it is pressed. */
@Composable
private fun NewsRow(item: ReleaseNews.Item) {
    val kind = if (item.security) "Security" else null
    if (item.text.isEmpty()) PaneRow(item.title, value = kind) else FoldRow(item.title, kind) { NewsText(item.text) }
}

@Composable
private fun NewsText(text: String, modifier: Modifier = Modifier) = LinkedText(text, Step.Body, Inks.FgMuted, modifier.fillMaxWidth())

/** The same in a dialog, for reading again later. */
@Composable
fun NewsDialog(version: String, releases: List<Release>) {
    val news = remember(releases) { ReleaseNews.of(releases) }
    DialogFrame("What’s New in ${Version.plain(version)}") {
        if (news.items.isEmpty()) NewsText(news.text.ifEmpty { "Its release has no notes." })
        else Column(Modifier.layoutWider(20.dp)) { PaneRows { for (item in news.items) NewsRow(item) } }
    }
}
