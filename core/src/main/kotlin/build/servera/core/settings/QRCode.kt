package build.servera.core.settings

import java.io.ByteArrayOutputStream

/**
 * A QR code (ISO/IEC 18004), drawn here: what is in it never goes to a QR service. Bytes only, at error
 * correction M, up to version 20 (666 bytes), which is more than any link of Servera's is long.
 */
class QRCode private constructor(val side: Int, private val dark: BooleanArray) {
    operator fun get(x: Int, y: Int): Boolean = dark[y * side + x]

    companion object {
        // For error correction M, by version: codewords of correction in a block, then blocks.
        private val correction = intArrayOf(10, 16, 26, 18, 24, 16, 18, 22, 22, 26, 30, 22, 22, 24, 24, 28, 28, 26, 26, 26)
        private val blocks = intArrayOf(1, 1, 1, 2, 2, 4, 4, 4, 5, 5, 5, 8, 9, 9, 10, 10, 11, 13, 14, 16)

        /** The modules that hold bits, without the patterns that every code has. */
        private fun room(version: Int): Int {
            var bits = (16 * version + 128) * version + 64
            if (version >= 2) {
                val n = version / 7 + 2
                bits -= (25 * n - 10) * n - 55
                if (version >= 7) bits -= 36
            }
            return bits
        }
        private fun holds(version: Int) = room(version) / 8 - correction[version - 1] * blocks[version - 1]

        /** Null when the text is too long. */
        fun of(text: String): QRCode? {
            val bytes = text.toByteArray()
            val version = (1..20).firstOrNull { 4 + (if (it < 10) 8 else 16) + bytes.size * 8 <= holds(it) * 8 } ?: return null
            val words = interleaved(version, data(version, bytes))
            return (0..7).map { Drawing(version, words, it) }.minBy { it.penalty() }.let { QRCode(it.side, it.dark) }
        }

        private fun data(version: Int, bytes: ByteArray): IntArray {
            val bits = ArrayList<Int>()
            fun put(value: Int, count: Int) { for (i in count - 1 downTo 0) bits += value shr i and 1 }
            put(4, 4)
            put(bytes.size, if (version < 10) 8 else 16)
            for (b in bytes) put(b.toInt() and 255, 8)
            val room = holds(version) * 8
            put(0, minOf(4, room - bits.size))
            put(0, (8 - bits.size % 8) % 8)
            var pad = 0xEC
            while (bits.size < room) { put(pad, 8); pad = pad xor (0xEC xor 0x11) }
            return IntArray(room / 8) { i -> (0..7).fold(0) { word, k -> word shl 1 or bits[i * 8 + k] } }
        }

        /** The blocks, each with its correction, read across: a scratch then hurts all of them a little. */
        private fun interleaved(version: Int, data: IntArray): ByteArray {
            val count = blocks[version - 1]
            val extra = correction[version - 1]
            val total = room(version) / 8
            val short = total / count - extra
            val shorts = count - total % count
            var at = 0
            val parts = List(count) { i -> val size = short + if (i < shorts) 0 else 1; data.copyOfRange(at, at + size).also { at += size } }
            val divisor = divisor(extra)
            val checks = parts.map { remainder(it, divisor) }
            val out = ByteArrayOutputStream(total)
            for (i in 0..short) for (part in parts) if (i < part.size) out.write(part[i])
            for (i in 0 until extra) for (check in checks) out.write(check[i])
            return out.toByteArray()
        }

        private fun times(x: Int, y: Int): Int {
            var z = 0
            for (i in 7 downTo 0) { z = z shl 1 xor (z ushr 7) * 0x11D; z = z xor (y ushr i and 1) * x }
            return z
        }
        private fun divisor(degree: Int): IntArray {
            val result = IntArray(degree).also { it[degree - 1] = 1 }
            var root = 1
            repeat(degree) {
                for (j in result.indices) { result[j] = times(result[j], root); if (j + 1 < degree) result[j] = result[j] xor result[j + 1] }
                root = times(root, 2)
            }
            return result
        }
        private fun remainder(data: IntArray, divisor: IntArray): IntArray {
            val result = IntArray(divisor.size)
            for (b in data) {
                val factor = b xor result[0]
                result.copyInto(result, 0, 1)
                result[result.size - 1] = 0
                for (i in result.indices) result[i] = result[i] xor times(divisor[i], factor)
            }
            return result
        }
    }

    /** One way to draw the words: under one of eight masks, of which the calmest is taken. */
    private class Drawing(private val version: Int, words: ByteArray, mask: Int) {
        val side = version * 4 + 17
        val dark = BooleanArray(side * side)
        private val fixed = BooleanArray(side * side)

        private fun fix(x: Int, y: Int, on: Boolean) { dark[y * side + x] = on; fixed[y * side + x] = true }

        init {
            for (i in 0 until side) { fix(6, i, i % 2 == 0); fix(i, 6, i % 2 == 0) }
            finder(3, 3); finder(side - 4, 3); finder(3, side - 4)
            val places = places()
            val last = places.size - 1
            for (i in places.indices) for (j in places.indices) {
                if (i == 0 && j == 0 || i == 0 && j == last || i == last && j == 0) continue
                for (dy in -2..2) for (dx in -2..2) fix(places[i] + dx, places[j] + dy, maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy)) != 1)
            }
            format(mask); versions()
            fill(words)
            for (y in 0 until side) for (x in 0 until side) if (!fixed[y * side + x] && masked(mask, x, y)) dark[y * side + x] = !dark[y * side + x]
        }

        private fun finder(cx: Int, cy: Int) {
            for (dy in -4..4) for (dx in -4..4) {
                val x = cx + dx; val y = cy + dy
                val far = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                if (x in 0 until side && y in 0 until side) fix(x, y, far != 2 && far != 4)
            }
        }

        private fun places(): List<Int> {
            if (version == 1) return emptyList()
            val n = version / 7 + 2
            val step = (version * 8 + n * 3 + 5) / (n * 4 - 4) * 2
            return listOf(6) + (n - 2 downTo 0).map { side - 7 - it * step }
        }

        private fun format(mask: Int) {
            // Error correction M is 0.
            var rest = mask
            repeat(10) { rest = rest shl 1 xor (rest ushr 9) * 0x537 }
            val bits = (mask shl 10 or rest) xor 0x5412
            fun bit(i: Int) = bits ushr i and 1 != 0
            for (i in 0..5) fix(8, i, bit(i))
            fix(8, 7, bit(6)); fix(8, 8, bit(7)); fix(7, 8, bit(8))
            for (i in 9..14) fix(14 - i, 8, bit(i))
            for (i in 0..7) fix(side - 1 - i, 8, bit(i))
            for (i in 8..14) fix(8, side - 15 + i, bit(i))
            fix(8, side - 8, true)
        }

        private fun versions() {
            if (version < 7) return
            var rest = version
            repeat(12) { rest = rest shl 1 xor (rest ushr 11) * 0x1F25 }
            val bits = version shl 12 or rest
            for (i in 0..17) { val on = bits ushr i and 1 != 0; val a = side - 11 + i % 3; val b = i / 3; fix(a, b, on); fix(b, a, on) }
        }

        /** The words go up and down in columns of two, from the right, around everything that is fixed. */
        private fun fill(words: ByteArray) {
            var i = 0
            var right = side - 1
            while (right >= 1) {
                if (right == 6) right = 5
                for (step in 0 until side) for (j in 0..1) {
                    val x = right - j
                    val y = if (right + 1 and 2 == 0) side - 1 - step else step
                    if (!fixed[y * side + x] && i < words.size * 8) { dark[y * side + x] = words[i ushr 3].toInt() ushr (7 - (i and 7)) and 1 != 0; i++ }
                }
                right -= 2
            }
        }

        private fun masked(mask: Int, x: Int, y: Int) = when (mask) {
            0 -> (x + y) % 2
            1 -> y % 2
            2 -> x % 3
            3 -> (x + y) % 3
            4 -> (x / 3 + y / 2) % 2
            5 -> x * y % 2 + x * y % 3
            6 -> (x * y % 2 + x * y % 3) % 2
            else -> ((x + y) % 2 + x * y % 3) % 2
        } == 0

        /** How much a drawing looks like what a reader could mistake: long runs, blocks, false corners, too much of one colour. */
        fun penalty(): Int {
            var sum = 0
            fun line(at: (Int) -> Boolean) {
                var run = 1
                for (i in 1..side) {
                    if (i < side && at(i) == at(i - 1)) run++ else { if (run >= 5) sum += run - 2; run = 1 }
                }
                for (i in 0..side - 11) if (corner.indices.all { at(i + it) == corner[it] } || corner.indices.all { at(i + 10 - it) == corner[it] }) sum += 40
            }
            for (k in 0 until side) { line { dark[k * side + it] }; line { dark[it * side + k] } }
            for (y in 0 until side - 1) for (x in 0 until side - 1) {
                val c = dark[y * side + x]
                if (c == dark[y * side + x + 1] && c == dark[(y + 1) * side + x] && c == dark[(y + 1) * side + x + 1]) sum += 3
            }
            return sum + kotlin.math.abs(dark.count { it } * 20 - side * side * 10) / (side * side) * 10
        }
    }
}

private val corner = booleanArrayOf(true, false, true, true, true, false, true, false, false, false, false)
