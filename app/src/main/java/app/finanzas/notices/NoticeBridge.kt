package app.finanzas.notices

import android.net.Uri
import androidx.room.withTransaction
import app.finanzas.FinanzasApp
import app.finanzas.bridge.*
import app.finanzas.capture.*
import app.finanzas.data.*
import app.finanzas.filter.*
import app.finanzas.server.PocketBaseServer
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withLock
import org.json.*

val pending = listOf(OutboxStatus.PENDING, OutboxStatus.SENDING)
val review = listOf(OutboxStatus.REVIEW, OutboxStatus.ERROR)

class NoticeBridge(private val app: FinanzasApp) {
    private val dao get() = app.database.queue()

    fun install(bridge: Bridge) {
        fun on(name: String, block: suspend (JSONObject) -> Any) =
            bridge.register(name) { withContext(Dispatchers.IO) { block(it) } }
        on("origenes.apps") { app.origins.apps(null) }
        on("origenes.sugeridos") { app.origins.apps(it.optJSONArray("catalogo") ?: JSONArray()) }
        on("origenes.listar") { app.origins.list() }
        for (method in listOf("guardar","eliminar","activar","importar"))
            on("origenes.$method") { app.origins.change(method, it) }
        on("reglas.listar") { PocketBaseServer.device("reglas?owner=${Uri.encode(app.requireUser())}").getJSONArray("items") }
        on("reglas.guardar") { PocketBaseServer.device("reglas", it.put("owner", app.requireUser())).getJSONArray("items") }
        on("exploracion.estado") {
            app.exploration.checkExpiry()
            val window = app.exploration.window.value
            obj("activo" to (window != null), "hasta" to window?.endsAt)
        }
        on("exploracion.iniciar") { app.exploration.start(it.getInt("dias")); true }
        on("exploracion.detener") { app.exploration.stop(); true }
        on("exploracion.borrar") { app.database.exploration().deleteAll(); true }
        on("exploracion.listar") {
            app.exploration.checkExpiry()
            JSONArray(app.database.exploration().recent().map {
                obj("clave" to it.id.toString(), "titulo" to it.title.orEmpty(), "texto" to it.text,
                    "nombre" to (it.appLabel ?: it.sender), "paquete" to it.packageName, "fecha" to it.postedAt)
            })
        }
        on("avisos.listar") { list(it) }
        on("avisos.visibles") { JSONArray(visible().map { (n, label) ->
            obj("clave" to ExternalId.of(n), "titulo" to n.title.orEmpty(), "texto" to n.text, "nombre" to label)
        }) }
        on("avisos.agregarVisible") { p ->
            val notice = visible().firstOrNull { ExternalId.of(it.first) == p.getString("clave") }?.first
                ?: throw UserMessage("El aviso ya no está en la barra de notificaciones. Actualiza la lista.")
            dao.insert(notice.queued().copy(owner = app.requireUser()))
            app.processor.enqueue()
            true
        }
        on("avisos.probar") {
            val sms = it.getString("tipo") == "sms"
            val value = it.getString("valor")
            val n = CapturedNotice(if (sms) Source.SMS else Source.NOTIFICATION, if (sms) null else value,
                if (sms) "85432" else value, it.getString("texto"), System.currentTimeMillis())
            val decision = app.captureRouter.evaluate(n).decision
            if (decision != Decision.ACCEPTED) obj("status" to "ignored", "reason" to decision.name.lowercase())
            else PocketBaseServer.device("aviso", n.queued().body(app.requireUser()).put("dry_run", true))
        }
        for (action in listOf("resolver","reintentar","recuperar","eliminar","descartar"))
            on("avisos.$action") { mutate(action, it) }
    }

    private suspend fun visible() = NoticeListenerService.connected?.visibleNotices().orEmpty()
        .filterNot { VerificationCodeDetector.hasCode(it.first.fullText) || dao.seen(ExternalId.of(it.first)) }

    private suspend fun mutate(action: String, p: JSONObject): Boolean {
        val id = p.getLong("id")
        val user = app.requireUser()
        app.processor.mutex.withLock {
            app.database.withTransaction {
                if (action == "recuperar" || p.optString("grupo") == "descartados") {
                    val old = dao.findDiscarded(id, user) ?: throw UserMessage("Actualiza la lista de avisos descartados.")
                    if (action == "recuperar") {
                        if (old.decision == Decision.VERIFICATION_CODE) throw UserMessage("Por seguridad, Finanzas no guarda códigos de verificación.")
                        dao.insert(old.captured().queued().copy(owner = user, status = OutboxStatus.REVIEW))
                    }
                    dao.deleteDiscarded(id)
                } else {
                    val old = dao.find(id, user) ?: throw UserMessage("Actualiza la lista de avisos.")
                    when (action) {
                        "eliminar" -> dao.delete(id)
                        "descartar" -> dao.move(old, Decision.MANUAL)
                        else -> {
                            require(old.status in review)
                            dao.update(old.copy(status = OutboxStatus.PENDING, owner = user,
                                choice = p.optJSONObject("choice")?.toString() ?: old.choice))
                        }
                    }
                }
            }
        }
        if (action == "resolver" || action == "reintentar") app.processor.enqueue()
        app.events.tryEmit("estado")
        return true
    }

    private suspend fun list(p: JSONObject): JSONObject {
        val user = app.requireUser()
        val before = p.optLong("antes", Long.MAX_VALUE)
        val limit = p.optInt("limite", 30).coerceIn(1, 100)
        val group = p.getString("grupo")
        val rows = if (group == "descartados") dao.discarded(user, before, limit + 1).map {
            it.captured().queued().copy(id = it.id, lastError = it.decision.name.lowercase())
        } else dao.page(user, if (group == "registrados") listOf(OutboxStatus.REGISTERED) else review, before, limit + 1)
        val items = rows.take(limit).map {
            obj("id" to it.id, "origin" to it.origin(), "sender" to it.sender, "title" to it.title,
                "text" to it.text, "receivedAt" to it.receivedAt, "status" to it.status.name,
                "reason" to it.lastError, "parsed" to it.parsed?.let(::JSONObject), "transaction" to it.transactionId,
                "amount" to it.amount, "type" to it.type, "description" to it.description)
        }
        return obj("items" to JSONArray(items), "hayMas" to (rows.size > limit))
    }
}
