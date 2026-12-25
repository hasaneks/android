package build.servera.app

import build.servera.app.frame.Licence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** What the app carries is named in it, with a licence that can be read. */
class LicencesTest {
    private val shipped = System.getProperty("shipped").orEmpty().split(",").filter { it.isNotEmpty() }

    @Test fun `every library is covered`() {
        assertTrue("the build tells its libraries: $shipped", "org.connectbot:termlib" in shipped && shipped.size > 50)
        assertEquals(emptyList<String>(), shipped.filter { library -> Licence.all.none { it.covers(library) } })
    }

    @Test fun `every licence can be read`() {
        for (it in Licence.all) assertTrue(it.name, (it.text == null) != (it.terms == null))
        val texts = File("../ThirdParty/licences").listFiles().orEmpty().filter { it.readText().isNotBlank() }.map { it.name }.toSet()
        assertEquals(texts, Licence.all.mapNotNull { it.text }.toSet())
    }

    @Test fun `a name covers its own libraries only`() {
        val kotlin = Licence("Kotlin", "", "", "x", null, "org.jetbrains")
        assertTrue(kotlin.covers("org.jetbrains.kotlinx:atomicfu") && kotlin.covers("org.jetbrains:annotations"))
        assertTrue(!kotlin.covers("org.jetbrainsother:thing"))
    }
}
