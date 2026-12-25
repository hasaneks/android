package build.servera.app.pages.add

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import build.servera.core.add.AddNames
import build.servera.core.said
import build.servera.design.CancelButton
import build.servera.design.DialogFrame
import build.servera.design.Field
import build.servera.design.FormField
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.WorkButton
import kotlinx.coroutines.CancellationException

/** What an empty project is called: nothing in it says, so a name is offered and can be changed. */
@Composable
fun NameProjectDialog(add: AddModel) {
    val dismiss = LocalDismiss.current
    var name by remember { mutableStateOf(AddNames.random()) }
    var problem by remember { mutableStateOf<String?>(null) }
    DialogFrame("New Empty Project", actions = listOf({ CancelButton() }, {
        WorkButton("Create", Kind.Primary) {
            try {
                add.make { empty(name.trim()) }
                dismiss()
            } catch (e: CancellationException) { throw e } catch (e: Exception) { problem = e.said }
        }
    })) {
        FormField("Name", error = problem, wants = if (name.isBlank()) "Enter a name" else null) {
            Field("Name", name, { name = it.take(80); problem = null }, wrong = problem != null, focusesFirst = true)
        }
    }
}
