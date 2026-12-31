package app.finanzas.capture

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import app.finanzas.FinanzasApp
import kotlinx.coroutines.*

class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent).toList()
        val parts = SmsAssembler.join(messages.map { it.originatingAddress.orEmpty() to it.messageBody.orEmpty() })
        val pending = goAsync()
        (context.applicationContext as FinanzasApp).captureScope.launch {
            try {
                parts.forEach { (sender, text) ->
                    val timestamp = messages.firstOrNull { it.originatingAddress == sender }?.timestampMillis
                        ?: System.currentTimeMillis()
                    (context.applicationContext as FinanzasApp).captureRouter.capture(
                        CapturedNotice(Source.SMS, null, sender, text, timestamp))
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) {
                context.getSharedPreferences("capture_status", Context.MODE_PRIVATE).edit()
                    .putLong("writeFailedAt", System.currentTimeMillis()).apply()
            } finally { pending.finish() }
        }
    }
}
