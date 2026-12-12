package app.utils

import android.net.ConnectivityManager
import android.net.Network

/** The default network callback also fires for the network that is current when it registers. */
actual fun watchNetworkReturn(onReturn: () -> Unit): () -> Unit {
    val manager = contextObtainer().applicationContext.getSystemService(ConnectivityManager::class.java) ?: return {}
    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = onReturn()
    }
    // A process can hold only a limited number of callbacks. Without one, the room only waits longer.
    if (runCatching { manager.registerDefaultNetworkCallback(callback) }.isFailure) return {}
    return { runCatching { manager.unregisterNetworkCallback(callback) } }
}
