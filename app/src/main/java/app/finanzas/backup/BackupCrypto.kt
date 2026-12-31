package app.finanzas.backup

import java.io.*
import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.*
import javax.crypto.spec.*

object BackupCrypto {
    private val magic = "FINZ01".toByteArray()
    private const val BLOCK = 256 * 1024
    private fun derive(password: String, salt: ByteArray): SecretKeySpec {
        require(password.isNotEmpty())
        val spec = PBEKeySpec(password.toCharArray(), salt, 600_000, 256)
        return try {
            SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded, "AES")
        } finally { spec.clearPassword() }
    }

    private fun cipher(mode: Int, key: SecretKeySpec, counter: Long, last: Boolean): Cipher {
        val iv = ByteBuffer.allocate(12).putInt(if (last) 1 else 0).putLong(counter).array()
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, key, GCMParameterSpec(128, iv))
            updateAAD(magic)
        }
    }

    fun encrypt(input: InputStream, output: OutputStream, password: String) {
        val salt = ByteArray(16).also(SecureRandom()::nextBytes)
        val key = derive(password, salt)
        val out = DataOutputStream(output)
        out.write(magic)
        out.write(salt)
        val buffer = ByteArray(BLOCK)
        var counter = 0L
        while (true) {
            val n = input.read(buffer)
            val last = n == -1
            val size = n.coerceAtLeast(0)
            out.writeInt(size)
            out.write(cipher(Cipher.ENCRYPT_MODE, key, counter++, last).doFinal(buffer, 0, size))
            if (last) break
        }
    }

    fun decrypt(input: InputStream, output: OutputStream, password: String) {
        val source = DataInputStream(input)
        require(ByteArray(magic.size).also(source::readFully).contentEquals(magic))
        val key = derive(password, ByteArray(16).also(source::readFully))
        var counter = 0L
        while (true) {
            val n = source.readInt()
            require(n in 0..BLOCK)
            val block = ByteArray(n + 16).also(source::readFully)
            output.write(cipher(Cipher.DECRYPT_MODE, key, counter++, n == 0).doFinal(block))
            if (n == 0) {
                require(source.read() == -1)
                return
            }
        }
    }
}
