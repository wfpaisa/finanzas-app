package app.finanzas.server

import android.app.*
import android.content.*
import android.net.*
import android.net.NetworkCapabilities.*
import android.net.wifi.WifiManager
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import app.finanzas.*
import app.finanzas.bridge.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import java.net.Inet4Address
import java.net.InetAddress

fun privateUrls(addresses: List<InetAddress>) = addresses.filterIsInstance<Inet4Address>()
    .filter { it.isSiteLocalAddress }.map { "http://${it.hostAddress}:3434" }.distinct().sorted()

object ServerMode {
    private val mutex = Mutex()
    private val server = PocketBaseServer
    private fun addresses(c: Context): List<String> {
        val cm = c.getSystemService(ConnectivityManager::class.java)
        return privateUrls(cm.allNetworks.flatMap { n ->
            val caps = cm.getNetworkCapabilities(n)
            if (caps == null || listOf(TRANSPORT_WIFI, TRANSPORT_ETHERNET, TRANSPORT_VPN).none { caps.hasTransport(it) })
                emptyList() else cm.getLinkProperties(n)?.linkAddresses.orEmpty().map { it.address }
        })
    }
    fun state(c: Context) = obj("activo" to server.shared, "mcp" to server.mcp,
        "direcciones" to JSONArray(if (server.shared) addresses(c) else emptyList()))

    suspend fun mcp(app: FinanzasApp, active: Boolean) = mutex.withLock {
        if (active != server.mcp) {
            app.prefs.edit().putBoolean("mcp", active).apply()
            server.restart()
            if (server.state.value != PocketBaseServer.Ready) {
                app.prefs.edit().putBoolean("mcp", !active).apply()
                server.restart()
                throw UserMessage("No se pudo cambiar el modo MCP. Vuelve a intentarlo.")
            }
            app.events.tryEmit("estado")
        }
        state(app)
    }

    suspend fun change(app: FinanzasApp, enabled: Boolean) = mutex.withLock {
        val intent = Intent(app, ServerModeService::class.java)
        if (enabled && !server.shared) {
            if (addresses(app).isEmpty()) throw UserMessage("Conecta el celular a una red Wi-Fi, Ethernet o VPN de confianza.")
            if (server.request("GET", "/api/finanzas/setup").getBoolean("open"))
                throw UserMessage("Crea una cuenta antes de encender el modo servidor.")
            server.retain()
            try {
                app.startForegroundService(intent)
                server.restart("0.0.0.0")
                check(server.state.value == PocketBaseServer.Ready)
            } catch (_: Exception) {
                withContext(NonCancellable) {
                    server.restart("127.0.0.1")
                    server.release()
                    app.stopService(intent)
                }
                throw UserMessage("No se pudo encender el modo servidor. Revisa la conexión y vuelve a intentarlo.")
            }
        } else if (!enabled && server.shared) {
            withContext(NonCancellable) {
                server.restart("127.0.0.1")
                server.release()
                app.stopService(intent)
            }
        }
        app.events.tryEmit("estado")
        state(app)
    }
    fun urls(c: Context) = addresses(c)
}

class ServerModeService : Service() {
    private val app get() = application as FinanzasApp
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var wake: PowerManager.WakeLock
    private lateinit var wifi: WifiManager.WifiLock
    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onLinkPropertiesChanged(network: Network, lp: LinkProperties) = refresh()
        override fun onLost(network: Network) = refresh()
        override fun onCapabilitiesChanged(network: Network, nc: NetworkCapabilities) = refresh()
    }

    private fun notification(urls: List<String>): Notification {
        val title = getString(R.string.server_running)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("server", title, NotificationManager.IMPORTANCE_LOW))
        val off = PendingIntent.getService(this, 1, Intent(this, javaClass).setAction("off"), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, "server").setSmallIcon(R.drawable.ic_capture)
            .setContentTitle(title).setContentText(urls.joinToString()).setOngoing(true)
            .addAction(0, getString(R.string.off), off).build()
    }

    private fun refresh() {
        scope.launch {
            delay(400)
            // Un corte breve del Wi-Fi no apaga el modo servidor.
            val urls = ServerMode.urls(app).ifEmpty { delay(45_000); ServerMode.urls(app) }
            if (urls.isEmpty()) ServerMode.change(app, false)
            else {
                getSystemService(NotificationManager::class.java).notify(22, notification(urls))
                app.events.tryEmit("estado")
            }
        }
    }
    override fun onCreate() {
        super.onCreate()
        startForeground(22, notification(ServerMode.urls(app)))
        wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Finanzas:server")
        wifi = applicationContext.getSystemService(WifiManager::class.java)
            .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "Finanzas:server")
        wake.acquire()
        wifi.acquire()
        getSystemService(ConnectivityManager::class.java).registerNetworkCallback(
            NetworkRequest.Builder().clearCapabilities().addTransportType(TRANSPORT_WIFI)
                .addTransportType(TRANSPORT_ETHERNET).addTransportType(TRANSPORT_VPN).build(), callback)
        scope.launch {
            while (isActive) {
                delay(15000)
                if (PocketBaseServer.shared) runCatching { app.origins.sync() }
            }
        }
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "off") app.captureScope.launch { ServerMode.change(app, false); stopSelf() }
        return START_NOT_STICKY
    }
    override fun onBind(intent: Intent) = null
    override fun onDestroy() {
        scope.cancel()
        getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(callback)
        if (wifi.isHeld) wifi.release()
        if (wake.isHeld) wake.release()
        if (PocketBaseServer.shared) app.captureScope.launch { ServerMode.change(app, false) }
        super.onDestroy()
    }
}
