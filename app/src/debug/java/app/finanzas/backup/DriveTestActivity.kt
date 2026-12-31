package app.finanzas.backup

import android.app.Activity
import android.os.Bundle
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

object DriveProvider {
    var simulated: DriveClient? = null
    suspend fun client(token: suspend () -> String?) = simulated ?: token()?.let { DriveClient(it) }
}

class DriveTestActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val url = intent.getStringExtra("baseUrl")?.toHttpUrlOrNull()
        val token = intent.getStringExtra("token")
        DriveProvider.simulated = if (url?.host == "127.0.0.1" && !token.isNullOrBlank())
            DriveClient(token, url.toString()) else null
        finish()
    }
}
