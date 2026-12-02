package app.voice.crypto

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.create
import platform.posix.memcpy

/**
 * The CryptoKit primitives, implemented in Swift (`VoiceCryptoKit.swift`). CryptoKit has no
 * Objective-C surface, so Swift registers this bridge at startup, as it does for SwiftNIO.
 */
interface VoiceCryptoBridge {
    fun makePrivateKey(): NSData
    fun publicKey(privateKey: NSData): NSData?
    fun agree(privateKey: NSData, peerPublicKey: NSData): NSData?
    fun hmacSha256(key: NSData, data: NSData): NSData
    fun seal(key: NSData, nonce: NSData, aad: NSData, plain: NSData): NSData?
    fun open(key: NSData, nonce: NSData, aad: NSData, sealed: NSData): NSData?
}

/** Set by `iOSApp.swift` before the first room. */
var voiceCryptoBridge: VoiceCryptoBridge? = null

actual fun platformVoiceCrypto(): VoiceCrypto? = voiceCryptoBridge?.let(::BridgedVoiceCrypto)

private class BridgedVoiceCrypto(private val bridge: VoiceCryptoBridge) : VoiceCrypto {
    override fun newKeyPair(): VoiceKeyPair {
        val private = bridge.makePrivateKey().toByteArray()
        return VoiceKeyPair(private, publicKeyOf(private))
    }

    override fun publicKeyOf(privateKey: ByteArray) =
        checkNotNull(bridge.publicKey(privateKey.data())) { "CryptoKit refused the private key" }.toByteArray()

    override fun agree(privateKey: ByteArray, peerPublicKey: ByteArray) =
        checkNotNull(bridge.agree(privateKey.data(), peerPublicKey.data())) { "CryptoKit refused the key agreement" }.toByteArray()

    override fun hmacSha256(key: ByteArray, data: ByteArray) = bridge.hmacSha256(key.data(), data.data()).toByteArray()

    override fun seal(key: ByteArray, nonce: ByteArray, aad: ByteArray, plain: ByteArray) =
        checkNotNull(bridge.seal(key.data(), nonce.data(), aad.data(), plain.data())) { "CryptoKit refused to seal" }.toByteArray()

    override fun open(key: ByteArray, nonce: ByteArray, aad: ByteArray, sealed: ByteArray) =
        bridge.open(key.data(), nonce.data(), aad.data(), sealed.data())?.toByteArray()
}

@OptIn(ExperimentalForeignApi::class)
private fun ByteArray.data(): NSData =
    if (isEmpty()) NSData() else usePinned { NSData.create(bytes = it.addressOf(0), length = size.toULong()) }

@OptIn(ExperimentalForeignApi::class)
private fun NSData.toByteArray(): ByteArray {
    val size = length.toInt()
    val out = ByteArray(size)
    if (size > 0) out.usePinned { memcpy(it.addressOf(0), this.bytes, length) }
    return out
}
