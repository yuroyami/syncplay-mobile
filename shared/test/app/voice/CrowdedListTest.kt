package app.voice

import app.protocol.WireMessage
import app.protocol.event.RoomEventDispatcher
import app.protocol.wire.FileData
import app.protocol.wire.FileSize
import app.protocol.wire.ListUserData
import app.voice.protocol.KEY_BYTES
import app.voice.protocol.VoiceEntry
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The server sends the whole user list in one `List` line, and a Syncplay PC client drops a line
 * longer than 16,384 bytes. The voice entry makes each Synkplay row longer, so these tests measure
 * by how much.
 */
class CrowdedListTest {

    private val entry = VoiceEntry(ByteArray(KEY_BYTES) { it.toByte() }).encode()

    private fun listLine(users: Int, voice: Boolean): Int {
        val features = RoomEventDispatcher.clientFeatures.copy(voice = if (voice) entry else null)
        val rows = (1..users).associate { i ->
            "member-$i".padEnd(16, 'x') to ListUserData(
                position = 0.0,
                isReady = true,
                file = FileData(name = "A long episode name with its group and its codec, season 01 episode $i.mkv", duration = 1440.0, size = FileSize.bytes("1468006400")),
                features = features,
            )
        }
        return WireMessage.ListResponse(mapOf("a room" to rows)).toJson().encodeToByteArray().size + LINE_END
    }

    @Test
    fun theVoiceEntryAddsAtMostSixtyBytesPerMember() {
        val added = (listLine(20, voice = true) - listLine(20, voice = false)) / 20
        assertTrue(added <= 60, "the voice entry adds $added bytes per member")
    }

    @Test
    fun aRoomOfTwentyFiveSynkplayMembersWithVoiceFitsTheLine() {
        val size = listLine(25, voice = true)
        assertTrue(size < PC_LINE_LIMIT, "a List line of 25 members with voice is $size bytes")
    }

    private companion object {
        const val PC_LINE_LIMIT = 16_384
        const val LINE_END = 2
    }
}
