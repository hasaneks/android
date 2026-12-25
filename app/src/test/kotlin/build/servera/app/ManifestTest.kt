package build.servera.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Properties

/** The manifest as the app is built with it, the libraries' own parts included. */
class ManifestTest {
    private val merged = Properties().run {
        load(checkNotNull(ManifestTest::class.java.getResourceAsStream("/com/android/tools/test_config.properties")))
        File(getProperty("android_merged_manifest")).readText()
    }

    /** The dashboard's page that asks for a passkey ends there. */
    @Test fun `the confirmation finds its way back`() = assertTrue("android:host=\"confirmed\"" in merged)

    @Test fun `no library can send its usage to its maker`() {
        assertTrue("the code reader is in the app", "MlKitComponentDiscoveryService" in merged)
        assertFalse("TransportBackendDiscovery" in merged)
        assertFalse("CctBackendFactory" in merged)
    }
}
