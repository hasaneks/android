package build.servera.app.pages.settings.backups

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import build.servera.app.model.LocalHome
import build.servera.app.pages.logs.rememberHandedFile
import build.servera.app.pages.settings.Identified
import build.servera.app.pages.settings.IdentityGate
import build.servera.app.pages.settings.domains.hostOf
import build.servera.core.settings.KitSaved
import build.servera.core.settings.RecoveryKey
import build.servera.core.settings.StorageTarget
import build.servera.design.CopyField
import build.servera.design.DialogFrame
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.WorkButton
import java.time.Instant

/**
 * The recovery kit: one text file with the key that opens the copies elsewhere, saved where the person says. It
 * counts as saved once somebody says that it is kept away from the server; fetching it is written in the
 * activity log. The app keeps no copy of the key.
 */
@Composable
fun RecoveryKitDialog(savedAt: Instant?, target: StorageTarget?, saved: (Instant) -> Unit) {
    val home = LocalHome.current
    val dismiss = LocalDismiss.current
    val file = rememberHandedFile()
    val gate = remember { IdentityGate(home.client) }
    // It left the app in this dialog.
    var has by remember { mutableStateOf(false) }

    suspend fun get() {
        var key: RecoveryKey? = null
        gate.run { key = home.client.get("/settings/recovery-key") }
        val host = hostOf(home.installation.server) ?: "servera"
        if (file.give((key ?: return).kit(target, host), "servera-recovery-kit-$host.txt")) has = true
    }

    Identified(gate) {
        val again = has || savedAt != null
        DialogFrame(
            "Recovery Kit",
            "Copies elsewhere are encrypted. If this server is lost, only the key in this file opens them: keep it in a password manager or printed, never only here.",
            actions = buildList {
                add { WorkButton(if (again) "Download Again" else "Download", if (again) Kind.Secondary else Kind.Primary) { get() } }
                if (has) add {
                    WorkButton("I’ve Saved It", Kind.Primary) {
                        saved(home.client.call<KitSaved>("POST", "/settings/recovery-key/saved").kitSavedAt)
                        dismiss()
                    }
                }
            },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Servera’s own backup needs its secret key too. Read it on the server, and keep it with the file.", Step.Body, ink = Inks.FgMuted)
                CopyField("grep SERVERA_SECRET_KEY /opt/servera/.env")
            }
        }
    }
}
