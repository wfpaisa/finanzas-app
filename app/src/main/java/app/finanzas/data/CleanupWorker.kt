package app.finanzas.data

import android.content.Context
import androidx.work.*
import app.finanzas.FinanzasApp
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException

class CleanupWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = try {
        val dao = (applicationContext as FinanzasApp).database.queue()
        val now = System.currentTimeMillis()
        dao.deleteSentBefore(now - Retention.SENT_MS)
        dao.deleteDiscardedBefore(now - Retention.DISCARDED_MS)
        Result.success()
    } catch (cancelled: CancellationException) { throw cancelled }
      catch (_: Exception) { Result.retry() }

    companion object {
        fun schedule(context: Context) = WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            "queue-cleanup", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<CleanupWorker>(Retention.CLEANUP_INTERVAL_DAYS, TimeUnit.DAYS).build())
    }
}
