package app.utils

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.IpPrefix
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.annotation.RequiresApi
import app.SyncplayActivity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.lang.ref.WeakReference
import java.net.Inet4Address
import java.net.InetAddress

/**
 * The runtime permission for the local network: the Wi-Fi or Ethernet network of the device.
 * Android 17 added it to the "Nearby devices" group. An app that targets Android 17 reaches no
 * local address without it, and the system gives no error: a connection only times out.
 *
 * The name is written out, because the SDK constant is newer than the oldest Android of the app.
 */
internal const val LOCAL_NETWORK_PERMISSION = "android.permission.ACCESS_LOCAL_NETWORK"

/** The waiting answer of the system's permission question. The Activity completes it. */
@Volatile
internal var localNetworkAnswer: CompletableDeferred<Unit>? = null

/** Android's side of [LocalNetworkAccess]. It holds the Activity weakly, as the platform callback does. */
internal class AndroidLocalNetworkGate(private val ref: WeakReference<SyncplayActivity>) : LocalNetworkAccess.SystemGate {

    private val appContext: Context get() = contextObtainer().applicationContext

    override val blocked: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN &&
            appContext.checkSelfPermission(LOCAL_NETWORK_PERMISSION) != PackageManager.PERMISSION_GRANTED

    override suspend fun isLocal(host: String): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN && appContext.isLocalNetworkHost(host)

    /** The system shows nothing and refuses at once when the person already refused for good. */
    override suspend fun ask(): Boolean {
        if (!blocked) return true
        val activity = ref.get() ?: return false
        val answer = CompletableDeferred<Unit>()
        val asked = withContext(Dispatchers.Main) {
            localNetworkAnswer = answer
            runCatching { activity.localNetworkLauncher.launch(LOCAL_NETWORK_PERMISSION) }.isSuccess
        }
        if (asked) answer.await()
        return !blocked
    }

    override fun openSettings() {
        val activity = ref.get() ?: return
        val page = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", activity.packageName, null))
        val _ = runCatching { activity.startActivity(page) }
    }
}

/** Whether [host], a name or an address, is on the local network. */
@RequiresApi(Build.VERSION_CODES.CINNAMON_BUN)
internal suspend fun Context.isLocalNetworkHost(host: String): Boolean {
    val name = host.trim().removePrefix("[").removeSuffix("]")
    // A .local name is looked up on the local network itself, and the system blocks that lookup too.
    if (name.endsWith(".local", ignoreCase = true)) return true
    val addresses = lookUp(name)
    if (addresses.isEmpty()) return false
    val ownNetwork = ownNetworkPrefixes()
    return addresses.any { address -> isPrivateAddress(address) || ownNetwork.any { it.contains(address) } }
}

/**
 * Whether [address] is in a range that only a local network uses: the private, link-local and
 * shared IPv4 ranges, the IPv6 unique local and link-local ranges, and multicast.
 */
internal fun isPrivateAddress(address: InetAddress): Boolean {
    if (address.isLoopbackAddress || address.isAnyLocalAddress) return false
    if (address.isSiteLocalAddress || address.isLinkLocalAddress || address.isMulticastAddress) return true
    val bytes = address.address
    val first = bytes[0].toInt() and BYTE
    return if (address is Inet4Address) {
        // 100.64.0.0/10, the range that carriers and some routers share out.
        first == SHARED_FIRST && (bytes[1].toInt() and SHARED_MASK) == SHARED_SECOND
    } else {
        // fc00::/7, the IPv6 unique local range.
        (first and UNIQUE_LOCAL_MASK) == UNIQUE_LOCAL
    }
}

/**
 * The address ranges of the Wi-Fi or Ethernet network that the device is on. An address inside
 * one of them is local even when it is a public address, as on an IPv6 home network.
 */
@RequiresApi(Build.VERSION_CODES.CINNAMON_BUN)
private fun Context.ownNetworkPrefixes(): List<IpPrefix> {
    val manager = getSystemService(ConnectivityManager::class.java)
    val network = manager?.activeNetwork
    val capabilities = network?.let { manager.getNetworkCapabilities(it) } ?: return emptyList()
    val local = !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
        (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
    if (!local) return emptyList()
    return manager.getLinkProperties(network)?.linkAddresses.orEmpty().map { IpPrefix(it.address, it.prefixLength) }
}

/**
 * The addresses of [name]. An address needs no lookup. A name lookup cannot be cancelled, so the
 * wait has a limit, and a slow lookup ends by itself.
 */
private suspend fun lookUp(name: String): List<InetAddress> {
    val found = lookUps.async { runCatching { InetAddress.getAllByName(name).toList() }.getOrDefault(emptyList()) }
    return withTimeoutOrNull(LOOK_UP_LIMIT_MS) { found.await() }.orEmpty()
}

private val lookUps = CoroutineScope(SupervisorJob() + Dispatchers.IO)

private const val LOOK_UP_LIMIT_MS = 3_000L
private const val BYTE = 0xFF
private const val SHARED_FIRST = 100
private const val SHARED_MASK = 0xC0
private const val SHARED_SECOND = 0x40
private const val UNIQUE_LOCAL_MASK = 0xFE
private const val UNIQUE_LOCAL = 0xFC
