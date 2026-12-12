package app.utils

/** The JVM has no network change event, so a desktop room waits out its pause. */
actual fun watchNetworkReturn(onReturn: () -> Unit): () -> Unit = {}
