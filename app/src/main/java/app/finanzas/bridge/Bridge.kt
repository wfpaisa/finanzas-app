package app.finanzas.bridge

import android.Manifest.permission.*
import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.util.Base64
import android.webkit.WebView
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebViewCompat
import app.finanzas.*
import app.finanzas.notices.*
import app.finanzas.server.ServerMode
import app.finanzas.backup.Backups
import app.finanzas.data.RuleType
import app.finanzas.updates.Updates
import kotlinx.coroutines.flow.first
import app.finanzas.capture.NoticeListenerService
import app.finanzas.server.PocketBaseServer
import app.finanzas.server.PocketBaseServer.ORIGIN
import java.io.File
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

class Bridge(private val activity: FragmentActivity, private val theme: (Int, Boolean) -> Unit) {
    private val app = activity.application as FinanzasApp
    private val backups = Backups(app, activity)
    private val updates = Updates(app, activity, ::event)
    private val prefs = activity.getSharedPreferences("finanzas", 0)
    private val available get() = activity.getSystemService(KeyguardManager::class.java).isDeviceSecure
    val enabled get() = available && prefs.getBoolean("lock", true)
    private val handlers = mutableMapOf<String, suspend (JSONObject) -> Any>()
    private var proxy: JavaScriptReplyProxy? = null
    private val permission = activity.registerForActivityResult(RequestPermission()) { notifyState() }
    private var destination: CompletableDeferred<Uri?>? = null
    private val document = activity.registerForActivityResult(StartActivityForResult()) {
        destination?.complete(if (it.resultCode == -1) it.data?.data else null)
    }
    private data class Export(val id: String, val file: File, val name: String, val type: String)
    private var export: Export? = null
    private val mutex = Mutex()

    fun register(method: String, handler: suspend (JSONObject) -> Any) { handlers[method] = handler }

    init {
        NoticeBridge(app).install(this)
        for (name in listOf("estado","conectar","desconectar","configurar","ahora","listar",
                "restaurar","guardarArchivo","restaurarArchivo"))
            register("respaldo.$name") { backups.run(name, it) }
        register("actualizacion.buscar") { updates.check(); notifyState(); updates.state() }
        register("actualizacion.instalar") { updates.install(); true }
        register("actualizacion.automatica") { updates.configure(it.getBoolean("activo")); notifyState(); true }
        register("servidor.estado") { ServerMode.state(app) }
        register("servidor.cambiar") { ServerMode.change(app, it.getBoolean("activo")) }
        register("servidor.mcp") { ServerMode.mcp(app, it.getBoolean("activo")) }
        activity.lifecycleScope.launch {
            app.events.collect { if (it == "estado") notifyState() else event(it, JSONObject()) }
        }
        register("estado") { state() }
        register("sesion") {
            val user = it.optString("userId")
            if (app.user != user) {
                prefs.edit().putString("userId", user).apply()
                app.processor.enqueue()
                app.syncOrigins()
                notifyState()
            }
            true
        }
        register("tema") {
            val color = Color.parseColor(it.getString("background"))
            val dark = it.getBoolean("dark")
            prefs.edit().putInt("background", color).putBoolean("dark", dark).apply()
            theme(color, dark)
            true
        }
        register("bloqueo.cambiar") {
            val active = it.getBoolean("activo")
            require(!active || available)
            prefs.edit().putBoolean("lock", active).apply()
            notifyState()
            true
        }
        register("permiso.pedir") {
            when (it.getString("cual")) {
                "sms" -> permission.launch(RECEIVE_SMS)
                "publicar" -> if (Build.VERSION.SDK_INT >= 33) permission.launch(POST_NOTIFICATIONS)
                "notificaciones" -> activity.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                "bateria" -> activity.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:${activity.packageName}")))
                else -> error("permiso")
            }
            true
        }
        register("archivo.inicio") { params ->
            mutex.withLock {
                val name = File(params.getString("nombre")).name
                val type = params.getString("tipo").ifBlank { "application/octet-stream" }
                val id = UUID.randomUUID().toString()
                export?.file?.delete()
                export = Export(id, File.createTempFile("export-", ".tmp", activity.cacheDir), name, type)
                JSONObject().put("id", id)
            }
        }
        register("archivo.parte") { params ->
            mutex.withLock {
                val file = lookup(params).file
                val encoded = params.getString("base64")
                require(encoded.length <= 699052)
                withContext(Dispatchers.IO) {
                    val bytes = Base64.decode(encoded, Base64.DEFAULT)
                    require(bytes.size <= 512 * 1024)
                    file.appendBytes(bytes)
                }
                true
            }
        }
        register("archivo.fin") { params ->
            mutex.withLock {
                val item = lookup(params)
                val result = CompletableDeferred<Uri?>()
                PocketBaseServer.retain()
                destination = result
                try {
                    document.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                        .setType(item.type).putExtra(Intent.EXTRA_TITLE, item.name))
                    val uri = result.await() ?: return@withLock cancelled()
                    withContext(Dispatchers.IO) {
                        checkNotNull(activity.contentResolver.openOutputStream(uri)).use { out ->
                            item.file.inputStream().use { it.copyTo(out) }
                        }
                    }
                    true
                } finally {
                    destination = null
                    clearExport()
                    withContext(NonCancellable) { PocketBaseServer.release() }
                }
            }
        }
    }

    private fun lookup(params: JSONObject) = checkNotNull(export).also { require(it.id == params.getString("id")) }

    fun clearExport() {
        export?.file?.delete()
        export = null
    }

    private suspend fun state(): JSONObject = withContext(Dispatchers.IO) {
        val listener = ComponentName(activity, NoticeListenerService::class.java)
        val notices = JSONObject()
            .put("activos", !app.noticesPaused && app.database.allowedRules().all().first().any {
                it.type == RuleType.APP || it.type == RuleType.SMS_PREFIX
            })
            .put("permisoNotificaciones", activity.getSystemService(NotificationManager::class.java)
                .isNotificationListenerAccessGranted(listener))
            .put("permisoSms", activity.checkSelfPermission(RECEIVE_SMS) == PERMISSION_GRANTED)
            .put("permisoPublicar", Build.VERSION.SDK_INT < 33 || activity.checkSelfPermission(POST_NOTIFICATIONS) == PERMISSION_GRANTED)
            .put("sinRestriccionBateria", activity.getSystemService(PowerManager::class.java)
                .isIgnoringBatteryOptimizations(activity.packageName))
            .put("pendientes", app.database.queue().count(app.user, pending))
            .put("porRevisar", app.database.queue().count(app.user, review))
            .put("falloEn", activity.getSharedPreferences("capture_status", 0).getLong("writeFailedAt", 0))
        JSONObject().put("version", BuildConfig.VERSION_NAME).put("avisos", notices)
            .put("respaldo", backups.state()).put("servidor", ServerMode.state(app))
            .put("actualizacion", updates.state())
            .put("bloqueo", JSONObject().put("activo", enabled).put("disponible", available))
    }

    fun notifyState() {
        if (proxy != null) activity.lifecycleScope.launch { runCatching { event("estado", state()) } }
    }

    fun checkUpdates(loaded: Boolean) {
        activity.lifecycleScope.launch { if (updates.automatic(loaded)) notifyState() }
    }

    fun event(name: String, data: JSONObject) {
        proxy?.postMessage(obj("event" to name, "data" to data).toString())
    }

    fun detach() { proxy = null }

    fun attach(view: WebView) {
        proxy = null
        WebViewCompat.addWebMessageListener(view, "FinanzasAndroid", setOf(ORIGIN)) { _, msg, origin, main, reply ->
            if (!main || origin.toString().trimEnd('/') != ORIGIN) return@addWebMessageListener
            val request = runCatching { JSONObject(msg.data!!) }.getOrNull() ?: return@addWebMessageListener
            val method = request.optString("method")
            proxy = reply
            activity.lifecycleScope.launch {
                val response = JSONObject().put("id", request.opt("id") ?: JSONObject.NULL)
                try {
                    val value = handlers.getValue(method)(request.optJSONObject("params") ?: JSONObject())
                    response.put("ok", true).put("result", value)
                } catch (e: Exception) {
                    currentCoroutineContext().ensureActive()
                    val message = if (method.startsWith("archivo.")) R.string.export_error else R.string.action_error
                    response.put("ok", false).put("error", (e as? UserMessage)?.message ?: activity.getString(message))
                }
                reply.postMessage(response.toString())
            }
        }
    }
}
