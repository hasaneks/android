package build.servera.app.pages.settings.agents

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import build.servera.app.pages.settings.AgentMark
import build.servera.core.code.Syntax
import build.servera.core.settings.Agent
import build.servera.core.settings.AgentWords
import build.servera.design.CodeBlock
import build.servera.design.Corner
import build.servera.design.DialogFrame
import build.servera.design.Inks
import build.servera.design.LocalWide
import build.servera.design.Segmented
import build.servera.design.Size

private enum class Way { Terminal, Token, File }

/** The commands the prompt has an agent run, for each agent, and the note for its repository. */
@Composable
fun ByHandDialog(origin: String) {
    // Null: another agent.
    var agent by remember { mutableStateOf<Agent?>(Agent.Claude) }
    var way by remember { mutableStateOf(Way.Terminal) }
    DialogFrame("Set Up ${agent?.label ?: "Another Agent"}") {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Marks(agent) { agent = it }
            Segmented("How", way, listOf(Way.Terminal to "Terminal", Way.Token to "Token", Way.File to "AGENTS.md")) { way = it }
            CodeBlock(when (way) { Way.Terminal -> AgentWords.commands(origin, agent); Way.Token -> AgentWords.withToken(origin, agent); Way.File -> AgentWords.file(origin) }, lang = if (way == Way.File) Syntax.Lang.Markdown else Syntax.Lang.Shell)
            if (way != Way.File && agent == null) CodeBlock(AgentWords.settings, title = "Its MCP settings", lang = Syntax.Lang.Json)
        }
    }
}

@Composable
private fun Marks(chosen: Agent?, choose: (Agent?) -> Unit) {
    val wide = LocalWide.current
    val haptics = LocalHapticFeedback.current
    Row(Modifier.fillMaxWidth().selectableGroup().semantics { contentDescription = "Agent" }, Arrangement.spacedBy(if (wide) 6.dp else 2.dp)) {
        for (agent in Agent.entries + null) {
            val on = agent == chosen
            Box(
                (if (wide) Modifier.width(52.dp) else Modifier.weight(1f)).clip(RoundedCornerShape(Corner.Control.dp)).background(if (on) Inks.Surface3.color else Color.Transparent)
                    .selectable(on, role = Role.RadioButton) { haptics.performHapticFeedback(HapticFeedbackType.SegmentTick); choose(agent) }
                    .semantics { contentDescription = agent?.label ?: "Another Agent" }.heightIn(min = Size.Target),
                Alignment.Center,
            ) { AgentMark(agent, 22.dp) }
        }
    }
}
