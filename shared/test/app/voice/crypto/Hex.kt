package app.voice.crypto

/** Bytes from a hex string, for test vectors. */
fun hexOf(text: String): ByteArray = ByteArray(text.length / 2) { text.substring(2 * it, 2 * it + 2).toInt(16).toByte() }
