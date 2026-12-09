package app.design

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import app.i18n.EnAppStrings
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The side dock is composed only once the player is ready. A panel that the room opened before
 * that must still slide in when the dock appears, not show at its place at once.
 */
class SidePanelEntryTest {

    private fun RoomRig.Room.settle() = repeat(7) {
        Thread.sleep(100)
        driver.frames(3)
    }

    /** The left edge of the user info card title, or null while the card is not composed. The rail key has the same name but no text. */
    private fun RoomRig.Room.cardTitleLeft(): Float? = allNodes()
        .filter { it.config.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == EnAppStrings.roomCardTitleUserInfo } == true }
        .minOfOrNull { boundsOf(it).left }

    @Test
    fun aCardOpenedBeforeThePlayerIsReadySlidesIn() = RoomRig.drive(solo = false) {
        viewmodel.playerManager.isPlayerReady.value = false
        settle()
        ui.toggleUserInfo(true)
        settle()

        viewmodel.playerManager.isPlayerReady.value = true
        driver.frames(1)
        val firstFrame = cardTitleLeft()
        settle()
        val settled = assertNotNull(cardTitleLeft(), "the user info card shows")
        assertTrue(firstFrame == null || firstFrame > settled + 50f, "the card starts off its place and slides in ($firstFrame, $settled)")
    }
}
