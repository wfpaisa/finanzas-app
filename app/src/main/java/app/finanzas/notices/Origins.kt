package app.finanzas.notices

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.util.Base64
import androidx.core.graphics.drawable.toBitmap
import androidx.room.withTransaction
import app.finanzas.FinanzasApp
import app.finanzas.bridge.*
import app.finanzas.data.*
import app.finanzas.filter.SmsPrefix
import app.finanzas.server.PocketBaseServer
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.*

private val kinds = mapOf("app" to RuleType.APP, "sms" to RuleType.SMS_PREFIX,
    "alerta" to RuleType.ALERT_PATTERN, "excluida" to RuleType.EXPLORATION_EXCLUDED)

private fun rule(tipo: String, raw: String): AllowedRule {
    val type = kinds[tipo] ?: throw UserMessage("Elige un tipo de origen de la lista.")
    val value = if (tipo == "sms") SmsPrefix.clean(raw).orEmpty() else raw.trim()
    if (value.isBlank() || value.length > 250 || ('\n' in value) ||
        (tipo in listOf("app","excluida") && !value.matches(Regex("[a-zA-Z0-9_.]+"))))
        throw UserMessage("Revisa el nombre de la aplicación o el inicio del mensaje.")
    return AllowedRule(type = type, value = value)
}

fun importRules(text: String): List<AllowedRule> = text.lineSequence().mapNotNull { line ->
    if (':' !in line) return@mapNotNull null
    val kind = when (line.substringBefore(':').trim()) {
        "app" -> "app"
        "prefijo" -> "sms"
        "alerta" -> "alerta"
        "excluir" -> "excluida"
        else -> return@mapNotNull null
    }
    runCatching { rule(kind, line.substringAfter(':')) }.getOrNull()
}.distinctBy { it.type to it.value }.toList()

private fun JSONObject.rule() = rule(getString("tipo"), getString("valor"))
private fun AllowedRule.json() = obj("tipo" to kinds.entries.first { it.value == type }.key, "valor" to value)

class Origins(private val app: FinanzasApp) {
    private val mutex = Mutex()
    private val dao get() = app.database.allowedRules()
    private val server = PocketBaseServer
    suspend fun list() = JSONArray(dao.all().first().map { it.json() })

    private suspend fun copy(user: String) {
        if (user.isNotBlank()) server.device("origenes", obj("owner" to user, "items" to list()))
    }

    suspend fun sync() = mutex.withLock {
        val user = app.user
        if (user.isBlank()) return@withLock
        val changes = server.device("solicitudes?owner=${Uri.encode(user)}").getJSONArray("items").objects()
        if (user != app.user) return@withLock
        if (changes.isNotEmpty()) {
            app.database.withTransaction {
                changes.forEach {
                    val item = it.rule()
                    when (it.getString("accion")) {
                        "permitir" -> dao.insert(item)
                        "quitar" -> dao.remove(item.type, item.value)
                    }
                }
            }
            Alerts.changed(app)
            app.events.tryEmit("estado")
            server.device("solicitudes/aplicadas", obj("ids" to JSONArray(changes.map { it.getString("id") })))
        }
        val snapshot = list()
        val key = user + snapshot.toString()
        if (key != lastCopy) {
            server.device("origenes", obj("owner" to user, "items" to snapshot))
            lastCopy = key
        }
    }

    @Volatile var lastCopy: String? = null

    suspend fun change(method: String, p: JSONObject) = mutex.withLock {
        val user = app.requireUser()
        if (method == "activar") {
            val active = p.optBoolean("activos", true)
            // Al desactivar, los bancos y las cuentas quedan guardados.
            if (!active) {
                app.noticesPaused = true
                app.events.tryEmit("estado")
                return@withLock true
            }
        }
        val rules = when (method) {
            "activar" -> p.getJSONArray("items").objects().map {
                val item = it.rule()
                if (it.has("account") && item.type in listOf(RuleType.APP, RuleType.SMS_PREFIX))
                    server.device("reglas", obj("owner" to user, "origin" to "${it.getString("tipo")}:${item.value}",
                        "ref" to "", "account" to it.optString("account")))
                item
            }
            "importar" -> importRules(p.getString("texto")).ifEmpty {
                throw UserMessage("Pega una configuración que incluya aplicaciones, prefijos o palabras de alerta.")
            }
            else -> listOf(p.rule())
        }
        app.database.withTransaction {
            if (method == "activar") dao.clear()
            rules.forEach { if (method == "eliminar") dao.remove(it.type, it.value) else dao.insert(it) }
        }
        if (method == "activar") app.noticesPaused = false
        app.events.tryEmit("estado")
        lastCopy = null
        copy(user)
        true
    }

    fun apps(catalog: JSONArray?): JSONArray {
        val pm = app.packageManager
        val names = catalog?.let { array -> (0 until array.length()).map {
            array.optJSONObject(it)?.optString("paquete") ?: array.optString(it)
        }.toSet() }
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val packages = names ?: pm.queryIntentActivities(launcher, 0).map { it.activityInfo.packageName }.toSet()
        return JSONArray(packages.mapNotNull { pkg ->
            runCatching {
                val info = pm.getApplicationInfo(pkg, 0)
                val bitmap = info.loadIcon(pm).toBitmap(96, 96, Bitmap.Config.ARGB_8888)
                val bytes = ByteArrayOutputStream()
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, bytes)
                obj("paquete" to pkg, "nombre" to info.loadLabel(pm).toString(),
                    "icono" to "data:image/png;base64," + Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP))
            }.getOrNull()
        }.sortedBy { it.getString("nombre") })
    }
}
