package app.finanzas.data

import app.finanzas.config.SecretCipher
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DatabaseKeyTest {
    @get:Rule val temporary = TemporaryFolder()
    // Sustituto reversible para probar el almacenamiento sin depender del Keystore de Android.
    private val cipher = object : SecretCipher {
        override fun encrypt(plaintext: ByteArray) = plaintext.map { (it.toInt() xor 0x5A).toByte() }.toByteArray()
        override fun decrypt(ciphertext: ByteArray) = encrypt(ciphertext)
    }

    @Test fun generates32BytesOnceAndStoresOnlyEncryptedBytes() {
        val directory = temporary.newFolder()
        val first = DatabaseKey(directory, cipher).load()
        val file = File(directory, "db_key.enc")
        val encrypted = file.readBytes()
        assertEquals(32, first.size)
        assertFalse(first.contentEquals(encrypted))
        assertArrayEquals(first, DatabaseKey(directory, cipher).load())
        assertArrayEquals(encrypted, file.readBytes())
        assertFalse(File(directory, "db_key.enc.tmp").exists())
    }

    @Test(expected = IllegalArgumentException::class)
    fun doesNotReplaceAnInvalidStoredKey() {
        val directory = temporary.newFolder()
        File(directory, "db_key.enc").writeBytes(byteArrayOf(1, 2))
        DatabaseKey(directory, cipher).load()
    }
}
