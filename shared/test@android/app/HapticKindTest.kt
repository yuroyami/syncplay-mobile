package app

import android.media.AudioAttributes
import android.os.VibrationAttributes
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A room event vibrates like a notification. A phone with touch feedback switched off mutes every
 * touch pulse, and before, room events went out as touch pulses and never vibrated there.
 */
class HapticKindTest {

    @Test
    fun aRoomEventVibratesLikeANotification() {
        assertEquals(VibrationAttributes.USAGE_NOTIFICATION, HapticKind.Event.vibrationUsage)
        assertEquals(AudioAttributes.USAGE_NOTIFICATION, HapticKind.Event.audioUsage)
    }

    @Test
    fun aControlPulseIsTouchFeedback() {
        assertEquals(VibrationAttributes.USAGE_TOUCH, HapticKind.Control.vibrationUsage)
        assertEquals(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION, HapticKind.Control.audioUsage)
    }
}
