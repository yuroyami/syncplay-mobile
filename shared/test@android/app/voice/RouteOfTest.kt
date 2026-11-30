package app.voice

import android.media.AudioDeviceInfo
import kotlin.test.Test
import kotlin.test.assertEquals

class RouteOfTest {

    @Test
    fun theSpeakerAlone() {
        assertEquals(OutputRoute.Loudspeaker, routeOf(listOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)))
    }

    @Test
    fun aWiredHeadsetWins() {
        listOf(AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_USB_HEADSET).forEach {
            assertEquals(OutputRoute.WiredHeadphones, routeOf(listOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, it)), "type $it")
        }
    }

    @Test
    fun bluetoothMusicWins() {
        assertEquals(
            OutputRoute.BluetoothHeadphones,
            routeOf(listOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)),
        )
    }

    @Test
    fun nothingKnown() {
        assertEquals(OutputRoute.Unknown, routeOf(emptyList()))
    }
}
