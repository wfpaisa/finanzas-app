package app.finanzas.capture

import android.app.Notification
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import app.finanzas.FinanzasApp
import kotlinx.coroutines.*
import java.util.concurrent.ConcurrentHashMap

class NoticeListenerService : NotificationListenerService() {
    private var scope = newScope()
    private val appLabels = ConcurrentHashMap<String, String>()
    private val app get() = application as FinanzasApp
    private fun newScope() = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private fun status(key: String) {
        getSharedPreferences("capture_status", Context.MODE_PRIVATE).edit()
            .putLong(key, System.currentTimeMillis()).apply()
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        scope.cancel()
        scope = newScope()
        connected = this
        status("connectedAt")
        runCatching { activeNotifications.orEmpty().forEach(::onNotificationPosted) }
    }

    override fun onListenerDisconnected() {
        connected = null
        status("disconnectedAt")
        scope.cancel()
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        if (connected === this) connected = null
        scope.cancel()
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val notices = notices(sbn)
        if (notices.isEmpty()) return
        scope.launch {
            try {
                val label = label(sbn.packageName)
                notices.forEach { app.captureRouter.capture(it, label) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { status("writeFailedAt") }
        }
    }

    private fun label(packageName: String) = appLabels.computeIfAbsent(packageName) {
        try { packageManager.getApplicationLabel(packageManager.getApplicationInfo(packageName, 0)).toString() }
        catch (_: Exception) { packageName }
    }

    private fun notices(sbn: StatusBarNotification): List<CapturedNotice> {
        val notification = sbn.notification
        if (notification.flags and (Notification.FLAG_GROUP_SUMMARY or Notification.FLAG_ONGOING_EVENT) != 0 ||
            ExplorationPolicy.isOwnPackage(sbn.packageName, packageName)) return emptyList()
        val title = notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)
        return if (style != null) {
            MessagingSelection.recentMessages(style.messages, sbn.postTime) { it.timestamp }.map { message ->
                CapturedNotice(source = Source.NOTIFICATION, packageName = sbn.packageName,
                    sender = message.person?.name?.toString()?.takeIf(String::isNotBlank) ?: title.orEmpty(),
                    text = message.text?.toString().orEmpty(), postedAt = message.timestamp,
                    notificationKey = sbn.key, title = style.conversationTitle?.toString())
            }
        } else listOf(CapturedNotice(source = Source.NOTIFICATION, packageName = sbn.packageName,
            sender = title.orEmpty(), title = title,
            text = (notification.extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
                ?: notification.extras.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty(),
            postedAt = sbn.postTime, notificationKey = sbn.key))
    }

    /** Notificaciones que siguen en la barra, sin mensajería personal ni correo. */
    fun visibleNotices(): List<Pair<CapturedNotice, String>> = activeNotifications.orEmpty()
        .filter { it.packageName !in ExplorationPolicy.excludedPackages }
        .flatMap { sbn -> notices(sbn).map { it to label(sbn.packageName) } }
        .filter { it.first.text.isNotBlank() }.sortedByDescending { it.first.postedAt }

    companion object {
        /** Servicio conectado, para leer las notificaciones visibles desde la pantalla. */
        @Volatile var connected: NoticeListenerService? = null
            private set
    }
}
