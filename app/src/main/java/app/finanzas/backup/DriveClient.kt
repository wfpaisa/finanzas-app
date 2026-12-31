package app.finanzas.backup

import app.finanzas.bridge.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.*
import java.io.*
import java.time.Instant
import java.util.concurrent.TimeUnit

class DriveError(val code: Int) : UserMessage(when (code) {
    401 -> "Vuelve a conectar Google Drive."
    403 -> "Revisa el permiso de Google Drive y el espacio disponible."
    404 -> "No se encontró el respaldo. Actualiza la lista de Google Drive."
    else -> "No se pudo acceder a Google Drive. Revisa tu conexión y vuelve a intentarlo."
})

class DriveClient(private val token: String, base: String = "https://www.googleapis.com") {
    private val root = base.trimEnd('/').toHttpUrl()
    private val http = OkHttpClient.Builder().followRedirects(false)
        .readTimeout(10, TimeUnit.MINUTES).writeTimeout(10, TimeUnit.MINUTES).build()
    private val folderType = "application/vnd.google-apps.folder"
    private val mime = "application/octet-stream".toMediaType()
    private val folder by lazy { findFolder() }
    private fun url(path: String) = checkNotNull(root.resolve(path))
    private fun send(builder: Request.Builder, resumable: Boolean = false): Response {
        val request = builder.header("Authorization", "Bearer $token").build()
        val target = request.url
        require(target.scheme == root.scheme && target.host == root.host && target.port == root.port)
        val response = http.newCall(request).execute()
        if (!response.isSuccessful && !(resumable && response.code == 308)) {
            response.close()
            throw DriveError(response.code)
        }
        return response
    }

    private fun query(filter: String): List<JSONObject> {
        val files = mutableListOf<JSONObject>()
        var page = ""
        do {
            val u = url("/drive/v3/files").newBuilder().addQueryParameter("q", "trashed = false and $filter")
                .addQueryParameter("fields", "nextPageToken,files(id,name,createdTime,size)")
                .addQueryParameter("orderBy", "createdTime desc")
            if (page.isNotBlank()) u.addQueryParameter("pageToken", page)
            val result = send(Request.Builder().url(u.build())).use { JSONObject(it.body!!.string()) }
            files += result.getJSONArray("files").objects()
            page = result.optString("nextPageToken")
        } while (page.isNotBlank())
        return files
    }

    private fun JSONObject.body() = toString().toRequestBody("application/json".toMediaType())

    private fun findFolder(): String {
        val existing = query("mimeType = '$folderType' and appProperties has { key='finanzas' and value='respaldos' }")
        if (existing.isNotEmpty()) return existing.first().getString("id")
        val meta = obj("name" to "Finanzas - Respaldos", "mimeType" to folderType,
            "appProperties" to obj("finanzas" to "respaldos"))
        return send(Request.Builder().url(url("/drive/v3/files")).post(meta.body())).use {
            JSONObject(it.body!!.string()).getString("id")
        }
    }

    fun list() = query("'$folder' in parents").filter {
        it.getString("name").matches(Regex("finanzas-[0-9-]+\\.(zip|finz)"))
    }

    private fun file(id: String) = url("/drive/v3/files/").newBuilder().addPathSegment(id)
    fun download(id: String, target: File) {
        require(list().any { it.getString("id") == id })
        send(Request.Builder().url(file(id).addQueryParameter("alt","media").build())).use { response ->
            response.body!!.byteStream().use { input -> target.outputStream().use { copyLimited(input, it) } }
        }
    }

    fun upload(source: File, name: String) {
        val size = source.length()
        require(size > 0)
        val meta = obj("name" to name, "parents" to JSONArray().put(folder))
        val session = send(Request.Builder().url(url("/upload/drive/v3/files?uploadType=resumable"))
            .header("X-Upload-Content-Length", size.toString()).header("X-Upload-Content-Type", mime.toString())
            .post(meta.body())).use { checkNotNull(it.header("Location")) }
        RandomAccessFile(source, "r").use { input ->
            var offset = 0L
            var probe = false
            var failures = 0
            val bytes = ByteArray(1024 * 1024)
            while (true) {
                val n = if (probe) 0 else minOf(bytes.size.toLong(), size - offset).toInt()
                input.seek(offset)
                input.readFully(bytes, 0, n)
                val range = if (probe) "*/$size" else "$offset-${offset + n - 1}/$size"
                val request = Request.Builder().url(session).header("Content-Range", "bytes $range")
                    .put(bytes.toRequestBody(mime, 0, n))
                try {
                    val done = send(request, true).use { response ->
                        if (response.code != 308) return@use true
                        val next = response.header("Range")?.substringAfterLast('-')?.toLong()?.plus(1) ?: 0L
                        require(next in 0 until size)
                        if (next > offset) failures = 0 else if (++failures > 5) throw DriveError(503)
                        offset = next
                        probe = false
                        return@use false
                    }
                    if (done) break
                } catch (e: Exception) {
                    if (e !is IOException && !(e is DriveError && e.code in 500..599) || ++failures > 5) throw e
                    probe = true
                    Thread.sleep(200L shl failures)
                }
            }
        }
        val expired = Retention.expired(list()) { runCatching { Instant.parse(it.getString("createdTime")) }.getOrNull() }
        expired.forEach { send(Request.Builder().url(file(it.getString("id")).build()).delete()).close() }
    }
}

fun copyLimited(input: InputStream, output: OutputStream) {
    val buffer = ByteArray(65536)
    var total = 0L
    while (true) {
        val n = input.read(buffer)
        if (n < 0) break
        total += n
        if (total > BackupArchive.LIMIT) throw UserMessage("El respaldo supera el límite de 4 GB. Elige un archivo más pequeño.")
        output.write(buffer, 0, n)
    }
}
