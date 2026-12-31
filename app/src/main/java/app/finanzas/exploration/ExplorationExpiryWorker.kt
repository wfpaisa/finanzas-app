package app.finanzas.exploration

import android.content.Context
import androidx.work.*
import app.finanzas.FinanzasApp
import app.finanzas.capture.ExplorationWindow
import kotlinx.coroutines.CancellationException
import java.util.concurrent.TimeUnit

class ExplorationExpiryWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = try {
        (applicationContext as FinanzasApp).exploration.checkExpiry()
        Result.success()
    } catch (cancelled: CancellationException) { throw cancelled }
    catch (_: Exception) { Result.retry() }

    companion object {
        private const val EXPIRY = "exploration_expiry"
        private const val BACKUP = "exploration_expiry_backup"
        fun schedule(context: Context, window: ExplorationWindow) {
            val manager = WorkManager.getInstance(context)
            manager.enqueueUniqueWork(EXPIRY, ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<ExplorationExpiryWorker>()
                    .setInitialDelay((window.endsAt - System.currentTimeMillis()).coerceAtLeast(0), TimeUnit.MILLISECONDS).build())
            manager.enqueueUniquePeriodicWork(BACKUP, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<ExplorationExpiryWorker>(12, TimeUnit.HOURS).build())
        }
        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(EXPIRY)
            WorkManager.getInstance(context).cancelUniqueWork(BACKUP)
        }
    }
}
