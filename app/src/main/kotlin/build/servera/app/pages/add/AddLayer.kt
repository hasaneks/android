package build.servera.app.pages.add

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import build.servera.app.model.LocalHome
import build.servera.app.model.ProjectModel
import build.servera.design.Dialog
import build.servera.design.FloatLayer
import build.servera.design.LocalDismiss
import build.servera.design.LocalWide
import build.servera.design.largeType

/** Add, over the project: a sheet of one size on a phone, whatever is asked, and a floating panel on a wide window. */
@Composable
fun AddLayer(project: ProjectModel, start: String, close: () -> Unit) {
    val work = LocalHome.current.route.work
    val gone = { work.remove("add over"); close() }
    if (!LocalWide.current) Dialog(gone, scrolls = false) {
        val leave = LocalDismiss.current
        Box(Modifier.padding(top = 8.dp).then(if (largeType) Modifier.fillMaxHeight(0.92f) else Modifier.height(ADD_HEIGHT + 8.dp))) { AddSurface(project, start, done = gone, leave = leave) }
    } else BoxWithConstraints(Modifier.fillMaxSize()) {
        FloatLayer(gone, dims = true, modifier = Modifier.padding(top = maxHeight * 0.12f, start = 16.dp, end = 16.dp, bottom = 16.dp).width((maxWidth - 32.dp).coerceIn(320.dp, 640.dp))) {
            AddSurface(project, start, done = gone, leave = gone)
        }
    }
}
