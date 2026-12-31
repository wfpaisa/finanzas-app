package app.finanzas.capture

import android.content.Context
import app.finanzas.BuildConfig
import app.finanzas.data.*
import app.finanzas.exploration.ExplorationRepository
import app.finanzas.filter.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class CaptureRouter(
    private val context: Context,
    private val exploration: ExplorationRepository,
    private val database: () -> AppDatabase,
    private val deduplicator: NoticeDeduplicator,
    scope: CoroutineScope,
    private val processor: NoticeProcessor? = null,
    private val paused: (CapturedNotice) -> Boolean = { false },
) {
    private val mutex = Mutex()
    // null impide evaluar con listas vacías antes de la primera lectura o tras un fallo.
    val rules: StateFlow<List<AllowedRule>?> = flow<List<AllowedRule>?> {
        emitAll(database().allowedRules().all())
    }.retryWhen { cause, _ ->
        if (cause is CancellationException) false else {
            emit(null)
            writeFailed()
            delay(1000)
            true
        }
    }.stateIn(scope, SharingStarted.Eagerly, null)

    suspend fun evaluate(notice: CapturedNotice): FilterResult {
        val current = rules.filterNotNull().first()
        fun values(type: RuleType) = current.filter { it.type == type }.map { it.value }
        return NoticeFilter(FilterRules(values(RuleType.APP).toSet(), values(RuleType.SMS_PREFIX), BuildConfig.DEBUG_TOOLS,
            values(RuleType.ALERT_PATTERN))).evaluate(notice)
    }

    suspend fun capture(notice: CapturedNotice, appLabel: String? = null): CaptureOutcome = mutex.withLock {
        try {
            val result = evaluate(notice)
            val db = database()
            if (paused(notice)) {
                if (!deduplicator.isDuplicate(notice)) explore(notice, appLabel)
                return@withLock CaptureOutcome.from(Decision.APP_NOT_ALLOWED, duplicate = false)
            }
            if (deduplicator.isDuplicate(notice)) return@withLock CaptureOutcome.DUPLICATE
            val key = ExternalId.of(notice)
            if (result.decision !in listOf(Decision.APP_NOT_ALLOWED, Decision.PREFIX_NOT_ALLOWED, Decision.SENDER_NOT_ALLOWED)
                && db.queue().seen(key)) return@withLock CaptureOutcome.DUPLICATE
            val owner = context.getSharedPreferences("finanzas", 0).getString("userId", null)?.takeIf { it.isNotBlank() }
            var inserted = true
            // La mayoría de las notificaciones del celular no son de apps permitidas y no se escriben.
            when (result.decision) {
                Decision.ACCEPTED -> { inserted = db.queue().insert(notice.queued().copy(owner = owner)) != -1L }
                Decision.NO_AMOUNT, Decision.HAS_LINK, Decision.ADVERTISING, Decision.VERIFICATION_CODE, Decision.ALERT_MATCH -> {
                    val redact = result.decision == Decision.VERIFICATION_CODE
                    db.queue().discard(DiscardedNotice(externalId = key, owner = owner, decision = result.decision, source = notice.source,
                        packageName = notice.packageName, appLabel = appLabel, sender = notice.sender,
                        title = if (redact) "" else notice.title, text = if (redact) "" else notice.text,
                        receivedAt = notice.postedAt))
                }
                else -> Unit
            }
            if (result.decision == Decision.ACCEPTED) processor?.enqueue()
            if (result.decision == Decision.ALERT_MATCH) AlertNotifications.show(context)
            explore(notice, appLabel)
            CaptureOutcome.from(result.decision, duplicate = !inserted)
        } catch (failure: Exception) {
            deduplicator.clear()
            if (failure !is CancellationException) writeFailed()
            throw failure
        }
    }

    private suspend fun explore(notice: CapturedNotice, appLabel: String?) = exploration.store(notice, appLabel,
        rules.value.orEmpty().filter { it.type == RuleType.EXPLORATION_EXCLUDED }.map { it.value }.toSet())

    private fun writeFailed() {
        context.getSharedPreferences("capture_status", Context.MODE_PRIVATE).edit()
            .putLong("writeFailedAt", System.currentTimeMillis()).apply()
    }
}
