package app.utils

/**
 * Calls [onReturn] each time the device gets a usable network, for example after a tunnel or a
 * switch from Wi-Fi to mobile data. It may call more often than that. Returns a function that
 * ends the watch. Desktop does not watch.
 */
expect fun watchNetworkReturn(onReturn: () -> Unit): () -> Unit
