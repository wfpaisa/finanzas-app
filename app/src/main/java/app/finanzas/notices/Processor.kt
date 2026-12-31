package app.finanzas.notices

import android.content.Context
import androidx.work.*
import app.finanzas.FinanzasApp
import app.finanzas.bridge.*
import app.finanzas.capture.*
import app.finanzas.data.*
import app.finanzas.filter.*
import app.finanzas.server.PocketBaseServer
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

fun OutboxNotice.origin(): String {
    if (source != Source.SMS && packageName !in ExplorationPolicy.smsPackages) return "app:$packageName"
    return "sms:" + (PrefixSuggestion.from(text) ?: sender.filter(Char::isDigit))
}

fun OutboxNotice.body(user: String) = obj("owner" to user, "external_id" to externalId,
    "origin" to origin(), "sms" to origin().startsWith("sms:"), "sender" to sender,
    "title" to title.orEmpty(), "text" to text, "received_at" to receivedAt,
    "choice" to choice?.let(::JSONObject))

data class Outcome(val item: OutboxNotice, val discard: Decision? = null, val created: Boolean = false)

suspend fun process(item: OutboxNotice, user: String, post: suspend (JSONObject) -> JSONObject): Outcome {
    if (user.isBlank()) return Outcome(item)
    try {
        val body = item.body(user)
        val result = post(body)
        val status = result.getString("status")
        val reason = result.optString("reason")
        return when (status) {
            "created", "duplicate" -> {
                val tx = result.optJSONObject("transaction")
                val details = tx ?: result.optJSONObject("parsed")
                    ?: post(body.put("dry_run", true)).optJSONObject("parsed")
                val id = tx?.getString("id") ?: result.getString("transaction")
                Outcome(item.copy(status = OutboxStatus.REGISTERED, transactionId = id,
                    sentAt = System.currentTimeMillis(), amount = details?.optDouble("amount")?.takeIf { it.isFinite() },
                    type = details?.optString("type"), description = details?.optString("description"),
                    parsed = details?.toString(), choice = null, lastError = null), created = status == "created")
            }
            "review" -> Outcome(item.copy(status = OutboxStatus.REVIEW, lastError = reason,
                parsed = result.getJSONObject("parsed").toString(), choice = null))
            "ignored" -> Outcome(item, Decision.valueOf(reason.uppercase()))
            else -> error("status")
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        return Outcome(item.copy(status = OutboxStatus.ERROR, lastError = (e as? UserMessage)?.message ?: "retry"))
    }
}

class Processor(private val app: FinanzasApp) : NoticeProcessor {
    val mutex = Mutex()
    private val dao get() = app.database.queue()

    override fun enqueue() {
        if (app.user.isBlank()) return
        WorkManager.getInstance(app).enqueueUniqueWork("avisos", ExistingWorkPolicy.APPEND_OR_REPLACE,
            OneTimeWorkRequestBuilder<NoticeWorker>()
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build())
        app.captureScope.launch { runCatching { drain(false) } }
    }

    suspend fun drain(retry: Boolean) = mutex.withLock {
        dao.resetStuckSending()
        val user = app.user
        if (user.isBlank()) return@withLock true
        var last = 0L
        var success = true
        while (user == app.user) {
            val batch = dao.batch(user, last)
            if (batch.isEmpty()) break
            for (row in batch) {
                if (user != app.user) return@withLock success
                last = row.id
                if (!retry && row.status == OutboxStatus.ERROR) continue
                val sending = row.copy(owner = user, status = OutboxStatus.SENDING, attempts = row.attempts + 1)
                dao.update(sending)
                val result = process(sending, user) { PocketBaseServer.device("aviso", it) }
                val item = result.item
                if (result.discard != null) dao.move(item, result.discard) else dao.update(item)
                if (item.status == OutboxStatus.ERROR) success = false
                if (user == app.user) {
                    if (result.created) Alerts.registered(app, item)
                    if (item.status == OutboxStatus.REVIEW) Alerts.review(app)
                    if (item.status == OutboxStatus.REGISTERED) app.events.tryEmit("movimientos")
                }
                app.events.tryEmit("estado")
            }
        }
        success
    }
}

class NoticeWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun getForegroundInfo() = Alerts.processing(applicationContext)
    override suspend fun doWork() = try {
        if ((applicationContext as FinanzasApp).processor.drain(true)) Result.success() else Result.retry()
    } catch (_: Exception) { Result.retry() }
}

class AutomaticWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork() = try {
        PocketBaseServer.device("automatico", JSONObject())
        (applicationContext as FinanzasApp).events.tryEmit("movimientos")
        Result.success()
    } catch (_: Exception) { Result.retry() }
}
