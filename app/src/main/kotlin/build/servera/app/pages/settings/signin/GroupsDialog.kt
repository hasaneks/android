package build.servera.app.pages.settings.signin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import build.servera.app.model.LocalHome
import build.servera.app.pages.settings.JoinRolePicker
import build.servera.app.pages.settings.ProblemNote
import build.servera.app.pages.settings.TickRow
import build.servera.app.pages.settings.rememberProof
import build.servera.core.settings.GroupMapping
import build.servera.core.settings.SaveProvider
import build.servera.core.settings.SignInProvider
import build.servera.core.settings.saveProvider
import build.servera.design.Button
import build.servera.design.CancelButton
import build.servera.design.DialogFrame
import build.servera.design.Field
import build.servera.design.FormField
import build.servera.design.IconButton
import build.servera.design.Icons
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.LocalWide
import build.servera.design.PickerButton
import build.servera.design.WorkButton
import kotlinx.coroutines.CancellationException
import java.util.UUID

private data class Line(val id: Int, val group: String = "", val workspace: UUID? = null, val role: String = "member")

/** A provider's groups that give workspaces. A membership made by hand is never changed by them. */
@Composable
fun GroupsDialog(provider: SignInProvider, saved: () -> Unit) {
    val home = LocalHome.current
    val workspaces = home.session.workspaces
    val wide = LocalWide.current
    val dismiss = LocalDismiss.current
    val proof = rememberProof()
    // Opened without any, it starts with one to fill in.
    var lines by remember { mutableStateOf(provider.groupMappings.mapIndexed { i, g -> Line(i, g.group, g.workspaceId, g.role) }.ifEmpty { listOf(Line(0)) }) }
    var next by remember { mutableIntStateOf(lines.size) }
    var only by remember { mutableStateOf(provider.requireGroup == true) }
    var claim by remember { mutableStateOf(provider.groupsClaim.orEmpty()) }
    var failure by remember { mutableStateOf<Throwable?>(null) }
    val named = lines.mapNotNull { line ->
        val workspace = line.workspace ?: workspaces.firstOrNull()?.id
        if (line.group.isBlank() || workspace == null) null else GroupMapping(line.group.trim(), workspace, line.role)
    }
    fun change(line: Line) { lines = lines.map { if (it.id == line.id) line else it } }

    @Composable fun row(line: Line) {
        @Composable fun remove() = IconButton(Icons.X, "Remove ${line.group.ifEmpty { "this group" }}", 16.dp) { lines = lines.filter { it.id != line.id } }
        @Composable fun group(modifier: Modifier) = Field("Group", line.group, { change(line.copy(group = it)) }, prompt = "engineering", modifier = modifier)
        @Composable fun workspace(modifier: Modifier) =
            PickerButton("Workspace", line.workspace ?: workspaces.firstOrNull()?.id, workspaces.map { it.id to it.name }, asField = true, modifier = modifier) { change(line.copy(workspace = it)) }
        @Composable fun role() = JoinRolePicker(line.role, Modifier.width(124.dp)) { change(line.copy(role = it)) }
        if (wide) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { group(Modifier.weight(1f)); workspace(Modifier.weight(1f)); role(); remove() }
        else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { group(Modifier.weight(1f)); remove() }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { workspace(Modifier.weight(1f)); role() }
        }
    }

    DialogFrame("Groups of ${provider.name}", "Whoever joins a group gets its workspace, and loses it on leaving.", actions = listOf(
        { CancelButton() },
        {
            WorkButton("Save", Kind.Primary) {
                failure = null
                val body = SaveProvider.of(provider).copy(groupMappings = named, requireGroup = named.isNotEmpty() && only, groupsClaim = claim.trim().ifEmpty { null })
                try {
                    proof.run { home.client.saveProvider(body, provider) }
                    dismiss()
                    saved()
                } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = e }
            }
        },
    )) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(if (wide) 8.dp else 16.dp)) {
                for (line in lines) key(line.id) { row(line) }
                Box(Modifier.offset(x = (-14).dp)) { Button("Add Group", Kind.Ghost, icon = Icons.Plus) { lines = lines + Line(next++) } }
            }
            if (named.isNotEmpty()) {
                TickRow("Only people in these groups can sign in", only) { only = !only }
                FormField(if (provider.kind == "saml") "Groups attribute" else "Groups claim") { Field("Groups claim", claim, { claim = it }, prompt = "groups") }
            }
            ProblemNote(failure, "sign-in")
        }
    }
}
