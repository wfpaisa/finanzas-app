package app.finanzas

import android.app.Activity.RESULT_OK
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import android.webkit.*
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.core.content.FileProvider
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import app.finanzas.server.PocketBaseServer
import java.io.File
import kotlinx.coroutines.*
import okhttp3.Request

class Attachments(private val activity: FragmentActivity) {
    private val folder get() = File(activity.cacheDir, "adjuntos").apply { mkdirs() }
    private var callback: ValueCallback<Array<Uri>>? = null
    private var hold: Job? = null
    private var camera: File? = null
    private fun uri(file: File) = FileProvider.getUriForFile(activity, "${activity.packageName}.files", file)
    private fun failed() = Toast.makeText(activity, R.string.file_error, Toast.LENGTH_LONG).show()

    private val picker = activity.registerForActivityResult(StartActivityForResult()) { result ->
        val photo = camera
        val selected = if (result.resultCode != RESULT_OK) null
            else if (photo != null && photo.length() > 0) arrayOf(uri(photo))
            else WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data)
                ?.filter { it.scheme == "content" && it.authority != "${activity.packageName}.files" }
                ?.toTypedArray()
        if (photo?.length() == 0L) photo.delete()
        camera = null
        hold?.cancel()
        callback?.onReceiveValue(selected)
        callback = null
    }

    fun cancel() {
        hold?.cancel()
        callback?.onReceiveValue(null)
        callback = null
    }

    fun choose(params: WebChromeClient.FileChooserParams, receive: ValueCallback<Array<Uri>>): Boolean {
        if (callback != null) return false
        callback = receive
        try {
            val types = params.acceptTypes.flatMap { it.split(",") }.filter { "/" in it }
            val open = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType(types.singleOrNull() ?: "*/*")
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, params.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE)
            if (types.isNotEmpty()) open.putExtra(Intent.EXTRA_MIME_TYPES, types.toTypedArray())
            val chooser = Intent.createChooser(open, activity.getString(R.string.choose))
            if (types.isEmpty() || types.any { it == "*/*" || it.startsWith("image/") }) {
                val photo = File.createTempFile("foto-", ".jpg", folder)
                camera = photo
                val capture = Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, uri(photo))
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                capture.clipData = ClipData.newRawUri(null, uri(photo))
                chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS, arrayOf(capture))
            }
            hold = activity.lifecycleScope.launch {
                PocketBaseServer.retain()
                try {
                    awaitCancellation()
                } finally {
                    withContext(NonCancellable) { PocketBaseServer.release() }
                }
            }
            picker.launch(chooser)
        } catch (_: Exception) {
            cancel()
            failed()
        }
        return true
    }

    fun open(url: String) {
        if (!url.startsWith("${PocketBaseServer.ORIGIN}/api/files/")) return
        activity.lifecycleScope.launch {
            try {
                val cookies = CookieManager.getInstance().getCookie(url)
                val (file, type) = withContext(Dispatchers.IO) {
                    check(PocketBaseServer.state.value == PocketBaseServer.Ready)
                    val request = Request.Builder().url(url).apply {
                        cookies?.let { header("Cookie", it) }
                    }.build()
                    PocketBaseServer.http.newCall(request).execute().use {
                        check(it.isSuccessful)
                        val body = checkNotNull(it.body)
                        val mime = body.contentType()?.toString()?.substringBefore(';') ?: "application/octet-stream"
                        val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: "bin"
                        val temp = File.createTempFile("adjunto-", ".$ext", folder)
                        temp.outputStream().use { out -> body.byteStream().copyTo(out) }
                        temp to mime
                    }
                }
                activity.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri(file), type)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                failed()
            }
        }
    }
}
