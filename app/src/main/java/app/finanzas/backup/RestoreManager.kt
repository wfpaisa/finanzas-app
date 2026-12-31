package app.finanzas.backup

import app.finanzas.FinanzasApp
import app.finanzas.bridge.UserMessage
import app.finanzas.server.*
import java.io.File
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

class RestoreManager(private val app: FinanzasApp) {
    suspend fun snapshot(): File {
        val name = PocketBaseServer.device("respaldo", JSONObject(), 600).getString("name")
        require(name == File(name).name)
        return File(app.filesDir, "pb_data/backups/$name").also { check(it.isFile) }
    }

    suspend fun restore(source: File, password: String?, work: File) {
        val incoming = File(work, "incoming")
        if (BackupArchive.isExport(source))
            throw UserMessage("Este archivo se creó con «Exportar mis datos». Ábrelo en Más → Respaldos con «Importar datos».")
        val encrypted = source.inputStream().use { it.read() != 'P'.code }
        val zip = if (!encrypted) source else {
            if (password.isNullOrEmpty()) throw UserMessage("Escribe la clave del respaldo para recuperarlo.")
            val decoded = File(work, "decoded.zip")
            try {
                source.inputStream().buffered().use { input ->
                    decoded.outputStream().buffered().use { BackupCrypto.decrypt(input, it, password) }
                }
            } catch (_: Exception) {
                throw UserMessage("La clave no coincide o el respaldo está incompleto. Revisa la clave y el archivo.")
            }
            decoded
        }
        try {
            BackupArchive.unpack(zip, incoming)
            BackupArchive.validate(incoming)
        } catch (_: Exception) {
            throw UserMessage("El respaldo está dañado o no contiene una base de Finanzas. Elige otra copia.")
        }
        app.processor.mutex.withLock {
            if (PocketBaseServer.shared) ServerMode.change(app, false)
            val saved = snapshot()
            val previous = File(app.filesDir, "antes-de-restaurar.zip")
            check(saved.renameTo(previous))
            val user = app.user
            app.prefs.edit().remove("userId").commit()
            try {
                PocketBaseServer.replaceData(incoming)
                app.events.tryEmit("estado")
            } catch (_: Exception) {
                app.prefs.edit().putString("userId", user).commit()
                throw UserMessage("No se pudo iniciar el respaldo. Revisa la copia antes de volver a intentarlo.")
            }
        }
    }
}
