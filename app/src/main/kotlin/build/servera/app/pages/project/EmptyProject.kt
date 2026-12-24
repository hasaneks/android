package build.servera.app.pages.project

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import build.servera.app.model.LocalHome
import build.servera.app.model.ProjectModel
import build.servera.app.pages.add.ADD_HEIGHT
import build.servera.app.pages.add.AddSurface
import build.servera.app.pages.add.mayAddTo
import build.servera.design.Corner
import build.servera.design.Depths
import build.servera.design.Ground
import build.servera.design.Inks
import build.servera.design.LocalPageInsets
import build.servera.design.LocalWide
import build.servera.design.On
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.depth

/** What stands on the map of a project with nothing in it: Add itself. */
@Composable
fun EmptyProject(project: ProjectModel) {
    val home = LocalHome.current
    val wide = LocalWide.current
    val insets = LocalPageInsets.current
    BoxWithConstraints(Modifier.fillMaxSize().padding(top = insets.calculateTopPadding(), bottom = insets.calculateBottomPadding()), Alignment.TopCenter) {
        if (!mayAddTo(project, home)) return@BoxWithConstraints Text("Nothing here yet", Step.Lead, ink = Inks.FgMuted, modifier = Modifier.align(Alignment.Center))
        val top = maxOf(if (wide) 16.dp else 8.dp, (maxHeight - ADD_HEIGHT) * 0.38f)
        val shape = RoundedCornerShape(Corner.Dialog.dp)
        On(Ground.Over) {
            Box(Modifier.padding(start = if (wide) 32.dp else 12.dp, end = if (wide) 32.dp else 12.dp, top = top, bottom = if (wide) 24.dp else 8.dp).widthIn(max = 640.dp).fillMaxWidth().depth(Depths.Raised, shape).clip(shape).background(Inks.Surface.color)) {
                AddSurface(project, leave = home.route::farther)
            }
        }
    }
}
