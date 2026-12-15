package app.design

import androidx.compose.runtime.mutableStateSetOf
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import app.player.models.MediaFile
import app.protocol.models.User
import app.room.ui.rightcards.UserRosterPanel
import app.theme.TRINITY
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Real roster rows, including the actions that must stay out of the information at rest. */
class UserRosterGoldenTest {
    /**
     * One view: the name, the duration and the size share the first line, and the file name fills
     * the second. The roster has no "You", no file match words, no alone line and no view switch.
     */
    @Test
    fun eachRowShowsNameDurationAndSizeOnOneLineAndTheFileNameBelow() {
        for (width in listOf(320, 420)) {
            for (scale in listOf(1f, 2f)) {
                Roster(width, scale).use { roster ->
                    roster.save("rows").assertAllTextFits()
                    val labels = roster.labels()
                    assertTrue(labels.containsAll(listOf(SELF, PEER, FILELESS, "24:35", "650 MB", "1.7 GB", "No file")), labels.toString())
                    assertTrue(labels.containsAll(listOf(MY_FILE, PEER_FILE)), "File names show whole, shrunk to fit: $labels")
                    for (gone in listOf("You", "Same file", "Different file", "Nobody else is here yet.", "Compact", "Expanded")) {
                        assertFalse(gone in labels, "$gone must not show: $labels")
                    }
                    assertFalse(labels.any { it.startsWith("Duration:") || it.startsWith("Size:") }, labels.toString())
                    assertFalse("—" in labels, "A member with no file shows no duration and no size: $labels")
                    roster.assertNoModeration()
                    // The first line: the three parts are side by side, in thirds.
                    val name = roster.bounds(PEER)
                    val duration = roster.bounds("24:35", index = 1)
                    val size = roster.bounds("1.7 GB")
                    for (part in listOf(duration, size)) {
                        assertTrue(part.top < name.bottom && name.top < part.bottom, "$part shares the line of $name")
                    }
                    assertTrue(name.right <= duration.left + 1f && duration.right <= size.left + 1f, "$name, $duration, $size")
                    // The second line: the file name, one line, under the first.
                    val file = roster.fileLine(PEER_FILE)
                    assertTrue(file.top >= name.bottom - 1f, "The file name is under the name: $file, $name")
                    assertEquals(1, roster.lineCount(PEER_FILE), "The file name takes one line")
                }
            }
        }
    }

    @Test
    fun aRoomWithOnlyYouHasNoAloneLine() {
        Roster(320, 1f, people = users.take(1)).use { roster ->
            roster.advance()
            assertFalse("Nobody else is here yet." in roster.labels())
            assertTrue(SELF in roster.labels())
        }
    }

    @Test
    fun tappingPeopleRevealsOneActionStripAndFilelessPeersHaveWorkingActions() {
        for (scale in listOf(1f, 2f)) {
            Roster(320, scale).use { roster ->
                roster.advance()
                roster.assertNoModeration()
                roster.tap(PEER)
                roster.assertOneModerationStrip()
                roster.save("selected").assertAllTextFits()
                roster.tap("Mute")
                assertEquals(listOf(PEER), roster.muteCalls)
                roster.assertOneModerationStrip(muted = true)
                roster.tap(FILELESS)
                roster.assertOneModerationStrip()
                roster.tap("Mute")
                assertEquals(listOf(PEER, FILELESS), roster.muteCalls)
                roster.tap("Mark ready")
                assertEquals(listOf(FILELESS), roster.readyCalls)
                roster.tap(FILELESS)
                roster.assertNoModeration()
                roster.tap(SELF)
                roster.assertNoModeration()
            }
        }
    }

    @Test
    fun shortRoomPanelsScrollToTheLastPeer() {
        for ((width, height) in listOf(320 to 200, 420 to 260)) {
            for (scale in listOf(1f, 2f)) {
                Roster(width, scale, height = height).use { roster ->
                    roster.save("short").assertAllTextFits()
                    roster.scrollToBottom()
                    roster.assertVisible(FILELESS)
                    roster.tap(FILELESS)
                    roster.scrollToBottom()
                    roster.assertOneModerationStrip()
                    roster.tap("Mark ready")
                    assertEquals(listOf(FILELESS), roster.readyCalls)
                }
            }
        }
    }

    private class Roster(val width: Int, val scale: Float, val height: Int = if (scale == 1f) 700 else 1200, people: List<User> = users) : AutoCloseable {
        val muteCalls = mutableListOf<String>()
        val readyCalls = mutableListOf<String>()
        private val muted = mutableStateSetOf<String>()
        private var frame = 0L
        private val scene: ImageComposeScene

        init {
            DesignHarness.initDatastore()
            scene = ImageComposeScene(width = width * 2, height = height * 2, density = Density(2f, scale)) {
                DesignHarness.Frame(TRINITY, overVideo = true) {
                    UserRosterPanel(
                        users = people, me = SELF, myFile = people.first().file, mutedUsers = muted,
                        onToggleMute = { username ->
                            muteCalls += username
                            if (!muted.remove(username)) muted.add(username)
                        },
                        onSetReady = { readyCalls += it.name },
                    )
                }
            }
        }

        fun advance() {
            repeat(30) { scene.render(frame++ * 16_000_000L) }
        }

        private fun nodes(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::nodes)
        private fun allNodes(): List<SemanticsNode> = scene.semanticsOwners.flatMap { nodes(it.unmergedRootSemanticsNode) }

        private fun textLayouts(): List<TextLayoutResult> = buildList {
            allNodes().forEach { node -> val _ = node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(this) }
        }

        fun labels(): List<String> = textLayouts().map { it.layoutInput.text.text }

        fun userNode(username: String): SemanticsNode = assertNotNull(allNodes().firstOrNull {
            it.config.getOrNull(SemanticsProperties.StateDescription)?.startsWith("$username,") == true
        }, "No spoken readiness row for $username")

        private fun textNode(label: String): SemanticsNode = assertNotNull(allNodes().firstOrNull {
                it.config.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == label } == true
            }, "No text: $label")

        fun assertVisible(label: String) {
            assertVisible(textNode(label), label)
        }

        private fun assertVisible(node: SemanticsNode, label: String) {
            val bounds = node.boundsInRoot
            assertTrue(bounds.height > 0 && bounds.top >= 0 && bounds.bottom <= height * 2, "$label is outside the visible panel: $bounds")
        }

        /** The bounds of the [index]-th text that reads [label]. */
        fun bounds(label: String, index: Int = 0): androidx.compose.ui.geometry.Rect =
            allNodes().filter { node -> node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true }
                .getOrNull(index)?.boundsInRoot ?: error("No text $label at $index in ${labels()}")

        /** The bounds of the file line, found by its spoken full name. */
        fun fileLine(filename: String): androidx.compose.ui.geometry.Rect = assertNotNull(allNodes().firstOrNull {
            it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(filename) == true
        }, "No file line for $filename").boundsInRoot

        /** How many lines the file line of [filename] takes. */
        fun lineCount(filename: String): Int {
            val node = assertNotNull(allNodes().firstOrNull { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(filename) == true })
            val layouts = buildList { val _ = node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(this) }
            return layouts.single().lineCount
        }

        fun scrollToBottom() {
            val scroll = assertNotNull(allNodes().firstOrNull {
                it.config.getOrNull(SemanticsActions.ScrollBy) != null
            }, "The roster must provide scrolling in a short panel")
            val action = assertNotNull(scroll.config.getOrNull(SemanticsActions.ScrollBy)?.action)
            assertTrue(action(0f, 10_000f))
            advance()
        }

        fun tap(label: String) {
            assertVisible(label)
            tapNode(textNode(label))
        }

        private fun tapNode(node: SemanticsNode) {
            val bounds = node.boundsInRoot
            scene.sendPointerEvent(PointerEventType.Press, bounds.center)
            scene.sendPointerEvent(PointerEventType.Release, bounds.center)
            // A real pointer does not stay parked on the control it just pressed. Left hovering,
            // a glyph button opens its desktop tooltip after 600 ms and adds its name to the tree.
            scene.sendPointerEvent(PointerEventType.Exit, bounds.center)
            advance()
        }

        fun assertNoModeration() {
            assertFalse(labels().any { it == "Mute" || it == "Unmute" }, "Moderation should require choosing a peer")
        }

        fun assertOneModerationStrip(muted: Boolean = false) {
            assertEquals(1, labels().count { it == "Mute" || it == "Unmute" }, "Exactly one person can have actions open")
            assertEquals(1, labels().count { it == if (muted) "Unmute" else "Mute" })
        }

        fun save(name: String): DesignHarness.Result {
            advance()
            val image = scene.render(frame++ * 16_000_000L)
            val file = File(DesignHarness.outDir, "user-roster-$name-${width}x${height}dp-fs$scale.png")
            file.writeBytes(image.encodeToData(EncodedImageFormat.PNG)!!.bytes)
            println("GOLDEN ${file.absolutePath}")
            return DesignHarness.Result(file, height, textLayouts())
        }

        override fun close() = scene.close()
    }

    private companion object {
        const val SELF = "Alexandra_Morgan"
        const val PEER = "Christopher_Lee"
        const val FILELESS = "WaitingForAFile"
        const val MY_FILE = "[Anime Time] Dandandan S01 - Episode 03.mkv"
        const val PEER_FILE = "[Release Group][1080p] Dandandan - Season 01 - A Very Long Episode Title - Episode 03.mkv"
        val users = listOf(
            User(name = SELF, readiness = true, file = MediaFile(fileName = MY_FILE, fileDuration = 1475.0, fileSize = "650000000"), isController = true, position = 95.0),
            User(name = PEER, readiness = false, file = MediaFile(fileName = PEER_FILE, fileDuration = 1475.0, fileSize = "1700000000"), isController = false, position = 88.0),
            User(name = FILELESS, readiness = false, file = null, isController = false),
        )
    }
}
