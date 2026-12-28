package app.room.ui.rightcards

import app.room.rememberRoomList
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.NoteAdd
import androidx.compose.material.icons.filled.AddLink
import androidx.compose.material.icons.filled.ClearAll
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.lifecycle.viewModelScope
import app.LocalRoomViewmodel
import app.i18n.Localization
import app.i18n.strings
import app.preferences.Preferences
import app.preferences.settings.AskModal
import app.preferences.watchPref
import app.room.sharedplaylist.MediaAccessRegistry
import app.room.sharedplaylist.mediaFoldersSupported
import app.theme.Motion
import app.theme.Radius
import app.theme.Space
import app.theme.Type
import app.theme.palette
import app.uicomponents.PopupMediaDirs.MediaDirsPopup
import app.uicomponents.controls.AccentAction
import app.uicomponents.controls.AddGlyph
import app.uicomponents.controls.Feedback
import app.uicomponents.controls.Field
import app.uicomponents.controls.GlyphButton
import app.uicomponents.controls.Icon
import app.uicomponents.controls.ListRow
import app.uicomponents.controls.MoreGlyph
import app.uicomponents.controls.PlayGlyph
import app.uicomponents.controls.RowGap
import app.uicomponents.controls.RowLabel
import app.uicomponents.controls.Rule
import app.uicomponents.controls.SecondaryAction
import app.uicomponents.controls.Text
import app.uicomponents.frames.Modal
import app.uicomponents.frames.ModalSize
import app.uicomponents.frames.PanelFrame
import app.uicomponents.frames.ScrollbarHost
import app.utils.getText
import app.utils.ioDispatcher
import app.utils.platformCallback
import app.utils.playlistExs
import app.utils.rememberFileSaver
import app.utils.mediaFileKitType
import io.github.vinceglb.filekit.dialogs.FileKitMode
import io.github.vinceglb.filekit.dialogs.FileKitType
import io.github.vinceglb.filekit.dialogs.compose.rememberDirectoryPickerLauncher
import io.github.vinceglb.filekit.dialogs.compose.rememberFilePickerLauncher
import kotlin.time.Clock
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import syncplaymobile.shared.generated.resources.cancel
import syncplaymobile.shared.generated.resources.delete
import syncplaymobile.shared.generated.resources.done
import syncplaymobile.shared.generated.resources.play
import androidx.compose.material.icons.filled.Undo
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState

/** The header key whose strip is open. */
private enum class PlaylistGroup { Add, Shuffle, More }

object CardSharedPlaylist {

    /**
     * The shared playlist panel. The shared playlist is the file list that everyone in a room
     * follows, and a room is the group of people watching together. Each row is one entry, and a
     * play mark shows on the current entry. The header has three keys with a strip each (add,
     * shuffle, more), and an undo key when there is something to undo.
     *
     * A tap on a strip key opens its options as rows in a strip under the header. A second tap or
     * a choice closes the strip. The pickers start straight from the strip. The panel stays
     * composed, so their results always arrive. A long press lifts a row to move it, and the room
     * gets one move when the row is dropped.
     */
    @Composable
    fun SharedPlaylistCard(shape: Shape = Radius.panelShape) {
        val viewmodel = LocalRoomViewmodel.current
        // The scope of the room. Work on the list goes on when the panel closes (#287).
        val scope = viewmodel.viewModelScope
        val playlist = viewmodel.playlistManager
        val p = palette

        val mediaFilePicker = rememberFilePickerLauncher(type = mediaFileKitType, mode = FileKitMode.Multiple()) { files ->
            if (files.isNullOrEmpty()) return@rememberFilePickerLauncher
            scope.launch(ioDispatcher) { playlist.addFiles(files) }
        }
        val mediaDirectoryPicker = rememberDirectoryPickerLauncher { directory ->
            directory ?: return@rememberDirectoryPickerLauncher
            scope.launch(ioDispatcher) { playlist.addFolderToPlaylist(directory) }
        }
        var shouldShuffle by remember { mutableStateOf(false) }
        val playlistLoadPicker = rememberFilePickerLauncher(type = FileKitType.File(extensions = playlistExs)) { file ->
            if (file != null) playlist.loadPlaylistLocally(file, alsoShuffle = shouldShuffle)
            shouldShuffle = false
        }
        val playlistSaver = rememberFileSaver { file ->
            file ?: return@rememberFileSaver
            playlist.savePlaylistLocally(file)
        }

        val mediaDirsOpen = remember { mutableStateOf(false) }
        var urlsOpen by remember { mutableStateOf(false) }
        var group by remember { mutableStateOf<PlaylistGroup?>(null) }
        // Clearing empties the list for the whole room, so the panel asks first.
        val askClear = remember { mutableStateOf(false) }
        // The entry whose menu is open, with its position.
        var itemActions by remember { mutableStateOf<Pair<Int, String>?>(null) }

        val items = viewmodel.session.sharedPlaylist
        val current by remember { viewmodel.session.spIndex }

        // The entries this device cannot find, checked again when the list, the media folders or
        // the known files change. Links are never marked.
        val entries = items.toList()
        val folders by Preferences.MEDIA_DIRECTORIES.watchPref()
        val filesVersion by playlist.localFilesVersion.collectAsState()
        val missing by produceState(emptySet<String>(), entries, folders, filesVersion) {
            value = withContext(ioDispatcher) { MediaAccessRegistry.missingFiles(entries) }
        }

        fun toggle(g: PlaylistGroup) { group = if (group == g) null else g }

        PanelFrame(
            title = strings.roomSharedPlaylist,
            modifier = Modifier.fillMaxSize(),
            shape = shape,
            scrollable = false,
            onClose = pageClose { viewmodel.uiState.toggleSharedPlaylist(false) },
            actions = {
                HeaderKey(AddGlyph, strings.roomSharedPlaylistAdd, group == PlaylistGroup.Add) { toggle(PlaylistGroup.Add) }
                HeaderKey(Icons.Filled.Shuffle, strings.roomSharedPlaylistButtonShuffle, group == PlaylistGroup.Shuffle) { toggle(PlaylistGroup.Shuffle) }
                // The undo key shows only when there is something to undo. A shuffle, a clear or
                // a wrong delete takes one tap and reaches everyone.
                val canUndo by playlist.canUndo.collectAsState()
                if (canUndo) {
                    HeaderKey(
                        icon = Icons.Filled.Undo,
                        name = strings.roomSharedPlaylistUndo,
                        open = false,
                    ) { playlist.undoLastPlaylistChange() }
                }
                HeaderKey(MoreGlyph, strings.roomSharedPlaylistMore, group == PlaylistGroup.More) { toggle(PlaylistGroup.More) }
            },
        ) {
            // The strip extends the header with option rows, on a faint tint of the accent color.
            AnimatedVisibility(group != null, enter = expandVertically(Motion.move()) + fadeIn(Motion.quick()), exit = shrinkVertically(Motion.move()) + fadeOut(Motion.quick())) {
                Column(Modifier.fillMaxWidth().background(p.accent.copy(alpha = 0.06f))) {
                    Column(Modifier.fillMaxWidth().padding(vertical = Space.gapTight)) {
                        when (group) {
                            PlaylistGroup.Add -> {
                                Chip(Icons.AutoMirrored.Filled.NoteAdd, strings.roomSharedPlaylistButtonAddFile) { group = null; mediaFilePicker.launch() }
                                Chip(Icons.Filled.CreateNewFolder, strings.roomSharedPlaylistButtonAddFolder) { group = null; mediaDirectoryPicker.launch() }
                                Chip(Icons.Filled.AddLink, strings.roomSharedPlaylistButtonAddUrl) { group = null; urlsOpen = true }
                            }
                            PlaylistGroup.Shuffle -> {
                                Chip(Icons.Filled.Shuffle, strings.roomSharedPlaylistButtonShuffle) { group = null; scope.launch(ioDispatcher) { playlist.shuffle(false) } }
                                Chip(Icons.Filled.Shuffle, strings.roomSharedPlaylistButtonShuffleRest) { group = null; scope.launch(ioDispatcher) { playlist.shuffle(true) } }
                            }
                            PlaylistGroup.More -> {
                                Chip(Icons.Filled.Download, strings.roomSharedPlaylistButtonPlaylistImport) { group = null; playlistLoadPicker.launch() }
                                Chip(Icons.Filled.Download, strings.roomSharedPlaylistButtonPlaylistImportNShuffle) {
                                    // The picker callback reads the flag, so set it first.
                                    group = null
                                    shouldShuffle = true
                                    playlistLoadPicker.launch()
                                }
                                Chip(Icons.Filled.Save, strings.roomSharedPlaylistButtonPlaylistExport) {
                                    group = null
                                    if (items.isEmpty()) {
                                        viewmodel.dispatchWarning { Localization.strings.roomSharedPlaylistPlaylistIsEmpty }
                                    } else {
                                        playlistSaver.launch(suggestedName = "SharedPlaylist_${Clock.System.now()}", extension = "txt")
                                    }
                                }
                                if (mediaFoldersSupported) {
                                    Chip(Icons.Filled.Folder, strings.roomSharedPlaylistButtonSetMediaDirectories) { group = null; mediaDirsOpen.value = true }
                                }
                                Chip(Icons.Filled.ClearAll, strings.roomSharedPlaylistClearPlaylist) { group = null; askClear.value = true }
                            }
                            null -> Unit
                        }
                    }
                    Rule()
                }
            }
            if (items.isEmpty()) {
                Text(
                    text = strings.roomSharedPlaylistEmpty,
                    style = Type.note,
                    color = p.inkDim,
                    modifier = Modifier.padding(horizontal = Space.gutter, vertical = Space.gap),
                )
            }
            val listState = rememberRoomList("sharedPlaylist")
            val dragScope = rememberCoroutineScope()
            val drag = remember(listState) { PlaylistDragState(listState, dragScope) }
            val lifted = drag.rows
            // While a row is lifted, the panel draws its own copy of the list, in the dragged order.
            val rows = lifted ?: items.mapIndexed { index, entry -> index to entry }
            ScrollbarHost(listState, Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().pointerInput(drag) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = { at -> if (drag.start(at, items.toList())) Feedback.tick() },
                            onDrag = { change, amount ->
                                change.consume()
                                drag.drag(amount.y)
                            },
                            onDragEnd = { drag.end(items.toList())?.let { (from, to) -> playlist.moveItem(from, to) } },
                            onDragCancel = { drag.end(emptyList()) },
                        )
                    },
                ) {
                    // A playlist may hold the same filename twice, so the position is part of the key.
                    itemsIndexed(rows, key = { _, (source, entry) -> "$source:$entry" }) { index, (source, entry) ->
                        val held = lifted != null && index == drag.draggedAt
                        ListRow(
                            onClick = { itemActions = source to entry },
                            selected = source == current,
                            modifier = when {
                                held -> Modifier.zIndex(1f).graphicsLayer { translationY = drag.draggedOffset }
                                    .background(p.panel).background(p.accent.copy(alpha = 0.10f))
                                lifted != null -> Modifier.animateItem()
                                else -> Modifier
                            },
                        ) {
                            PlaylistEntry(entry, playing = source == current, missing = entry in missing)
                        }
                    }
                }
            }
        }

        // Someone can change the list while the menu is open. It closes then, because its actions
        // go to the whole room and would hit whatever is in that place now (#286).
        val target = itemActions?.let { (at, entry) -> at.takeIf { items.getOrNull(it) == entry } }
        if (itemActions != null && target == null) SideEffect { itemActions = null }
        Modal(open = target != null, onDismiss = { itemActions = null }, title = target?.let { items.getOrNull(it) }, size = ModalSize.Ask, inset = false) {
            if (target != null) {
                ActionRow(PlayGlyph, strings.play) { itemActions = null; playlist.sendPlaylistSelection(target) }
                // Each move is one step, and the modal stays on the moved entry, so a remote user
                // can keep moving it.
                if (target > 0) {
                    ActionRow(Icons.Filled.KeyboardArrowUp, strings.roomSharedPlaylistMoveUp) { itemActions = target - 1 to items[target]; playlist.moveItem(target, target - 1) }
                }
                if (target < items.lastIndex) {
                    ActionRow(Icons.Filled.KeyboardArrowDown, strings.roomSharedPlaylistMoveDown) { itemActions = target + 1 to items[target]; playlist.moveItem(target, target + 1) }
                }
                ActionRow(Icons.Filled.Delete, strings.delete) { itemActions = null; playlist.deleteItemFromPlaylist(target) }
            }
        }

        MediaDirsPopup(mediaDirsOpen)
        AskModal(
            open = askClear,
            title = strings.roomSharedPlaylistClearPlaylist,
            text = strings.roomSharedPlaylistClearQuestion,
            destructive = true,
            onYes = { askClear.value = false; playlist.clearPlaylist() },
            onNo = { askClear.value = false },
        )
        AddUrlsModal(open = urlsOpen, onDismiss = { urlsOpen = false })
    }

    /** A header key. It uses the accent color while its strip is open. */
    /** The inside of one playlist row: the play mark, the name, and a mark when this device lacks the file. */
    @Composable
    internal fun RowScope.PlaylistEntry(entry: String, playing: Boolean, missing: Boolean) {
        val p = palette
        if (playing) {
            Icon(PlayGlyph, contentDescription = null, tint = p.ok, modifier = Modifier.size(Space.glyph))
        } else {
            Spacer(Modifier.size(Space.glyph))
        }
        RowGap()
        MiddleCutText(entry, Type.note, if (missing) p.inkDim else p.ink, Modifier.weight(1f))
        if (missing) {
            RowGap()
            Icon(Icons.Filled.SearchOff, contentDescription = strings.roomSharedPlaylistMissing, tint = p.warn, modifier = Modifier.size(Space.glyph))
        }
    }

    /** One line of [text], cut in the middle when it is too long, so an episode number and extension stay. */
    @Composable
    private fun MiddleCutText(text: String, style: TextStyle, color: Color, modifier: Modifier) {
        val measurer = rememberTextMeasurer()
        BoxWithConstraints(modifier) {
            val width = constraints.maxWidth
            val shown = remember(text, width, style, measurer) {
                abbreviateRosterFileName(text) { candidate ->
                    measurer.measure(candidate, style, softWrap = false, maxLines = 1).size.width <= width
                }
            }
            Text(shown, style = style, color = color, maxLines = 1, softWrap = false, modifier = Modifier.semantics { contentDescription = text })
        }
    }

    @Composable
    private fun HeaderKey(icon: ImageVector, name: String, open: Boolean, onClick: () -> Unit) {
        GlyphButton(icon, name = name, target = Space.row, tint = if (open) palette.accent else palette.ink, onClick = onClick)
    }

    /** One option in the strip: a 36dp list row with a glyph and a label. */
    @Composable
    private fun Chip(icon: ImageVector, label: String, onClick: () -> Unit) {
        val p = palette
        ListRow(onClick = onClick, minHeight = Space.rowCompact) {
            Icon(icon, contentDescription = null, tint = p.inkDim, modifier = Modifier.size(Space.glyph))
            RowGap()
            Text(label, style = Type.value, color = p.ink, maxLines = 1)
        }
    }

    @Composable
    private fun ActionRow(icon: ImageVector, label: String, onClick: () -> Unit) {
        ListRow(onClick = onClick) {
            Icon(icon, contentDescription = null, tint = palette.inkDim, modifier = Modifier.size(Space.glyph))
            RowGap()
            RowLabel(label)
        }
    }

    /** The modal that adds URLs to the playlist, one per line, with a paste button. */
    @Composable
    private fun AddUrlsModal(open: Boolean, onDismiss: () -> Unit) {
        if (!open) return
        val playlist = LocalRoomViewmodel.current.playlistManager
        val clipboard = LocalClipboard.current
        val scope = rememberCoroutineScope()
        var urls by remember { mutableStateOf("") }

        Modal(
            open = true,
            onDismiss = onDismiss,
            title = strings.roomSharedPlaylistAddUrl,
            size = ModalSize.Ask,
            actions = {
                SecondaryAction(strings.cancel, onClick = onDismiss)
                AccentAction(strings.done, onClick = {
                    onDismiss()
                    playlist.addURLs(urls.split("\n"))
                }, enabled = urls.isNotBlank())
            },
        ) {
            Text(strings.roomSharedPlaylistAddUrlSubtext, style = Type.note, color = palette.inkDim)
            Row(Modifier.fillMaxWidth().padding(top = Space.gap), verticalAlignment = Alignment.CenterVertically) {
                Field(
                    value = urls,
                    onValueChange = { urls = it },
                    modifier = Modifier.weight(1f),
                    placeholder = strings.roomSharedPlaylistUrls,
                    keyboardType = KeyboardType.Uri,
                    singleLine = false,
                    name = strings.roomSharedPlaylistUrls,
                )
                GlyphButton(Icons.Filled.ContentPaste, name = strings.roomLinkPaste) {
                    scope.launch { (platformCallback.clipboardText() ?: clipboard.getClipEntry()?.getText())?.let { urls = it } }
                }
            }
        }
    }
}
