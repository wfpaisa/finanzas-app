package app.finanzas.capture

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

/** Avisa que llegó un mensaje parecido a uno del banco desde un prefijo o una app que no está permitida. */
object AlertNotifications {
    private const val CHANNEL = "alert-senders"
    private const val ID = 8
    const val OPEN_DISCARDED = "openDiscarded"

    fun show(context: Context) {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.alert_channel), NotificationManager.IMPORTANCE_DEFAULT))
        val text = context.getString(R.string.alert_notification_text)
        val intent = PendingIntent.getActivity(context, ID, Intent(context, MainActivity::class.java).putExtra(OPEN_DISCARDED, true)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        try {
            manager.notify(ID, NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_capture)
                .setContentTitle(context.getString(R.string.alert_notification_title)).setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text)).setContentIntent(intent).setAutoCancel(true).build())
        } catch (_: SecurityException) { /* El aviso queda en Descartados aunque no se muestre la alerta. */ }
    }
}
