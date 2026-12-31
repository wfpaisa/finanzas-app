package app.finanzas.updates

import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import androidx.core.content.FileProvider
import androidx.fragment.app.FragmentActivity
import app.finanzas.*
import app.finanzas.bridge.*
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import org.json.JSONObject

class Updates(private val app: FinanzasApp, private val activity: FragmentActivity,
              private val event: (String, JSONObject) -> Unit) {
    private val prefs = app.getSharedPreferences("updates", 0)
    private val folder get() = File(app.cacheDir, "actualizaciones").apply { mkdirs() }
    private val mutex = Mutex()
    private val client get() = ReleaseClient(UpdateSource.base)
    private val release get() = prefs.getString("release", null)
        ?.let { runCatching { Release.from(JSONObject(it)) }.getOrNull() }
        ?.takeIf { newer(it.version, BuildConfig.VERSION_NAME) }

    fun state() = obj("actual" to BuildConfig.VERSION_NAME, "automatica" to prefs.getBoolean("auto", true),
        "revisada" to prefs.getLong("checked", 0),
        "disponible" to (release?.let { obj("version" to it.version, "notas" to it.notes, "tamano" to it.size) } ?: JSONObject.NULL))

    fun configure(active: Boolean) = prefs.edit().putBoolean("auto", active).apply()

    suspend fun check() = withContext(Dispatchers.IO) {
        val found = network("No se pudo buscar una versión nueva. Revisa tu conexión a internet y vuelve a intentarlo.") {
            client.latest()
        }
        prefs.edit().putLong("checked", System.currentTimeMillis())
            .putString("release", found?.json()?.toString()).apply()
        if (release == null) folder.listFiles()?.forEach { it.delete() }
    }

    /** Una vez al día, al abrir la app. Devuelve si consultó. */
    suspend fun automatic(): Boolean {
        val elapsed = System.currentTimeMillis() - maxOf(prefs.getLong("checked", 0), prefs.getLong("tried", 0))
        if (!prefs.getBoolean("auto", true) || elapsed in 0 until TimeUnit.DAYS.toMillis(1)) return false
        // Sin conexión se intenta de nuevo en una hora, no en cada regreso a la app.
        prefs.edit().putLong("tried", System.currentTimeMillis() - TimeUnit.HOURS.toMillis(23)).apply()
        return try { check(); true }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { false }
    }

    suspend fun install() {
        if (!mutex.tryLock()) throw UserMessage("La descarga ya está en curso.")
        try {
            val target = release ?: throw UserMessage("Ya tienes la versión más reciente.")
            val file = File(folder, "finanzas-${target.version}.apk")
            withContext(Dispatchers.IO) {
                if (!file.exists() || !valid(file)) {
                    folder.listFiles()?.forEach { it.delete() }
                    var shown = 0L
                    network("No se pudo descargar la versión nueva. Revisa tu conexión a internet y vuelve a intentarlo.") {
                        client.download(target, file) { received ->
                            if (received - shown >= target.size / 50 || received == target.size) {
                                shown = received
                                activity.runOnUiThread {
                                    event("actualizacion", obj("recibido" to received, "total" to target.size))
                                }
                            }
                        }
                    }
                    if (!valid(file)) {
                        file.delete()
                        throw UserMessage("Este archivo no está firmado con la misma llave que tu Finanzas. No se instaló.")
                    }
                }
            }
            val uri = FileProvider.getUriForFile(app, "${app.packageName}.files", file)
            activity.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        } finally {
            mutex.unlock()
        }
    }

    /** El APK debe ser esta misma app, más nuevo y con la misma firma. */
    private fun valid(file: File): Boolean {
        val pm = app.packageManager
        @Suppress("DEPRECATION")
        val flags = PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
        val next = pm.getPackageArchiveInfo(file.path, flags) ?: return false
        val current = pm.getPackageInfo(app.packageName, flags)
        val signers = signers(next)
        return next.packageName == app.packageName && next.longVersionCode > current.longVersionCode &&
            signers.isNotEmpty() && signers == signers(current)
    }

    @Suppress("DEPRECATION")
    private fun signers(info: PackageInfo) =
        (info.signingInfo?.apkContentsSigners ?: info.signatures).orEmpty().map { it.toCharsString() }.toSet()

    private inline fun <T> network(message: String, action: () -> T): T =
        try { action() } catch (_: IOException) { throw UserMessage(message) }
}
