package app.finanzas.exploration

import android.content.Context
import app.finanzas.capture.*
import app.finanzas.data.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class ExplorationRepository(
    private val context: Context,
    private val database: () -> AppDatabase,
) {
    private val preferences = context.getSharedPreferences("exploration", Context.MODE_PRIVATE)
    private val mutex = Mutex()
    private val mutableWindow = MutableStateFlow(readWindow())
    val window = mutableWindow.asStateFlow()

    private fun readWindow(): ExplorationWindow? {
        val start = preferences.getLong("startedAt", 0)
        val end = preferences.getLong("endsAt", 0)
        return if (end > start) ExplorationWindow(start, end) else null
    }

    suspend fun start(days: Int) = mutex.withLock {
        val window = ExplorationWindow.starting(System.currentTimeMillis(), days)
        if (mutableWindow.value?.isExpired(System.currentTimeMillis()) == true) stopLocked()
        check(preferences.edit().putLong("startedAt", window.startedAt).putLong("endsAt", window.endsAt).commit())
        mutableWindow.value = window
        ExplorationNotifications.show(context, window)
        ExplorationExpiryWorker.schedule(context, window)
    }

    suspend fun stop() = mutex.withLock { stopLocked() }

    private suspend fun stopLocked() {
        // Se conserva la ventana hasta completar el borrado para poder reintentarlo si falla.
        database().exploration().deleteAll()
        check(preferences.edit().clear().commit())
        mutableWindow.value = null
        ExplorationNotifications.cancel(context)
        ExplorationExpiryWorker.cancel(context)
    }

    suspend fun checkExpiry() = mutex.withLock {
        if (mutableWindow.value?.isExpired(System.currentTimeMillis()) == true) stopLocked()
    }

    suspend fun restore() = mutex.withLock {
        val window = mutableWindow.value ?: return@withLock
        if (window.isExpired(System.currentTimeMillis())) stopLocked()
        else {
            ExplorationNotifications.show(context, window)
            ExplorationExpiryWorker.schedule(context, window)
        }
    }

    suspend fun store(notice: CapturedNotice, appLabel: String?, excluded: Set<String> = emptySet()) = mutex.withLock {
        val window = mutableWindow.value ?: return@withLock
        if (window.isExpired(System.currentTimeMillis())) {
            stopLocked()
            return@withLock
        }
        if (!ExplorationPolicy.shouldStore(notice, context.packageName) || notice.packageName in excluded) return@withLock
        val dao = database().exploration()
        val redact = app.finanzas.filter.VerificationCodeDetector.hasCode(notice.fullText)
        dao.insert(ExplorationNotice(source = notice.source, packageName = notice.packageName,
            appLabel = appLabel, sender = notice.sender, title = if (redact) "" else notice.title,
            text = if (redact) "" else notice.text, postedAt = notice.postedAt,
            hasAmount = !redact && AmountDetector.hasAmount(notice.fullText), notificationKey = notice.notificationKey))
    }
}
