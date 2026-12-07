package app.design

import app.i18n.EnAppStrings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Many televisions have no picture-in-picture. On such a device, the system refuses the window,
 * so the rail must not offer it. Android opens the window by itself when the person leaves the
 * app from the room, so the rail offers no key there either.
 */
class RailPictureInPictureTest {

    @Test
    fun theRailOffersPictureInPictureOnlyWhereThePlatformHasIt() {
        for (supported in listOf(true, false)) {
            RoomRig.drive(television = false, withVideo = true, pictureInPicture = supported) {
                ui.railActionsExpanded.value = true
                driver.frames(30)
                val offered = described(EnAppStrings.roomOverflowPip) != null
                assertEquals(supported, offered, "Picture-in-picture offered when the platform support is $supported")
            }
        }
    }

    @Test
    fun theRailOffersNoKeyWhereTheWindowOpensByItself() =
        RoomRig.drive(television = false, withVideo = true, pictureInPicture = true, pictureInPictureKey = false) {
            ui.railActionsExpanded.value = true
            driver.frames(30)
            assertNull(described(EnAppStrings.roomOverflowPip), "No key where leaving the app opens the window")
        }
}
