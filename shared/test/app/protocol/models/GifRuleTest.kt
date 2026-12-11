package app.protocol.models

import app.protocol.WireMessage
import app.protocol.WireMessageDeserializer
import app.protocol.syncplayJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Who can show a GIF, read from the features of a member in a `List` reply, and the rule of the
 * GIF key that follows from it.
 */
class GifRuleTest {

    /** The features of one member, decoded from a `List` reply as the room decodes it. */
    private fun member(features: String): RoomFeatures? {
        val line = """{"List":{"r":{"m":{"position":0,"features":$features}}}}"""
        val list = syncplayJson.decodeFromString(WireMessageDeserializer, line) as WireMessage.ListResponse
        return list.rooms.getValue("r").getValue("m").features
    }

    private fun user(name: String, features: String?) =
        User(name = name, readiness = false, file = null, isController = false, features = features?.let(::member))

    private val pc = """{"sharedPlaylists":true,"chat":true,"uiMode":"GUI","featureList":true,"readiness":true,"managedRooms":true,"persistentRooms":true}"""
    private val oldSynkplay = """{"sharedPlaylists":true,"chat":true,"featureList":true,"readiness":true,"managedRooms":true}"""
    private val synkplay022 = """{"isolateRooms":true,"readiness":true,"managedRooms":true,"persistentRooms":false,"chat":true,"sharedPlaylists":true,"featureList":true,"setOthersReadiness":true,"maxChatMessageLength":150,"maxUsernameLength":16,"maxRoomNameLength":35,"maxFilenameLength":250}"""
    private val synkplay028 = """{"persistentRooms":true,"chat":true,"voice":"AYUg8AmJMKdUdIt93LQ-91oNvzoNJjga9OukqY6qm05q","voiceRelay":false,"gifs":true}"""

    @Test
    fun syncplayPcCannotShowGifs() {
        val features = member(pc)
        assertEquals("GUI", features?.uiMode, "uiMode survives the decode")
        assertFalse(canShowGifs(features))
    }

    @Test
    fun anOldSynkplayWithFiveKeysCanShowGifs() = assertTrue(canShowGifs(member(oldSynkplay)))

    @Test
    fun aSynkplayThatSendsTheServerKeysCanShowGifs() = assertTrue(canShowGifs(member(synkplay022)))

    @Test
    fun aClientThatClaimsGifsCanShowThem() {
        assertTrue(canShowGifs(member(synkplay028)))
        assertTrue(canShowGifs(member("""{"uiMode":"GUI","gifs":true}""")), "the claim wins over uiMode")
    }

    @Test
    fun aMemberWithoutFeaturesCannotShowGifs() {
        assertNull(member("null"))
        assertFalse(canShowGifs(null))
    }

    @Test
    fun aMemberWithFeaturesThatAreNotAnObjectCannotShowGifs() {
        assertNull(member("[]"), "an array is no features object")
        assertFalse(canShowGifs(member("[]")))
        assertFalse(canShowGifs(member("\"GUI\"")))
    }

    @Test
    fun aloneTheGifKeyWorks() {
        assertFalse(gifsBlocked(listOf(user("me", synkplay028)), "me"))
        assertFalse(gifsBlocked(emptyList(), "me"))
    }

    @Test
    fun withOnlySyncplayPcMembersTheGifKeyIsBlocked() =
        assertTrue(gifsBlocked(listOf(user("me", synkplay028), user("pc1", pc), user("pc2", pc)), "me"))

    @Test
    fun withMembersWithoutFeaturesTheGifKeyIsBlocked() =
        assertTrue(gifsBlocked(listOf(user("me", synkplay028), user("ghost", "[]"), user("unknown", null)), "me"))

    @Test
    fun inAMixedRoomTheGifKeyWorks() =
        assertFalse(gifsBlocked(listOf(user("me", synkplay028), user("pc", pc), user("old", oldSynkplay)), "me"))

    @Test
    fun withOnlySynkplayMembersTheGifKeyWorks() =
        assertFalse(gifsBlocked(listOf(user("me", synkplay028), user("a", synkplay022), user("b", synkplay028)), "me"))
}
