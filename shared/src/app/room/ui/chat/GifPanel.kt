package app.room.ui.chat

import app.preferences.Preferences.GIF_PANEL_SOURCE
import app.preferences.Preferences.GIF_PANEL_TYPE
import app.preferences.set
import app.preferences.value
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.HeartBroken
import androidx.compose.material.icons.outlined.BrokenImage
import app.i18n.strings
import app.uicomponents.controls.CloseGlyph
import app.uicomponents.controls.GlyphButton
import app.uicomponents.controls.Icon
import app.uicomponents.controls.Text
import androidx.compose.runtime.Composable
import app.uicomponents.controls.shimmer
import app.uicomponents.controls.pressFeedback
import app.uicomponents.controls.controlStates
import app.uicomponents.controls.Segmented
import app.uicomponents.controls.Feedback
import app.uicomponents.controls.FontSizeRange
import app.theme.Motion
import androidx.compose.ui.zIndex
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.role
import androidx.compose.ui.unit.dp
import app.klipy.KlipyFavorites
import app.klipy.KlipyFavorites.isSameAs
import app.klipy.KlipyMedia
import app.klipy.KlipyMediaType
import app.klipy.KlipyPagedResult
import app.klipy.KlipyUtils
import app.theme.Radius
import app.theme.Space
import app.theme.Tier
import app.theme.Type
import app.theme.palette
import app.uicomponents.AnimatedImage
import app.uicomponents.isAnimatedImageReady
import app.uicomponents.controls.ListRow
import app.uicomponents.controls.ProgressBar
import app.uicomponents.controls.RowGap
import app.uicomponents.controls.RowLabel
import app.uicomponents.controls.Rule
import app.uicomponents.controls.SecondaryAction
import app.uicomponents.controls.SendGlyph
import app.uicomponents.frames.Modal
import app.uicomponents.frames.ModalSize
import app.uicomponents.frames.ScrollbarHost
import app.uicomponents.surface
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.vectorResource
import syncplaymobile.shared.generated.resources.Res
import syncplaymobile.shared.generated.resources.powered_by_klipy
import app.uicomponents.controls.touchTarget

/**
 * The source shown while the composer (the chat input row) is empty. Typed text becomes a search
 * of the chosen type.
 */
internal enum class GifSource { TRENDING, RECENTS, FAVORITES }

/** One page of results from Klipy: a search when [query] is not blank, else the [source] list. */
internal typealias GifPageFetcher = suspend (query: String, type: KlipyMediaType, source: GifSource, page: Int) -> KlipyPagedResult

private val klipyPages: GifPageFetcher = { query, type, source, page ->
    if (query.isNotBlank()) {
        KlipyUtils.search(query = query, type = type, page = page)
    } else when (source) {
        GifSource.TRENDING -> KlipyUtils.trending(type = type, page = page)
        GifSource.RECENTS -> KlipyUtils.recents(type = type, page = page)
        GifSource.FAVORITES -> error("Favorites never use the network")
    }
}

/** After this many pages in a row with nothing new, the panel stops asking for more. */
private const val MAX_EMPTY_PAGES = 3

/**
 * The type switch: a 14 x 30dp track with a knob that sits up for GIFs and down for stickers, and
 * the two words beside it. One tap switches it, so it needs no more width than the words.
 */
@Composable
private fun TypeSwitch(gifs: Boolean, modifier: Modifier = Modifier, onChange: (gifs: Boolean) -> Unit) {
    val p = palette
    val source = remember { MutableInteractionSource() }
    // The track grows with the text beside it, or two lines of large type clip against it.
    val trackHeight = 30.dp * LocalDensity.current.fontScale.coerceIn(1f, 2f)
    val knob = 10.dp
    val knobY by animateDpAsState(if (gifs) 2.dp else trackHeight - knob - 2.dp, Motion.move(), label = "knob")
    val gifLabel = strings.roomGifTabGifs
    val stickerLabel = strings.roomGifTabStickers

    Row(
        modifier = modifier
            .heightIn(min = Space.rowCompact)
            .clip(Radius.controlShape)
            .clickable(interactionSource = source, indication = null, role = Role.Switch) { Feedback.tick(); onChange(!gifs) }
            .touchTarget()
            .hoverable(source)
            .semantics { contentDescription = if (gifs) gifLabel else stickerLabel }
            .controlStates(source, Radius.controlShape)
            .pointerHoverIcon(PointerIcon.Hand)
            .pressFeedback(source)
            .padding(horizontal = Space.gapTight),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(14.dp, trackHeight).border(Space.hair, p.rule, Radius.tightShape)) {
            Box(Modifier.offset(y = knobY).padding(start = 2.dp).size(knob).background(p.accent, Radius.tightShape))
        }
        RowGap(Space.gapTight)
        Column(Modifier.height(trackHeight), verticalArrangement = Arrangement.SpaceBetween) {
            Text(gifLabel, style = Type.group, color = if (gifs) p.accent else p.inkDim, maxLines = 1, autoSize = FontSizeRange(Type.group.fontSize))
            Text(stickerLabel, style = Type.group, color = if (gifs) p.inkDim else p.accent, maxLines = 1, autoSize = FontSizeRange(Type.group.fontSize))
        }
    }
}

/**
 * The header of the GIF drawer, with all selectors in one row, so a narrow chat drawer leaves
 * more height for the results. The switch takes at most 30 percent of the width, and all labels
 * shrink when space is tight.
 */
@Composable
internal fun GifDrawerHeader(
    type: KlipyMediaType,
    onType: (KlipyMediaType) -> Unit,
    source: GifSource,
    onSource: (GifSource) -> Unit,
    onClose: (() -> Unit)? = null,
) {
    val sources = GifSource.entries
    BoxWithConstraints(Modifier.fillMaxWidth().padding(Space.gapTight)) {
        val switchMaxWidth = maxWidth * 0.3f
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Space.gapTight),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TypeSwitch(
                gifs = type == KlipyMediaType.GIF,
                modifier = Modifier.widthIn(max = switchMaxWidth),
            ) { gifs -> onType(if (gifs) KlipyMediaType.GIF else KlipyMediaType.STICKER) }
            Segmented(
                options = listOf(
                    strings.roomGifTabTrending,
                    strings.roomGifTabRecents,
                    strings.roomGifTabFavorites,
                ),
                selected = sources.indexOf(source),
                onSelect = { onSource(sources[it]) },
                modifier = Modifier.weight(1f),
                autoSize = true,
            )
            if (onClose != null) GlyphButton(CloseGlyph, name = strings.actionClose, onClick = onClose)
        }
    }
}

/**
 * The GIF drawer: the type switch and the source row, a grid of square tiles with 4dp gaps, and a
 * failure state that differs from the empty state. The composer text is the query, with a 400 ms
 * debounce on typing only. A tap sends the GIF at once and closes the drawer. A long press offers
 * send or favorite.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun GifPanel(
    query: String,
    onGifSelected: (String) -> Unit,
    modifier: Modifier = Modifier,
    isHUDVisible: Boolean = true,
    shape: Shape = Radius.panelShape,
    onClose: (() -> Unit)? = null,
    fetchPage: GifPageFetcher = klipyPages,
) {
    val p = palette
    // Read once, outside the grid: a tile with no title still needs a name to be spoken.
    val untitledGif = strings.roomGifUntitled
    // The panel opens where it was left, across openings and restarts.
    var selectedType by remember { mutableStateOf(KlipyMediaType.entries.firstOrNull { it.name == GIF_PANEL_TYPE.value() } ?: KlipyMediaType.GIF) }
    var selectedSource by remember { mutableStateOf(GifSource.entries.firstOrNull { it.name == GIF_PANEL_SOURCE.value() } ?: GifSource.TRENDING) }
    val results = remember { mutableStateListOf<KlipyMedia>() }
    var isLoading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    var currentPage by remember { mutableIntStateOf(1) }
    var hasNextPage by remember { mutableStateOf(false) }
    var isLoadingMore by remember { mutableStateOf(false) }
    var moreFailed by remember { mutableStateOf(false) }
    val gridState = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    var longPressed by remember { mutableStateOf<KlipyMedia?>(null) }
    var favorites by remember { mutableStateOf(KlipyFavorites.load()) }

    LaunchedEffect(query, selectedType, selectedSource, retry) {
        failed = false
        // Favorites never use the network: the composer text filters them by slug.
        if (selectedSource == GifSource.FAVORITES) {
            isLoading = true
            results.clear()
            val favorites = KlipyFavorites.load().filter { it.type == selectedType }
            results.addAll(if (query.isBlank()) favorites else favorites.filter { it.slug.contains(query, ignoreCase = true) })
            hasNextPage = false
            isLoading = false
            return@LaunchedEffect
        }

        currentPage = 1
        hasNextPage = false
        isLoadingMore = false
        moreFailed = false
        if (query.isNotBlank()) delay(400)

        isLoading = true
        results.clear()
        val first = fetchPage(query, selectedType, selectedSource, 1)
        results.addAll(first.items)
        hasNextPage = first.hasNext
        failed = first.failed
        isLoading = false

        /* The value is the last loaded page, so each loaded page is a new value. A page that adds
         * nothing then still leads to the next one, though the grid did not change. */
        var emptyPages = 0
        snapshotFlow {
            val info = gridState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            val nearEnd = lastVisible >= info.totalItemsCount - 6 && info.totalItemsCount > 0
            if (nearEnd && hasNextPage && !isLoadingMore && !moreFailed) currentPage else null
        }.filterNotNull().collect { page ->
            isLoadingMore = true
            val response = fetchPage(query, selectedType, selectedSource, page + 1)
            if (response.failed) {
                // The page stays where it was, and the retry key at the end asks for it again.
                moreFailed = true
            } else {
                // Klipy repeats items across page boundaries, so a page adds only the ids that are new.
                val existingIds = results.mapTo(HashSet()) { it.id }
                val fresh = response.items.filter { it.id !in existingIds }
                results.addAll(fresh)
                emptyPages = if (fresh.isEmpty()) emptyPages + 1 else 0
                currentPage = page + 1
                hasNextPage = response.hasNext && emptyPages < MAX_EMPTY_PAGES
            }
            isLoadingMore = false
        }
    }

    fun send(media: KlipyMedia) {
        onGifSelected(media.previewUrl)
        // The share only feeds the recents tab, and it runs on after the drawer closes. A favorite saved from chat has no slug.
        if (media.slug.isNotBlank()) KlipyUtils.reportShare(media.slug, media.type)
    }

    // A tap that lands between the keys stops here instead of reaching the HUD and hiding it.
    Column(modifier.surface(Tier.Panel, shape).pointerInput(Unit) { detectTapGestures { } }) {
        GifDrawerHeader(
            type = selectedType,
            onType = {
                selectedType = it
                scope.launch { GIF_PANEL_TYPE.set(it.name) }
            },
            source = selectedSource,
            onSource = {
                selectedSource = it
                scope.launch { GIF_PANEL_SOURCE.set(it.name) }
            },
            onClose = onClose,
        )
        Rule()

        Box(Modifier.fillMaxSize()) {
            // The attribution stays, small and out of the way, in the grid's bottom end corner.
            Image(
                imageVector = vectorResource(Res.drawable.powered_by_klipy),
                contentDescription = strings.roomGifPoweredBy,
                modifier = Modifier.align(Alignment.BottomEnd).zIndex(1f).padding(Space.gapTight).height(10.dp).aspectRatio(640 / 107f).alpha(0.7f),
            )
            GifResults(
                isLoading = isLoading,
                failed = failed,
                results = results,
                isLoadingMore = isLoadingMore,
                moreFailed = moreFailed,
                gridState = gridState,
                isHUDVisible = isHUDVisible,
                untitledGif = untitledGif,
                onRetry = { retry++ },
                onRetryMore = { moreFailed = false },
                onSend = ::send,
                onLongPress = { longPressed = it },
            )
        }
    }

    val target = longPressed
    Modal(open = target != null, onDismiss = { longPressed = null }, size = ModalSize.Ask, inset = false) {
        if (target != null) {
            val isFav = KlipyFavorites.holds(favorites, target)
            ListRow(onClick = { longPressed = null; send(target) }) {
                Icon(SendGlyph, contentDescription = null, tint = p.inkDim, modifier = Modifier.size(Space.glyph))
                RowGap()
                RowLabel(strings.roomGifActionSend)
            }
            ListRow(onClick = {
                longPressed = null
                scope.launch {
                    favorites = if (isFav) {
                        KlipyFavorites.remove(target).also {
                            if (selectedSource == GifSource.FAVORITES) results.removeAll { it.isSameAs(target) }
                        }
                    } else {
                        KlipyFavorites.add(target)
                    }
                }
            }) {
                Icon(if (isFav) Icons.Filled.HeartBroken else Icons.Filled.Favorite, contentDescription = null, tint = p.inkDim, modifier = Modifier.size(Space.glyph))
                RowGap()
                RowLabel(if (isFav) strings.roomGifActionUnfavorite else strings.roomGifActionFavorite)
            }
        }
    }
}

/**
 * The drawer's lower part: a progress bar while the first page loads, the failure and retry, the
 * empty state, or the grid of tiles.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun BoxScope.GifResults(
    isLoading: Boolean,
    failed: Boolean,
    results: List<KlipyMedia>,
    isLoadingMore: Boolean,
    moreFailed: Boolean,
    gridState: LazyGridState,
    isHUDVisible: Boolean,
    untitledGif: String,
    onRetry: () -> Unit,
    onRetryMore: () -> Unit,
    onSend: (KlipyMedia) -> Unit,
    onLongPress: (KlipyMedia) -> Unit,
) {
    val p = palette
    when {
        isLoading -> ProgressBar(null, Modifier.fillMaxWidth().align(Alignment.TopCenter))
        failed -> Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(strings.roomGifFailed, style = Type.note, color = p.inkDim)
            Spacer(Modifier.height(Space.gapTight))
            SecondaryAction(strings.roomGifRetry, onClick = onRetry)
        }
        results.isEmpty() -> Text(
            text = strings.roomGifNoResults,
            style = Type.note,
            color = p.inkDim,
            modifier = Modifier.align(Alignment.Center),
        )
        else -> ScrollbarHost(gridState, Modifier.fillMaxSize()) {
            LazyVerticalGrid(
                state = gridState,
                modifier = Modifier.fillMaxSize(),
                columns = GridCells.Fixed(CHAT_MEDIA_COLUMNS),
                contentPadding = PaddingValues(CHAT_MEDIA_GAP),
                horizontalArrangement = Arrangement.spacedBy(CHAT_MEDIA_GAP),
                verticalArrangement = Arrangement.spacedBy(CHAT_MEDIA_GAP),
            ) {
                items(results, key = { it.id }) { media ->
                    /* Fixed width and height on the tile, so the grid never moves while
                     * images load. Alpha follows the HUD only: at alpha 0 the animation stops.
                     * An image that is still in memory starts with no shimmer, so a reopened
                     * panel shows its tiles on the first frame. */
                    var loading by remember(media.id) { mutableStateOf(!isAnimatedImageReady(media.previewUrl)) }
                    var broken by remember(media.id) { mutableStateOf(false) }
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .aspectRatio(1f)
                            .clip(Radius.tightShape)
                            // The name goes on the tile, so a screen reader reads one labelled button.
                            .semantics(mergeDescendants = true) {
                                contentDescription = media.title.ifBlank { untitledGif }
                                role = Role.Button
                            }
                            // A tile that did not load would send a link that shows nothing, so it takes no tap.
                            .combinedClickable(enabled = !broken, onClick = { if (!broken) onSend(media) }, onLongClick = { if (!broken) onLongPress(media) }),
                        contentAlignment = Alignment.Center,
                    ) {
                        AnimatedImage(
                            url = media.previewUrl,
                            contentDescription = media.title.ifBlank { null },
                            contentScale = ContentScale.Crop,
                            alpha = if (isHUDVisible) 1f else 0f,
                            onLoaded = { loading = false },
                            onFailed = {
                                loading = false
                                broken = true
                            },
                            modifier = Modifier.matchParentSize(),
                        )
                        if (loading && isHUDVisible) Box(Modifier.matchParentSize().shimmer())
                        if (broken && isHUDVisible) Icon(Icons.Outlined.BrokenImage, contentDescription = null, tint = p.inkDim, modifier = Modifier.size(Space.glyph))
                    }
                }
                if (isLoadingMore) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        ProgressBar(null, Modifier.fillMaxWidth().padding(Space.gapTight))
                    }
                } else if (moreFailed) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Row(
                            Modifier.fillMaxWidth().padding(Space.gapTight),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(strings.roomGifFailed, style = Type.note, color = p.inkDim)
                            RowGap()
                            SecondaryAction(strings.roomGifRetry, onClick = onRetryMore)
                        }
                    }
                }
            }
        }
    }
}
