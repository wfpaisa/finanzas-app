package app.finanzas.updates

import app.finanzas.bridge.*
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject

data class Release(val version: String, val notes: String, val url: String, val size: Long, val sha256: String) {
    fun json() = obj("version" to version, "notas" to notes, "url" to url, "tamano" to size, "sha256" to sha256)
    companion object {
        fun from(o: JSONObject) = Release(o.getString("version"), o.getString("notas"), o.getString("url"),
            o.getLong("tamano"), o.getString("sha256"))
    }
}

private val versionFormat = Regex("\\d{1,6}(\\.\\d{1,6}){1,3}")

fun newer(candidate: String, current: String): Boolean {
    if (!candidate.matches(versionFormat) || !current.matches(versionFormat)) return false
    val a = candidate.split('.').map(String::toInt)
    val b = current.split('.').map(String::toInt)
    for (i in 0 until maxOf(a.size, b.size)) {
        val difference = a.getOrElse(i) { 0 } - b.getOrElse(i) { 0 }
        if (difference != 0) return difference > 0
    }
    return false
}

/** Consulta la última versión publicada en GitHub y descarga su APK. */
class ReleaseClient(base: String) {
    private val root = base.trimEnd('/').toHttpUrl()
    private val http = OkHttpClient.Builder().followSslRedirects(false)
        .connectTimeout(8, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()

    /** Devuelve null si aún no hay versiones publicadas o la última no trae un APK verificable. */
    fun latest(): Release? {
        val request = Request.Builder().url(checkNotNull(root.resolve("/repos/$REPO/releases/latest")))
            .header("Accept", "application/vnd.github+json").build()
        val client = http.newBuilder().callTimeout(15, TimeUnit.SECONDS).build()
        val body = client.newCall(request).execute().use {
            if (it.code == 404) return null
            if (it.code == 403 || it.code == 429)
                throw UserMessage("GitHub recibió demasiadas consultas desde tu red. Vuelve a buscar en una hora.")
            if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
            JSONObject(it.body!!.string())
        }
        val asset = body.getJSONArray("assets").objects().firstOrNull { it.getString("name").endsWith(".apk") } ?: return null
        val sha = asset.optString("digest").removePrefix("sha256:").lowercase()
        val size = asset.getLong("size")
        val url = asset.getString("browser_download_url")
        if (!sha.matches(Regex("[0-9a-f]{64}")) || size !in 1..LIMIT || !trusted(url)) return null
        return Release(body.getString("tag_name").removePrefix("v"), body.optString("body").take(4000), url, size, sha)
    }

    private fun trusted(value: String): Boolean {
        val url = value.toHttpUrlOrNull() ?: return false
        return if (root.isHttps) url.isHttps && url.host == "github.com" else url.host == root.host && url.port == root.port
    }

    fun download(release: Release, target: File, progress: (Long) -> Unit = {}) {
        require(trusted(release.url))
        val part = File(target.path + ".tmp")
        try {
            val hash = MessageDigest.getInstance("SHA-256")
            http.newCall(Request.Builder().url(release.url).build()).execute().use { response ->
                if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                var total = 0L
                response.body!!.byteStream().use { input ->
                    part.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count
                            if (total > release.size) throw damaged()
                            hash.update(buffer, 0, count)
                            output.write(buffer, 0, count)
                            progress(total)
                        }
                    }
                }
                if (total != release.size || hash.digest().hex() != release.sha256) throw damaged()
            }
            check(part.renameTo(target))
        } finally {
            part.delete()
        }
    }

    companion object {
        const val REPO = "wfpaisa/finanzas-app"
        private const val LIMIT = 300L * 1024 * 1024
        private fun damaged() = UserMessage("La descarga llegó incompleta o dañada. Vuelve a intentarlo.")
        fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
    }
}
