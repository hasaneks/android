package build.servera.app.pages.code

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import build.servera.app.model.InstallationHome
import build.servera.app.pages.service.open
import build.servera.core.code.FnDraft
import build.servera.core.code.FnRequest
import java.util.UUID

/** What was written on one function and is not deployed, and what its page shows. It outlives the page, not the app: code can hold secrets. */
@Stable
class FnDesk private constructor() {
    var draft by mutableStateOf(FnDraft())
    var open by mutableStateOf<String?>(null)
    var testing by mutableStateOf(false)
    var request by mutableStateOf(FnRequest())

    companion object {
        fun of(home: InstallationHome, service: UUID, environment: UUID?): FnDesk = home.keep("code $service $environment") { FnDesk() }
    }
}
