package app.voice

import androidx.compose.runtime.mutableStateListOf
import androidx.lifecycle.ViewModelStore
import app.Screen
import app.SyncplayViewmodel
import app.design.DesignHarness
import app.design.RoomRig
import app.home.JoinConfig
import app.preferences.PrefExtraConfig
import app.preferences.Preferences
import app.room.RoomViewmodel
import app.sync.ClockEngine
import app.sync.waitFor
import app.utils.createWeakRef
import app.utils.platformCallback
import kotlinx.coroutines.runBlocking
import java.net.ServerSocket
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** The voice volume slider reaches the voices of the room while it moves. */
class VoiceVolumeLiveTest {
    // Releases may ship without voice. These tests check voice, so their rooms build it.
    init { app.voice.roomVoiceEnabled = true }


    @Test
    fun theSliderChangesTheVoicesBeforeTheValueIsSaved() {
        DesignHarness.initDatastore()
        val port = ServerSocket(0).use { it.localPort }
        val field = Class.forName("app.utils.PlatformUtilsKt").getDeclaredField("platformCallback").apply { isAccessible = true }
        val previous = field.get(null)
        platformCallback = RoomRig.inertPlatform(pictureInPicture = false)
        val store = ViewModelStore()
        try {
            val config = JoinConfig(user = "alice", room = "lobby", ip = "127.0.0.1", port = port)
            val room = RoomViewmodel(joinConfig = config, backStack = mutableStateListOf(Screen.Home, Screen.Room(config)), engineOverride = ClockEngine)
            store.put("room", room)
            val global = SyncplayViewmodel().apply { roomWeakRef = createWeakRef(room) }
            store.put("global", global)
            val slider = Preferences.VOICE_VOLUME.config!!.extraConfig as PrefExtraConfig.Slider
            val live = assertNotNull(slider.onValueChanged, "the slider has no live callback")

            runBlocking { live(global, 150) }
            assertNull(room.voiceIfBuilt, "a setting must not start voice")

            val controller = assertNotNull(room.voice, "this platform has voice").controller
            // The room applies the saved volume once when voice starts, so the call repeats until it holds.
            waitFor("the live voice volume") {
                runBlocking { live(global, 150) }
                controller.voiceVolume == 150
            }
        } finally {
            store.clear()
            field.set(null, previous)
        }
    }
}
