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

class GoogleAuth(private val context: Context, activity: FragmentActivity? = null) {
    private val client by lazy { Identity.getAuthorizationClient(context) }
    private var pending: CompletableDeferred<String?>? = null
    private val launcher = activity?.registerForActivityResult(StartIntentSenderForResult()) {
        val deferred = pending ?: return@registerForActivityResult
        if (it.resultCode != Activity.RESULT_OK) deferred.complete(null)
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
            when (e.statusCode) {
                16, 12501 -> return null
                7 -> throw UserMessage("Revisa tu conexión a internet y vuelve a conectar Google Drive.")
                10, 12500 -> throw UserMessage("Falta configurar el acceso a Google Drive para esta app. Sigue los pasos de docs/google-drive.md.")
                else -> throw DriveError(401)
            }
        }
    }
}
