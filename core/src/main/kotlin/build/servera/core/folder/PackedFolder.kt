package build.servera.core.folder

import build.servera.core.Format
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.text.Normalizer
import java.util.UUID

/** Something of a folder that was chosen: a document tree of the phone, or a real folder in the tests. */
interface FolderNode {
    val name: String
    val isFolder: Boolean
    val size: Long
    /** In seconds. */
    val modified: Long
    val executable: Boolean get() = false
    /** Where a link leads. */
    val link: String? get() = null
    fun inside(): List<FolderNode>
    fun open(): InputStream
}

/** The values of a folder's .env files by folder, "" for the folder itself: they stay here until Deploy. */
typealias FolderValues = Map<String, Map<String, String>>

/**
 * A chosen folder as one file for `POST /plans` (ADR 0106): without what is installed or built again on the
 * server and without secrets, as the dashboard and `servera up` pack one. Or an archive, which is sent as it is.
 */
class PackedFolder(
    val name: String, val file: File,
    /** How many files were packed; none for an archive. */
    val files: Int = 0,
    /** What stayed here, folders with a slash at the end. */
    val left: List<Left> = emptyList(), val env: FolderValues = emptyMap(),
) : AutoCloseable {
    data class Left(val path: String, val why: FolderWhy)
    sealed interface Step { data class Read(val files: Int) : Step; data class Pack(val done: Long, val total: Long) : Step }
    /** The most the server takes, unpacked (internal/archive). */
    data class Most(val files: Int = 100_000, val bytes: Long = 2L shl 30, val depth: Int = 32)

    val bytes: Long = file.length()
    val type: String get() = if (file.extension.lowercase() == "zip") "application/zip" else "application/gzip"

    /** The file is this app's own, so it goes when nobody needs it any more. */
    override fun close() { file.delete() }

    companion object {
        /** And the most it takes packed. */
        const val MOST = 1L shl 30
        private val endings = listOf(".zip", ".tar.gz", ".tgz")
        /** How an archive's name ends; null for what is none. */
        fun ending(name: String): String? = endings.firstOrNull { name.lowercase().endsWith(it) }
        /** What runs although it is one file. */
        fun isPage(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in setOf("html", "htm")

        private val pictures = setOf("jpg", "jpeg", "png", "gif", "heic", "heif", "webp", "raw", "cr2", "nef", "arw", "dng", "tif", "tiff", "psd", "mov", "mp4", "m4v", "avi", "mkv", "mp3", "m4a", "wav", "flac", "aac")

        /** An archive that was chosen, brought into `room` piece by piece: what is sent is a file. */
        fun archive(node: FolderNode, room: File, going: () -> Unit = {}): PackedFolder {
            val ending = requireNotNull(ending(node.name))
            if (node.size > MOST) throw tooLarge(node.size)
            val to = File(room.apply { mkdirs() }, "folder-${UUID.randomUUID()}$ending")
            try {
                node.open().use { from -> to.outputStream().use { out -> from.pieces { piece, n -> going(); out.write(piece, 0, n) } } }
            } catch (e: Exception) { to.delete(); throw if (e is IOException) FolderProblem("${node.name} could not be read.") else e }
            return PackedFolder(node.name.dropLast(ending.length), to).also { if (it.bytes > MOST) { it.close(); throw tooLarge(it.bytes) } }
        }

        private fun tooLarge(bytes: Long) =
            FolderProblem("Packed, it is ${Format.bytes(bytes)}, and ${Format.bytes(MOST)} is the most that can be sent. Name what the app does not need in a .gitignore.")

        /**
         * Reads a folder, or what was given without one, and packs what an app is made of. `going` throws when
         * nobody waits for it any more.
         */
        fun pack(given: List<FolderNode>, name: String, room: File, most: Most = Most(), going: () -> Unit = {}, tell: (Step) -> Unit = {}): PackedFolder {
            val reader = FolderReader(most, going, tell)
            reader.read(given)
            // Nothing in an album can run, and a gigabyte of it need not travel to be told so.
            if (reader.files.isNotEmpty() && reader.bytes > 20 shl 20 && reader.files.all { it.path.substringAfterLast('.', "").lowercase() in pictures })
                throw FolderProblem("There are only pictures in this folder, and nothing that shows them. Add an index.html.")
            val to = File(room.apply { mkdirs() }, "folder-${UUID.randomUUID()}.tar.gz")
            try { reader.write(to) } catch (e: Exception) { to.delete(); throw if (e is IOException) FolderProblem("There is no room to pack it.") else e }
            return PackedFolder(name, to, reader.files.size, reader.left, reader.env).also { if (it.bytes > MOST) { it.close(); throw tooLarge(it.bytes) } }
        }
    }
}

/** Hands over a stream piece by piece. */
private inline fun InputStream.pieces(take: (ByteArray, Int) -> Unit) {
    val piece = ByteArray(1 shl 16)
    while (true) { val n = read(piece); if (n < 0) break; take(piece, n) }
}

/** Goes through a folder and keeps what an app is made of. */
private class FolderReader(private val most: PackedFolder.Most, private val going: () -> Unit, private val tell: (PackedFolder.Step) -> Unit) {
    /** `content` is sent in place of what the file holds. */
    class Found(val path: String, val from: FolderNode, val size: Long, val content: ByteArray? = null, val runs: Boolean = false)

    val files = ArrayList<Found>()
    val left = ArrayList<PackedFolder.Left>()
    val env = LinkedHashMap<String, LinkedHashMap<String, String>>()
    var bytes = 0L; private set

    private val ignore = FolderIgnore()
    /** What the folders right inside it weigh: files and bytes. */
    private val parts = LinkedHashMap<String, LongArray>()
    /** Which .env a value came from. */
    private val ranks = HashMap<Pair<String, String>, Int>()

    private fun changed(path: String) = FolderProblem("$path changed while it was read. Choose the folder again.")

    fun read(given: List<FolderNode>) {
        val one = given.singleOrNull()?.takeIf { it.isFolder }
        if (one != null) walk(one, one.name, "", 0) else walk(given, "", 0)
    }

    private fun walk(dir: FolderNode, called: String, at: String, depth: Int) {
        going()
        if (depth > most.depth) throw FolderProblem("There are folders within folders more than ${most.depth} deep in ${at.substringBefore('/')}.")
        walk(try { dir.inside() } catch (_: IOException) { throw FolderProblem("$called could not be read.") }, at, depth)
    }

    private fun walk(nodes: List<FolderNode>, at: String, depth: Int) {
        val inside = nodes.map { Normalizer.normalize(it.name, Normalizer.Form.NFC) to it }.sortedWith { a, b -> byBytes(a.first, b.first) }
        val names = inside.filter { !it.second.isFolder }.map { it.first }
        if (at.isNotEmpty()) names.firstNotNullOfOrNull(FolderRules::holds)?.let { left += PackedFolder.Left("$at/", it); return }
        for (name in listOf(".gitignore", ".serveraignore")) inside.firstOrNull { it.first == name && !it.second.isFolder }?.let { ignore.add(at, text(it.second, name)) }
        for ((name, node) in inside) {
            val path = if (at.isEmpty()) name else "$at/$name"
            if (!node.isFolder) { take(path, node, at); continue }
            val why = FolderRules.folder(path) ?: FolderRules.folder(path, names) ?: if (ignore.has(path, dir = true)) FolderWhy.Ignored else null
            if (why == null) walk(node, path, path, depth + 1) else if (why != FolderWhy.Junk) left += PackedFolder.Left("$path/", why)
        }
    }

    private fun take(path: String, node: FolderNode, at: String) {
        val link = node.link != null
        val size = if (link) 0 else node.size
        val small = !link && size <= SMALL
        val name = FolderRules.base(path)
        var why = FolderRules.file(path)
        if (why == FolderWhy.Junk) return
        if (small && FolderRules.isEnv(path)) {
            // Its names go with the folder, so that the plan knows them; its values stay.
            val content = text(node, path)
            for ((key, value) in FolderEnv.read(content)) keep(at, name, key, value)
            files += Found(path, node, size, FolderEnv.namesOnly(content).toByteArray())
        } else if (small && name == "master.key") {
            keep(if (at == "config") "" else at.removeSuffix("/config"), ".env", "RAILS_MASTER_KEY", text(node, path).trim())
        }
        if (why == null && ignore.has(path, dir = false)) why = FolderWhy.Ignored
        // A phone's documents say nothing of whether they can run; a script says so in its first line.
        var runs = node.executable
        if (why == null && small) {
            val holds = FolderRules.mayHoldKey(path)
            val start = text(node, path, if (holds) null else 256)
            if (FolderRules.startsAsKey(start.take(256)) || holds && FolderRules.holdsKey(start)) why = FolderWhy.Secret
            runs = runs || start.startsWith("#!")
        }
        if (why != null) { left += PackedFolder.Left(path, why); return }
        files += Found(path, node, size, runs = runs)
        weigh(path, size)
        if (files.size % 50 == 0) { going(); tell(PackedFolder.Step.Read(files.size)) }
    }

    private fun text(node: FolderNode, path: String, first: Int? = null): String = try {
        node.open().use { from ->
            // Not more than it is said to have: what grows meanwhile must not fill the memory.
            val most = first ?: (SMALL + 1).toInt()
            val out = java.io.ByteArrayOutputStream()
            val piece = ByteArray(minOf(most, 1 shl 13))
            while (out.size() < most) { val n = from.read(piece, 0, minOf(piece.size, most - out.size())); if (n < 0) break; out.write(piece, 0, n) }
            out.toByteArray().decodeToString()
        }
    } catch (_: IOException) { throw changed(path) }

    /** Counts a file, and gives up when there is more than an app is made of. */
    private fun weigh(path: String, size: Long) {
        bytes += size
        val part = parts.getOrPut(if ('/' in path) path.substringBefore('/') else "") { LongArray(2) }
        part[0]++; part[1] += size
        val heavy = bytes > most.bytes
        if (!heavy && files.size <= most.files) return
        val heaviest = parts.maxBy { it.value[if (heavy) 1 else 0] }.key
        throw FolderProblem("This folder holds more than ${if (heavy) Format.bytes(most.bytes) else "${Format.count(most.files)} files"}${if (heaviest.isEmpty()) "" else ", most of it in $heaviest"}. "
            + "Choose the folder of the app itself, or name what it does not need in a .gitignore.")
    }

    private fun keep(at: String, file: String, name: String, value: String) {
        val rank = ORDER.indexOf(file.lowercase())
        if (value.isEmpty() || rank < 0 || (ranks[at to name] ?: 0) > rank) return
        ranks[at to name] = rank
        env.getOrPut(at) { LinkedHashMap() }[name] = value
    }

    fun write(to: File) = TarGz(to).use { archive ->
        var done = 0L
        var told = 0L
        for (file in files) {
            going()
            val link = file.from.link
            if (link != null) { archive.link(file.path, link, file.from.modified); continue }
            if (file.content != null) {
                archive.begin(file.path, file.content.size.toLong(), false, file.from.modified)
                archive.write(file.content)
                archive.end()
                continue
            }
            val from = try { file.from.open() } catch (_: IOException) { throw changed(file.path) }
            from.use {
                archive.begin(file.path, file.size, file.runs, file.from.modified)
                // Exactly as much as the header says: a log that grows meanwhile is cut.
                var missing = file.size
                val piece = ByteArray(1 shl 16)
                while (missing > 0) {
                    val n = try { from.read(piece, 0, minOf(missing, piece.size.toLong()).toInt()) } catch (_: IOException) { -1 }
                    if (n < 0) throw changed(file.path)
                    archive.write(piece, n)
                    missing -= n
                    done += n
                    going()
                    if (done - told >= maxOf(1, bytes / 200)) { told = done; tell(PackedFolder.Step.Pack(done, bytes)) }
                }
                archive.end()
            }
        }
        archive.finish()
    }

    private companion object {
        const val SMALL = 1L shl 20
        /** What a later one of these says goes before; .env.test and .env.development are not for a server. */
        val ORDER = listOf(".env", ".env.production", ".env.local", ".env.production.local")

        fun byBytes(a: String, b: String): Int {
            val x = a.toByteArray(); val y = b.toByteArray()
            for (i in 0 until minOf(x.size, y.size)) if (x[i] != y[i]) return (x[i].toInt() and 0xFF) - (y[i].toInt() and 0xFF)
            return x.size - y.size
        }
    }
}
