package app.sync

import app.protocol.models.RoomFeatures
import app.protocol.models.gifsBlocked
import app.room.RoomViewmodel
import app.server.SyncplayServer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The features of a member travel from its `Hello`, through the app's own server, into the user
 * list of the other member. The rule of the GIF key reads them there. Two real clients and the
 * app's own server, as in [TwoClientSyncTest].
 */
class MemberFeaturesTest {

    /** Each Synkplay client sees the GIF claim of the other, so the GIF key stays on. */
    @Test
    fun aSynkplayMemberKeepsTheGifKeyOn() = TwoClientRoom().use { room ->
        room.waitUntil("alice knows bob's features") { room.alice.featuresOf("bob") != null }
        assertEquals(true, room.alice.featuresOf("bob")?.gifs)
        assertNull(room.alice.featuresOf("bob")?.uiMode, "Synkplay never sends uiMode")
        assertFalse(room.alice.gifsBlocked())
    }

    /** Bob says Hello like Syncplay PC. Alice then has nobody who can see GIFs, and bob still has alice. */
    @Test
    fun aSyncplayPcMemberBlocksTheGifKey() = TwoClientRoom(transport = helloLikeSyncplayPc("bob")).use { room ->
        room.waitUntil("alice knows that bob is Syncplay PC") { room.alice.featuresOf("bob")?.uiMode == "GUI" }
        assertNull(room.alice.featuresOf("bob")?.gifs)
        assertNull(room.alice.featuresOf("bob")?.voice)
        assertTrue(room.alice.gifsBlocked(), "Only a Syncplay PC member is left for alice")
        room.waitUntil("bob knows alice's features") { room.bob.featuresOf("alice") != null }
        assertFalse(room.bob.gifsBlocked(), "Alice can see GIFs")
    }

    private fun TwoClientRoom.Client.featuresOf(member: String): RoomFeatures? =
        viewmodel.session.userList.value.firstOrNull { it.name == member }?.features

    private fun TwoClientRoom.Client.gifsBlocked() = gifsBlocked(viewmodel.session.userList.value, name)

    /** A link that changes the `Hello` of [member] into the features of Syncplay PC: `uiMode`, no GIF claim, no voice entry. */
    private fun helloLikeSyncplayPc(member: String): (RoomViewmodel, SyncplayServer) -> LoopbackTransport = { viewmodel, server ->
        object : LoopbackTransport(viewmodel, server) {
            override suspend fun writeActualString(s: String) {
                val rewrite = viewmodel.joinConfig?.user == member && "\"Hello\"" in s
                super.writeActualString(
                    if (rewrite) s.replace("\"gifs\":true", "\"uiMode\":\"GUI\"").replace(VOICE_ENTRY, "") else s
                )
            }
        }
    }

    private companion object {
        /** The voice entry of a `Hello`, with the comma after it. */
        val VOICE_ENTRY = Regex("\"voice\":\"[^\"]*\",")
    }
}
