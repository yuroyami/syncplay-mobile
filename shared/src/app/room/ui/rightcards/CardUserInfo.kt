package app.room.ui.rightcards

import app.room.rememberRoomScroll
import app.voice.MemberVoice
import app.voice.ui.RosterVoice
import app.voice.ui.VoiceMark
import app.voice.ui.VoiceMemberActions
import app.voice.ui.linkName
import app.voice.ui.rememberRosterVoice
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.LocalRoomUiState
import app.LocalRoomViewmodel
import app.i18n.strings
import app.player.models.MediaFile
import app.protocol.WireMessage
import app.protocol.models.User
import app.theme.AutoSize
import app.theme.Radius
import app.theme.Space
import app.theme.Type
import app.theme.palette
import app.uicomponents.controls.Icon
import app.uicomponents.controls.ListRow
import app.uicomponents.controls.RowGap
import app.uicomponents.controls.Rule
import app.uicomponents.controls.SecondaryAction
import app.uicomponents.controls.FontSizeRange
import app.uicomponents.controls.Text
import app.uicomponents.frames.PanelFrame
import app.uicomponents.frames.ScrollbarHost
import app.utils.timestampFromMillis
import kotlin.math.roundToLong

object CardUserInfo {
    @Composable
    fun UserInfoCard(shape: Shape = Radius.panelShape) {
        val vm = LocalRoomViewmodel.current
        val ui = LocalRoomUiState.current
        val users by vm.session.userList.collectAsState()
        val myFile by vm.playerManager.media.collectAsState()
        val me = vm.session.currentUsername
        // Only when the server lets controllers set the readiness of other users, and the local
        // user is a controller.
        val canSetReady = vm.session.roomFeatures.setOthersReadiness && users.any { it.name == me && it.isController }
        UserRosterPanel(
            users = users,
            me = me,
            myFile = myFile,
            mutedUsers = ui.mutedUsers,
            onToggleMute = ui::toggleMute,
            onSetReady = if (canSetReady) { user ->
                vm.networkManager.sendAsync(WireMessage.readiness(!user.readiness, manuallyInitiated = true, username = user.name))
            } else null,
            voice = rememberRosterVoice(),
            shape = shape,
            onClose = pageClose { ui.toggleUserInfo(false) },
        )
    }
}

/**
 * The roster panel: the list of users in the room. A room is the group of people watching
 * together. Each row shows the name, the duration and the size of the file on one line, and the
 * file name on a second line. A tap on another person shows the actions for that person.
 */
@Composable
internal fun UserRosterPanel(
    users: List<User>,
    me: String,
    myFile: MediaFile?,
    mutedUsers: Set<String> = emptySet(),
    onToggleMute: (String) -> Unit = {},
    onSetReady: ((User) -> Unit)? = null,
    voice: RosterVoice? = null,
    shape: Shape = Radius.panelShape,
    onClose: (() -> Unit)? = null,
) {
    var selectedUser by remember { mutableStateOf<String?>(null) }
    PanelFrame(
        title = strings.roomCardTitleUserInfo,
        modifier = Modifier.fillMaxSize(),
        shape = shape,
        scrollable = false,
        onClose = onClose,
    ) {
        val scroll = rememberRoomScroll("userInfo")
        ScrollbarHost(scroll, Modifier.weight(1f).fillMaxWidth()) {
            // The list itself takes focus, so a remote can enter the panel and scroll it even when
            // no row has an action (a room with only the user).
            Column(Modifier.fillMaxSize().focusable().verticalScroll(scroll)) {
                users.forEach { user ->
                    key(user.name) {
                        val isSelf = user.name == me
                        val selected = selectedUser == user.name
                        RosterUserRow(
                            user = user, isSelf = isSelf, expanded = selected, voice = voice?.members?.get(user.name),
                            onClick = if (!isSelf) ({ selectedUser = if (selected) null else user.name }) else null,
                        )
                        if (selected && !isSelf) {
                            FlowRow(
                                modifier = Modifier.fillMaxWidth().padding(start = Space.gutter, end = Space.gutter, bottom = Space.gapTight),
                                horizontalArrangement = Arrangement.spacedBy(Space.gapTight),
                            ) {
                                SecondaryAction(if (user.name in mutedUsers) strings.roomUserUnmute else strings.roomUserMute, { onToggleMute(user.name) })
                                if (onSetReady != null) {
                                    SecondaryAction(if (user.readiness) strings.roomUserSetNotReady else strings.roomUserSetReady, { onSetReady(user) })
                                }
                            }
                            val member = voice?.members?.get(user.name)
                            if (member != null) VoiceMemberActions(user.name, member, voice)
                        }
                        Rule(Modifier.padding(horizontal = Space.gutter))
                    }
                }
            }
        }
    }
}

@Composable
private fun RosterUserRow(user: User, isSelf: Boolean, expanded: Boolean, voice: MemberVoice? = null, onClick: (() -> Unit)?) {
    val p = palette
    // Small text, so a short panel shows more people. The name uses the value size, and the
    // details use the group size, which is the smallest text in the room.
    val nameStyle = Type.label.copy(fontSize = Type.value.fontSize, lineHeight = Type.value.lineHeight)
    val floor = Type.group.fontSize
    val metadataStyle = Type.value.copy(fontSize = floor, lineHeight = Type.group.lineHeight)
    val file = user.file
    val duration = rosterDuration(file)
    val size = file?.let { rosterFileSize(it.fileSize) }.orEmpty()
    val ready = (if (user.readiness) strings.roomUserReadyLabel else strings.roomUserNotReadyLabel)(user.name)
    val controller = if (user.isController) strings.roomUserController else ""
    val filename = file?.fileName ?: strings.roomFileNone
    val expansion = if (onClick != null) if (expanded) strings.roomUserDetailsShown else strings.roomUserDetailsHidden else ""
    val voiceState = voice?.let { linkName(strings, it.link) }.orEmpty()
    val state = listOf(ready, controller, voiceState, expansion).filter { it.isNotEmpty() }.joinToString(", ")
    val durationName = strings.roomRosterDuration(duration)
    val sizeName = strings.roomRosterSize(size)
    ListRow(
        modifier = Modifier.background(if (isSelf) p.ink.copy(alpha = 0.045f) else Color.Transparent)
            .semantics(mergeDescendants = true) { stateDescription = state },
        onClick = onClick,
        selected = user.isController.takeIf { it },
        minHeight = Space.touchMin,
    ) {
        Column(Modifier.fillMaxWidth().padding(vertical = Space.gapTight), verticalArrangement = Arrangement.spacedBy(Space.gapTight)) {
            // The name, the duration and the size each get a third of the line, and shrink to fit it.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    ReadinessDot(user.readiness)
                    RowGap(Space.gapTight + 2.dp)
                    Text(
                        user.name, style = nameStyle, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        autoSize = FontSizeRange(nameStyle.fontSize, LINE_FLOOR), modifier = Modifier.weight(1f, fill = false),
                    )
                    if (user.isController) {
                        RowGap(Space.gapTight)
                        Icon(Icons.Filled.Star, contentDescription = controller, tint = p.accent, modifier = Modifier.size(12.dp))
                    }
                    if (voice != null) {
                        RowGap(Space.gapTight)
                        VoiceMark(voice)
                    }
                }
                RowGap(Space.gapTight)
                Text(
                    duration, style = metadataStyle, color = p.inkDim, textAlign = TextAlign.Center, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, autoSize = FontSizeRange(floor, LINE_FLOOR),
                    modifier = Modifier.weight(1f).then(if (duration.isEmpty()) Modifier else Modifier.semantics { contentDescription = durationName }),
                )
                RowGap(Space.gapTight)
                Text(
                    size, style = metadataStyle, color = p.inkDim, textAlign = TextAlign.End, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, autoSize = FontSizeRange(floor, LINE_FLOOR),
                    modifier = Modifier.weight(1f).then(if (size.isEmpty()) Modifier else Modifier.semantics { contentDescription = sizeName }),
                )
            }
            RosterFileLine(filename, Modifier.fillMaxWidth().padding(start = 15.dp))
        }
    }
}

@Composable
private fun ReadinessDot(ready: Boolean) {
    val color = if (ready) palette.ok else palette.bad
    Box(Modifier.size(7.dp).border(Space.hair, color, CircleShape)
        .background(if (ready) color else color.copy(alpha = 0.2f), CircleShape))
}

/** The file name on one line. A long name shrinks until it fits whole, and never loses a part. */
@Composable
private fun RosterFileLine(filename: String, modifier: Modifier) {
    Text(
        filename, style = Type.note, color = palette.inkDim, maxLines = 1, softWrap = false,
        autoSize = FontSizeRange(Type.note.fontSize, AutoSize.lowest),
        modifier = modifier.semantics { contentDescription = filename },
    )
}

/** The duration of a member's file for the roster. Without a file it is empty, and an unknown duration is a dash. */
internal fun rosterDuration(file: MediaFile?): String {
    if (file == null) return ""
    return file.fileDuration?.takeIf { it.isFinite() && it > 0.0 }?.let { timestampFromMillis((it * 1000).toLong()) } ?: "—"
}

/**
 * Formats a file size for the roster. An unknown or withheld size stays unknown, and a byte count
 * gets a short decimal unit, such as 1.5 GB.
 */
internal fun rosterFileSize(raw: String): String {
    val bytes = raw.toLongOrNull()?.takeIf { it > 0L } ?: return "—"
    val (divisor, suffix) = when {
        bytes >= 1_000_000_000_000L -> 1_000_000_000_000.0 to "TB"
        bytes >= 1_000_000_000L -> 1_000_000_000.0 to "GB"
        bytes >= 1_000_000L -> 1_000_000.0 to "MB"
        bytes >= 1_000L -> 1_000.0 to "KB"
        else -> return "$bytes B"
    }
    val tenths = (bytes / divisor * 10).roundToLong()
    val value = if (tenths % 10L == 0L) (tenths / 10).toString() else "${tenths / 10}.${tenths % 10}"
    return "$value $suffix"
}

/**
 * The smallest size of the first line of a roster row. A part draws at its normal size and
 * shrinks only when it would pass its third of the line, so a long name never loses its end.
 */
private val LINE_FLOOR = AutoSize.lowest
