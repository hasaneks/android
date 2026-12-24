package build.servera.app.pages.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import build.servera.core.settings.Agent
import build.servera.core.settings.ProviderPreset
import build.servera.core.settings.outline
import build.servera.design.Icon
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.MarkImage

@Composable
private fun Small(size: Dp, content: @Composable () -> Unit) = Box(Modifier.size(size).clearAndSetSemantics { }, Alignment.Center) { content() }

/** Where code, images and messages come from or go to, by its own logo in its own colours. GitHub's is one colour and takes the text's; what has no logo has a mark. */
@Composable
fun BrandLogo(brand: String, size: Dp = 20.dp) = Small(size) {
    when (brand) {
        "github" -> MarkImage("logo-github", size, Inks.Fg.color)
        "gitlab", "gitea", "forgejo", "docker", "slack", "discord", "telegram" -> MarkImage("brand-$brand", size)
        "email" -> Icon(Icons.Mail, size, Inks.Fg)
        "webhook" -> Icon(Icons.Webhook, size, Inks.Fg)
        "git" -> Icon(Icons.GitBranch, size, Inks.FgMuted)
        else -> Icon(Icons.Package, size, Inks.FgMuted)
    }
}

/** An agent's own mark, bare like every icon; one without a colour of its own takes the text's. */
@Composable
fun AgentMark(agent: Agent?, size: Dp = 20.dp) = Small(size) {
    when (agent) {
        null -> Icon(Icons.Braces, size, Inks.FgMuted)
        Agent.VSCode, Agent.Gemini -> MarkImage("agent-${agent.id}", size)
        Agent.Claude -> MarkImage("agent-claude", size, Color(0xFFD97757))
        else -> MarkImage("agent-${agent.id}", size, Inks.Fg.color)
    }
}

/** Whose accounts people sign in with. */
@Composable
fun ProviderMark(preset: ProviderPreset, size: Dp = 20.dp) = Small(size) {
    val outline = preset.outline
    if (preset == ProviderPreset.GitHub) MarkImage("logo-github", size, Inks.Fg.color)
    else if (outline != null) Outline(outline, Inks.Fg.color, size)
    else Icon(if (preset == ProviderPreset.Saml) Icons.ShieldCheck else Icons.KeyRound, size, Inks.FgMuted)
}

/** A mark of one colour, drawn on a grid of 24. */
@Composable
fun Outline(outline: String, color: Color, size: Dp) {
    val path = remember(outline) { PathParser().parsePathString(outline).toPath().apply { fillType = PathFillType.EvenOdd } }
    Canvas(Modifier.size(size)) { scale(this.size.width / 24, Offset.Zero) { drawPath(path, color) } }
}
