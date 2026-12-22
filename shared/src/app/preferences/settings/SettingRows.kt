package app.preferences.settings

import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.key
import app.uicomponents.LocalIsTelevision
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import app.i18n.strings
import app.uicomponents.controls.Icon
import app.uicomponents.controls.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import app.LocalGlobalViewmodel
import app.preferences.Pref
import app.preferences.PrefExtraConfig
import app.preferences.Preferences
import app.preferences.LocalPrefsState
import app.preferences.setAny
import app.preferences.watchAny
import app.preferences.watchPref
import app.theme.LocalListMetrics
import app.theme.Space
import app.theme.Type
import app.theme.palette
import app.uicomponents.controls.AccentAction
import app.uicomponents.controls.Chevron
import app.uicomponents.controls.ChevronDirection
import app.uicomponents.controls.DestructiveAction
import app.uicomponents.controls.Field
import app.uicomponents.controls.ListRow
import app.uicomponents.controls.Rocker
import app.uicomponents.controls.RowGap
import app.uicomponents.controls.RowLabel
import app.uicomponents.controls.RowValue
import app.uicomponents.controls.ScrubTrack
import app.uicomponents.controls.SecondaryAction
import app.uicomponents.controls.Stepper
import app.uicomponents.controls.Swatch
import app.uicomponents.controls.hex
import app.uicomponents.frames.Modal
import app.uicomponents.frames.ModalSize
import app.utils.ioDispatcher
import com.kborowy.colorpicker.KolorPicker
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.delay
import syncplaymobile.shared.generated.resources.cancel
import syncplaymobile.shared.generated.resources.done
import syncplaymobile.shared.generated.resources.no
import syncplaymobile.shared.generated.resources.save
import syncplaymobile.shared.generated.resources.yes
import kotlin.math.roundToInt
import kotlin.time.TimeSource

/** Semantic density choices a host can vary. Never font sizes. */
@Immutable
data class SettingsDensity(
    val showRowIcons: Boolean = false,
    val showInlineExplanations: Boolean = false,
    val contentMaxWidth: Dp = 560.dp,
)

val LocalSettingsDensity = staticCompositionLocalOf { SettingsDensity() }

/** Which rows show their explanation, keyed by preference. The list reads it to draw the rules. */
val LocalExpandedSettings = staticCompositionLocalOf { mutableStateMapOf<String, Boolean>() }

/**
 * A nested page (a colour editor, the chat colours list) that an [InlineEditorHost] shows inline,
 * in place of the rows, so that what the page changes stays visible beside it. Without a host,
 * rows open modals.
 */
class InlineEditorPage(val key: String, val title: String, val scrollable: Boolean = true, val content: @Composable () -> Unit)

/**
 * Shows nested pages inline. [pending] holds the keys of pages to reopen, outermost first. Each
 * one reopens when the row with its key appears, so a page inside a page reopens too.
 */
class InlineEditorHost(pending: List<String> = emptyList(), private val onOpen: (InlineEditorPage) -> Unit) {
    private val pending = ArrayDeque(pending)

    /** Whether stored pages still wait to reopen. */
    val restoring: Boolean get() = pending.isNotEmpty()

    fun open(key: String, title: String, scrollable: Boolean = true, content: @Composable () -> Unit) =
        onOpen(InlineEditorPage(key, title, scrollable, content))

    /** Whether the row of [key] reopens its page now. Each stored page reopens once, in order. */
    fun takePending(key: String): Boolean {
        if (pending.firstOrNull() != key) return false
        pending.removeFirst()
        return true
    }

    /** Stops the reopening, for example when the user goes back. */
    fun dropPending() = pending.clear()
}

val LocalInlineEditor = staticCompositionLocalOf<InlineEditorHost?> { null }

/**
 * The settings row for one entry: the label on the left, the value in the fixed column, and the
 * control after it. The row kind follows the value type and the control.
 */
/* One `when` over nine row kinds, all sharing the same dozen locals. Splitting each branch into
 * its own composable would mean passing eight parameters into each of nine functions, which
 * reads worse than the table does. */
@Suppress("LongMethod")
@Composable
fun SettingEntry.Render(highlighted: Boolean = false) {
    val cfg = pref.config ?: return
    val extra = extra
    // Reading the snapshot here makes a change in a dependency recompose the dependent row.
    LocalPrefsState.current.value
    val enabled = isEnabled()
    val value by pref.watchAny()
    val scope = rememberCoroutineScope { ioDispatcher }
    val density = LocalSettingsDensity.current
    val showDescriptions by Preferences.SHOW_SETTING_DESCRIPTIONS.watchPref()
    val title = cfg.title(strings)
    val summary = cfg.summary?.invoke(strings).orEmpty()
    val expanded = LocalExpandedSettings.current
    val explain = expanded[pref.key] == true
    fun toggleExplain() { expanded[pref.key] = !explain }
    val editorOpen = remember { mutableStateOf(false) }

    val icon: (@Composable () -> Unit)? = if (density.showRowIcons) {
        { Icon(cfg.icon, contentDescription = null, tint = palette.inkDim, modifier = Modifier.size(Space.glyph)); RowGap() }
    } else null

    Column(Modifier.fillMaxWidth()) {
        when {
            value is Boolean || extra is PrefExtraConfig.BooleanCallback -> {
                val on = value as? Boolean ?: false
                val flip: (Boolean) -> Unit = { next ->
                    if (next && extra is PrefExtraConfig.AskBeforeOn && extra.asks()) {
                        editorOpen.value = true
                    } else {
                        scope.launch {
                            pref.setAny(next)
                            (extra as? PrefExtraConfig.BooleanCallback)?.onBooleanChanged?.invoke(next)
                        }
                    }
                }
                ListRow(onClick = { flip(!on) }, onLongClick = ::toggleExplain, enabled = enabled, selected = highlighted.takeIf { it }) {
                    icon?.invoke()
                    RowLabel(title)
                    RowGap()
                    RowValue(if (on) strings.settingsValueOn else strings.settingsValueOff, accent = on, width = 36.dp)
                    RowGap()
                    // The row is the only toggleable node. A second node on the rocker would read
                    // as two switches.
                    Rocker(on = on, onChange = flip, enabled = enabled, modifier = Modifier.clearAndSetSemantics { })
                }
                if (extra is PrefExtraConfig.AskBeforeOn && editorOpen.value) extra.ask(editorOpen)
            }

            extra is PrefExtraConfig.MultiChoice -> {
                val entries = extra.entries()
                val labels = entries.keys.toList()
                val values = entries.values.toList()
                val index = values.indexOf(value)
                if (entries.size < 5 && index >= 0) {
                    ListRow(onLongClick = ::toggleExplain, enabled = enabled, selected = highlighted.takeIf { it }) {
                        icon?.invoke()
                        RowLabel(title)
                        RowGap()
                        Stepper(labels, index, enabled = enabled, onIndex = { i ->
                            scope.launch { pref.setAny(values[i]); extra.onItemChosen?.invoke(values[i]) }
                        })
                    }
                } else {
                    OpenRow(title, labels.getOrNull(index) ?: value.toString(), enabled, highlighted, icon, onOpen = { editorOpen.value = true })
                    ChoiceModal(editorOpen, title, summary, entries, value as? String) { picked ->
                        scope.launch { pref.setAny(picked); extra.onItemChosen?.invoke(picked) }
                    }
                }
            }

            extra is PrefExtraConfig.Slider -> {
                // A stored value from an older, wider range shows at the nearest end of the range.
                val current = ((value as? Int) ?: (pref.default as? Int ?: 0)).coerceIn(extra.minValue, extra.maxValue)
                val vm = LocalGlobalViewmodel.current
                ScrubRow(
                    title = title,
                    value = current,
                    min = extra.minValue,
                    max = extra.maxValue,
                    unit = extra.unit,
                    zeroMeansOff = extra.zeroMeansOff,
                    formatValue = extra.formatValue,
                    enabled = enabled,
                    highlighted = highlighted,
                    icon = icon,
                    onLongPress = ::toggleExplain,
                    onLive = { v -> extra.onValueChanged?.let { cb -> scope.launch { cb(vm, v) } } },
                    onCommit = { v ->
                        scope.launch {
                            pref.setAny(v)
                            extra.onValueChanged?.invoke(vm, v)
                        }
                    },
                )
            }

            extra is PrefExtraConfig.ColorPick -> {
                val defaultArgb = pref.default as Int
                val color = Color((value as? Int) ?: defaultArgb)
                val inline = LocalInlineEditor.current
                val onColor: (Color) -> Unit = { c -> scope.launch { pref.setAny(c.toArgb()) } }
                val onReset: () -> Unit = { scope.launch { pref.setAny(defaultArgb) } }
                val edit: () -> Unit = {
                    if (inline != null) inline.open(pref.key, title, scrollable = false) {
                        // A preference write must survive leaving the nested page or panel.
                        val editorScope = LocalGlobalViewmodel.current.viewModelScope
                        InlineColorPage(
                            summary, color,
                            onColor = { c -> editorScope.launch(ioDispatcher) { pref.setAny(c.toArgb()) } },
                            onReset = { editorScope.launch(ioDispatcher) { pref.setAny(defaultArgb) } },
                            resetColor = Color(defaultArgb),
                        )
                    }
                    else editorOpen.value = true
                }
                if (inline != null) LaunchedEffect(inline) { if (inline.takePending(pref.key)) edit() }
                ListRow(onClick = edit, onLongClick = ::toggleExplain, enabled = enabled, selected = highlighted.takeIf { it }) {
                    icon?.invoke()
                    RowLabel(title)
                    RowGap()
                    RowValue(color.hex())
                    RowGap()
                    Swatch(color, onClick = edit, enabled = enabled)
                }
                if (inline == null) ColorModal(open = editorOpen, title = title, summary = summary, initial = color, onColor = onColor, onReset = onReset)
            }

            extra is PrefExtraConfig.Nested -> {
                val inline = LocalInlineEditor.current
                val openPage: () -> Unit = {
                    if (inline != null) inline.open(pref.key, title, content = extra.content) else editorOpen.value = true
                }
                if (inline != null) LaunchedEffect(inline) { if (inline.takePending(pref.key)) openPage() }
                OpenRow(title, "", enabled, highlighted, icon, onOpen = openPage)
                if (inline == null) {
                    Modal(open = editorOpen.value, onDismiss = { editorOpen.value = false }, title = title, size = ModalSize.Panel, inset = false) {
                        extra.content()
                    }
                }
            }

            extra is PrefExtraConfig.TextField || (value is String && extra == null) -> {
                val text = value as? String ?: ""
                val numeric = extra?.keyboardType == 1
                OpenRow(title, text.ifBlank { strings.settingsValueNone }, enabled, highlighted, icon, onOpen = { editorOpen.value = true })
                TextModal(editorOpen, title, summary, text, numeric) { saved -> scope.launch { pref.setAny(saved) } }
            }

            extra is PrefExtraConfig.ShowComposable -> {
                val state = cfg.stateSummary?.invoke(value) ?: ""
                OpenRow(title, state, enabled, highlighted, icon, onOpen = { editorOpen.value = true })
                if (editorOpen.value) extra.composable.invoke(editorOpen)
            }

            extra is PrefExtraConfig.PerformAction -> {
                ActionRow(title, enabled, highlighted, icon, destructive = false, onClick = extra.onClick)
            }

            extra is PrefExtraConfig.YesNoDialog -> {
                ActionRow(title, enabled, highlighted, icon, destructive = extra.destructive, onClick = { editorOpen.value = true })
                AskModal(
                    open = editorOpen,
                    title = title,
                    text = extra.rationale(strings),
                    destructive = extra.destructive,
                    onYes = { scope.launch { extra.onYes(this) } },
                    onNo = { scope.launch { extra.onNo(this) } },
                )
            }

            else -> ListRow(enabled = enabled, selected = highlighted.takeIf { it }) {
                icon?.invoke()
                RowLabel(title)
                RowGap()
                RowValue(value?.toString() ?: "")
            }
        }

        if (showDescriptions || density.showInlineExplanations || explain) {
            val gutter = LocalListMetrics.current.gutter
            Explanation(summary, indent = if (density.showRowIcons) gutter + Space.glyph + Space.gap else gutter)
        }
    }
}

/**
 * The explanation under a row, aligned with the row's label and pulled up under it. It shows on a
 * long press, when "Show setting descriptions" is on, or when the host asks for inline
 * explanations. The list around it draws the rules.
 */
@Composable
private fun Explanation(text: String, indent: Dp) {
    if (text.isBlank()) return
    Text(
        text = text,
        style = Type.note,
        color = palette.inkDim,
        modifier = Modifier.fillMaxWidth().offset(y = -Space.gapTight).padding(start = indent, end = LocalListMetrics.current.gutter, bottom = Space.gapTight),
    )
}

@Composable
private fun OpenRow(
    title: String,
    value: String,
    enabled: Boolean,
    highlighted: Boolean,
    icon: (@Composable () -> Unit)?,
    onOpen: () -> Unit,
) {
    ListRow(onClick = onOpen, enabled = enabled, selected = highlighted.takeIf { it }) {
        icon?.invoke()
        RowLabel(title)
        RowGap()
        RowValue(value)
        RowGap(Space.gapTight)
        Chevron(ChevronDirection.Right)
    }
}

@Composable
private fun ActionRow(
    title: String,
    enabled: Boolean,
    highlighted: Boolean,
    icon: (@Composable () -> Unit)?,
    destructive: Boolean,
    onClick: () -> Unit,
) {
    val p = palette
    // A destructive row says so in its label colour only. The start edge belongs to the selected row.
    ListRow(onClick = onClick, enabled = enabled, selected = highlighted.takeIf { it }) {
        icon?.invoke()
        RowLabel(title, color = if (destructive) p.bad else p.ink)
        RowGap()
        Chevron(ChevronDirection.Right)
    }
}

/** A slider row: the label and the value on one line, and the full-width track beneath. */
@Composable
private fun ScrubRow(
    title: String,
    value: Int,
    min: Int,
    max: Int,
    unit: String,
    zeroMeansOff: Boolean,
    formatValue: (Int) -> String,
    enabled: Boolean,
    highlighted: Boolean,
    icon: (@Composable () -> Unit)?,
    onLongPress: () -> Unit,
    onLive: (Int) -> Unit,
    onCommit: (Int) -> Unit,
) {
    val p = palette
    val span = (max - min).coerceAtLeast(1)
    var dragging by remember { mutableStateOf(false) }
    var preview by remember { mutableFloatStateOf(0f) }
    /* The store writes on another thread. The row keeps showing the committed value until the
     * stored value catches up, so the thumb never jumps back for a frame on release. */
    var committed by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(value) { if (committed == value) committed = null }
    val settled = committed ?: value
    val shown = if (dragging) preview else (settled - min).toFloat() / span
    val shownValue = (min + (shown * span)).roundToInt()
    val offLabel = strings.settingsValueOff
    fun describeValue(v: Int): String =
        if (zeroMeansOff && v == 0) offLabel else "${formatValue(v)} $unit".trim()
    var lastLive by remember { mutableStateOf(TimeSource.Monotonic.markNow()) }

    ListRow(onLongClick = onLongPress, enabled = enabled, selected = highlighted.takeIf { it }, minHeight = LocalListMetrics.current.rowTall) {
        Column(Modifier.fillMaxWidth().padding(vertical = LocalListMetrics.current.pad)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 22.dp), verticalAlignment = Alignment.CenterVertically) {
                icon?.invoke()
                RowLabel(title)
                RowGap()
                Text(
                    text = describeValue(shownValue),
                    style = Type.value,
                    color = if (enabled) p.accent else p.disabled,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            ScrubTrack(
                value = shown,
                enabled = enabled,
                keyStep = 1f / span,
                describe = { f -> describeValue((min + f * span).roundToInt()) },
                name = title,
                hitHeight = 24.dp,
                onValueChange = { f ->
                    dragging = true
                    preview = f
                    val now = TimeSource.Monotonic.markNow()
                    if ((now - lastLive).inWholeMilliseconds >= 60) {
                        lastLive = now
                        onLive((min + f * span).roundToInt())
                    }
                },
                onValueChangeFinished = {
                    dragging = false
                    val v = (min + preview * span).roundToInt()
                    committed = v
                    onCommit(v)
                },
            )
        }
    }
}

/* ── Editors ─────────────────────────────────────────────────────────────────────────────── */

@Composable
private fun ChoiceModal(
    open: MutableState<Boolean>,
    title: String,
    summary: String,
    entries: Map<String, String>,
    selected: String?,
    onPick: (String) -> Unit,
) {
    Modal(open = open.value, onDismiss = { open.value = false }, title = title, size = ModalSize.Panel, inset = false) {
        if (summary.isNotBlank()) Text(summary, style = Type.note, color = palette.inkDim, modifier = Modifier.padding(horizontal = Space.gutter, vertical = Space.gapTight))
        entries.forEach { (label, v) ->
            ListRow(onClick = { onPick(v); open.value = false }, selected = v == selected) {
                RowLabel(label)
            }
        }
    }
}

@Composable
private fun TextModal(
    open: MutableState<Boolean>,
    title: String,
    summary: String,
    initial: String,
    numeric: Boolean,
    onSave: (String) -> Unit,
) {
    if (!open.value) return
    var draft by remember { mutableStateOf(initial) }
    Modal(
        open = true,
        onDismiss = { open.value = false },
        title = title,
        size = ModalSize.Panel,
        actions = {
            SecondaryAction(strings.cancel, onClick = { open.value = false })
            AccentAction(strings.save, onClick = { onSave(draft); open.value = false })
        },
    ) {
        if (summary.isNotBlank()) Text(summary, style = Type.note, color = palette.inkDim)
        Spacer(Modifier.height(Space.gap))
        Field(
            value = draft,
            onValueChange = { draft = it },
            keyboardType = if (numeric) KeyboardType.Number else KeyboardType.Text,
            onImeAction = { onSave(draft); open.value = false },
            name = title,
        )
    }
}

@Composable
internal fun ColorModal(
    open: MutableState<Boolean>,
    title: String,
    summary: String,
    initial: Color,
    onColor: (Color) -> Unit,
    onReset: () -> Unit,
) {
    if (!open.value) return
    Modal(
        open = true,
        onDismiss = { open.value = false },
        title = title,
        size = ModalSize.Panel,
        actions = {
            SecondaryAction(strings.resetDefault, onClick = { onReset(); open.value = false })
            AccentAction(strings.done, onClick = { open.value = false })
        },
    ) {
        ColorEditorBody(summary, initial, onColor)
    }
}

@Composable
private fun ColorEditorBody(summary: String, initial: Color, onColor: (Color) -> Unit) {
    var draft by remember { mutableStateOf(initial) }
    // Goes up when the sliders move the colour, so that the picker's handles follow it.
    var generation by remember { mutableIntStateOf(0) }
    // The store write trails the picker by 50 ms. One write per pointer move makes it stutter.
    LaunchedEffect(Unit) {
        snapshotFlow { draft }.drop(1).collectLatest { c ->
            delay(50)
            onColor(c)
        }
    }
    if (summary.isNotBlank()) {
        Text(summary, style = Type.note, color = palette.inkDim)
        Spacer(Modifier.height(Space.gap))
    }
    key(generation) {
        KolorPicker(
            modifier = Modifier.fillMaxWidth().height(260.dp),
            initialColor = remember { draft },
            onColorSelected = { c -> draft = c },
        )
    }
    Spacer(Modifier.height(Space.gap))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Swatch(draft)
        RowGap()
        Text(draft.hex(), style = Type.value, color = palette.inkDim)
    }
    // The picker reacts only to a finger or a mouse. A TV remote uses these sliders.
    if (LocalIsTelevision.current) {
        Spacer(Modifier.height(Space.gap))
        ColorSliders(draft, onColor = { draft = it; generation++ })
    }
}

@Composable
fun AskModal(
    open: MutableState<Boolean>,
    title: String,
    text: String,
    destructive: Boolean,
    onYes: () -> Unit,
    onNo: () -> Unit = {},
) {
    Modal(
        open = open.value,
        onDismiss = { open.value = false; onNo() },
        title = title,
        size = ModalSize.Ask,
        actions = {
            SecondaryAction(strings.no, onClick = { open.value = false; onNo() })
            if (destructive) DestructiveAction(strings.yes, onClick = { open.value = false; onYes() })
            else AccentAction(strings.yes, onClick = { open.value = false; onYes() })
        },
    ) {
        Text(text, style = Type.note, color = palette.inkDim)
    }
}

/** Renders a bare pref as a row, for hosts that hold prefs rather than categories. */
@Composable
fun Pref<*>.SettingRow() = SettingEntry(this).Render()
