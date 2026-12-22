package app.preferences.settings

import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.LocalGlobalViewmodel
import app.Screen
import app.i18n.strings
import app.uicomponents.LocalWidthClass
import app.uicomponents.WidthClass
import app.theme.Space
import app.uicomponents.controls.Field
import app.uicomponents.controls.SearchGlyph
import app.uicomponents.controls.VerticalRule
import app.uicomponents.frames.ScreenFrame
import app.uicomponents.frames.ScrollbarHost

/**
 * The settings destination. Compact and medium widths: the category list, then a category.
 * Expanded widths: the list on the left at 280dp beside the category, no navigation state.
 * A search over every resolved entry sits above the list.
 */
@Composable
fun SettingsScreenUI(categoryKey: String?) {
    val backstack = LocalGlobalViewmodel.current.backstack
    val categories = SETTINGS_GLOBAL
    val widthClass = LocalWidthClass.current
    val expanded = widthClass == WidthClass.Expanded
    val density = SettingsDensity(showRowIcons = widthClass != WidthClass.Compact)

    var open by remember { mutableStateOf(categories.firstOrNull { it.key == categoryKey }) }
    var highlight by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    val index = settingsIndex(categories)
    val hits = remember(query, index) { index.search(query) }
    // Each page keeps a scroll position of its own. The null key is the category list.
    val scrolls = remember { mutableMapOf<String?, ScrollState>() }
    val current = open ?: if (expanded) categories.first() else null
    val scroll = scrolls.getOrPut(current?.key) { ScrollState(0) }
    /* Read through derivedStateOf, so this scope recomposes only when the answer changes, not on
     * every pixel of scroll. Reading scroll.value straight into a parameter would recompose the
     * whole settings screen for the length of a fling. */
    val scrolled by remember(scroll) { derivedStateOf { scroll.value > 0 } }

    val title = if (!expanded && current != null) current.title(strings) else strings.settingsTitle

    CompositionLocalProvider(LocalSettingsDensity provides density) {
        ScreenFrame(
            title = title,
            onBack = {
                if (!expanded && open != null) { open = null; highlight = null }
                else {
                    // The page still takes taps while it fades out, so a second tap must not remove
                    // the page under it (#259).
                    val page = backstack.indexOfLast { it is Screen.Settings }
                    if (page > 0) backstack.removeAt(page)
                }
            },
            scrolled = scrolled,
        ) {
            if (expanded) {
                /* A TV remote moves between the panes by row, not by pixel. Right from any category
                 * enters the settings at their top, and Left comes back to the open category. */
                val paneFocus = remember { FocusRequester() }
                val categoryFocus = remember { FocusRequester() }
                val listScroll = rememberScrollState()
                /* Each scroll host takes the size, and the focus rules stay on the scrolling column
                 * inside it, so a remote moves between the panes as before. */
                Row(Modifier.fillMaxSize()) {
                    ScrollbarHost(listScroll, Modifier.width(280.dp).fillMaxHeight()) {
                        Column(
                            Modifier
                                .fillMaxSize()
                                .focusProperties { onExit = { if (requestedFocusDirection == FocusDirection.Right) paneFocus.requestFocus(FocusDirection.Down) } }
                                .focusGroup()
                                .verticalScroll(listScroll),
                        ) {
                            SearchField(query) { query = it }
                            if (query.isNotBlank()) {
                                SettingsSearchResults(hits) { hit -> open = hit.category; highlight = hit.entry.pref.key; query = "" }
                            } else {
                                SettingsCategoryList(categories, selectedKey = current?.key, selectedFocus = categoryFocus) { open = it; highlight = null }
                            }
                        }
                    }
                    VerticalRule()
                    ScrollbarHost(scroll, Modifier.weight(1f).fillMaxHeight()) {
                        Column(
                            Modifier
                                .fillMaxSize()
                                .focusRequester(paneFocus)
                                .focusProperties { onExit = { if (requestedFocusDirection == FocusDirection.Left) categoryFocus.requestFocus() } }
                                .focusGroup()
                                .verticalScroll(scroll),
                        ) {
                            Box(Modifier.widthIn(max = density.contentMaxWidth)) {
                                if (current != null) SettingsCategoryBody(current, highlightKey = highlight)
                            }
                        }
                    }
                }
            } else {
                ScrollbarHost(scroll, Modifier.fillMaxSize()) {
                    Column(Modifier.fillMaxSize().verticalScroll(scroll), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.fillMaxWidth().widthIn(max = density.contentMaxWidth)) {
                            if (current == null) {
                                Column {
                                    SearchField(query) { query = it }
                                    if (query.isNotBlank()) {
                                        SettingsSearchResults(hits) { hit -> open = hit.category; highlight = hit.entry.pref.key; query = "" }
                                    } else {
                                        SettingsCategoryList(categories) { open = it; highlight = null }
                                    }
                                }
                            } else {
                                SettingsCategoryBody(current, highlightKey = highlight)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchField(query: String, onQuery: (String) -> Unit) {
    Box(Modifier.fillMaxWidth().padding(horizontal = Space.gutter, vertical = Space.gapTight)) {
        Field(
            value = query,
            onValueChange = onQuery,
            placeholder = strings.settingsSearchHint,
            leading = SearchGlyph,
            name = strings.settingsSearchHint,
        )
    }
}
