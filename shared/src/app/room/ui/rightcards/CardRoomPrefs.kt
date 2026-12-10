package app.room.ui.rightcards

import androidx.compose.foundation.rememberScrollState
import app.room.rememberRoomScroll
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import app.i18n.strings
import app.theme.ListMetrics
import app.theme.LocalListMetrics
import app.theme.LocalType
import app.theme.Radius
import app.LocalRoomViewmodel
import app.preferences.settings.LocalSettingsDensity
import app.preferences.settings.LocalInlineEditor
import app.preferences.settings.InlineEditorHost
import app.preferences.settings.InlineEditorPage
import app.preferences.settings.SettingCategory
import app.preferences.settings.SettingsCategoryBody
import app.preferences.settings.SettingsCategoryList
import app.preferences.settings.SettingsDensity
import app.preferences.settings.roomSettings
import app.uicomponents.controls.BackGlyph
import app.uicomponents.controls.GlyphButton
import app.uicomponents.controls.ProgressBar
import app.uicomponents.frames.PanelFrame

object CardRoomPrefs {

    /**
     * The settings panel of the room (the group of people watching together). It shows the room
     * settings in the same category list as the global settings screen, inside a panel frame. The
     * panel shares the screen with the video, so its rows use the compact sizes and text
     * ([ListMetrics.Compact], [app.theme.TypeRoles.compact]). The panel's title keeps the regular sizes.
     */
    @Composable
    fun InRoomSettingsCard(shape: Shape = Radius.panelShape) {
        val viewmodel = LocalRoomViewmodel.current
        var categories: List<SettingCategory>? by remember { mutableStateOf(null) }
        val ui = viewmodel.uiState
        // The category and the page keys live in the room state, so a rejoined room reopens them.
        val openKey by ui.settingsCategory.collectAsState()
        val open = categories?.firstOrNull { it.key == openKey }
        // Nested pages (chat colors, then one color) stack inline here, so the chat stays in view.
        val pages = remember { mutableStateListOf<InlineEditorPage>() }
        // The stored pages reopen one by one, as each row that opens the next page appears.
        val host = remember { InlineEditorHost(pending = ui.settingsPages.value) { page -> pages.add(page) } }
        LaunchedEffect(host) {
            snapshotFlow { pages.map { it.key } }.collect { if (!host.restoring) ui.settingsPages.value = it }
        }
        // A panel closed in the room opens on the category list next time, as before.
        DisposableEffect(ui) {
            onDispose {
                if (!ui.tabCardRoomPreferences.value) {
                    ui.settingsCategory.value = null
                    ui.settingsPages.value = emptyList()
                }
            }
        }

        LaunchedEffect(Unit) {
            categories = roomSettings(viewmodel.player.configurableSettings(), viewmodel.player.supportsAudioVisualization)
        }

        val type = LocalType.current
        val compactType = remember(type) { type.compact() }
        val title = pages.lastOrNull()?.title ?: open?.title?.invoke(strings) ?: strings.roomCardTitleInRoomPrefs
        // Each category and page keeps its own scroll depth. The list that is still loading gets a
        // throwaway state, so its empty body never clamps a stored depth.
        val scroll = if (categories == null) rememberScrollState() else rememberRoomScroll(
            listOf("settings", openKey.orEmpty()).plus(pages.map { it.key }).joinToString("/")
        )
        PanelFrame(
            title = title,
            modifier = Modifier.fillMaxSize(),
            shape = shape,
            scrollable = pages.lastOrNull()?.scrollable != false,
            scroll = scroll,
            onClose = pageClose { viewmodel.uiState.toggleRoomPreferences(false) },
            actions = {
                if (open != null || pages.isNotEmpty()) {
                    GlyphButton(BackGlyph, name = strings.actionBack) {
                        host.dropPending()
                        if (pages.isNotEmpty()) pages.removeAt(pages.lastIndex) else ui.settingsCategory.value = null
                    }
                }
            },
        ) {
            val list = categories
            if (list == null) {
                ProgressBar(progress = null)
            } else {
                CompositionLocalProvider(
                    LocalSettingsDensity provides SettingsDensity(showRowIcons = false),
                    LocalInlineEditor provides host,
                    LocalType provides compactType,
                    LocalListMetrics provides ListMetrics.Compact,
                ) {
                    val page = pages.lastOrNull()
                    val current = open
                    when {
                        page != null -> InRoomNestedPage(page.content)
                        current == null -> SettingsCategoryList(list, columns = 2) { host.dropPending(); ui.settingsCategory.value = it.key }
                        else -> SettingsCategoryBody(current)
                    }
                }
            }
        }
    }
}

/**
 * Shows one nested page in the body slot of the panel. A list page uses the scroll of the panel.
 * A fitted editor turns that scroll off, so its child gets the real available height. Pages never
 * nest scrolls.
 */
@Composable
internal fun InRoomNestedPage(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth()) { content() }
}
