package app.finanzas

import android.app.Application
import androidx.work.*
import app.finanzas.notices.*
import app.finanzas.bridge.UserMessage
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableSharedFlow
import org.json.JSONObject
import app.finanzas.server.PocketBaseServer
import androidx.lifecycle.ProcessLifecycleOwner
import app.finanzas.capture.*
import app.finanzas.data.AppDatabase
import app.finanzas.exploration.ExplorationRepository
import kotlinx.coroutines.*

class FinanzasApp : Application() {
    val captureScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val database by lazy { AppDatabase.open(this) }
    val deduplicator = NoticeDeduplicator()
    val exploration by lazy { ExplorationRepository(this, { database }) }
    val prefs by lazy { getSharedPreferences("finanzas", 0) }
    var noticesPaused
        get() = prefs.getBoolean("noticesPaused", false)
        set(value) {
            val changes = prefs.edit().putBoolean("noticesPaused", value)
            // Al reactivar, los avisos recibidos durante la pausa siguen sin registrarse.
            if (noticesPaused && !value) changes.putLong("noticesSince", System.currentTimeMillis())
            check(changes.commit())
        }
    val user get() = prefs.getString("userId", "").orEmpty()
    fun requireUser() = user.ifEmpty { throw UserMessage("Inicia sesión para consultar tus avisos.") }
    val events = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val processor = Processor(this)
    val origins = Origins(this)
    fun syncOrigins() {
        if (user.isNotEmpty()) captureScope.launch { runCatching { origins.sync() } }
    }
    val captureRouter by lazy { CaptureRouter(this, exploration, { database }, deduplicator, captureScope, processor) {
        noticesPaused || it.postedAt < prefs.getLong("noticesSince", 0)
    } }
    val lock = app.finanzas.lock.LockPolicy(android.os.SystemClock::elapsedRealtime)
    override fun onCreate() {
        super.onCreate()
        PocketBaseServer.initialize(this)
        ProcessLifecycleOwner.get().lifecycle.addObserver(PocketBaseServer)
        app.finanzas.data.CleanupWorker.schedule(this)
        captureRouter
        WorkManager.getInstance(this).enqueueUniquePeriodicWork("automatico", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<AutomaticWorker>(1, TimeUnit.DAYS).setInitialDelay(1, TimeUnit.DAYS).build())
        captureScope.launch {
            processor.mutex.lock()
            try { database.queue().resetStuckSending() } finally { processor.mutex.unlock() }
            if (database.queue().count(user, pending + app.finanzas.data.OutboxStatus.ERROR) > 0) processor.enqueue()
        }
        captureScope.launch {
            PocketBaseServer.state.collect {
                if (it == PocketBaseServer.Ready) {
                    origins.lastCopy = null
                    syncOrigins()
                    runCatching { PocketBaseServer.device("automatico", JSONObject()); events.tryEmit("movimientos") }
                }
            }
        }
        captureScope.launch {
            try { exploration.restore() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { /* Se reintentará al abrir la app o recibir un aviso. */ }
        }
    }
}
