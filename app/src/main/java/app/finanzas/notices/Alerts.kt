package app.finanzas.notices

import android.app.*
import android.content.*
import androidx.core.app.NotificationCompat
import androidx.work.ForegroundInfo
import app.finanzas.*
import app.finanzas.data.OutboxNotice
import java.text.NumberFormat
import java.util.Locale

object Alerts {
    private fun build(c: Context, channel: String, title: Int, text: String, route: String): Notification {
        val name = c.getString(title)
        c.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(channel, name, NotificationManager.IMPORTANCE_LOW))
        val intent = Intent(c, MainActivity::class.java).putExtra("route", route)
        return NotificationCompat.Builder(c, channel).setSmallIcon(R.drawable.ic_capture)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setContentTitle(name).setContentText(text)
            .setAutoCancel(true).setContentIntent(PendingIntent.getActivity(c, route.hashCode(), intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build()
    }

    private fun show(c: Context, channel: String, title: Int, text: String, route: String, id: Int) {
        runCatching { c.getSystemService(NotificationManager::class.java).notify(id, build(c, channel, title, text, route)) }
    }

    fun registered(c: Context, item: OutboxNotice) {
        val amount = item.amount?.let { NumberFormat.getCurrencyInstance(Locale("es", "CO")).format(it) }
        show(c, "registered", R.string.registered, listOfNotNull(amount, item.description).joinToString(" · "),
            "avisos&movimiento=${item.transactionId}", 1000 + item.id.toInt())
    }
    fun review(c: Context) = show(c, "reviews", R.string.review, c.getString(R.string.confirm_notice), "avisos", 14)
    fun changed(c: Context) = show(c, "origins", R.string.changed, c.getString(R.string.check_origins), "avisos-config", 15)
    fun reconnect(c: Context) = show(c, "drive", R.string.reconnect, c.getString(R.string.connect_again), "respaldos", 16)
    fun processing(c: Context) = ForegroundInfo(17, build(c, "processing", R.string.processing, "", "avisos"))
}
