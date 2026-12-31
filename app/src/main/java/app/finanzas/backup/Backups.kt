package app.finanzas.backup

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.*
import android.util.Base64
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.fragment.app.FragmentActivity
import androidx.work.*
import app.finanzas.FinanzasApp
import app.finanzas.bridge.*
import app.finanzas.config.KeystoreCipher
import app.finanzas.notices.Alerts
import app.finanzas.server.PocketBaseServer
import java.io.File
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.*

class Backups(private val app: FinanzasApp, activity: FragmentActivity? = null) {
    private val prefs = app.getSharedPreferences("backup", 0)
    private val auth = GoogleAuth(app, activity)
    private val manager = RestoreManager(app)
    private var selection: CompletableDeferred<Uri?>? = null
    private val picker = activity?.registerForActivityResult(StartActivityForResult()) {
        selection?.complete(if (it.resultCode == Activity.RESULT_OK) it.data?.data else null)
    }

    fun state() = obj("conectado" to prefs.getBoolean("connected", false),
        "activo" to prefs.getBoolean("active", false), "soloWifi" to prefs.getBoolean("wifi", true),
        "protegido" to prefs.contains("password"), "ultimo" to prefs.getLong("last", 0),
        "error" to prefs.getString("error", null))

    private fun password(): String? = prefs.getString("password", null)?.let {
        try { KeystoreCipher().decrypt(Base64.decode(it, Base64.DEFAULT)).decodeToString() }
        catch (_: Exception) { throw UserMessage("Vuelve a guardar la clave de los respaldos en este celular.") }
    }

    private suspend fun pick(save: String? = null) = withContext(Dispatchers.Main) {
        val intent = if (save == null) Intent(Intent.ACTION_OPEN_DOCUMENT)
            else Intent(Intent.ACTION_CREATE_DOCUMENT).putExtra(Intent.EXTRA_TITLE, save)
        val result = CompletableDeferred<Uri?>()
        selection = result
        try {
            checkNotNull(picker).launch(intent.addCategory(Intent.CATEGORY_OPENABLE)
                .setType(if (save == null) "*/*" else "application/octet-stream"))
            result.await()
        } finally { selection = null }
    }

    private fun configure(p: JSONObject) {
        val active = p.optBoolean("activo", prefs.getBoolean("active", false))
        val wifi = p.optBoolean("soloWifi", prefs.getBoolean("wifi", true))
        if (active && !prefs.getBoolean("connected", false)) throw DriveError(401)
        val changes = prefs.edit().putBoolean("active", active).putBoolean("wifi", wifi)
        if (p.optBoolean("quitarClave")) changes.remove("password")
        else if (p.optString("clave").isNotEmpty()) {
            val data = KeystoreCipher().encrypt(p.getString("clave").toByteArray())
            changes.putString("password", Base64.encodeToString(data, Base64.NO_WRAP))
        }
        check(changes.commit())
        val wm = WorkManager.getInstance(app)
        if (!active) wm.cancelUniqueWork("respaldo")
        else wm.enqueueUniquePeriodicWork("respaldo", ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<BackupWorker>(1, TimeUnit.DAYS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build())
    }

    private suspend fun save(work: File, key: String?, drive: DriveClient?): Any {
        val suffix = if (key.isNullOrEmpty()) ".zip" else ".finz"
        val name = SimpleDateFormat("'finanzas-'yyyy-MM-dd-HHmm", Locale.ROOT).format(Date()) + suffix
        val uri = if (drive == null) pick(name.replace("finanzas-", "finanzas-copia-")) ?: return cancelled() else null
        val snapshot = manager.snapshot()
        try {
            val file = if (key.isNullOrEmpty()) snapshot else File(work, name).also { encrypted ->
                snapshot.inputStream().buffered().use { input ->
                    encrypted.outputStream().buffered().use { BackupCrypto.encrypt(input, it, key) }
                }
            }
            if (drive != null) {
                drive.upload(file, name)
            } else {
                checkNotNull(app.contentResolver.openOutputStream(checkNotNull(uri), "wt")).use { out ->
                    file.inputStream().use { it.copyTo(out) }
                }
            }
            prefs.edit().putLong("last", System.currentTimeMillis()).remove("error").apply()
            return true
        } finally { snapshot.delete() }
    }

    suspend fun run(method: String, params: JSONObject = JSONObject()): Any = withContext(Dispatchers.IO) {
        if (method == "estado") return@withContext state()
        lock.withLock {
            val work = File(app.cacheDir, "backup-work")
            work.deleteRecursively()
            check(work.mkdir())
            PocketBaseServer.retain()
            try {
                val drive = if (method in setOf("conectar","listar","ahora","restaurar"))
                    DriveProvider.client { auth.authorize() } ?: return@withLock cancelled() else null
                when (method) {
                    "conectar" -> prefs.edit().putBoolean("connected", true).remove("error").apply()
                    "desconectar" -> {
                        configure(obj("activo" to false))
                        prefs.edit().putBoolean("connected", false).remove("error").apply()
                    }
                    "configurar" -> configure(params)
                    "listar" -> return@withLock JSONArray(drive!!.list().map {
                        obj("id" to it.getString("id"), "nombre" to it.getString("name"),
                            "fecha" to it.optString("createdTime"), "tamano" to it.optLong("size"))
                    })
                    "ahora","guardarArchivo" -> return@withLock save(work,
                        params.optString("clave").takeIf { it.isNotEmpty() } ?: password(), drive)
                    "restaurar","restaurarArchivo" -> {
                        val file = File(work, "incoming.bin")
                        if (drive != null) drive.download(params.getString("id"), file)
                        else {
                            val uri = pick() ?: return@withLock cancelled()
                            checkNotNull(app.contentResolver.openInputStream(uri)).use { input ->
                                file.outputStream().use { copyLimited(input, it) }
                            }
                        }
                        manager.restore(file, params.optString("clave").ifEmpty { password() }, work)
                    }
                }
                state()
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                val error = e as? UserMessage ?: UserMessage("Revisa la conexión y el espacio disponible antes de volver a intentar el respaldo.")
                if (method == "ahora") prefs.edit().putString("error", error.message).apply()
                throw error
            } finally {
                work.deleteRecursively()
                withContext(NonCancellable) { PocketBaseServer.release() }
                if (method != "listar") app.events.tryEmit("estado")
            }
        }
    }

    companion object { private val lock = Mutex() }
}

class BackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as FinanzasApp
        val backups = Backups(app)
        val state = backups.state()
        if (!state.getBoolean("activo")) return Result.success()
        val cm = app.getSystemService(ConnectivityManager::class.java)
        if (state.getBoolean("soloWifi") && cm.getNetworkCapabilities(cm.activeNetwork)
                ?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true) return Result.retry()
        return try {
            backups.run("ahora")
            Result.success()
        } catch (e: Exception) {
            if (e is DriveError && e.code == 401) {
                Alerts.reconnect(app)
                Result.success()
            } else Result.retry()
        }
    }
}
