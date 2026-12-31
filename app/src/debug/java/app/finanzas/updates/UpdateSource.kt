package app.finanzas.updates

import android.app.Activity
import android.os.Bundle
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** En debug se puede apuntar a un servidor simulado en 127.0.0.1. */
object UpdateSource { var base = "https://api.github.com" }

class UpdateTestActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent.getStringExtra("baseUrl")?.toHttpUrlOrNull()?.takeIf { it.host == "127.0.0.1" }
            ?.let { UpdateSource.base = it.toString() }
        finish()
    }
}
