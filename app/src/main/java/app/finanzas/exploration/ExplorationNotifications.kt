package app.finanzas.exploration

import android.Manifest
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import app.finanzas.MainActivity
import app.finanzas.R
import app.finanzas.capture.ExplorationWindow
import java.text.DateFormat
import java.util.Date

object ExplorationNotifications {
    private const val CHANNEL = "exploration"
    private const val ID = 5
    fun show(context: Context, window: ExplorationWindow) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL,
            context.getString(R.string.exploration_title), NotificationManager.IMPORTANCE_LOW))
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context,
                Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val intent = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val date = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(window.endsAt))
        val text = context.getString(R.string.exploration_notification_text, date)
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_capture).setContentTitle(context.getString(R.string.exploration_notification_title))
            .setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(intent).setOngoing(true).setOnlyAlertOnce(true).build()
        try { manager.notify(ID, notification) } catch (_: SecurityException) { /* El modo funciona sin este permiso. */ }
    }
    fun cancel(context: Context) = context.getSystemService(NotificationManager::class.java).cancel(ID)
}
