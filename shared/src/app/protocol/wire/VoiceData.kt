package app.protocol.wire

import kotlinx.serialization.Serializable

/**
 * The body of a `Voice` message: a voice descriptor in base64url. The client sends only [token].
 * The server adds the [username] of the sender. See docs/VOICE_PROTOCOL.md.
 */
@Serializable
data class VoiceData(
    val username: String? = null,
    val token: String = "",
)
