package app.hamstern.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Log
import app.hamstern.data.Feature
import app.hamstern.data.ImportException
import app.hamstern.data.Links
import app.hamstern.data.Peer
import app.hamstern.data.Person
import app.hamstern.data.Repository
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.time.Instant
import java.util.Base64
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val TAG = "LanSync"
private const val SERVICE_TYPE = "_hamstern._tcp"
private const val CONNECT_TIMEOUT = 3_000
private const val READ_TIMEOUT = 15_000

/** Inhalt des QR-Codes: Schlüssel und wo das Gerät gerade zu erreichen ist. */
data class Invitation(val key: String, val port: Int, val hosts: List<String>) {
    override fun toString() = "$PREFIX$key:$port:${hosts.joinToString(",")}"

    companion object {
        private const val PREFIX = "hamstern:1:"

        fun parse(text: String): Invitation? {
            if (!text.startsWith(PREFIX)) return null
            val parts = text.removePrefix(PREFIX).split(":", limit = 3)
            if (parts.size != 3) return null
            val key = parts[0].takeIf { runCatching { decodeKey(it).size == 32 }.getOrDefault(false) } ?: return null
            val port = parts[1].toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            // Nur Zahlen-Adressen: Ein fremder QR-Code soll keine Namensauflösung auslösen.
            val hosts = parts[2].split(",").filter(::isLocalIpv4)
            return if (hosts.isEmpty()) null else Invitation(key, port, hosts)
        }

        private fun isLocalIpv4(text: String): Boolean {
            val parts = text.split(".").map { it.toIntOrNull()?.takeIf { n -> n in 0..255 } ?: return false }
            return parts.size == 4 && InetAddress.getByAddress(ByteArray(4) { parts[it].toByte() }).isSiteLocalAddress
        }
    }
}

private fun decodeKey(text: String): ByteArray = Base64.getUrlDecoder().decode(text)
private fun encodeKey(key: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(key)

/**
 * Abgleich mit anderen Handys im selben WLAN, ohne Server. Läuft, solange die App offen ist:
 * Jedes Gerät nimmt Verbindungen an, meldet sich per mDNS und ruft die anderen an, wenn sich etwas geändert hat.
 */
class LanSync(private val context: Context, private val repo: Repository, private val scope: CoroutineScope) {
    private val nsd = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val links = repo.preferences.links

    /** Schlüssel, der gerade als QR-Code zu sehen ist, aber noch von niemandem benutzt wurde. */
    private val offered = MutableStateFlow<String?>(null)
    private val merging = Mutex()
    private val serving = Mutex()
    private val visitors = Semaphore(3)

    /** In den Tests austauschbar, dort gibt es kein WLAN. */
    internal var addresses: () -> List<String> = ::localAddresses

    private val _paired = MutableStateFlow<Person?>(null)

    /** Zuletzt gekoppeltes Gerät, damit der QR-Bildschirm Bescheid weiß. */
    val paired: StateFlow<Person?> = _paired

    private var running: Job? = null
    private var server: ServerSocket? = null
    private val nearby = MutableStateFlow<Map<String, InetSocketAddress>>(emptyMap())

    /** Stand, den die anderen schon haben. */
    private var settled: String? = null

    fun start() {
        if (running?.isActive == true) return
        running = scope.launch {
            combine(links, offered, repo.preferences.features) { l, o, on -> Feature.SYNC in on && (l.keys.isNotEmpty() || o != null) }.distinctUntilChanged().collectLatest { needed ->
                // Ohne Kopplung bleibt das Netz unberührt.
                if (needed) serving.withLock { serve() }
            }
        }
    }

    fun stop() {
        running?.cancel()
        running = null
    }

    @OptIn(FlowPreview::class)
    private suspend fun serve() {
        val socket = withContext(Dispatchers.IO) { ServerSocket(0) }
        server = socket
        // Zufällig bei jedem Start, damit das Gerät in fremden Netzen nicht wiederzuerkennen ist.
        val name = "hamstern-" + encodeKey(newKey()).take(10)
        val lock = context.applicationContext.getSystemService(WifiManager::class.java)?.createMulticastLock(TAG)
        val found = Channel<NsdServiceInfo>(Channel.UNLIMITED)
        val registration = Registration()
        val discovery = Discovery(name, found)
        try {
            runCatching { lock?.acquire() }
            nsd.registerService(NsdServiceInfo().apply { serviceName = name; serviceType = SERVICE_TYPE; port = socket.localPort }, NsdManager.PROTOCOL_DNS_SD, registration)
            nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discovery)
            coroutineScope {
                launch {
                    // accept() lässt sich nur durch Schließen unterbrechen.
                    try { awaitCancellation() } finally { socket.close() }
                }
                launch(Dispatchers.IO) { accept(socket) }
                launch {
                    // Android löst immer nur einen Dienst zur selben Zeit auf.
                    for (service in found) {
                        val address = withTimeoutOrNull(8_000) { resolve(service) } ?: continue
                        nearby.value += service.serviceName to address
                        launch { syncWith(address) }
                    }
                }
                launch {
                    repo.data.filterNotNull().debounce(2_000).collectLatest {
                        val now = repo.sharedFingerprint()
                        if (now != settled) syncNearby()
                    }
                }
            }
        } finally {
            socket.close()
            server = null
            nearby.value = emptyMap()
            runCatching { nsd.unregisterService(registration) }
            runCatching { nsd.stopServiceDiscovery(discovery) }
            runCatching { if (lock?.isHeld == true) lock.release() }
        }
    }

    private suspend fun accept(socket: ServerSocket) = coroutineScope {
        while (isActive) {
            val client = try {
                socket.accept()
            } catch (_: IOException) {
                return@coroutineScope
            }
            launch { visitors.withPermit { client.use { receive(it) } } }
        }
    }

    private suspend fun receive(client: Socket) {
        try {
            client.soTimeout = READ_TIMEOUT
            val keys = (links.value.keys + listOfNotNull(offered.value)).map(::decodeKey)
            val (key, received) = answer(client.input(), client.output(), keys) { runBlocking { repo.exportShared() } }
            merge(encodeKey(key), received)
        } catch (e: IOException) {
            Log.i(TAG, "Eingehender Abgleich abgebrochen: ${e.message}")
        } catch (e: ImportException) {
            Log.w(TAG, "Daten nicht verstanden: ${e.message}")
        }
    }

    /** Gleicht mit allen erreichbaren Geräten ab. Gibt zurück, mit wie vielen es geklappt hat. */
    suspend fun syncNearby(): Int = nearby.value.values.toList().count { syncWith(it) }

    private suspend fun syncWith(address: InetSocketAddress): Boolean = links.value.keys.any { key ->
        try {
            exchange(key, address)
            true
        } catch (e: IOException) {
            Log.i(TAG, "Abgleich fehlgeschlagen: ${e.message}")
            false
        } catch (e: ImportException) {
            Log.w(TAG, "Daten nicht verstanden: ${e.message}")
            false
        }
    }

    private suspend fun exchange(key: String, address: InetSocketAddress): Person? {
        val text = repo.exportShared()
        val received = withContext(Dispatchers.IO) {
            connect(address).use { call(it.input(), it.output(), decodeKey(key), text) }
        }
        return merge(key, received)
    }

    private suspend fun merge(key: String, received: String): Person? = merging.withLock {
        val before = repo.sharedFingerprint()
        val person = repo.mergeShared(received)
        val after = repo.sharedFingerprint()
        // Kam nichts Neues an, haben beide denselben Stand. Sonst folgt ein zweiter Durchgang, der das bestätigt.
        settled = after.takeIf { it == before }
        val isNew = person != null && links.value.peers.none { it.personId == person.id }
        repo.preferences.updateLinks { l ->
            val peer = person?.let { Peer(it.id, it.name, Instant.now()) }
            l.copy(keys = l.keys + key, peers = if (peer == null) l.peers else l.peers.filter { it.personId != peer.personId } + peer)
        }
        if (offered.value == key) offered.value = null
        // Bekannte Geräte gleichen auch ab, während der QR-Code zu sehen ist. Das ist keine neue Kopplung.
        if (isNew) _paired.value = person
        person
    }

    // --- Koppeln --------------------------------------------------------------------------------

    /** Startet den Empfang und liefert den Inhalt für den QR-Code, oder null ohne WLAN. */
    suspend fun invite(): Invitation? {
        _paired.value = null
        val key = links.value.keys.firstOrNull() ?: encodeKey(newKey()).also { offered.value = it }
        val port = withTimeoutOrNull(5_000) {
            while (server == null) delay(50)
            server?.localPort
        } ?: return null
        val hosts = withContext(Dispatchers.IO) { addresses() }
        return if (hosts.isEmpty()) null else Invitation(key, port, hosts)
    }

    fun endInvite() {
        offered.value = null
    }

    /** Verbindet sich mit dem Gerät, dessen QR-Code gescannt wurde. */
    @Throws(IOException::class, ImportException::class)
    suspend fun join(invitation: Invitation): Person? {
        var failure = IOException("Keine Adresse")
        for (host in invitation.hosts) {
            try {
                return exchange(invitation.key, InetSocketAddress(InetAddress.getByName(host), invitation.port))
            } catch (e: IOException) {
                failure = e
            }
        }
        throw failure
    }

    fun unlink() = repo.preferences.updateLinks { Links() }

    // --- Netz -----------------------------------------------------------------------------------

    /** Bevorzugt das WLAN: Hat es kein Internet, würde Android sonst über Mobilfunk verbinden. */
    private fun connect(address: InetSocketAddress): Socket {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        @Suppress("DEPRECATION")
        val wifi = connectivity.allNetworks.firstOrNull { connectivity.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
        val factories = listOfNotNull(wifi?.let { n -> { n.socketFactory.createSocket() } }, { Socket() })
        var failure = IOException("Nicht erreichbar")
        for (create in factories) {
            val socket = create()
            try {
                socket.connect(address, CONNECT_TIMEOUT)
                socket.soTimeout = READ_TIMEOUT
                return socket
            } catch (e: IOException) {
                socket.close()
                failure = e
            }
        }
        throw failure
    }

    private fun localAddresses(): List<String> = NetworkInterface.getNetworkInterfaces().asSequence()
        .filter { it.isUp && !it.isLoopback && !it.isPointToPoint }
        // WLAN zuerst, danach eigener Hotspot und Rest.
        .sortedByDescending { it.name.startsWith("wlan") }
        .flatMap { it.inetAddresses.asSequence() }
        .filterIsInstance<Inet4Address>().filter { it.isSiteLocalAddress }
        .mapNotNull { it.hostAddress }.toList()

    private fun Socket.input() = DataInputStream(getInputStream().buffered())
    private fun Socket.output() = DataOutputStream(getOutputStream().buffered())

    @Suppress("DEPRECATION") // Den Ersatz gibt es erst ab Android 14.
    private suspend fun resolve(service: NsdServiceInfo): InetSocketAddress? = suspendCancellableCoroutine { cont ->
        nsd.resolveService(service, object : NsdManager.ResolveListener {
            override fun onServiceResolved(info: NsdServiceInfo) {
                if (cont.isActive) cont.resume(info.bestHost()?.let { InetSocketAddress(it, info.port) })
            }

            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                if (cont.isActive) cont.resume(null)
            }
        })
    }

    /** IPv4 zuerst: Bei lokalen IPv6-Adressen fehlt oft die Angabe, über welches Netz sie zu erreichen sind. */
    @Suppress("DEPRECATION")
    private fun NsdServiceInfo.bestHost(): InetAddress? =
        if (Build.VERSION.SDK_INT >= 34) hostAddresses.firstOrNull { it is Inet4Address } ?: hostAddresses.firstOrNull() else host

    private inner class Discovery(private val ownName: String, private val found: Channel<NsdServiceInfo>) : NsdManager.DiscoveryListener {
        override fun onServiceFound(service: NsdServiceInfo) {
            if (service.serviceName != ownName) found.trySend(service)
        }

        override fun onServiceLost(service: NsdServiceInfo) {
            nearby.value -= service.serviceName
        }

        override fun onDiscoveryStarted(serviceType: String) = Unit
        override fun onDiscoveryStopped(serviceType: String) = Unit
        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) { Log.w(TAG, "Suche im WLAN fehlgeschlagen: $errorCode") }
        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
    }

    private class Registration : NsdManager.RegistrationListener {
        override fun onServiceRegistered(service: NsdServiceInfo) = Unit
        override fun onServiceUnregistered(service: NsdServiceInfo) = Unit
        override fun onRegistrationFailed(service: NsdServiceInfo, errorCode: Int) { Log.w(TAG, "Anmeldung im WLAN fehlgeschlagen: $errorCode") }
        override fun onUnregistrationFailed(service: NsdServiceInfo, errorCode: Int) = Unit
    }
}
