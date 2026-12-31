package app.finanzas.backup

import android.app.Activity
import android.content.Context
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult
import androidx.fragment.app.FragmentActivity
import app.finanzas.bridge.UserMessage
import com.google.android.gms.auth.api.identity.*
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.*
import kotlinx.coroutines.tasks.await

private val unregistered = Regex("284(04|44)|developer console|unregistered", RegexOption.IGNORE_CASE)

fun authError(code: Int, detail: String? = null): UserMessage = when {
    code == 7 -> UserMessage("Revisa tu conexión a internet y vuelve a conectar Google Drive.")
    code == 10 || code == 12500 || unregistered.containsMatchIn(detail.orEmpty()) ->
        UserMessage("Google no reconoce esta instalación de Finanzas. Regístrala en Google Cloud con los pasos de la guía “Configurar Google Drive”, publicada en GitHub. Código de Google: $code.")
    code == 16 || code == 12501 ->
        UserMessage("No se conectó Google Drive. Si cerraste la ventana de Google, vuelve a intentarlo. Si elegiste tu cuenta, revisa que Finanzas esté registrada en Google Cloud. Código de Google: $code.")
    else -> UserMessage("Google no pudo autorizar el acceso a Drive. Vuelve a conectar tu cuenta. Código de Google: $code.")
}

class GoogleAuth(private val context: Context, activity: FragmentActivity? = null) {
    private val client by lazy { Identity.getAuthorizationClient(context) }
    private var pending: CompletableDeferred<String?>? = null
    private val launcher = activity?.registerForActivityResult(StartIntentSenderForResult()) {
        val deferred = pending ?: return@registerForActivityResult
        // Google también devuelve aquí sus errores de configuración con RESULT_CANCELED.
        if (it.resultCode != Activity.RESULT_OK && it.data == null) deferred.completeExceptionally(authError(16))
        else try {
            deferred.complete(client.getAuthorizationResultFromIntent(it.data).accessToken)
        } catch (e: Exception) { deferred.completeExceptionally(e) }
    }

    suspend fun authorize(): String? {
        try {
            val request = AuthorizationRequest.builder()
                .setRequestedScopes(listOf(Scope("https://www.googleapis.com/auth/drive.file"))).build()
            val result = client.authorize(request).await()
            if (!result.hasResolution()) return result.accessToken ?: throw DriveError(401)
            val resolver = launcher ?: throw DriveError(401)
            return withContext(Dispatchers.Main) {
                check(pending == null)
                val deferred = CompletableDeferred<String?>()
                pending = deferred
                try {
                    resolver.launch(IntentSenderRequest.Builder(checkNotNull(result.pendingIntent)).build())
                    deferred.await()
                } finally { pending = null }
            }
        } catch (e: ApiException) {
            throw authError(e.statusCode, e.message)
        }
    }
}
