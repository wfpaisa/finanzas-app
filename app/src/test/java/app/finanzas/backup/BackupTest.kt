package app.finanzas.backup

import java.io.*
import java.util.zip.*
import org.junit.*
import org.junit.Assert.*
import org.junit.rules.TemporaryFolder

class BackupTest {
    @get:Rule val tmp = TemporaryFolder()
    private val password = "ejemplo de prueba"
    private val data = ByteArray(600000) { it.toByte() }
    private fun encrypted() = ByteArrayOutputStream().also {
        BackupCrypto.encrypt(data.inputStream(), it, password)
    }.toByteArray()
    private fun decrypt(bytes: ByteArray, key: String = password) = ByteArrayOutputStream().also {
        BackupCrypto.decrypt(bytes.inputStream(), it, key)
    }.toByteArray()

    @Test fun recognizesWebExport() {
        assertTrue(BackupArchive.isExport(archive("finanzas.json")))
        assertTrue(BackupArchive.isExport(tmp.newFile().apply { writeText("{}") }))
        assertFalse(BackupArchive.isExport(archive("data.db")))
        assertFalse(BackupArchive.isExport(tmp.newFile().apply { writeBytes(encrypted()) }))
    }
    @Test fun roundTrip() = assertArrayEquals(data, decrypt(encrypted()))
    @Test fun wrongPassword() { assertThrows(Exception::class.java) { decrypt(encrypted(), "otra") } }
    @Test fun truncated() {
        val file = encrypted()
        assertThrows(Exception::class.java) { decrypt(file.copyOf(file.size - 20)) }
    }
    @Test fun swappedBlocks() {
        val file = encrypted()
        val start = 22
        val length = 262144 + 20
        val first = file.copyOfRange(start, start + length)
        file.copyInto(file, start, start + length, start + 2 * length)
        first.copyInto(file, start + length)
        assertThrows(Exception::class.java) { decrypt(file) }
    }
    private fun archive(vararg paths: String): File = tmp.newFile().also { file ->
        ZipOutputStream(file.outputStream()).use { zip ->
            paths.forEach {
                zip.putNextEntry(ZipEntry(it))
                zip.write(ByteArray(100))
                zip.closeEntry()
            }
        }
    }
    @Test fun traversal() {
        for ((i, path) in listOf("../outside", "/outside", "a/../../outside", "a\\..\\outside").withIndex()) {
            assertThrows(IllegalArgumentException::class.java) {
                BackupArchive.unpack(archive("data.db", path), File(tmp.root, "dest$i"))
            }
        }
        assertFalse(File(tmp.root,"outside").exists())
    }
    @Test fun totalLimit() {
        assertThrows(IllegalArgumentException::class.java) {
            BackupArchive.unpack(archive("data.db","file"), File(tmp.root,"output"), 150)
        }
    }
    @Test fun missingDatabase() {
        assertThrows(IllegalArgumentException::class.java) {
            BackupArchive.unpack(archive("other.db"), File(tmp.root,"output"))
        }
    }
}
