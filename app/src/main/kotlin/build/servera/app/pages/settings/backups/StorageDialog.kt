package build.servera.app.pages.settings.backups

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import build.servera.app.model.LocalHome
import build.servera.app.pages.settings.Identified
import build.servera.app.pages.settings.IdentityGate
import build.servera.core.backups.StorageProblem
import build.servera.core.said
import build.servera.core.settings.StorageDraft
import build.servera.core.settings.StorageHostKey
import build.servera.core.settings.StorageProvider
import build.servera.core.settings.StorageTarget
import build.servera.core.settings.saveStorage
import build.servera.core.settings.storageHostKey
import build.servera.design.Button
import build.servera.design.CancelButton
import build.servera.design.DialogButton
import build.servera.design.DialogFrame
import build.servera.design.Field
import build.servera.design.FormField
import build.servera.design.Icon
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.Medium
import build.servera.design.Motion
import build.servera.design.PickLine
import build.servera.design.PickList
import build.servera.design.PickerButton
import build.servera.design.QuestionFrame
import build.servera.design.Size
import build.servera.design.Step
import build.servera.design.Switch
import build.servera.design.Text
import build.servera.design.TextArea
import build.servera.design.TroubleNote
import build.servera.design.WorkButton
import build.servera.design.largeType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

private enum class Part { Pick, Details, Trust }
private class Refusal(/** It was the server's identity that was asked for. */ val asking: Boolean, val answer: String)

/**
 * Where a copy of every backup goes: whose storage it is, what that one needs, and for an SFTP server its
 * identity. Saving writes a test file there, reads it back and deletes it. `trouble`: why copies do not arrive
 * there now, as the storage says it.
 */
@Composable
fun StorageDialog(current: StorageTarget?, trouble: String?, saved: suspend () -> Unit, remove: () -> Unit) {
    val client = LocalHome.current.client
    val dismiss = LocalDismiss.current
    val gate = remember { IdentityGate(client) }
    // What it was opened for stays while it is open; all of it stands over the question of who it is, which takes the form's place.
    val before = remember { current }
    val first = remember { StorageDraft.of(before) }
    var step by remember { mutableStateOf(if (before == null) Part.Pick else Part.Details) }
    var draft by remember { mutableStateOf(first) }
    var offered by remember { mutableStateOf<StorageHostKey?>(null) }
    // The server answers with another key than the one that was trusted before.
    var changed by remember { mutableStateOf(false) }
    var works by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var refusal by remember { mutableStateOf<Refusal?>(null) }
    var tried by remember { mutableStateOf(false) }
    var advanced by remember { mutableStateOf(first.unusual) }
    LaunchedEffect(works) { if (works) { delay(2400); works = false } }

    fun change(next: StorageDraft) {
        if (next == draft) return
        if (!busy) refusal = null
        if (next.provider != draft.provider) advanced = next.unusual else if (next.insecure && !draft.insecure) advanced = true
        draft = next
    }

    /** An SFTP server shows its key before anyone signs in; it is trusted once somebody has compared it. */
    suspend fun ask() {
        busy = true
        try {
            offered = client.storageHostKey(draft)
            step = Part.Trust
        } catch (e: CancellationException) { throw e } catch (e: Exception) { refusal = Refusal(true, e.said) } finally { busy = false }
    }

    suspend fun save() {
        busy = true
        val sent = draft
        try {
            gate.run { client.saveStorage(sent, before) }
        } catch (e: CancellationException) { step = Part.Details; throw e } catch (e: Exception) {
            // Who it is has been settled: what is wrong now is mended in the form.
            step = Part.Details
            if (StorageProblem.speaksPlain(e.said)) advanced = true
            if (sent.provider.isSFTP && "does not match the pinned key" in e.said) { changed = true; ask() } else refusal = Refusal(false, e.said)
            return
        } finally { busy = false }
        saved()
        if (before != null && sent == first) works = true else dismiss()
    }

    suspend fun submit() {
        refusal = null
        tried = true
        if (draft.needsTrust) ask() else save()
    }

    Identified(gate) {
        when (step) {
            Part.Pick -> DialogFrame("Where Should Copies Go?", "Backups and buckets, encrypted before they leave.") {
                PickList {
                    for (p in StorageProvider.entries) PickLine(p.label, p.note, press = {
                        if (draft.provider != p) change(StorageDraft(p))
                        step = Part.Details
                    }) { StorageMark(p) }
                }
            }
            Part.Details -> {
                val same = before != null && draft == first
                DialogFrame(if (before == null) draft.provider.label else "Copies Elsewhere", actions = buildList {
                    if (before == null) add { DialogButton("Back", enabled = !busy) { refusal = null; step = Part.Pick } }
                    else {
                        add { DialogButton("Remove…", Kind.Ghost, enabled = !busy, onClick = remove) }
                        add { CancelButton() }
                    }
                    add { WorkButton(if (works) "It Works" else if (before == null) "Connect" else if (same) "Test" else "Save", Kind.Primary, icon = if (works) Icons.Check else null) { submit() } }
                }) {
                    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
                        if (before != null) FormField("Storage") {
                            PickerButton("Storage", draft.provider, StorageProvider.entries.map { it to it.label }, asField = true) { p ->
                                if (p != draft.provider) change(if (p == first.provider) first else StorageDraft(p))
                            }
                        }
                        StorageFields(draft, stored = draft.keepsSecret(before), fresh = before == null, ::change)
                        StorageAdvanced(draft, without = remember(draft.provider) { draft.insecure }, advanced, { advanced = it }, ::change)
                        if (!busy && !works) {
                            // Until something is tried or changed, why the last copy did not arrive.
                            val r = refusal
                            if (r != null) Trouble(StorageProblem.answer(r.answer), if (r.asking) "It does not answer as an SFTP server does" else "A test file could not be written there and read back")
                            else if (same && !tried && !trouble.isNullOrEmpty()) Trouble(trouble, "The last copy did not arrive")
                        }
                        if (draft.moves(before)) Text("The backups of the last two weeks are copied there. What is at the old place stays there.", Step.Body, ink = Inks.FgMuted)
                    }
                }
            }
            Part.Trust -> DialogFrame(
                if (changed) "It Has Another Identity Now" else "Is This Your Server?",
                if (changed) "Trust it only if you know why: it was reinstalled, or it moved. Otherwise somebody else may be answering for it."
                else "Compare this fingerprint with the one your provider shows. From now on Servera connects to no other.",
                warning = changed,
                actions = listOf(
                    { DialogButton("Back", enabled = !busy) { step = Part.Details } },
                    {
                        WorkButton("Trust", Kind.Primary) {
                            val key = offered ?: return@WorkButton
                            draft = draft.copy(hostKey = key.hostKey, keyFor = draft.address)
                            save()
                        }
                    },
                ),
            ) {
                offered?.let { key ->
                    SelectionContainer {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(key.fingerprint, Step.Body, ink = Inks.Fg, mono = true)
                            Text("${key.type}, ${draft.address}", Step.Caption, ink = Inks.FgMuted)
                        }
                    }
                }
            }
        }
    }
}

/** What a storage did not do, what to do about it, and its own answer folded away. */
@Composable
private fun Trouble(answer: String, otherwise: String) {
    val problem = StorageProblem.of(answer) ?: StorageProblem(otherwise)
    TroubleNote(problem.summary, problem.fix.ifEmpty { null }, answer.takeIf { it != problem.summary })
}

private fun wants(words: String, text: String, kept: Boolean = false): String? = if (kept || text.isNotBlank()) null else words

/** What this kind of storage needs. `stored`: a secret is stored that still fits what is written. `fresh`: the first field takes the keyboard. */
@Composable
private fun StorageFields(draft: StorageDraft, stored: Boolean, fresh: Boolean, change: (StorageDraft) -> Unit) {
    val keeps = if (stored) "Leave it empty to keep the saved one." else null
    val unchanged = if (stored) "Unchanged" else ""
    if (draft.provider.isSFTP) {
        val box = draft.provider == StorageProvider.Hetzner
        @Composable fun host(modifier: Modifier) = FormField("Host", if (box && !stored) "Its SSH Support has to be on in Hetzner’s console." else null, wants = wants("Enter the host", draft.host), modifier = modifier) {
            Field("Host", draft.host, { change(draft.host(it)) }, if (box) "u123456.your-storagebox.de" else "backup.example.com", focusesFirst = fresh, keyboard = KeyboardType.Uri)
        }
        @Composable fun port(modifier: Modifier) = FormField("Port", modifier = modifier) {
            Field("Port", if (draft.port > 0) "${draft.port}" else "", { typed -> change(draft.copy(port = typed.filter { it in '0'..'9' }.take(5).toIntOrNull() ?: 0)) }, keyboard = KeyboardType.Number)
        }
        if (box) host(Modifier)
        else if (largeType) { host(Modifier); port(Modifier) }
        else Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { host(Modifier.weight(1f)); port(Modifier.width(96.dp)) }
        FormField("Username", wants = wants("Enter the username", draft.user)) { Field("Username", draft.user, { change(draft.copy(user = it)) }) }
        Box(Modifier.fillMaxWidth()) {
            if (draft.usesKey) FormField("Private key", keeps ?: "OpenSSH or PEM, without a passphrase.", wants = wants("Paste the key", draft.privateKey, stored)) {
                TextArea("Private key", draft.privateKey, { change(draft.copy(privateKey = it)) }, if (stored) unchanged else "-----BEGIN OPENSSH PRIVATE KEY-----", mono = true, lines = 4..6)
            } else FormField("Password", keeps, wants = wants("Enter the password", draft.password, stored)) {
                Field("Password", draft.password, { change(draft.copy(password = it)) }, unchanged, secure = true)
            }
            Box(Modifier.align(Alignment.TopEnd).offset(x = 16.dp, y = (-12).dp)) { Button(if (draft.usesKey) "Use a Password" else "Use a Private Key", Kind.Ghost) { change(draft.copy(usesKey = !draft.usesKey)) } }
        }
        return
    }
    when (draft.provider) {
        StorageProvider.S3 -> FormField("Endpoint", wants = wants("Enter the endpoint", draft.place)) {
            Field("Endpoint", draft.place, { change(draft.endpoint(it)) }, "s3.example.com", focusesFirst = fresh, keyboard = KeyboardType.Uri)
        }
        else -> {
            val account = draft.provider == StorageProvider.R2
            val name = if (account) "Account ID" else "Region"
            FormField(name, if (draft.place.isBlank()) null else draft.provider.endpoint(draft.place), wants = wants(if (account) "Enter the ID" else "Enter the region", draft.place)) {
                Field(name, draft.place, { change(draft.copy(place = it)) }, if (account) "" else if (draft.provider == StorageProvider.Backblaze) "eu-central-003" else "eu-central-1", focusesFirst = fresh)
            }
        }
    }
    FormField("Bucket", wants = wants("Enter the bucket", draft.bucket)) { Field("Bucket", draft.bucket, { change(draft.copy(bucket = it)) }) }
    FormField("Access key", wants = wants("Enter the access key", draft.accessKey)) { Field("Access key", draft.accessKey, { change(draft.copy(accessKey = it)) }) }
    FormField("Secret key", keeps, wants = wants("Enter the secret key", draft.secretKey, stored)) { Field("Secret key", draft.secretKey, { change(draft.copy(secretKey = it)) }, unchanged, secure = true) }
}

/** What most storages leave alone. It is open where something in it is not as usual. `without`: it was already without the protection when the form opened. */
@Composable
private fun StorageAdvanced(draft: StorageDraft, without: Boolean, open: Boolean, turn: (Boolean) -> Unit, change: (StorageDraft) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    val angle by animateFloatAsState(if (open) 90f else 0f, Motion.surface(), label = "turn")
    Row(Modifier.clickable { turn(!open) }.semantics { stateDescription = if (open) "Expanded" else "Collapsed" }.heightIn(min = Size.Target), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        Text("Advanced", Step.Body, Medium, Inks.FgMuted)
        Icon(Icons.ChevronRight, 16.dp, Inks.FgMuted, Modifier.rotate(angle))
    }
    if (!open) return@Column
    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        FormField("Folder") { Field("Folder", draft.prefix, { change(draft.copy(prefix = it)) }, "servera") }
        if (draft.provider == StorageProvider.S3) {
            FormField("Region") { Field("Region", draft.region, { change(draft.copy(region = it)) }, "Found by itself") }
            Toggle("Path-style addresses", draft.pathStyle) { change(draft.copy(pathStyle = it)) }
        }
        // Only what stands on one's own network is ever tried without it: a provider always has it.
        if (draft.provider == StorageProvider.Sftp || draft.provider == StorageProvider.S3 || without) {
            val sftp = draft.provider.isSFTP
            Toggle(if (sftp) "Skip the identity check" else "Plain HTTP", draft.insecure, "For tests on your own network only: anyone in between could read the ${if (sftp) "password" else "access key"}.") { change(draft.copy(insecure = it)) }
        }
    }
}

@Composable
private fun Toggle(title: String, on: Boolean, note: String? = null, change: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
    Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
        Text(title, Step.Body, Medium, Inks.Fg)
        if (note != null) Text(note, Step.Caption, ink = if (on) Inks.Danger else Inks.FgSubtle)
    }
    Switch(on, title, onChange = change)
}

/** New backups then stay where they are made. */
@Composable
fun RemoveStorageQuestion(target: StorageTarget, removed: suspend () -> Unit) {
    val home = LocalHome.current
    val dismiss = LocalDismiss.current
    val gate = remember { IdentityGate(home.client) }
    val name = remember { target.name }
    Identified(gate) {
        QuestionFrame("Remove $name?", "Remove", "New backups then stay on your own servers. The copies that are there already are not deleted.") {
            gate.run { home.client.delete("/settings/backup-target") }
            dismiss()
            home.toasts.show("$name removed")
            removed()
        }
    }
}
