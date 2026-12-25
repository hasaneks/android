package build.servera.app.frame

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import build.servera.design.Button
import build.servera.design.DialogFrame
import build.servera.design.Inks
import build.servera.design.PaneRow
import build.servera.design.PaneRows
import build.servera.design.ScrollsWithin
import build.servera.design.Step
import build.servera.design.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Someone else's work the app carries. `text` is a file of ThirdParty/licences, `terms` a page: Google's own terms are read where Google keeps them. */
class Licence(val name: String, val by: String, val licence: String, val text: String? = null, val terms: String? = null, /** The libraries it covers, as Gradle names them: a group, or a group and a name. */ vararg val libraries: String) {
    fun covers(library: String) = libraries.any { library == it || library.startsWith("$it:") || library.startsWith("$it.") }

    companion object {
        private const val APACHE = "Apache License 2.0"
        private const val APACHE_TEXT = "LICENSE-apache-2.0.txt"

        val all = listOf(
            Licence("AndroidX and Jetpack Compose", "The Android Open Source Project", APACHE, APACHE_TEXT, null, "androidx"),
            Licence("AndroidSVG", "Paul LeBeau, Cave Rock Software", APACHE, APACHE_TEXT, null, "com.caverock"),
            Licence("Bouncy Castle", "The Legion of the Bouncy Castle", "MIT License", "LICENSE-bouncycastle.txt", null, "org.bouncycastle"),
            Licence("Checker Framework annotations", "The Checker Framework developers", "MIT License", "LICENSE-checker-qual.txt", null, "org.checkerframework"),
            Licence("Devicon", "konpa and contributors", "MIT License", "LICENSE-devicon.txt"),
            Licence(
                "Google’s libraries for Android", "Google: Material Components, Firebase components, Data Transport, Dagger, Guava and others", APACHE, APACHE_TEXT, null,
                "com.google.android.datatransport", "com.google.android.material", "com.google.auto.value", "com.google.code.findbugs", "com.google.dagger", "com.google.errorprone", "com.google.firebase", "com.google.guava", "com.google.j2objc",
            ),
            Licence("Google Play services", "Google", "Android SDK terms", null, "https://developer.android.com/studio/terms", "com.google.android.gms", "com.google.android.odml"),
            Licence("Injection and nullness annotations", "Eclipse Foundation, JSR 330 and JSpecify", APACHE, APACHE_TEXT, null, "jakarta.inject", "javax.inject", "org.jspecify"),
            Licence("Kotlin", "JetBrains: Kotlin, kotlinx.coroutines and kotlinx.serialization", APACHE, APACHE_TEXT, null, "org.jetbrains"),
            Licence("libvterm", "Paul Evans, inside termlib", "MIT License", "LICENSE-libvterm.txt"),
            Licence("libyuv", "The LibYuv Project Authors, inside CameraX", "BSD License", "LICENSE-libyuv.txt"),
            Licence("Lucide", "Lucide contributors, and Cole Bemis for Feather", "ISC License", "LICENSE-lucide.txt"),
            Licence("ML Kit", "Google", "ML Kit terms", null, "https://developers.google.com/ml-kit/terms", "com.google.mlkit", "com.google.android.gms:play-services-mlkit-barcode-scanning"),
            Licence("OkHttp and Okio", "Square", APACHE, APACHE_TEXT, null, "com.squareup.okhttp3", "com.squareup.okio"),
            Licence("Protocol Buffers", "Google, inside Glance and DataStore", "BSD License", "LICENSE-protobuf.txt"),
            Licence("Public Suffix List", "Mozilla, inside OkHttp", "Mozilla Public License 2.0", null, "https://mozilla.org/MPL/2.0/"),
            Licence("SLF4J", "QOS.ch", "MIT License", "LICENSE-slf4j.txt", null, "org.slf4j"),
            Licence("termlib", "Kenny Root", APACHE, APACHE_TEXT, null, "org.connectbot"),
        )
    }
}

private fun read(context: Context, name: String) = context.assets.open(name).use { it.readBytes().decodeToString() }

/** Whose work the app carries, and under which licence. */
@Composable
fun LicencesDialog() {
    val context = LocalContext.current
    var open by remember { mutableStateOf<Licence?>(null) }
    val shown = open
    if (shown == null) DialogFrame("Licences", "The app is made with the work of others. The marks of products and companies belong to their owners.") {
        ScrollsWithin {
            PaneRows { for (it in Licence.all) PaneRow(it.name, "${it.by}\n${it.licence}", onClick = { if (it.terms != null) context.browse(it.terms) else open = it }) }
        }
    } else {
        BackHandler { open = null }
        val text by produceState("", shown) { value = withContext(Dispatchers.IO) { read(context, shown.text!!) } }
        DialogFrame(shown.name, shown.licence, actions = listOf({ Button("All Licences") { open = null } })) {
            ScrollsWithin(arrangement = Arrangement.spacedBy(8.dp)) { Text(text, Step.Caption, ink = Inks.FgMuted, modifier = Modifier.fillMaxWidth()) }
        }
    }
}
