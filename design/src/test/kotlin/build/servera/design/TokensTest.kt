package build.servera.design

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import build.servera.core.JSONValue
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import kotlin.math.abs

/** The generated Kotlin says what shared/design-tokens.json says. Sizes of type are Android's own (Type.kt). */
class TokensTest {
    private val file = JSONValue.parse(File(System.getProperty("tokens")!!).readText())

    /** What an object of the generated file holds, by name. */
    private fun held(owner: Any): Map<String, Any> = owner.javaClass.declaredFields.filter { it.name != "INSTANCE" && !it.name.startsWith("$") }
        .associate { it.isAccessible = true; it.name to it.get(owner)!! }

    /** `danger-soft` is `DangerSoft` here. */
    private fun named(name: String) = name.split("-").joinToString("") { it.replaceFirstChar(Char::uppercase) }

    private fun group(name: String) = file[name].obj!!.mapKeys { named(it.key) }

    /** The same, but for a rounded step of a channel. */
    private fun same(what: String, told: String, here: Color) {
        val a = told.removePrefix("#").toLong(16).toInt(); val b = here.toArgb()
        for (shift in listOf(24, 16, 8, 0)) if (abs((a ushr shift and 0xFF) - (b ushr shift and 0xFF)) > 1) {
            throw AssertionError("$what is $told in shared/design-tokens.json and #%08X here".format(b))
        }
    }

    @Test fun colours() {
        val told = group("colors"); val here = held(Inks)
        assertEquals(told.keys, here.keys)
        for ((name, value) in told) for ((ground, key) in listOf(Ground.Page to null, Ground.Pane to "onPane", Ground.Over to "onOver", Ground.OverPane to "onOverPane")) {
            // A ground that is not named changes nothing.
            val at = if (key == null) value else value[key].takeUnless { it.isNull } ?: continue
            val ink = here.getValue(name) as Ink
            same("$name on $ground, light,", at["light"].string!!, ink.on(ground, false))
            same("$name on $ground, dark,", at["dark"].string!!, ink.on(ground, true))
        }
    }

    @Test fun shadows() {
        val told = group("shadows"); val here = held(Depths)
        assertEquals(told.keys, here.keys)
        for ((name, value) in told) for ((key, layers) in (here.getValue(name) as Depth).let { listOf("light" to it.light, "dark" to it.dark) }) {
            val want = value[key].array!!
            assertEquals("$name, $key", want.size, layers.size)
            for ((a, b) in want.zip(layers)) {
                assertEquals("$name, $key", listOf("x", "y", "blur", "spread").map { a[it].double!!.toFloat() }, listOf(b.x, b.y, b.blur, b.spread))
                same("$name, $key,", a["color"].string!!, b.shade.color)
            }
        }
    }

    @Test fun cornersAndMotion() {
        assertEquals(group("corners").mapValues { it.value.double!!.toFloat() }, held(Corner))
        val motion = held(MotionTokens)
        assertEquals(
            group("easings").map { (name, v) -> "Ease$name" to v.array!!.map { it.double!!.toFloat() }.let { CubicBezierEasing(it[0], it[1], it[2], it[3]) } }.toMap() +
                group("durations").map { (name, v) -> "${name}Time" to v.double!!.toInt() },
            motion,
        )
    }
}
