package app.voice

import androidx.compose.runtime.mutableStateListOf
import androidx.lifecycle.ViewModelStore
import app.Screen
import app.design.DesignHarness
import app.design.RoomRig
import app.home.JoinConfig
import app.preferences.settings.SETTINGS_GLOBAL
import app.preferences.settings.SETTINGS_ROOM
import app.room.RoomViewmodel
import app.sync.ClockEngine
import app.utils.platformCallback
import java.net.ServerSocket
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** A release without voice has no voice page in the settings and no voice in a room. */
class VoiceReleaseSwitchTest {

    @Test
    fun theVoiceSettingsPageFollowsTheReleaseSwitch() {
        assertEquals(VOICE_IN_RELEASE, SETTINGS_GLOBAL.any { it.key == "voice" })
        assertEquals(VOICE_IN_RELEASE, SETTINGS_ROOM.any { it.key == "voice" })
    }

    @Test
    fun aRoomBuildsNoVoiceWhileVoiceIsOff() {
        DesignHarness.initDatastore()
        val port = ServerSocket(0).use { it.localPort }
        val field = Class.forName("app.utils.PlatformUtilsKt").getDeclaredField("platformCallback").apply { isAccessible = true }
        val previous = field.get(null)
        val previousVoice = roomVoiceEnabled
        platformCallback = RoomRig.inertPlatform(pictureInPicture = false)
        roomVoiceEnabled = false
        val store = ViewModelStore()
        try {
            val config = JoinConfig(user = "alice", room = "lobby", ip = "127.0.0.1", port = port)
            val room = RoomViewmodel(joinConfig = config, backStack = mutableStateListOf(Screen.Home, Screen.Room(config)), engineOverride = ClockEngine)
            store.put("room", room)
            assertNull(room.voice, "a room built voice while voice is off")
        } finally {
            store.clear()
            roomVoiceEnabled = previousVoice
            field.set(null, previous)
        }
    }
}
