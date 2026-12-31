package app.finanzas.backup

object DriveProvider {
    suspend fun client(token: suspend () -> String?) = token()?.let { DriveClient(it) }
}
