package app.finanzas.data

import app.finanzas.config.SecretCipher
import java.io.File
import java.security.SecureRandom

class DatabaseKey(private val directory: File, private val cipher: SecretCipher) {
    @Synchronized
    fun load(): ByteArray {
        val file = File(directory, "db_key.enc")
        if (file.exists()) return cipher.decrypt(file.readBytes()).also { require(it.size == 32) }
        val key = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val temporary = File(directory, "db_key.enc.tmp")
        temporary.outputStream().use { stream ->
            stream.write(cipher.encrypt(key))
            stream.fd.sync()
        }
        check(temporary.renameTo(file))
        return key
    }
}
