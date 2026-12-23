package build.servera.core.folder

import build.servera.core.APIError
import build.servera.core.Unread
import build.servera.core.words
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.zip.GZIPOutputStream

/** Why a folder cannot be sent, in a sentence for the person who chose it. */
class FolderProblem(text: String) : Exception(text) {
    override val message: String get() = super.message!!
    override fun equals(other: Any?) = other is FolderProblem && other.message == message
    override fun hashCode() = message.hashCode()
}

private val straight = Regex("""(\p{L})'(?=\p{L})""")

/** What went wrong with a folder, in the dashboard's words. */
fun folderSays(error: Throwable): String {
    val silent = error is APIError && error.said.isNullOrEmpty()
    if (error is IOException && error !is APIError || silent && Unread.isAway(error)) return "Cannot reach Servera. Try again in a moment."
    if (silent) return "Servera could not do this. Its log says why: docker logs servera-server"
    return error.words.replace(straight, "$1’")
}

/** Writes a gzipped tar as its files arrive, never more than a piece of one in memory. */
class TarGz(file: File) : AutoCloseable {
    private val out: OutputStream = GZIPOutputStream(BufferedOutputStream(FileOutputStream(file), 1 shl 16), 1 shl 16)
    /** What is still missing of the file that was begun, and how large it is. */
    private var size = 0L
    private var missing = 0L

    /** A link, which has nothing in it. */
    fun link(name: String, to: String, modified: Long = 0) = header(name, to, 0, 0b111_111_111, modified)

    /** Begins a file: exactly `size` bytes follow in `write`, then `end`. */
    fun begin(name: String, size: Long, executable: Boolean, modified: Long = 0) {
        header(name, null, size, if (executable) 0b111_101_101 else 0b110_100_100, modified)
        this.size = size
        missing = size
    }

    fun write(bytes: ByteArray, count: Int = bytes.size) {
        missing -= count
        out.write(bytes, 0, count)
    }

    fun end() {
        check(missing == 0L) { "a file in an archive has the size its header says" }
        pad(size)
    }

    private fun pad(size: Long) = out.write(ByteArray(((512 - size % 512) % 512).toInt()))

    /** Two empty blocks end a tar. */
    fun finish() { out.write(ByteArray(1024)); out.close() }
    override fun close() = out.close()

    private fun header(name: String, link: String?, size: Long, mode: Int, modified: Long) {
        val whole = name.toByteArray()
        val to = link?.toByteArray() ?: ByteArray(0)
        fun ascii(b: ByteArray) = b.all { it >= 0 }
        // ustar holds a name up to 100 bytes, or 255 split at a "/" into prefix and name. Anything longer, or
        // not ASCII, goes into a PAX record that readers prefer over the header's fields.
        val more = ArrayList<Pair<String, ByteArray>>()
        var short = whole
        var prefix = ByteArray(0)
        val split = if (ascii(whole) && whole.size > 100) split(whole) else null
        if (split != null) { prefix = whole.copyOfRange(0, split); short = whole.copyOfRange(split + 1, whole.size) }
        else if (!ascii(whole) || whole.size > 100) { more += "path" to whole; short = whole.copyOfRange(maxOf(0, whole.size - 100), whole.size) }
        if (to.size > 100 || !ascii(to)) more += "linkpath" to to
        if (size > MOST) more += "size" to size.toString().toByteArray()
        if (more.isNotEmpty()) {
            val records = more.fold(ByteArray(0)) { all, (key, value) -> all + record(key, value) }
            out.write(block("PaxHeaders.0/${name.substringAfterLast('/')}".toByteArray(), ByteArray(0), ByteArray(0), records.size.toLong(), 0b110_100_100, modified, 'x'))
            out.write(records)
            pad(records.size.toLong())
        }
        out.write(block(short, prefix, to, if (link == null) minOf(size, MOST) else 0, mode, modified, if (link == null) '0' else '2'))
    }

    /** The index of a "/" that splits a name into a ustar prefix (at most 155 bytes) and name (at most 100). */
    private fun split(name: ByteArray): Int? {
        if (name.size > 256) return null
        return (1..minOf(155, name.size - 2)).firstOrNull { name[it] == '/'.code.toByte() && name.size - it - 1 <= 100 }
    }

    /** "<length> <key>=<value>\n", where the length counts its own digits. */
    private fun record(key: String, value: ByteArray): ByteArray {
        val body = key.length + value.size + 3
        var length = body + "$body".length
        if ("$length".length != "$body".length) length = body + "$length".length
        return "$length $key=".toByteArray() + value + '\n'.code.toByte()
    }

    private fun block(name: ByteArray, prefix: ByteArray, link: ByteArray, size: Long, mode: Int, modified: Long, type: Char): ByteArray {
        val h = ByteArray(512)
        fun put(bytes: ByteArray, at: Int, most: Int) = bytes.copyInto(h, at, 0, minOf(bytes.size, most))
        // One digit fewer than the field is wide, and a NUL, as Go and bsdtar write them.
        fun octal(value: Long, at: Int, width: Int) = put(value.toString(8).padStart(width - 1, '0').toByteArray(), at, width - 1)
        put(name, 0, 100)
        octal(mode.toLong(), 100, 8)
        octal(0, 108, 8)
        octal(0, 116, 8)
        octal(size, 124, 12)
        octal(modified, 136, 12)
        h[156] = type.code.toByte()
        put(link, 157, 100)
        put("ustar\u000000".toByteArray(), 257, 8)
        put(prefix, 345, 155)
        // The checksum counts its own field as spaces.
        h.fill(' '.code.toByte(), 148, 156)
        put(h.sumOf { it.toInt() and 0xFF }.toString(8).padStart(6, '0').toByteArray(), 148, 6)
        h[154] = 0
        return h
    }

    private companion object { const val MOST = 0x1FFFFFFFFL }
}
