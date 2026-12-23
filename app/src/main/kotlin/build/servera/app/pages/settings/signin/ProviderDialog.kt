package build.servera.app.pages.settings.signin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import build.servera.app.model.LocalHome
import build.servera.app.pages.settings.JoinRolePicker
import build.servera.app.pages.settings.SideBySide
import build.servera.app.pages.settings.ProblemNote
import build.servera.app.pages.settings.ProviderMark
import build.servera.app.pages.settings.SetupStep
import build.servera.app.pages.settings.TickRow
import build.servera.app.pages.settings.rememberOpener
import build.servera.app.pages.settings.rememberProof
import build.servera.core.attempt
import build.servera.core.settings.GitHubStatus
import build.servera.core.settings.ProviderForm
import build.servera.core.settings.ProviderPreset
import build.servera.core.settings.SaveProvider
import build.servera.core.settings.SignInProvider
import build.servera.core.settings.SignInSettings
import build.servera.core.settings.saveProvider
import build.servera.design.Button
import build.servera.design.CancelButton
import build.servera.design.CopyField
import build.servera.design.DialogButton
import build.servera.design.DialogFrame
import build.servera.design.Field
import build.servera.design.FieldRow
import build.servera.design.FormField
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.PickLine
import build.servera.design.PickList
import build.servera.design.PickerButton
import build.servera.design.TextArea
import build.servera.design.TickLine
import build.servera.design.WorkButton
import kotlinx.coroutines.CancellationException
import java.util.UUID

/** Adding a provider: which one, then what to do there and what to bring back. Or one that exists, as it is saved. */
@Composable
fun ProviderDialog(settings: SignInSettings, provider: SignInProvider?, picked: ProviderPreset?, pick: (ProviderPreset?) -> Unit, saved: (SignInProvider) -> Unit) {
    val client = LocalHome.current.client
    var github by remember { mutableStateOf<GitHubStatus?>(null) }
    LaunchedEffect(Unit) { github = attempt { client.get<GitHubStatus>("/github") } }
    if (provider != null) return ProviderSheet(ProviderPreset.of(provider), provider, settings, github?.app, null, saved)
    if (picked != null) return key(picked) { ProviderSheet(picked, null, settings, github?.app, { pick(null) }, saved) }
    // Why GitHub cannot be picked, if it cannot: it signs in through the installation's one GitHub App.
    val without = if (settings.providers.any { it.kind == "github" }) "It is there already" else if (github != null && github?.app == null) "Needs a GitHub App first, in Sources" else null
    DialogFrame("Add Provider") {
        PickList {
            for (preset in ProviderPreset.entries) {
                if (preset == ProviderPreset.GitHub && without != null) TickLine(preset.label, false, note = without, enabled = false) { }
                else PickLine(preset.label, press = { pick(preset) }) { ProviderMark(preset) }
            }
        }
    }
}

private const val GUIDE = "https://github.com/servera-build/servera/blob/main/docs/guides/sign-in.md"

@Composable
private fun ProviderSheet(preset: ProviderPreset, provider: SignInProvider?, settings: SignInSettings, app: GitHubStatus.App?, back: (() -> Unit)?, saved: (SignInProvider) -> Unit) {
    val home = LocalHome.current
    val dismiss = LocalDismiss.current
    val open = rememberOpener()
    val proof = rememberProof()
    var form by remember { mutableStateOf(ProviderForm.of(preset, provider)) }
    var shared by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<Throwable?>(null) }

    suspend fun save() {
        if (preset == ProviderPreset.Microsoft && form.sharedTenant) { shared = true; return }
        failure = null
        try {
            val answer = proof.run { home.client.saveProvider(SaveProvider.of(preset, form, provider), provider) }
            dismiss()
            saved(answer)
        } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = e }
    }

    @Composable fun given() = Given(preset, provider, form, shared) { if (it.tenant != form.tenant) shared = false; form = it }
    @Composable fun name() = Plain(
        "Name", form.name, prompt = "Company account", hint = "The sign-in page says “Continue with ${form.name.ifEmpty { "…" }}”", wants = "Enter a name",
    ) { form = form.copy(name = it.take(40)) }

    DialogFrame(provider?.name ?: "Set Up ${preset.label}", actions = buildList {
        if (back != null) {
            add { DialogButton("Guide", Kind.Ghost) { open(GUIDE) } }
            add { DialogButton("Back", onClick = back) }
        } else add { CancelButton() }
        add { WorkButton(if (provider == null) "Add Provider" else "Save", Kind.Primary) { save() } }
    }) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            if (provider == null) {
                Walk(preset, settings, app) { given() }
                if (preset == ProviderPreset.Oidc || preset == ProviderPreset.Saml) name()
            } else { name(); given() }
            Who(preset, form) { form = it }
            ProblemNote(failure, "sign-in")
        }
    }
}

@Composable
private fun Plain(
    label: String, text: String, prompt: String = "", hint: String? = null, error: String? = null, wants: String? = null, secure: Boolean = false, address: Boolean = false, change: (String) -> Unit,
) = FormField(label, hint, error, if (text.isBlank()) wants else null) {
    Field(label, text, change, prompt, secure = secure, wrong = error != null, keyboard = if (address) KeyboardType.Uri else KeyboardType.Text)
}

/** What the provider gives back, by what that provider calls it. */
@Composable
private fun Given(preset: ProviderPreset, provider: SignInProvider?, form: ProviderForm, shared: Boolean, change: (ProviderForm) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
    @Composable fun client() {
        @Composable fun id() = Plain("Client ID", form.clientId, wants = "Enter the ID") { change(form.copy(clientId = it)) }
        val has = provider?.hasSecret == true
        @Composable fun secret() = Plain("Client secret", form.secret, hint = if (has) "Empty keeps the one it has" else null, wants = if (has) null else "Enter the secret", secure = true) { change(form.copy(secret = it)) }
        // Beside each other where they are pasted; a stored one is long, and is there to be read.
        if (provider == null) SideBySide(first = { id() }, second = { secret() }) else { id(); secret() }
    }
    when (preset) {
        ProviderPreset.GitHub -> {}
        ProviderPreset.Google -> client()
        ProviderPreset.Microsoft -> {
            Plain(
                "Directory (tenant) ID", form.tenant, prompt = "00000000-0000-0000-0000-000000000000",
                error = if (shared) "Everyone with a Microsoft account is in that one. Use the ID or the domain of your own." else null, wants = "Enter the ID",
            ) { change(form.copy(tenant = it)) }
            client()
        }
        ProviderPreset.Okta -> {
            Plain("Okta domain", form.okta, prompt = "example.okta.com", wants = "Enter the domain", address = true) { change(form.copy(okta = it)) }
            client()
        }
        ProviderPreset.Keycloak -> {
            SideBySide(
                first = { Plain("Keycloak address", form.keycloak, prompt = "auth.example.com", wants = "Enter the address", address = true) { change(form.copy(keycloak = it)) } },
                second = { Plain("Realm", form.realm, prompt = "master", wants = "Enter the realm") { change(form.copy(realm = it)) } },
            )
            client()
        }
        ProviderPreset.Oidc -> {
            Plain("Issuer", form.issuer, prompt = "https://auth.example.com", hint = "What stands before /.well-known/openid-configuration", wants = "Enter the issuer", address = true) { change(form.copy(issuer = it)) }
            client()
        }
        ProviderPreset.Saml -> {
            val has = provider?.hasSamlMetadata == true
            Box(Modifier.fillMaxWidth()) {
                if (form.pasted) FormField(
                    if (provider == null) "XML" else "Metadata XML", hint = if (has) "Empty keeps what it has" else null, wants = if (form.metadata.isBlank() && !has) "Paste the XML" else null,
                ) { TextArea("Metadata XML", form.metadata, { change(form.copy(metadata = it)) }, prompt = "<EntityDescriptor …>", mono = true, lines = 4..8) }
                else Plain(
                    if (provider == null) "URL" else "Metadata URL", form.metadataUrl, prompt = "https://idp.example.com/metadata",
                    hint = if (provider == null) null else "Read again on every save, for a renewed certificate", wants = "Enter the URL", address = true,
                ) { change(form.copy(metadataUrl = it)) }
                Box(Modifier.align(Alignment.TopEnd).offset(x = 16.dp, y = (-12).dp)) { Button(if (form.pasted) "Use Its URL" else "Paste XML", Kind.Ghost) { change(form.copy(pasted = !form.pasted)) } }
            }
        }
    }
}

/** Who may sign in with it, and whether they need an invitation. */
@Composable
private fun Who(preset: ProviderPreset, form: ProviderForm, change: (ProviderForm) -> Unit) {
    val workspaces = LocalHome.current.session.workspaces
    val some = form.domainList.isNotEmpty()
    Plain("Email domains", form.domains, prompt = "example.com", hint = if (some) "Nobody else can sign in with it" else "Empty: everyone who has an account or an invitation") { change(form.copy(domains = it)) }
    if (some) {
        val people: @Composable (Modifier) -> Unit = { m ->
            FormField("New people", modifier = m) {
                PickerButton<UUID?>("New people", form.join, listOf<Pair<UUID?, String>>(null to "Need an invitation") + workspaces.map { it.id to "Join ${it.name}" }, asField = true) { change(form.copy(join = it)) }
            }
        }
        val role: @Composable (Modifier) -> Unit = { m -> FormField("As", modifier = m) { JoinRolePicker(form.role) { change(form.copy(role = it)) } } }
        if (form.join == null) people(Modifier) else FieldRow(fields = arrayOf(people, role))
    }
    if (preset == ProviderPreset.Oidc) TickRow("Trust its email addresses", form.trust, note = "Only if you decide who has an account there") { change(form.copy(trust = !form.trust)) }
}

/** Where Servera is registered with each, what it is given there, and what comes back. */
@Composable
private fun Walk(preset: ProviderPreset, settings: SignInSettings, app: GitHubStatus.App?, given: @Composable () -> Unit) {
    @Composable fun redirect(number: Int, text: String) = SetupStep(number, text) { CopyField(settings.redirectUri) }
    when (preset) {
        ProviderPreset.Google -> {
            SetupStep(1, "In Google Cloud, open [Credentials](https://console.cloud.google.com/apis/credentials), then Create credentials → OAuth client ID → Web application")
            redirect(2, "Add this under Authorized redirect URIs")
            SetupStep(3, "Bring back what Google shows", given)
        }
        ProviderPreset.Microsoft -> {
            SetupStep(1, "In Microsoft Entra, open [App registrations](https://entra.microsoft.com/#view/Microsoft_AAD_RegisteredApps/ApplicationsListBlade), then New registration")
            redirect(2, "Choose Web as its platform, with this redirect URI")
            SetupStep(3, "Bring back the IDs from its Overview, and a new secret from Certificates & secrets", given)
        }
        ProviderPreset.Okta -> {
            SetupStep(1, "In the Okta Admin Console, open Applications, then Create App Integration → OIDC → Web Application")
            redirect(2, "Add this as its sign-in redirect URI")
            SetupStep(3, "Assign the people who may sign in, and bring back what Okta shows", given)
        }
        ProviderPreset.Keycloak -> {
            SetupStep(1, "In your realm, open Clients, then Create client, with client authentication on")
            redirect(2, "Add this under Valid redirect URIs")
            SetupStep(3, "Bring back the client’s ID, and its secret from the Credentials tab", given)
        }
        ProviderPreset.GitHub -> {
            val page = app?.permissionsUrl?.ifEmpty { null }
            redirect(1, "In the ${page?.let { "[GitHub App’s settings](${it.removeSuffix("/permissions")})" } ?: "GitHub App’s settings"}, add this as a callback URL")
            SetupStep(2, "Under ${page?.let { "[Permissions]($it)" } ?: "Permissions"}, set Account permissions → Email addresses to Read-only")
        }
        ProviderPreset.Oidc -> {
            SetupStep(1, "Register Servera with the provider as a web application")
            redirect(2, "Give it this redirect URI")
            SetupStep(3, "Bring back what it shows", given)
        }
        ProviderPreset.Saml -> {
            SetupStep(1, "Add Servera to the provider as a SAML application (in ADFS, a relying party trust)")
            SetupStep(2, "Give it these two") {
                FormField("Entity ID") { CopyField(settings.samlEntityId.orEmpty()) }
                FormField("ACS URL") { CopyField(settings.samlAcsUrl.orEmpty()) }
            }
            SetupStep(3, "Have it sign its assertions, and send the email address as the NameID or as mail")
            SetupStep(4, "Bring back its metadata", given)
        }
    }
}
