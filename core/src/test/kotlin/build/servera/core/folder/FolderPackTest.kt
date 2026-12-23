package build.servera.core.folder

import build.servera.core.Json
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.util.concurrent.CancellationException
import java.util.zip.GZIPInputStream

/** A real folder, as the phone's document tree is read. */
internal class FileNode(private val file: File) : FolderNode {
    override val name get() = file.name
    override val link get() = file.toPath().let { if (Files.isSymbolicLink(it)) Files.readSymbolicLink(it).toString() else null }
    override val isFolder get() = link == null && file.isDirectory
    override val size get() = file.length()
    override val modified get() = file.lastModified() / 1000
    override val executable get() = file.canExecute()
    override fun inside() = file.listFiles()!!.map(::FileNode)
    override fun open() = file.inputStream()
}

/**
 * The server's own cases of what a folder leaves behind (internal/plan/vectors.json): the server, the
 * dashboard and the apps give the same answers.
 */
class FolderRulesTest {
    @Serializable private data class Beside(val folder: String, val files: List<String>, val why: String)
    @Serializable private data class Values(val env: String, @SerialName("is") val has: Map<String, String>)
    @Serializable private data class Ignored(val files: Map<String, String>, val paths: Map<String, Boolean>)
    @Serializable
    private data class Cases(
        val files: Map<String, String>, val folders: Map<String, String>, val env: Map<String, String>, val keys: Map<String, Boolean>,
        val starts: Map<String, Boolean>, val beside: List<Beside>, val values: List<Values>, val ignore: List<Ignored>,
    )
    private val cases: Cases = Json.api.decodeFromString(javaClass.getResource("/vectors.json")!!.readText())

    @Test fun leavesTheSameBehind() {
        assertTrue(cases.files.isNotEmpty() && cases.folders.isNotEmpty())
        for ((path, why) in cases.files) assertEquals(path, why, FolderRules.file(path)?.raw.orEmpty())
        for ((path, why) in cases.folders) assertEquals(path, why, FolderRules.folder(path)?.raw.orEmpty())
        for (one in cases.beside) assertEquals("$one", one.why, FolderRules.folder(one.folder, one.files)?.raw.orEmpty())
    }

    @Test fun knowsAKey() {
        for ((text, yes) in cases.keys) assertEquals(text, yes, FolderRules.holdsKey(text))
        for ((text, yes) in cases.starts) assertEquals(text, yes, FolderRules.startsAsKey(text))
    }

    @Test fun readsAndNamesAnEnv() {
        for ((text, names) in cases.env) assertEquals(names, FolderEnv.namesOnly(text))
        for (one in cases.values) assertEquals(one.has, FolderEnv.read(one.env).toMap())
        val read = FolderEnv.read("A=\"x\\ny\" # note\nB='a#b'\nC=a#b # note\nKEY=\"-----BEGIN\nabc==\n-----END\"\nexport D = 1 \nE=\n")
        assertEquals(listOf("A" to "x\ny", "B" to "a#b", "C" to "a#b", "KEY" to "-----BEGIN\nabc==\n-----END", "D" to "1", "E" to ""), read)
    }

    @Test fun ignoresAsGitDoes() {
        for (one in cases.ignore) {
            val ignore = FolderIgnore()
            for ((path, text) in one.files.entries.sortedBy { it.key.length }) if (text.isNotEmpty()) ignore.add(if (path == ".gitignore") "" else path.removeSuffix("/.gitignore"), text)
            for ((path, yes) in one.paths) {
                val parts = path.split("/")
                assertEquals("$path of ${one.files}", yes, parts.indices.any { ignore.has(parts.take(it + 1).joinToString("/"), dir = it + 1 < parts.size) })
            }
        }
    }
}

/** The dashboard's cases of packing (web/src/lib/pack.test.ts), on a real folder and a real archive. */
class FolderPackTest {
    @get:Rule val temporary = TemporaryFolder()
    private val room get() = File(temporary.root, "room")

    /** A text is a file, a map a folder. */
    private fun made(of: Map<String, Any>): File = temporary.newFolder().also { make(it, of) }
    private fun make(at: File, of: Map<*, *>): Unit = of.forEach { (name, one) ->
        val to = File(at, name as String)
        if (one is Map<*, *>) { to.mkdirs(); make(to, one) } else to.writeText(one as String)
    }
    private fun pack(folder: File, name: String = "a", most: PackedFolder.Most = PackedFolder.Most(), going: () -> Unit = {}, tell: (PackedFolder.Step) -> Unit = {}) =
        PackedFolder.pack(listOf(FileNode(folder)), name, room, most, going, tell)
    private fun refusal(work: () -> Unit): String { try { work() } catch (e: FolderProblem) { return e.message }; fail("it was packed"); return "" }

    private data class Entry(val text: String, val link: String?, val mode: Int)

    /** Reads a tar.gz back: the long names of its extra headers too. */
    private fun unpack(file: File): Map<String, Entry> {
        val raw = GZIPInputStream(file.inputStream()).use { it.readBytes() }
        assertEquals(0, raw.size % 512)
        fun text(from: Int, count: Int) = raw.copyOfRange(from, from + count).takeWhile { it != 0.toByte() }.toByteArray().decodeToString()
        fun octal(from: Int, count: Int) = text(from, count).trim().toInt(8)
        val out = LinkedHashMap<String, Entry>()
        var long: String? = null
        var i = 0
        while (i < raw.size && raw[i] != 0.toByte()) {
            val size = octal(i + 124, 12)
            assertEquals(octal(i + 148, 8), (0 until 512).sumOf { if (it in 148..155) 32 else raw[i + it].toInt() and 0xFF })
            val body = String(raw, i + 512, size)
            if (text(i + 156, 1) == "x") long = Regex("""\d+ path=(.*)\n""").find(body)?.groupValues?.get(1)
            else {
                val prefix = text(i + 345, 155); val short = text(i, 100)
                out[long ?: if (prefix.isEmpty()) short else "$prefix/$short"] = Entry(body, if (text(i + 156, 1) == "2") text(i + 157, 100) else null, octal(i + 100, 8))
                long = null
            }
            i += 512 + (size + 511) / 512 * 512
        }
        return out
    }

    @Test fun packsWhatAnAppIsMadeOfAndSaysWhatStayed() {
        val long = "a".repeat(60); val file = "b".repeat(60) + ".txt"
        val made = made(mapOf(
            "package.json" to "{}", "index.js" to "listen()", ".gitignore" to "uploads/\n*.log\n", "debug.log" to "x",
            "uploads" to mapOf("a.png" to "x"), "node_modules" to mapOf("express" to mapOf("index.js" to "x")), ".git" to mapOf("HEAD" to "x"), ".DS_Store" to "x",
            ".env" to "STRIPE_KEY=sk_live_1\nPORT=4000\nDATABASE_URL=\"postgres://u:p@db.example.com/shop\"\n",
            ".env.local" to "STRIPE_KEY=sk_test_2\n", ".env.development" to "STRIPE_KEY=sk_dev\nDEV_ONLY=1\n", ".env.example" to "STRIPE_KEY=\n",
            "config" to mapOf("master.key" to "abc\n", "cert.pem" to "-----BEGIN CERTIFICATE-----", "key.pem" to "-----BEGIN PRIVATE KEY-----", "deploy_key" to "-----BEGIN OPENSSH PRIVATE KEY-----"),
            "env" to mapOf("pyvenv.cfg" to "x", "bin" to mapOf("python" to "x")),
            long to mapOf(file to "long"), "günlük.txt" to "accents", "empty" to emptyMap<String, Any>(), "zero.txt" to "", "run.sh" to "#!/bin/sh\n",
        ))
        File(made, "run.sh").setExecutable(true)
        Files.createSymbolicLink(File(made, "current").toPath(), java.nio.file.Path.of("index.js"))
        val told = ArrayList<PackedFolder.Step>()
        val packed = pack(made, "shop") { told += it }
        val files = unpack(packed.file)
        assertEquals(mapOf(
            "package.json" to "{}", "index.js" to "listen()", ".gitignore" to "uploads/\n*.log\n",
            ".env" to "STRIPE_KEY=[kept]\nPORT=4000\nDATABASE_URL=postgres://\n", ".env.local" to "STRIPE_KEY=[kept]\n", ".env.development" to "STRIPE_KEY=[kept]\nDEV_ONLY=1\n", ".env.example" to "STRIPE_KEY=\n",
            "config/cert.pem" to "-----BEGIN CERTIFICATE-----", "$long/$file" to "long", "günlük.txt" to "accents", "zero.txt" to "", "run.sh" to "#!/bin/sh\n", "current" to "",
        ), files.mapValues { it.value.text })
        assertEquals("index.js", files.getValue("current").link)
        assertEquals(listOf(0b111_101_101, 0b110_100_100), listOf("run.sh", "index.js").map { files.getValue(it).mode })
        assertEquals(listOf("shop", files.size, "application/gzip"), listOf(packed.name, packed.files, packed.type))
        assertEquals(mapOf("" to mapOf("STRIPE_KEY" to "sk_test_2", "PORT" to "4000", "DATABASE_URL" to "postgres://u:p@db.example.com/shop", "RAILS_MASTER_KEY" to "abc")), packed.env)
        assertEquals(mapOf(
            ".env" to FolderWhy.Secret, ".env.local" to FolderWhy.Secret, ".env.development" to FolderWhy.Secret, ".git/" to FolderWhy.History, "config/deploy_key" to FolderWhy.Secret,
            "config/key.pem" to FolderWhy.Secret, "config/master.key" to FolderWhy.Secret, "debug.log" to FolderWhy.Ignored, "env/" to FolderWhy.Installed, "node_modules/" to FolderWhy.Installed,
            "uploads/" to FolderWhy.Ignored,
        ), packed.left.associate { it.path to it.why })
        assertTrue(told.any { it is PackedFolder.Step.Pack })
    }

    /** A phone's documents do not say what can run. */
    @Test fun aScriptCanRunWhateverItsFolderSays() {
        val packed = pack(made(mapOf("start" to "#!/bin/sh\n", "index.js" to "x")))
        assertEquals(listOf(0b111_101_101, 0b110_100_100), listOf("start", "index.js").map { unpack(packed.file).getValue(it).mode })
        packed.close()
    }

    @Test fun packsALargeFileWholeAndCleansUp() {
        val packed = pack(made(mapOf("big.txt" to "x".repeat(9_000_001))))
        assertEquals(9_000_001, unpack(packed.file).getValue("big.txt").text.length)
        packed.close()
        assertFalse(packed.file.exists())
    }

    @Test fun givesUpOnMoreThanAnApp() {
        val many = made(mapOf("a.js" to "", "videos" to mapOf("a" to "", "b" to "", "c" to "")))
        assertTrue(refusal { pack(many, most = PackedFolder.Most(files = 3)) }.startsWith("This folder holds more than 3 files, most of it in videos."))
        val heavy = made(mapOf("a.js" to "x".repeat(11)))
        assertTrue(refusal { pack(heavy, most = PackedFolder.Most(bytes = 10)) }.startsWith("This folder holds more than 10 B. "))
        assertEquals("nothing is left behind", 0, room.list().orEmpty().size)
    }

    @Test fun saysAtOnceThatAnAlbumIsNotAnApp() {
        val made = made(mapOf("a.jpg" to ""))
        RandomAccessFile(File(made, "a.jpg"), "rw").use { it.setLength(30L shl 20) }
        assertTrue("only pictures" in refusal { pack(made, "Holidays") })
    }

    @Test fun takesSeveralThingsWithoutAFolder() {
        val made = made(mapOf("index.html" to "<p>", "css" to mapOf("site.css" to "p {}"), "other.txt" to "no"))
        val packed = PackedFolder.pack(listOf("index.html", "css").map { FileNode(File(made, it)) }, "website", room)
        assertEquals(mapOf("index.html" to "<p>", "css/site.css" to "p {}"), unpack(packed.file).mapValues { it.value.text })
    }

    @Test fun stopsWhenItIsToldTo() {
        val made = made(mapOf("b" to "c"))
        try { pack(made, going = { throw CancellationException() }); fail() } catch (_: CancellationException) {}
        assertEquals(0, room.list().orEmpty().size)
    }

    /** A file that shrinks while it is read is said, and no half archive stays. */
    @Test fun saysThatAFileChanged() {
        val node = object : FolderNode by FileNode(File(made(mapOf("a.bin" to "short")), "a.bin")) { override val size get() = 2L shl 20 }
        assertEquals("a.bin changed while it was read. Choose the folder again.", refusal { PackedFolder.pack(listOf(node), "a", room) })
        assertEquals(0, room.list().orEmpty().size)
    }

    @Test fun takesAnArchiveAsItIs() {
        val zip = File(temporary.root, "Shop.ZIP").apply { writeText("PK") }
        val packed = PackedFolder.archive(FileNode(zip), room)
        assertEquals(listOf("Shop", "application/zip", "PK", 0), listOf(packed.name, packed.type, packed.file.readText(), packed.files))
        assertEquals(".tar.gz", PackedFolder.ending("a.TAR.GZ"))
        assertEquals(null, PackedFolder.ending("a.rar"))
    }
}
