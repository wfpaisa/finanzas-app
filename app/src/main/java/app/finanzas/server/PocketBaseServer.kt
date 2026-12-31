package app.finanzas.server

import android.content.Context
import android.system.Os
import android.system.OsConstants
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import app.finanzas.BuildConfig
import app.finanzas.R
import java.io.File
import java.net.*
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

internal fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

internal fun signature(key: String, nonce: String): String =
    Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(key.toByteArray(), algorithm))
        doFinal(nonce.toByteArray()).hex()
    }

class ServerError(val code: Int, message: String) : app.finanzas.bridge.UserMessage(message)

object PocketBaseServer : DefaultLifecycleObserver {
    const val ORIGIN = "http://127.0.0.1:3434"
    sealed interface State
    data object Stopped : State
    data object Starting : State
    data object Ready : State
    data class Failed(val motivo: String) : State

    private val current = MutableStateFlow<State>(Stopped)
    val state = current.asStateFlow()
    private lateinit var context: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private var child: Process? = null
    private var key = ""
    @Volatile private var host = "127.0.0.1"
    private var retry: Job? = null
    private var idle: Job? = null
    private var foreground = false
    private var holds = 0
    private var requests = 0
    private var drained = CompletableDeferred<Unit>().apply { complete(Unit) }
    private val maintenance = Mutex()
    val shared get() = host == "0.0.0.0"
    val mcp get() = context.getSharedPreferences("finanzas", 0).getBoolean("mcp", false)
    private val lines = ArrayDeque<String>()
    private val binary get() = File(context.applicationInfo.nativeLibraryDir, "libpocketbase.so")
    private val pidFile get() = File(context.filesDir, "pocketbase.pid")
    internal val http = OkHttpClient.Builder().proxy(Proxy.NO_PROXY)
        .followRedirects(false).retryOnConnectionFailure(false)
        .callTimeout(30, TimeUnit.SECONDS).build()
    private val probe = http.newBuilder().callTimeout(2, TimeUnit.SECONDS).build()

    fun initialize(app: Context) {
        context = app.applicationContext
        recover()
    }

    // Si Android cerró la app en medio de una restauración, vuelven los datos anteriores.
    private fun recover() {
        val previous = File(context.filesDir, "pb_previous")
        if (previous.exists()) {
            reap()
            val live = File(context.filesDir, "pb_data")
            live.deleteRecursively()
            check(previous.renameTo(live))
        }
        File(context.filesDir, "pb_old").deleteRecursively()
    }

    override fun onStart(owner: LifecycleOwner) = visibility(true)
    override fun onStop(owner: LifecycleOwner) = visibility(false)

    private fun visibility(visible: Boolean) {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            mutex.withLock {
                foreground = visible
                scheduleStop()
            }
        }
    }

    suspend fun retain() = mutex.withLock { holds++; scheduleStop() }
    suspend fun release() = mutex.withLock { check(holds > 0); holds--; scheduleStop() }

    private fun scheduleStop() {
        idle?.cancel()
        if (!foreground && holds == 0) idle = scope.launch {
            delay(300_000)
            mutex.withLock { if (!foreground && holds == 0) stopLocked() }
        }
    }

    private suspend fun <T> serialized(block: suspend () -> T) =
        withContext(Dispatchers.IO) { mutex.withLock { block() } }

    suspend fun ensureRunning() = serialized {
        if (current.value != Ready || child?.isAlive != true) {
            stopLocked()
            startLocked()
        }
    }

    private suspend fun <T> exclusive(block: suspend () -> T) = maintenance.withLock {
        serialized { drained }.await()
        withContext(NonCancellable + Dispatchers.IO) { mutex.withLock { block() } }
    }

    suspend fun stop() = exclusive { stopLocked() }

    suspend fun replaceData(incoming: File) = exclusive {
        val live = File(context.filesDir, "pb_data")
        val previous = File(context.filesDir, "pb_previous")
        check(!previous.exists())
        stopLocked()
        try {
            check(live.renameTo(previous))
            check(incoming.renameTo(live))
            startLocked(retryAllowed = false)
            check(current.value == Ready)
        } catch (failure: Exception) {
            stopLocked()
            if (previous.exists()) {
                if (live.exists()) check(live.renameTo(incoming))
                check(previous.renameTo(live))
            }
            startLocked()
            throw failure
        }
        // El cambio de nombre es atómico: un borrado a medias nunca se toma por datos válidos.
        val old = File(context.filesDir, "pb_old")
        check(previous.renameTo(old))
        old.deleteRecursively()
    }

    suspend fun restart(host: String = this.host) = exclusive {
        require(host == "127.0.0.1" || host == "0.0.0.0")
        stopLocked()
        this.host = host
        startLocked()
    }

    private fun terminate() {
        child?.let {
            it.destroy()
            if (!it.waitFor(2, TimeUnit.SECONDS)) it.destroyForcibly().waitFor(2, TimeUnit.SECONDS)
            if (!it.isAlive) pidFile.delete()
        }
        child = null
        key = ""
    }

    private fun stopLocked() {
        retry?.cancel()
        retry = null
        current.value = Stopped
        terminate()
    }

    private fun reap() {
        val pid = runCatching { pidFile.readText().trim().toInt() }.getOrNull() ?: return
        fun owned() = pid > 1 && runCatching {
            Os.stat("/proc/$pid").st_uid == android.os.Process.myUid() &&
                (runCatching { Os.readlink("/proc/$pid/exe") }.getOrNull() == binary.path ||
                    File("/proc/$pid/cmdline").readText().substringBefore('\u0000') == binary.path)
        }.getOrDefault(false)
        if (owned()) {
            Os.kill(pid, OsConstants.SIGTERM)
            repeat(20) { if (owned()) Thread.sleep(100) }
            if (owned()) Os.kill(pid, OsConstants.SIGKILL)
        }
        pidFile.delete()
    }

    private fun extract(): File {
        val assets = context.assets
        val version = assets.open("servidor/VERSION").bufferedReader().use { it.readText().trim() }
        require(version.matches(Regex("[0-9a-f]{64}")))
        val base = File(context.filesDir, "servidor")
        val target = File(base, version)
        fun copy(path: String, dest: File) {
            val names = checkNotNull(assets.list(path))
            if (names.isEmpty()) {
                assets.open(path).use { input -> dest.outputStream().use { input.copyTo(it) } }
            } else {
                check(dest.mkdirs())
                names.forEach { copy("$path/$it", File(dest, it)) }
            }
        }
        if (!target.isDirectory) {
            val temp = File(base, "tmp")
            temp.deleteRecursively()
            copy("servidor", temp)
            check(temp.renameTo(target))
        }
        base.listFiles()?.filter { it != target }?.forEach { it.deleteRecursively() }
        return target
    }

    private fun spawn(root: File): Process {
        key = ByteArray(32).also(SecureRandom()::nextBytes).hex()
        // exec conserva el PID del intérprete también en Android sin Process.pid().
        val process = ProcessBuilder("/system/bin/sh", "-c",
            "echo \$\$ > \"\$1\" && shift && exec \"\$@\"",
            "pb", pidFile.path, binary.path, "serve", "--http=$host:3434",
            "--dir=${context.filesDir}/pb_data", "--hooksDir=$root/pb_hooks",
            "--migrationsDir=$root/pb_migrations", "--publicDir=$root/pb_public", "--hooksWatch=false")
            .directory(root).redirectErrorStream(true).apply {
                environment().apply {
                    put("HOME", context.filesDir.path)
                    put("TMPDIR", context.cacheDir.path)
                    put("FINANZAS_DEVICE_KEY", key)
                    put("FINANZAS_MCP", if (mcp) "1" else "0")
                }
            }.start()
        scope.launch {
            runCatching {
                process.inputStream.bufferedReader().useLines { output ->
                    output.forEach { line ->
                        if (BuildConfig.DEBUG) synchronized(lines) {
                            if (lines.size >= 30) lines.removeFirst()
                            lines.addLast(line.take(512))
                        }
                    }
                }
            }
        }
        return process
    }

    private fun verified(): Boolean {
        val nonce = ByteArray(32).also(SecureRandom()::nextBytes).hex()
        val url = "$ORIGIN/api/finanzas/dispositivo/hola?nonce=$nonce"
        return probe.newCall(Request.Builder().url(url).header("X-Finanzas-Dispositivo", key).build()).execute().use {
            val actual = JSONObject(it.body!!.string()).getString("firma")
            it.isSuccessful && MessageDigest.isEqual(signature(key, nonce).toByteArray(), actual.toByteArray())
        }
    }

    private suspend fun startLocked(attempt: Int = 0, retryAllowed: Boolean = true) {
        current.value = Starting
        var reason = R.string.failed
        try {
            reap()
            val root = extract()
            reason = R.string.busy
            ServerSocket().use { it.reuseAddress = true; it.bind(InetSocketAddress(host, 3434)) }
            reason = R.string.failed
            val process = spawn(root)
            child = process
            val health = Request.Builder().url("$ORIGIN/api/health").build()
            withTimeout(30_000) {
                while (process.isAlive) {
                    if (runCatching { probe.newCall(health).execute().use { it.isSuccessful } }.getOrDefault(false)) break
                    delay(150)
                }
            }
            check(process.isAlive)
            reason = R.string.untrusted
            check(verified() && process.isAlive)
            current.value = Ready
            val since = android.os.SystemClock.elapsedRealtime()
            scope.launch {
                process.waitFor()
                mutex.withLock {
                    if (child !== process) return@withLock
                    terminate()
                    val stable = android.os.SystemClock.elapsedRealtime() - since > 60_000
                    scheduleRetry(if (stable) 0 else attempt)
                }
            }
        } catch (e: Exception) {
            terminate()
            current.value = Failed(context.getString(reason))
            currentCoroutineContext().ensureActive()
            if (retryAllowed && reason != R.string.busy) scheduleRetry(attempt)
        }
    }

    private fun scheduleRetry(attempt: Int) {
        if (attempt >= 5) {
            current.value = Failed(context.getString(R.string.failed))
            return
        }
        current.value = Starting
        retry = scope.launch {
            delay(1000L shl attempt)
            mutex.withLock { startLocked(attempt + 1) }
        }
    }

    suspend fun request(method: String, path: String, json: JSONObject? = null,
                        timeoutSeconds: Long = 30): JSONObject = withContext(Dispatchers.IO) {
        require(path.startsWith("/api/finanzas/dispositivo/") || path == "/api/finanzas/setup")
        retain()
        try {
            val secret = maintenance.withLock {
                ensureRunning()
                mutex.withLock {
                    check(current.value == Ready && child?.isAlive == true)
                    if (requests++ == 0) drained = CompletableDeferred()
                    key
                }
            }
            try {
                val body = if (method == "GET") null else
                    (json ?: JSONObject()).toString().toRequestBody("application/json".toMediaType())
                val request = Request.Builder().url(ORIGIN + path).method(method, body)
                    .header("X-Finanzas-Dispositivo", secret).build()
                val client = http.newBuilder().callTimeout(timeoutSeconds, TimeUnit.SECONDS)
                    .readTimeout(timeoutSeconds, TimeUnit.SECONDS).build()
                client.newCall(request).execute().use {
                    val text = it.body?.string().orEmpty()
                    if (!it.isSuccessful) {
                        val message = runCatching { JSONObject(text).optString("message") }.getOrNull()
                        throw ServerError(it.code, message?.takeIf(String::isNotBlank)
                            ?: context.getString(R.string.action_error))
                    }
                    JSONObject(text)
                }
            } finally {
                withContext(NonCancellable) { mutex.withLock { if (--requests == 0) drained.complete(Unit) } }
            }
        } finally {
            withContext(NonCancellable) { release() }
        }
    }

    suspend fun device(route: String, body: JSONObject? = null, timeout: Long = 30) =
        request(if (body == null) "GET" else "POST", "/api/finanzas/dispositivo/$route", body, timeout)
}
