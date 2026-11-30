package app.aaps.ui.compose.overview.graphs

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.TextUnitType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import app.aaps.core.data.configuration.Constants
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.overview.graph.BgDataPoint
import app.aaps.core.interfaces.overview.graph.BgType
import app.aaps.core.interfaces.overview.graph.GraphConfig
import app.aaps.core.interfaces.overview.graph.SecondaryGraph
import app.aaps.core.interfaces.overview.graph.SeriesType
import app.aaps.core.interfaces.resources.formatTemplate
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.AapsTheme
import app.aaps.core.ui.compose.LocalDateUtil
import app.aaps.core.ui.compose.LocalDecimalFormatter
import app.aaps.core.ui.compose.MealCarbsField
import app.aaps.core.ui.compose.LocalProfileUtil
import app.aaps.core.ui.compose.LocalScreenOpener
import app.aaps.core.ui.compose.NumberInputRow
import app.aaps.core.ui.compose.stringResource
import app.aaps.ui.UiStrings
import app.aaps.ui.compose.overview.LocalOverviewGlass
import app.aaps.ui.compose.overview.OverviewGlassPanel
import app.aaps.ui.compose.overview.OverviewGlassSideInset
import com.patrykandpatrick.vico.compose.cartesian.Scroll
import com.patrykandpatrick.vico.compose.cartesian.Zoom
import com.patrykandpatrick.vico.compose.cartesian.rememberVicoScrollState
import com.patrykandpatrick.vico.compose.cartesian.rememberVicoZoomState
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlin.math.abs

/**
 * Overview graphs section using Vico charts.
 *
 * Pattern: Observe Primary + Sync to Secondary
 * - Each graph has its OWN VicoScrollState and VicoZoomState
 * - BG graph: Interactive - user can scroll/zoom
 * - Secondary graphs: Non-interactive - scroll/zoom disabled
 * - One LaunchedEffect observes BG graph's state changes and syncs to secondary
 *
 * Synchronization Implementation:
 * - snapshotFlow observes scroll/zoom values from BG graph
 * - conflate() takes the newest position on every frame
 * - zoomState.zoom() and scrollState.scroll() copy state to secondary graphs
 *
 * Secondary graphs are config-driven via [GraphConfig.secondaryGraphs].
 * Scroll/Zoom states are pre-allocated (up to [GraphConfig.MAX_SECONDARY_GRAPHS])
 * to avoid dynamic composable state issues with Vico's remember-based states.
 *
 * Long-press any graph to edit its series/height (hidden in simple mode).
 *
 * MODES uses [PointerEventPass.Initial] to intercept long press before
 * OutlinedButtons consume the gesture.
 * PULSE uses [combinedClickable] replacing Card's onClick.
 */
private val SIMPLE_MODE_CONFIG = GraphConfig(
    bgOverlays = emptyList(),
    // Simple mode keeps the flipped basal half of the IOB strip and hides the activity line.
    iobOverlays = listOf(SeriesType.BASAL),
    secondaryGraphs = listOf(SecondaryGraph(listOf(SeriesType.COB)))
)

/**
 * How many recent readings the spoken description of the BG graph lists.
 *
 * Five is about twenty-five minutes, which is enough to hear where the glucose is heading without
 * turning the description into a list nobody will sit through.
 */
private const val RECENT_VALUES_SPOKEN = 5

/** A graph below BG whose zoom differs from the zoom of BG by less than this part of it is not zoomed again. */
private const val ZOOM_SYNC_TOLERANCE = 1e-4f

/** A graph below BG whose scroll differs from the scroll of BG by less than this is not scrolled again. */
private const val SCROLL_SYNC_TOLERANCE_PX = 0.5f

/**
 * Moves the pill down from the top of the graphs to just under the treatment belt (48 dp), onto the
 * top of the BG graph. Above the belt there is no room: the card edge would cut the pill off.
 */
private val INSPECT_PILL_OFFSET = 44.dp

/**
 * The space the time labels took under each graph below BG, before they were removed (measured: the plot
 * grew by 27 px at 420 dpi). These graphs are drawn this much shorter than their height setting, so the
 * plot keeps its size and the whole section gets shorter.
 */
private val REMOVED_TIME_LABELS_HEIGHT = 10.dp

/** Size of the edit button (pencil) on a graph. The icon in it is 16 dp. */
private val GRAPH_EDIT_BUTTON_SIZE = 28.dp

/**
 * Puts the name and the pencil of a graph below BG just above the bottom line of its plot, in the bottom right
 * corner. The line is about 12 dp above the bottom of the graph (room for half of the lowest Y-axis label). The
 * row is 28 dp tall and the text and icon are 16 dp in its middle, so they end 8 + 6 = 14 dp above the bottom.
 */
private val GRAPH_NAME_BOTTOM_PADDING = 8.dp

/**
 * How far the IOB graph is pulled up towards BG. The BG graph is drawn 16 dp higher than its place (over the
 * treatment belt), so the same 16 dp puts the IOB graph right below it, without an empty band in between.
 */
private val IOB_GRAPH_PULL_UP = 16.dp

/**
 * How much each further graph overlaps the one above it. Vico keeps half a label height free above and below
 * each plot, for labels on its top and bottom lines. 5 dp of these two free bands can overlap, and two such
 * labels still do not touch.
 */
private val GRAPH_OVERLAP = 5.dp

/**
 * Draws the content [amount] higher and makes it take [amount] less height, so everything below it moves up
 * too. Modifier.offset only moves the drawing and leaves the space empty.
 */
private fun Modifier.pullUp(amount: Dp): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val pull = amount.roundToPx()
    layout(placeable.width, (placeable.height - pull).coerceAtLeast(0)) {
        placeable.place(0, -pull)
    }
}

/** Which way a predicted curve is travelling, which decides the sentence spoken for it. */
internal enum class PredictionDirection { UP, DOWN, FLAT }

/**
 * The point of a predicted curve worth saying out loud, and which way it lies from [current].
 *
 * The furthest excursion from the current glucose, not the last point: a curve that dips to 3.2
 * before settling at 6.0 matters for the dip, and "heading down to" is how a user describes it.
 * A curve that only rises therefore reports its peak, one that only falls reports its trough, and
 * one that goes nowhere reports the value it holds.
 *
 * [values] must already be in the user's units. Returns null for an empty curve.
 */
internal fun predictionExtreme(values: List<Double>, current: Double): Pair<Double, PredictionDirection>? {
    if (values.isEmpty()) return null
    val highest = values.max()
    val lowest = values.min()
    val up = highest - current
    val down = current - lowest
    return when {
        up > down -> highest to PredictionDirection.UP
        down > up -> lowest to PredictionDirection.DOWN
        else      -> current to PredictionDirection.FLAT
    }
}

/**
 * The predicted curves in the order they are spoken, with the name each is spoken by.
 *
 * Carbs first because a meal is what a user is most often checking on, then insulin, then the two
 * that only appear in some setups. Absorbed COB exists on AMA only and is simply absent otherwise.
 */
private val PREDICTION_SPOKEN_ORDER = listOf(
    BgType.COB_PREDICTION to UiStrings.a11y_prediction_name_cob,
    BgType.IOB_PREDICTION to UiStrings.a11y_prediction_name_iob,
    BgType.A_COB_PREDICTION to UiStrings.a11y_prediction_name_acob,
    BgType.UAM_PREDICTION to UiStrings.a11y_prediction_name_uam,
    BgType.ZT_PREDICTION to UiStrings.a11y_prediction_name_zt
)

/** Series types available as BG graph overlays */
private val BG_OVERLAY_SERIES = listOf(SeriesType.ACTIVITY, SeriesType.PREDICTIONS, SeriesType.BOLUS, SeriesType.BASAL, SeriesType.IOB)

/** AutoISF-specific series — only shown in the picker when AutoISF is the active APS plugin */
private val AUTOISF_SERIES = setOf(
    SeriesType.IOB_THRESHOLD,
    SeriesType.FINAL_ISF,
    SeriesType.ACCE_ISF,
    SeriesType.BG_ISF,
    SeriesType.PP_ISF,
    SeriesType.DURA_ISF,
    SeriesType.MODES
)

private val AIMI_SERIES = setOf(
    SeriesType.MODES,
)

/**
 * BOOST panel + meal-hypothesis step line. Both only draw while BOOST is the active APS, so the
 * picker must not offer them otherwise (adding one would just make a hidden slot).
 */
private val BOOST_SERIES = setOf(
    SeriesType.BOOST,
    SeriesType.MHS,
)

/** Base series types for user-configurable secondary graphs (IOB + UI-only overlays excluded) */
private val BASE_CONFIGURABLE_SERIES = SeriesType.entries.filter {
    it != SeriesType.IOB && it != SeriesType.PREDICTIONS &&
        it !in AUTOISF_SERIES && it !in AIMI_SERIES && it !in BOOST_SERIES
}

/**
 * Series the Add / edit sheet offers. APS-specific types appear only while that APS is active, so
 * the user cannot add a graph that would draw nothing.
 */
internal fun availableSecondarySeries(
    isAutoIsfActive: Boolean,
    isAIMIActive: Boolean,
    isBoostActive: Boolean,
): List<SeriesType> {
    val base = when {
        isAutoIsfActive -> BASE_CONFIGURABLE_SERIES + AUTOISF_SERIES
        isAIMIActive    -> BASE_CONFIGURABLE_SERIES + AIMI_SERIES
        else            -> BASE_CONFIGURABLE_SERIES
    }
    return if (isBoostActive) base + BOOST_SERIES else base
}

/**
 * True when a secondary graph draws nothing right now (MHS-only, or any BOOST graph, while BOOST
 * is not the active algorithm). The entry stays in the config and still takes a list index.
 */
internal fun isHiddenSecondarySlot(
    secondary: SecondaryGraph,
    isBoostActive: Boolean,
): Boolean {
    val customType = secondary.series.firstOrNull {
        it in AIMI_SERIES || it == SeriesType.PULSE || it == SeriesType.BOOST
    }
    return (customType == null && secondary.series == listOf(SeriesType.MHS) && !isBoostActive) ||
        (customType == SeriesType.BOOST && !isBoostActive)
}

/**
 * Number in the edit-sheet title. The fixed IOB strip is conceptually Graph 1, so the first
 * visible secondary is Graph 2. Hidden slots are not counted, so the title matches the screen.
 */
internal fun secondaryGraphDisplayNumber(
    index: Int,
    graphs: List<SecondaryGraph>,
    isBoostActive: Boolean,
): Int = graphs.take(index).count { !isHiddenSecondarySlot(it, isBoostActive) } + 2

/**
 * Drop secondary graphs that draw nothing right now. Used when a new graph needs a free slot,
 * so hidden entries cannot block adding.
 */
internal fun compactHiddenSecondarySlots(
    graphs: List<SecondaryGraph>,
    isBoostActive: Boolean,
): List<SecondaryGraph> = graphs.filterNot { isHiddenSecondarySlot(it, isBoostActive) }


// =========================================================================
// Long press interceptor using PointerEventPass.Initial
//
// detectTapGestures / combinedClickable use Main pass — child composables
// (OutlinedButton) consume events first and the parent never sees long press.
//
// Initial pass fires BEFORE children. We eavesdrop:
//   finger down + timeout → long press → invoke callback
//   finger up before timeout → normal tap → do nothing, children handle it
//
// The gesture is NOT keyed on the callback. pointerInput throws its coroutine
// away whenever a key changes, and a lambda written at the call site is a new
// object on every recomposition — keyed on it, a recomposition in the middle of
// a press restarted the gesture and the long press never fired. The timeout is
// a plain Long and holds still, and the callback is read through a state, so the
// running gesture always calls the newest one.
//
// internal rather than private so a test can drive the gesture directly.
// =========================================================================
@Composable
internal fun Modifier.interceptLongPress(
    enabled: Boolean,
    onLongPress: () -> Unit
): Modifier {
    val currentOnLongPress by rememberUpdatedState(onLongPress)
    if (!enabled) return this
    val longPressTimeout = LocalViewConfiguration.current.longPressTimeoutMillis
    return this.pointerInput(longPressTimeout) {
        awaitEachGesture {
            awaitFirstDown(pass = PointerEventPass.Initial)
            val isLongPress = try {
                withTimeout(longPressTimeout) {
                    waitForUpOrCancellation(pass = PointerEventPass.Initial)
                }
                false
            } catch (_: PointerEventTimeoutCancellationException) {
                true
            }
            if (isLongPress) {
                currentOnLongPress()
                // Consume finger-up so button onClick doesn't fire afterwards
                var event = awaitPointerEvent(PointerEventPass.Main)
                event.changes.forEach { it.consume() }
                while (event.changes.any { it.pressed }) {
                    event = awaitPointerEvent(PointerEventPass.Main)
                    event.changes.forEach { it.consume() }
                }
            }
        }
    }
}

/**
 * Moves the content up and shrinks its layout height by the same amount.
 *
 * Classic stitches the BG chart to the treatment belt with `Modifier.offset`, which moves the
 * drawing but keeps the layout size. That is fine when the graphs touch — the leftover layout
 * space is covered by the next strip. The glass look shows the card edge, so that leftover space
 * reads as empty glass under the chart. This modifier does the same move and also reclaims the
 * height, so the chart's top inset (the room for its topmost Y label) sits over the belt and the
 * card ends at the chart's bottom.
 */
private fun Modifier.pullUpOverPrevious(pullUp: Dp): Modifier =
    layout { measurable, constraints ->
        val px = pullUp.roundToPx()
        val placeable = measurable.measure(constraints)
        layout(placeable.width, (placeable.height - px).coerceAtLeast(0)) {
            placeable.place(0, -px)
        }
    }

@OptIn(FlowPreview::class, ExperimentalFoundationApi::class)
@Composable
fun GraphsSection(
    graphViewModel: GraphViewModel,
    isSimpleMode: Boolean,
    modifier: Modifier = Modifier,
    fitWholeWindow: Boolean = false,
    /**
     * Insulin and carbs on board, already formatted, for the spoken description of the BG graph.
     * The overview passes them; the history browser must NOT, because these are CURRENT values and
     * announcing them beside a past day would state something untrue about insulin.
     */
    iobText: String? = null,
    cobText: String? = null,
    /** Height of the bars drawn over the end of this section (the overview's preview mode), added to the space at its end. */
    overlaidBarsHeight: Dp = 0.dp
) {
    val savedGraphConfig by graphViewModel.graphConfigFlow.collectAsStateWithLifecycle()
    // In simple mode: fixed layout (BG, IOB+BAS, COB — no overlays, no editing)
    val graphConfig = if (isSimpleMode) SIMPLE_MODE_CONFIG else savedGraphConfig

    // Include AutoISF/AIMI series in the picker only when the respective plugin is active
    val isAutoIsfActive by graphViewModel.isAutoIsfActiveFlow.collectAsStateWithLifecycle()
    val isAIMIActive by graphViewModel.isAIMIActiveFlow.collectAsStateWithLifecycle()
    // MHB subgraph renders nothing when BOOST is not the active algorithm (same gate as the BOOST panel)
    val isBoostActive by graphViewModel.isBoostActiveFlow.collectAsStateWithLifecycle()
    val configurableSeries = remember(isAutoIsfActive, isAIMIActive, isBoostActive) {
        availableSecondarySeries(isAutoIsfActive, isAIMIActive, isBoostActive)
    }


    // rememberVicoZoomState's underlying rememberSaveable is keyed on initialZoom/minZoom/maxZoom
    // by reference, so passing a freshly-allocated Zoom on every recomposition of this composable
    // tears down and recreates the VicoZoomState — resetting the zoom level back to initialZoom.
    // Memoize these once so all zoom states below stay stable across recompositions.
    val defaultZoom = remember { Zoom.x(DEFAULT_GRAPH_ZOOM_MINUTES) }
    val bgMinZoom = remember { Zoom.x(Constants.GRAPH_TIME_RANGE_HOURS * 60.0) }
    val bgMaxZoom = remember { Zoom.x(MIN_GRAPH_ZOOM_MINUTES) }

    // Where the graphs start. The overview is a live view, so the last six hours anchored at the
    // right edge is what the user wants. The history browser shows one chosen day, and its window
    // ends at that day's midnight - the same six hours would be the late evening only, and for
    // today it would be hours that have not happened yet, which reads as an empty graph. There it
    // starts fully zoomed out, which is exactly the day, because the view model spans the axis over
    // the whole window in that mode. Both pick one of the zoom objects above rather than allocating
    // a new one - see the note above on why a fresh Zoom instance tears the state down.
    val startZoom = if (fitWholeWindow) bgMinZoom else defaultZoom
    val startWindowMinutes = if (fitWholeWindow) Constants.GRAPH_TIME_RANGE_HOURS * 60.0 else DEFAULT_GRAPH_ZOOM_MINUTES

    // BG graph - primary interactive.
    // Wrapped in key(bgViewportResetTrigger) so bumping the trigger tears down and recreates both
    // states from scratch, snapping them back to their initial values (Scroll.Absolute.End /
    // startZoom). This is deliberate: VicoZoomState.zoom(Zoom) is pinch-gesture-oriented
    // (it applies a ratio anchored on the current canvas center via an async pendingScroll flow)
    // and produced a wrong end state when used to "reset to a fixed default" — recreating the
    // state objects is simpler and matches the exact positioning Vico itself already uses on first
    // composition. Only reset on real inactivity (rare, never mid-gesture), so this doesn't
    // reintroduce the "churn during an active gesture" issues found elsewhere in this file.
    // IMPORTANT: every effect below that reads bgScrollState/bgZoomState.value MUST be keyed on
    // them (not just Unit) — otherwise it keeps a stale reference to the abandoned pre-reset
    // objects forever, comparing live secondary-graph state against a frozen stale value and
    // firing wrong corrections (this caused the secondary graphs to visibly "dance"/flash on the
    // first attempt at this).
    // Saved, not only remembered. The overview leaves the composition behind every other screen,
    // and Vico saves the scroll under the key of the state that is alive then, key(N). With a plain
    // remember the trigger came back as 0, key(0) had nothing saved, the scroll started at the end
    // of the axis again, and with the predictions already loaded that end is hours in the future:
    // "now" sat in the middle of the graph after every trip to the wizard, until the next reading.
    var bgViewportResetTrigger by rememberSaveable { mutableIntStateOf(0) }
    val (bgScrollState, bgZoomState) = key(bgViewportResetTrigger) {
        rememberVicoScrollState(
            scrollEnabled = true,
            initialScroll = Scroll.Absolute.End
        ) to rememberVicoZoomState(
            zoomEnabled = true,
            initialZoom = startZoom,
            minZoom = bgMinZoom,
            maxZoom = bgMaxZoom
        )
    }
    // Pre-allocate secondary graph scroll/zoom states (up to MAX_SECONDARY_GRAPHS)
    // These are always created to keep Compose's remember slots stable
    val sec0scroll = rememberVicoScrollState(scrollEnabled = false, initialScroll = Scroll.Absolute.End)
    val sec0zoom = rememberVicoZoomState(zoomEnabled = false, initialZoom = startZoom)
    val sec1scroll = rememberVicoScrollState(scrollEnabled = false, initialScroll = Scroll.Absolute.End)
    val sec1zoom = rememberVicoZoomState(zoomEnabled = false, initialZoom = startZoom)
    val sec2scroll = rememberVicoScrollState(scrollEnabled = false, initialScroll = Scroll.Absolute.End)
    val sec2zoom = rememberVicoZoomState(zoomEnabled = false, initialZoom = startZoom)
    val sec3scroll = rememberVicoScrollState(scrollEnabled = false, initialScroll = Scroll.Absolute.End)
    val sec3zoom = rememberVicoZoomState(zoomEnabled = false, initialZoom = startZoom)
    val sec4scroll = rememberVicoScrollState(scrollEnabled = false, initialScroll = Scroll.Absolute.End)
    val sec4zoom = rememberVicoZoomState(zoomEnabled = false, initialZoom = startZoom)

    // Collect nowTimestamp ONCE so all graphs use the same value (avoids separate recompositions every 30s)
    val nowTimestamp by graphViewModel.nowTimestamp.collectAsStateWithLifecycle()

    // Collect time range ONCE so all graphs use the exact same values in the same frame.
    // Without this, each graph independently collects derivedTimeRange via
    // collectAsStateWithLifecycle(), which can recompose in different frames —
    // causing minTimestamp divergence and scroll misalignment (pixel position
    // maps to different time when x-axis ranges differ).
    val derivedTimeRange by graphViewModel.derivedTimeRange.collectAsStateWithLifecycle()

    // BG's own visible window, sourced from the fixed IOB graph's already-computed visible range
    // (its scroll/zoom are synced to BG's, see the sync LaunchedEffect below) — not from a
    // decoration on BG's own chart, since that was tried and found to break BG's pinch-zoom
    // gesture handling (BG is the only graph with live scrollEnabled/zoomEnabled = true).
    var iobVisibleRange by remember { mutableStateOf<Pair<Double, Double>?>(null) }

    // Settle further before feeding into BG specifically: unlike the secondary graphs (which are
    // non-interactive and unaffected by frequent updates), BG has live pinch-zoom. Updating its
    // axis range on every ~80ms tick during an active gesture kept changing the Y-axis label
    // width/layerDimensions mid-gesture and broke pinch-zoom. Only update once the window has
    // been stable for a bit, i.e. after the gesture ends.
    var iobVisibleRangeSettled by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    LaunchedEffect(Unit) {
        snapshotFlow { iobVisibleRange }
            .debounce(400)
            .collect { iobVisibleRangeSettled = it }
    }

    val bgVisibleTimeRange = derivedTimeRange?.first?.let { minTs ->
        iobVisibleRangeSettled?.let { (minXv, maxXv) ->
            (minTs + (minXv * 60_000).toLong()) to (minTs + (maxXv * 60_000).toLong())
        }
    }

    // Treatment belt graph - non-interactive, synced from BG
    val beltScrollState = rememberVicoScrollState(
        scrollEnabled = false,
        initialScroll = Scroll.Absolute.End
    )
    val beltZoomState = rememberVicoZoomState(
        zoomEnabled = false,
        initialZoom = startZoom
    )

    // Fixed IOB graph - non-interactive, synced from BG
    val iobScrollState = rememberVicoScrollState(scrollEnabled = false, initialScroll = Scroll.Absolute.End)
    val iobZoomState = rememberVicoZoomState(zoomEnabled = false, initialZoom = startZoom)

    // Active graph count — rememberUpdatedState so coroutines always read the latest value
    // without writing to state during composition. Unattached states are no-ops for
    // .zoom()/.scroll(), but we skip them to avoid redundant calls.
    val activeCount by rememberUpdatedState(
        graphConfig.secondaryGraphs.size.coerceAtMost(GraphConfig.MAX_SECONDARY_GRAPHS)
    )

    // All secondary scroll/zoom states in arrays for indexed access (keyed to rebuild if state identity changes)
    val secScrollStates = remember(sec0scroll, sec1scroll, sec2scroll, sec3scroll, sec4scroll) {
        arrayOf(sec0scroll, sec1scroll, sec2scroll, sec3scroll, sec4scroll)
    }
    val secZoomStates = remember(sec0zoom, sec1zoom, sec2zoom, sec3zoom, sec4zoom) {
        arrayOf(sec0zoom, sec1zoom, sec2zoom, sec3zoom, sec4zoom)
    }

    val lifecycleOwner = LocalLifecycleOwner.current

    // Keep the belt, the IOB graph and the active graphs below BG on the scroll and zoom of BG.
    // Keys include ALL state objects, so new state objects (a reset of BG) restart this.
    // One effect does all of it, so our zoom() and scroll() calls never run at the same time. Vico's
    // zoom() holds a lock while it waits, and a second zoom() on the same graph cancels the first one
    // by throwing a CancellationException into its caller. With two effects this silently ended one
    // of them for good, and the graphs below stayed shifted sideways until BG was scrolled again.
    LaunchedEffect(
        bgScrollState, bgZoomState, beltScrollState, beltZoomState,
        iobScrollState, iobZoomState,
        sec0scroll, sec0zoom, sec1scroll, sec1zoom,
        sec2scroll, sec2zoom, sec3scroll, sec3zoom,
        sec4scroll, sec4zoom,
        lifecycleOwner
    ) {
        // Do not report a user interaction from here: the scroll/zoom values also change without the user
        // (viewport reset on a new BG, the prediction nudge, Vico's initial scroll to the end). Real gestures
        // are reported by onScrollOrZoomGesture on the BG chart.
        suspend fun followBg() {
            val scroll = bgScrollState.value
            val zoom = bgZoomState.value
            // BG is not measured yet. Its zoom of 0 would zoom the other graphs fully out.
            if (zoom <= 0f) return
            val count = activeCount
            // Zoom first, then scroll, with no wait in between. Vico's zoom() also scrolls the graph,
            // around its own centre and starting from the scroll it last drew, and that scroll is done
            // when zoom() returns. Our scroll corrects it before the next frame is drawn. A wait here
            // let a frame be drawn with Vico's scroll, the next zoom() started from that wrong value,
            // and during a pinch the graphs drifted sideways (up to an hour near the edge).
            // A zoom that is off only by rounding is left alone: zooming it would make Vico scroll it
            // a tiny bit, which would bring us here again.
            for (state in listOf(beltZoomState, iobZoomState) + secZoomStates.take(count))
                if (abs(state.value - zoom) > zoom * ZOOM_SYNC_TOLERANCE) state.zoom(Zoom.fixed(zoom))
            for (state in listOf(beltScrollState, iobScrollState) + secScrollStates.take(count))
                if (abs(state.value - scroll) > SCROLL_SYNC_TOLERANCE_PX) state.scroll(Scroll.Absolute.pixels(scroll))
        }

        // BG moved: follow it at once, on every frame
        val bgMoved = snapshotFlow { bgScrollState.value to bgZoomState.value }.map { }
        // A graph below changed by itself: check it again when it has settled. Vico moves the scroll of
        // a graph when its content or zoom changes, and cuts it down when its scroll limit (maxValue)
        // gets smaller. The limit is watched too: when it grows back, the scroll stays where it was
        // cut, and nothing else changes that would bring us here.
        val belowChanged = snapshotFlow {
            // Only read states that are attached to a chart (belt + IOB fixed + active secondary)
            val count = activeCount
            buildList {
                add(Triple(beltScrollState.value, beltScrollState.maxValue, beltZoomState.value))
                add(Triple(iobScrollState.value, iobScrollState.maxValue, iobZoomState.value))
                for (i in 0 until count) add(Triple(secScrollStates[i].value, secScrollStates[i].maxValue, secZoomStates[i].value))
            }
        }.debounce(100).map { }
        merge(bgMoved, belowChanged).conflate().collect { followBg() }
    }

    // Custom panel states — collected here (not inside the loop) to satisfy Compose composition rules
    val modesState by graphViewModel.modesFlow.collectAsStateWithLifecycle()
    val pulseState by graphViewModel.pulseFlow.collectAsStateWithLifecycle()
    val tirState by graphViewModel.tirFlow.collectAsStateWithLifecycle()
    // Auto-scroll when new BG value arrives
    val bgInfoState by graphViewModel.bgInfoState.collectAsStateWithLifecycle()
    val predictions by graphViewModel.predictionsFlow.collectAsStateWithLifecycle()
    val dateUtil = LocalDateUtil.current
    var lastBgTimestamp by remember { mutableLongStateOf(0L) }

    LaunchedEffect(bgInfoState.bgInfo?.timestamp, lifecycleOwner) {
        val newTimestamp = bgInfoState.bgInfo?.timestamp ?: return@LaunchedEffect
        val showPredictions = SeriesType.PREDICTIONS in graphConfig.bgOverlays
        if (lastBgTimestamp != 0L && newTimestamp > lastBgTimestamp) {
            // Skip auto-reset while user is interacting with the graph
            val sinceInteraction = dateUtil.now() - graphViewModel.lastInteractionMs
            if (sinceInteraction < INTERACTION_GRACE_MS) {
                lastBgTimestamp = newTimestamp
                return@LaunchedEffect
            }
            val timeRange = derivedTimeRange
            if (showPredictions && predictions.isNotEmpty() && timeRange != null) {
                // Scroll so "now + 3h" is at the right edge of viewport
                val (minTimestamp, _) = timeRange
                val nowX = timestampToX(dateUtil.now(), minTimestamp)
                bgScrollState.animateScroll(Scroll.Absolute.x(nowX + PREDICTION_VIEWPORT_FUTURE_BIAS_MINUTES, bias = 1f))
            } else {
                // No predictions - scroll to end
                bgScrollState.animateScroll(Scroll.Absolute.End)
            }
            // Reset scroll+zoom to their defaults by recreating the state objects (see
            // bgViewportResetTrigger doc above) instead of driving VicoZoomState.zoom(Zoom) to an
            // absolute target, which was found to land on the wrong zoom/scroll combination.
            bgViewportResetTrigger++
        }
        lastBgTimestamp = newTimestamp
    }

    // After a reset, the recreated bgScrollState defaults to Scroll.Absolute.End. If predictions
    // are visible, nudge it further so "now + 2h" sits at the right edge instead, leaving room to
    // see the forecast — same positioning as before, reapplied once the fresh scrollState (a new
    // instance, since it's keyed on bgViewportResetTrigger too) is composed and ready.
    // Once per reset: the trigger survives a trip to another screen (see above), and so must the
    // fact that this reset was handled, or coming back would nudge the restored scroll away from
    // where the user left it.
    var nudgedResetTrigger by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(bgViewportResetTrigger, bgScrollState) {
        if (bgViewportResetTrigger == nudgedResetTrigger) return@LaunchedEffect
        val showPredictions = SeriesType.PREDICTIONS in graphConfig.bgOverlays
        val timeRange = derivedTimeRange
        // A whole axis that fits in the start window (a short history) has nothing to scroll. maxValue then
        // stays 0, and the wait below never ended: the scroll came later on its own, during a pinch (#5418).
        if (showPredictions && predictions.isNotEmpty() && timeRange != null && axisLongerThan(timeRange, startWindowMinutes)) {
            // Vico drops a scroll on a state the chart has not measured yet, with no error. That is
            // the case on return from another screen with a new reading waiting: the model producer
            // is new, the chart shows its placeholder until the first model is built, and the reading
            // bumps the trigger inside that window. The fresh state then stayed at the end of the axis,
            // "now" in the middle. maxValue is set by the first measurement, so wait for it.
            snapshotFlow { bgScrollState.maxValue }.first { it > 0f }
            val (minTimestamp, _) = timeRange
            val nowX = timestampToX(dateUtil.now(), minTimestamp)
            bgScrollState.animateScroll(Scroll.Absolute.x(nowX + 120.0, bias = 1f))
        }
        // Only after the scroll is done. Leaving the overview during the wait cancels this effect,
        // and the scroll must then run again on return, not count as handled.
        nudgedResetTrigger = bgViewportResetTrigger
    }

    // With the glass look the main graph (belt + BG chart) is one glass card and each extra
    // strip below it gets its own. Without it the graphs keep today's stitched layout.
    val glass = LocalOverviewGlass.current
    // Classic pulls the BG chart up 16.dp over the belt so the belt's invisible axis band is
    // covered and the charts share one time axis. Glass shows the card edge, so the same move
    // has to reclaim the height as well — a bare offset would leave empty glass under the chart.
    val stitchBg = if (glass.enabled) {
        Modifier.pullUpOverPrevious(16.dp)
    } else {
        Modifier.offset(y = (-16).dp)
    }
    val stitchStrip = if (glass.enabled) Modifier else Modifier.offset(y = (-8).dp)
    // Set by the BG graph, read by every graph
    val inspect = remember { GraphInspectState() }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                start = OverviewGlassSideInset,
                end = OverviewGlassSideInset,
                // Glass keeps a small gap above the main graph so its border does not touch the
                // status cards. Classic keeps the old 8.dp on both sides.
                top = if (glass.enabled) AapsSpacing.small else 8.dp,
                bottom = 8.dp
            )
            .closesInspectPillOnTouch(inspect),
        verticalArrangement = if (glass.enabled) Arrangement.spacedBy(AapsSpacing.medium) else Arrangement.Top
    ) {
        // Main graph card: treatment belt + BG chart share the time axis and stay one unit.
        // When the glass look is on the card edge is visible, so the belt gets no extra top
        // padding and its axis gutters shrink — the colored strip starts right under the edge.
        var editingBgOverlays by remember { mutableStateOf(false) }
        // The graph is drawn, so a screen reader gets nothing from it at all - a chart contributes
        // no semantics node of its own. Describe it instead: the recent readings newest first,
        // because the current value is what matters most and a listener may stop there, plus what
        // is on board. The description goes on the graph itself rather than the Box, so the edit
        // button beside it stays a separate control.
        val bgReadings by graphViewModel.bgReadingsFlow.collectAsStateWithLifecycle()
        val profileUtil = LocalProfileUtil.current
        val decimalFormatter = LocalDecimalFormatter.current
        val recentValues = remember(bgReadings, profileUtil.units) {
            // BgDataPoint.value is ALREADY in the user's units, so it must not be converted again -
            // only formatted. The unit decides the decimals; the "detect" helpers guess that from
            // the magnitude and would read a very high mmol/l reading as mg/dl.
            newestReadings(bgReadings, RECENT_VALUES_SPOKEN)
                .joinToString(", ") {
                    if (profileUtil.units == GlucoseUnit.MGDL) decimalFormatter.to0Decimal(it.value)
                    else decimalFormatter.to1Decimal(it.value)
                }
        }
        val graphDescription = when {
            recentValues.isEmpty()                 -> null
            iobText != null && cobText != null     -> stringResource(
                UiStrings.a11y_bg_graph_summary,
                recentValues,
                stringResource(InterfacesStrings.confirmation_line, stringResource(CoreUiStrings.iob), iobText),
                stringResource(InterfacesStrings.confirmation_line, stringResource(CoreUiStrings.cob), cobText)
            )

            else                                   -> stringResource(UiStrings.a11y_bg_graph_summary_values_only, recentValues)
        }

        // The predicted curves are drawn and nothing else on the screen states them, so they were
        // out of reach entirely. Each curve gets one sentence naming where it is heading, which is
        // what a listener can actually hold in their head - reading a whole series of points back
        // would be unusable. Reported as the biggest excursion from the current glucose rather than
        // the final point, because a curve that dips to 3.2 before settling at 6.0 matters for the
        // dip, and that is the reading of "heading up to" or "down to" a user means.
        val currentValue = remember(bgReadings) { newestReadings(bgReadings, 1).firstOrNull()?.value }
        val unitLabel = if (profileUtil.units == GlucoseUnit.MMOL) stringResource(CoreUiStrings.mmol) else stringResource(CoreUiStrings.mgdl)
        // Nothing is said about curves the user has switched off the graph.
        val predictionsVisible = SeriesType.PREDICTIONS in graphConfig.bgOverlays
        val predictionExtremes = remember(predictions, currentValue, predictionsVisible) {
            if (!predictionsVisible || currentValue == null) emptyList()
            else PREDICTION_SPOKEN_ORDER.mapNotNull { (type, name) ->
                predictionExtreme(predictions.filter { it.type == type }.map { it.value }, currentValue)
                    ?.let { (value, direction) -> Triple(name, value, direction) }
            }
        }
        // map, not joinToString: the latter is not inline, so a @Composable call cannot sit in its
        // lambda. The finished sentences are joined afterwards, as the graph summary joins its values.
        val predictionSentences = predictionExtremes.map { (name, value, direction) ->
            // BgDataPoint.value is ALREADY in the user's units, as above: format, never convert.
            val shown = stringResource(
                CoreUiStrings.value_with_unit,
                if (profileUtil.units == GlucoseUnit.MGDL) decimalFormatter.to0Decimal(value) else decimalFormatter.to1Decimal(value),
                unitLabel
            )
            when (direction) {
                PredictionDirection.UP   -> stringResource(UiStrings.a11y_prediction_rises, stringResource(name), shown)
                PredictionDirection.DOWN -> stringResource(UiStrings.a11y_prediction_falls, stringResource(name), shown)
                PredictionDirection.FLAT -> stringResource(UiStrings.a11y_prediction_flat, stringResource(name), shown)
            }
        }
        val predictionDescription =
            if (predictionSentences.isEmpty()) null
            else stringResource(UiStrings.a11y_predictions, predictionSentences.joinToString(" "))

        OverviewGlassPanel(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = if (glass.enabled) {
                PaddingValues(start = AapsSpacing.small, end = AapsSpacing.small, top = 0.dp, bottom = AapsSpacing.small)
            } else {
                PaddingValues(AapsSpacing.small)
            }
        ) { panelModifier ->
            // A Box, so the pill is drawn over the graphs from their top. Without the glass card the panel
            // adds no Box of its own, and the pill was put below the graphs.
            Box(modifier = panelModifier.fillMaxWidth()) {
            Column(modifier = Modifier.fillMaxWidth()) {
                TreatmentBeltGraphCompose(
                    viewModel = graphViewModel,
                    inspect = inspect,
                    scrollState = beltScrollState,
                    zoomState = beltZoomState,
                    derivedTimeRange = derivedTimeRange,
                    nowTimestamp = nowTimestamp,
                    compactFill = glass.enabled,
                    modifier = Modifier
                        .fillMaxWidth()
                        .graphInspectTouch(inspect)
                )
                // Outer box carries the stitch (offset or pull-up). The clickable sits on an
                // inner box so its hit area follows the chart when the pull-up places it higher.
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(stitchBg)
                ) {
                    Box(
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        BgGraphCompose(
                            viewModel = graphViewModel,
                            bgOverlays = graphConfig.bgOverlays,
                            scrollState = bgScrollState,
                            zoomState = bgZoomState,
                            derivedTimeRange = derivedTimeRange,
                            nowTimestamp = nowTimestamp,
                            visibleTimeRange = bgVisibleTimeRange,
                            inspect = inspect,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(graphConfig.bgHeight.dp)
                                // While the pill is held, the finger moves the pill and the graph stays
                                .graphInspectTouch(inspect)
                                .onScrollOrZoomGesture(graphViewModel::onGraphInteraction)
                                .then(
                                    if (graphDescription != null) Modifier.semantics { contentDescription = graphDescription }
                                    else Modifier
                                )
                        )
                        if (!isSimpleMode) GraphEditButton(
                            onClick = { editingBgOverlays = true },
                            modifier = Modifier.align(Alignment.TopEnd)
                        )
                    }
                }
            }
            // Own composable, so a finger move does not recompose this section
            GraphInspectOverlay(
                inspect = inspect,
                graphViewModel = graphViewModel,
                bgReadings = bgReadings,
                minTimestamp = derivedTimeRange?.first,
                modifier = Modifier
                    .fillMaxWidth()
                    .offset(y = INSPECT_PILL_OFFSET)
                    .padding(top = 2.dp, start = 36.dp, end = 36.dp)
            )
            }
        }
        // A node of its own rather than more text on the graph above, so a listener reaches the
        // readings first and swipes once to decide whether she wants the forecast, instead of having
        // to sit through it every time. It needs real bounds to be reachable at all, hence a 1 dp
        // strip: invisible on screen, present in the accessibility tree.
        predictionDescription?.let { description ->
            Spacer(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .semantics { contentDescription = description }
            )
        }
        if (editingBgOverlays) {
            GraphSeriesBottomSheet(
                title = stringResource(CoreUiStrings.graph_bg),
                selectedSeries = graphConfig.bgOverlays,
                availableSeries = BG_OVERLAY_SERIES,
                height = graphConfig.bgHeight,
                onHeightChange = { h ->
                    graphViewModel.updateGraphConfig(graphConfig.copy(bgHeight = h))
                },
                onToggle = { type ->
                    val current = graphConfig.bgOverlays.toMutableList()
                    if (type in current) current.remove(type) else current.add(type)
                    graphViewModel.updateGraphConfig(graphConfig.copy(bgOverlays = current))
                },
                onDismiss = { editingBgOverlays = false }
            )
        }
        // Fixed IOB graph (Graph 1) with optional Activity overlay
        var editingIobOverlays by remember { mutableStateOf(false) }
        if (graphConfig.showIobGraph) {
            OverviewGlassPanel(modifier = Modifier.fillMaxWidth().then(stitchStrip)) { panelModifier ->
            Box(
                modifier = panelModifier.fillMaxWidth()
            ) {
                SecondaryGraphCompose(
                    viewModel = graphViewModel,
                    seriesTypes = listOf(SeriesType.IOB),
                    scrollState = iobScrollState,
                    zoomState = iobZoomState,
                    derivedTimeRange = derivedTimeRange,
                    nowTimestamp = nowTimestamp,
                    activityOverlay = SeriesType.ACTIVITY in graphConfig.iobOverlays,
                    basalOverlay = SeriesType.BASAL in graphConfig.iobOverlays,
                    onVisibleRangeChanged = { iobVisibleRange = it },
                    inspect = inspect,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(graphConfig.iobHeight.dp)
                )
                val iobHeaderColors = rememberSeriesColors()
                val iobHeaderSep = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                val iobHeaderBasalColor = AapsTheme.elementColors.tempBasal
                val iobHeaderParts = buildList {
                    add(stringResource(CoreUiStrings.iob) to iobHeaderColors.iob)
                    if (SeriesType.BASAL in graphConfig.iobOverlays) {
                        add(stringResource(CoreUiStrings.basal_shortname) to iobHeaderBasalColor)
                    }
                    if (SeriesType.ACTIVITY in graphConfig.iobOverlays) {
                        add(stringResource(CoreUiStrings.activity_shortname) to iobHeaderColors.activity)
                    }
                }
                Text(
                   text = coloredSeriesLabel(iobHeaderParts, iobHeaderSep),
                   style = MaterialTheme.typography.labelSmall,
                   modifier = Modifier
                       .align(Alignment.TopStart)
                       .padding(start = 36.dp, top = 2.dp)
                )
                if (!isSimpleMode) GraphEditButton(
                    onClick = { editingIobOverlays = true },
                    modifier = Modifier.align(Alignment.TopEnd)
                )
            }
            }
            if (editingIobOverlays) {
                GraphSeriesBottomSheet(
                    title = stringResource(CoreUiStrings.iob),
                    selectedSeries = graphConfig.iobOverlays,
                    availableSeries = listOf(SeriesType.BASAL, SeriesType.ACTIVITY),
                    height = graphConfig.iobHeight,
                    onHeightChange = { h ->
                        graphViewModel.updateGraphConfig(graphConfig.copy(iobHeight = h))
                    },
                    onToggle = { type ->
                        val current = graphConfig.iobOverlays.toMutableList()
                        if (type in current) current.remove(type) else current.add(type)
                        graphViewModel.updateGraphConfig(graphConfig.copy(iobOverlays = current))
                    },
                    onRemoveGraph = {
                        // Keep iobOverlays as they are so a later restore brings back the same
                        // BAS / ACT choice instead of the defaults.
                        graphViewModel.updateGraphConfig(graphConfig.copy(showIobGraph = false))
                        editingIobOverlays = false
                    },
                    onDismiss = { editingIobOverlays = false }
                )
            }
        }
        // Secondary graphs — config-driven (labels start at "Graph 2")
        var editingGraphIndex by remember { mutableIntStateOf(-1) }
        for (i in 0 until activeCount) {
            val secondary = graphConfig.secondaryGraphs[i]
            val customType = secondary.series.firstOrNull {
                it in AIMI_SERIES || it == SeriesType.PULSE || it == SeriesType.BOOST
            }
            // MHS and BOOST render nothing when BOOST is not the active algorithm.
            // Skip the glass frame too, so an empty slot never paints an empty card.
            if (isHiddenSecondarySlot(secondary, isBoostActive)) continue
            OverviewGlassPanel(modifier = Modifier.fillMaxWidth().then(stitchStrip)) { panelModifier ->
            Box(modifier = panelModifier.fillMaxWidth()) {
                when (customType) {
                    SeriesType.MODES -> {
                        // FIX: pass onLongPress → interceptLongPress uses Initial pass
                        // so it fires BEFORE OutlinedButtons consume the gesture
                        ModesPanel(
                            events = modesState.events,
                            onRunEvent = { eventId, carbsText -> graphViewModel.runAutomationEvent(eventId, carbsText) },
                            onLongPress = if (!isSimpleMode) ({ editingGraphIndex = i }) else null,
                            modifier = Modifier.fillMaxWidth().height(secondary.height.dp)
                        )
                    }

                    SeriesType.PULSE -> {
                        // FIX: pass onLongPress → combinedClickable on Card handles both
                        PulsePanel(
                            state = pulseState,
                            onLongPress = if (!isSimpleMode) ({ editingGraphIndex = i }) else null,
                            modifier = Modifier.fillMaxWidth().height(secondary.height.dp)
                        )
                    }

                    SeriesType.TIR -> {
                        TirPanel(
                            state = tirState,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(secondary.height.dp)
                                .then(
                                    if (!isSimpleMode) Modifier.combinedClickable(
                                        onClick = {},
                                        onLongClick = { editingGraphIndex = i }
                                    ) else Modifier
                                )
                        )
                    }

                    SeriesType.BOOST -> {
                        val boostState by graphViewModel.boostPanelFlow.collectAsStateWithLifecycle()
                        BoostDataCard(
                            state = boostState,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(secondary.height.dp)
                                .then(
                                    if (!isSimpleMode) Modifier.combinedClickable(
                                        onClick = {},
                                        onLongClick = { editingGraphIndex = i }
                                    ) else Modifier
                                )
                        )
                    }

                    else             -> {
                        SecondaryGraphCompose(
                                viewModel = graphViewModel,
                                inspect = inspect,
                                seriesTypes = secondary.series,
                                scrollState = secScrollStates[i],
                                zoomState = secZoomStates[i],
                                derivedTimeRange = derivedTimeRange,
                                nowTimestamp = nowTimestamp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(secondary.height.dp)
                            )
                            val secHeaderColors = rememberSeriesColors()
                            val secHeaderSep = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                            val secHeaderParts = secondary.series.map { s ->
                                stringResource(seriesShortNameId(s)) to secHeaderColors.colorFor(s)
                            }
                            Text(
                                text = coloredSeriesLabel(secHeaderParts, secHeaderSep),
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .padding(start = 36.dp, top = 2.dp)
                            )
                    }
                }
                if (!isSimpleMode) GraphEditButton(
                    onClick = { editingGraphIndex = i },
                    modifier = Modifier.align(Alignment.TopEnd)
                )
            }
            }
        }
        if (editingGraphIndex >= 0 && editingGraphIndex < activeCount) {
            // Read once. The lambdas below can run after the sheet has closed and the index is
            // already -1: NumberInputRow saves a focused field when it leaves the screen.
            val index = editingGraphIndex
            val editing = graphConfig.secondaryGraphs[index]
            GraphSeriesBottomSheet(
                title = stringResource(
                    CoreUiStrings.graph_number,
                    secondaryGraphDisplayNumber(editingGraphIndex, graphConfig.secondaryGraphs, isBoostActive),
                ),
                selectedSeries = editing.series,
                availableSeries = configurableSeries,
                height = editing.height,
                onHeightChange = { h ->
                    // The current config, not the captured one: after "Remove graph" the captured
                    // config still holds the removed graph, and writing it back would restore it.
                    withSecondaryGraphHeight(graphViewModel.graphConfigFlow.value, index, editing.series, h)
                        ?.let { graphViewModel.updateGraphConfig(it) }
                },
                onToggle = { type ->
                    val graphs = graphConfig.secondaryGraphs.toMutableList()
                    val current = graphs[index].series.toMutableList()
                    if (type in current) {
                        current.remove(type)
                    } else {
                        current.add(type)
                        if (current.size > 5) current.removeAt(0) // FIFO: drop oldest
                    }
                    if (current.isEmpty()) {
                        // Auto-remove graph when all series deselected
                        graphs.removeAt(index)
                        editingGraphIndex = -1
                    } else {
                        graphs[index] = graphs[index].copy(series = current)
                    }
                    graphViewModel.updateGraphConfig(graphConfig.copy(secondaryGraphs = graphs))
                },
                onRemoveGraph = {
                    val graphs = graphConfig.secondaryGraphs.toMutableList()
                    graphs.removeAt(index)
                    editingGraphIndex = -1
                    graphViewModel.updateGraphConfig(graphConfig.copy(secondaryGraphs = graphs))
                },
                onDismiss = { editingGraphIndex = -1 }
            )
        }
        // Add graph button (hidden in simple mode).
        // Hidden MHS/BOOST slots do not count toward the max, so they cannot block adding.
        // The fixed IOB strip is not a secondary slot: restoring it stays possible even when
        // every secondary slot is full.
        val visibleSecondaryCount = graphConfig.secondaryGraphs
            .take(GraphConfig.MAX_SECONDARY_GRAPHS)
            .count { !isHiddenSecondarySlot(it, isBoostActive) }
        val canAddSecondary = visibleSecondaryCount < GraphConfig.MAX_SECONDARY_GRAPHS
        val canRestoreIob = !graphConfig.showIobGraph
        if (!isSimpleMode && (canAddSecondary || canRestoreIob)) {
            var showAddSheet by remember { mutableStateOf(false) }
            TextButton(
                onClick = { showAddSheet = true },
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(CoreUiStrings.graph_add), style = MaterialTheme.typography.labelMedium)
            }
            if (showAddSheet) {
                var newGraphSeries by remember { mutableStateOf(emptyList<SeriesType>()) }
                var newGraphHeight by remember { mutableIntStateOf(GraphConfig.DEFAULT_GRAPH_HEIGHT_DP) }
                val restoreIobLabel = if (canRestoreIob) {
                    stringResource(CoreUiStrings.graph_restore_iob)
                } else {
                    null
                }
                GraphSeriesBottomSheet(
                    title = stringResource(CoreUiStrings.graph_new),
                    selectedSeries = newGraphSeries,
                    availableSeries = if (canAddSecondary) configurableSeries else emptyList(),
                    height = newGraphHeight,
                    onHeightChange = { newGraphHeight = it },
                    onToggle = { type ->
                        val current = newGraphSeries.toMutableList()
                        if (type in current) {
                            current.remove(type)
                        } else {
                            current.add(type)
                            if (current.size > 5) current.removeAt(0)
                        }
                        newGraphSeries = current
                    },
                    fixedGraphChipLabel = restoreIobLabel,
                    onAddFixedGraph = if (canRestoreIob) {
                        {
                            // Only flip the strip back on. iobOverlays stay as the user left them
                            // so BAS / ACT come back the same way after Remove.
                            graphViewModel.updateGraphConfig(graphConfig.copy(showIobGraph = true))
                            newGraphSeries = emptyList()
                            newGraphHeight = GraphConfig.DEFAULT_GRAPH_HEIGHT_DP
                            showAddSheet = false
                        }
                    } else {
                        null
                    },
                    onDismiss = {
                        if (newGraphSeries.isNotEmpty() && canAddSecondary) {
                            // Free a slot first if hidden entries are holding one.
                            val graphs = compactHiddenSecondarySlots(
                                graphConfig.secondaryGraphs,
                                isBoostActive,
                            ).toMutableList()
                            if (graphs.size < GraphConfig.MAX_SECONDARY_GRAPHS) {
                                graphs.add(SecondaryGraph(newGraphSeries, newGraphHeight))
                                graphViewModel.updateGraphConfig(graphConfig.copy(secondaryGraphs = graphs))
                            }
                        }
                        newGraphSeries = emptyList()
                        newGraphHeight = GraphConfig.DEFAULT_GRAPH_HEIGHT_DP
                        showAddSheet = false
                    }
                )
            }
        }
        // Spacer so the last graph / Add button isn't covered by QuickLaunch toolbar
        Spacer(Modifier.height(48.dp + overlaidBarsHeight))
    }
}

/**
 * The [count] newest readings, newest first.
 *
 * Sorted here rather than trusted: the graph data comes newest first, and reading it as oldest
 * first made the screen reader speak the readings from 24 hours ago instead of the current ones.
 */
internal fun newestReadings(readings: List<BgDataPoint>, count: Int): List<BgDataPoint> =
    readings.sortedByDescending { it.timestamp }.take(count)

/**
 * [config] with the height of secondary graph [index] set to [height], or null when that graph no
 * longer shows [expectedSeries].
 *
 * The height field saves its text when the settings sheet closes, so this can run after the graph
 * was removed. Then [index] points to another graph, or to nothing, and nothing may be written.
 * Graphs have no id, so the graph is recognised by its series. The height is not compared: quick
 * taps on the +/- buttons can arrive before the screen has caught up with the previous one.
 * With two graphs showing the same series, the other one could get the height. That is harmless.
 */
internal fun withSecondaryGraphHeight(config: GraphConfig, index: Int, expectedSeries: List<SeriesType>, height: Int): GraphConfig? {
    val graph = config.secondaryGraphs.getOrNull(index) ?: return null
    if (graph.series != expectedSeries) return null
    val graphs = config.secondaryGraphs.toMutableList()
    graphs[index] = graph.copy(height = height)
    return config.copy(secondaryGraphs = graphs)
}

// =========================================================================
// Graph label generation
// =========================================================================

/** Build a per-segment colored label so each shortname matches its line color in the graph. */
private fun coloredSeriesLabel(
    parts: List<Pair<String, Color>>,
    separatorColor: Color
): AnnotatedString = buildAnnotatedString {
    parts.forEachIndexed { i, (text, color) ->
        if (i > 0) withStyle(SpanStyle(color = separatorColor)) { append(" / ") }
        withStyle(SpanStyle(color = color)) { append(text) }
    }
}

/** String resource ID for the short name of a series type */
private fun seriesShortNameId(type: SeriesType): TextRef = when (type) {
    SeriesType.IOB             -> CoreUiStrings.iob
    SeriesType.ABS_IOB         -> CoreUiStrings.abs_insulin_shortname
    SeriesType.COB             -> CoreUiStrings.cob
    SeriesType.BGI             -> CoreUiStrings.bgi_shortname
    SeriesType.DEVIATIONS      -> CoreUiStrings.deviation_shortname
    SeriesType.SENSITIVITY     -> CoreUiStrings.sensitivity_shortname
    SeriesType.VAR_SENSITIVITY -> CoreUiStrings.variable_sensitivity_shortname
    SeriesType.DEV_SLOPE       -> CoreUiStrings.devslope_shortname
    SeriesType.HEART_RATE      -> CoreUiStrings.heartRate_shortname
    SeriesType.STEPS           -> CoreUiStrings.steps_shortname
    SeriesType.ACTIVITY        -> CoreUiStrings.activity_shortname
    SeriesType.PREDICTIONS     -> CoreUiStrings.predictions_shortname
    SeriesType.BASAL           -> CoreUiStrings.basal_shortname
    SeriesType.MODES           -> CoreUiStrings.modes_series_shortname
    SeriesType.PULSE           -> CoreUiStrings.pulse_series_shortname
    SeriesType.TIR             -> CoreUiStrings.tir_series_shortname
    SeriesType.BOLUS           -> CoreUiStrings.graph_series_smb
    SeriesType.IOB_THRESHOLD   -> CoreUiStrings.iob_threshold_shortname
    SeriesType.FINAL_ISF       -> CoreUiStrings.final_isf_shortname
    SeriesType.ACCE_ISF        -> CoreUiStrings.acce_isf_shortname
    SeriesType.BG_ISF          -> CoreUiStrings.bg_isf_shortname
    SeriesType.PP_ISF          -> CoreUiStrings.pp_isf_shortname
    SeriesType.DURA_ISF        -> CoreUiStrings.dura_isf_shortname
    SeriesType.BOOST           -> CoreUiStrings.boost
    SeriesType.MHS             -> CoreUiStrings.mhs
}

/** String resource ID for the full name of a series type, for the graph settings where there is room (#5336) */
private fun seriesNameId(type: SeriesType): TextRef = when (type) {
    SeriesType.IOB             -> CoreUiStrings.graph_series_iob
    SeriesType.ABS_IOB         -> CoreUiStrings.graph_series_abs_insulin
    SeriesType.COB             -> CoreUiStrings.graph_series_cob
    SeriesType.BGI             -> CoreUiStrings.graph_series_bgi
    SeriesType.DEVIATIONS      -> CoreUiStrings.graph_series_deviations
    SeriesType.SENSITIVITY     -> CoreUiStrings.graph_series_sensitivity
    SeriesType.VAR_SENSITIVITY -> CoreUiStrings.graph_series_variable_sens
    SeriesType.DEV_SLOPE       -> CoreUiStrings.graph_series_deviation_slope
    SeriesType.HEART_RATE      -> CoreUiStrings.graph_series_heart_rate
    SeriesType.STEPS           -> CoreUiStrings.graph_series_steps
    SeriesType.ACTIVITY        -> CoreUiStrings.graph_series_activity
    SeriesType.PREDICTIONS     -> CoreUiStrings.graph_series_predictions
    // The series of this branch have no long name yet
    else                       -> seriesShortNameId(type)
}

// =========================================================================
// Custom panel composables (MODES, PULSE, TIR)
//
// MODES and TIR are internal rather than private: the panel height test lays
// them out directly, at the sizes the height row offers.
// =========================================================================

@Composable
internal fun ModesPanel(
    events: List<AutomationEventData>,
    onRunEvent: (eventId: String, carbsText: String) -> Unit,
    onLongPress: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    // FIX: was missing — pendingEvent must be declared here
    var pendingEvent by remember { mutableStateOf<AutomationEventData?>(null) }

    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = modifier
            .padding(horizontal = 8.dp, vertical = 4.dp)
            // FIX: replaced detectTapGestures (Main pass, blocked by buttons)
            // with interceptLongPress (Initial pass, fires before buttons consume)
            .interceptLongPress(enabled = onLongPress != null, onLongPress = onLongPress ?: {})
    ) {
        if (events.isEmpty()) {
            Text(
                text = "—",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f)
            )
        } else {
            // Rows of five share the panel height, so a taller panel gives taller buttons
            // instead of empty space under them. The FlowRow this replaces kept every button
            // at 32 dp, and a flow row cannot stretch its rows to fill the panel.
            for (row in events.take(10).chunked(5)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth().weight(1f)
                ) {
                    for (event in row) {
                        OutlinedButton(
                            onClick = { pendingEvent = event },
                            border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline),
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                            modifier = Modifier.weight(1f).fillMaxHeight()
                        ) {
                            Text(
                                text = event.title,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }
        }
    }

    pendingEvent?.let { event ->
        // Reset when a different button opens the dialog. The field is always optional and is
        // never remembered across presses: meals differ too much for a last value to be right.
        var carbsText by remember(event) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { pendingEvent = null },
            title = { Text(event.title) },
            text = {
                Column {
                    Text(stringResource(CoreUiStrings.run_event_question, event.title))
                    Spacer(modifier = Modifier.height(16.dp))
                    MealCarbsField(
                        value = carbsText,
                        onValueChange = { carbsText = it }
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    onRunEvent(event.id, carbsText)
                    pendingEvent = null
                }) { Text(stringResource(CoreUiStrings.ok)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingEvent = null }) {
                    Text(stringResource(CoreUiStrings.cancel))
                }
            }
        )
    }
}

@Composable
private fun PulsePanel(
    state: PulseUiState,
    onLongPress: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val screenOpener = LocalScreenOpener.current
    // FIX: was missing — hypoColor must be declared here
    val hypoColor = Color(0xFFD50000)

    Card(
        // FIX: Card has no onClick → combinedClickable on modifier handles both
        // tap (navigate to detail) and long press (edit graph)
        modifier = modifier
            .padding(bottom = 4.dp)
            .combinedClickable(
                // The card keeps showing the pulse numbers on every target. Only the tap that opens
                // the detail screen is Android-only, and on a target without it the tap does nothing.
                onClick = { screenOpener.open("app.aaps.plugins.aps.openAPSAIMI.advisor.pulse.AimiPulseDetailActivity") },
                onLongClick = { onLongPress?.invoke() }
            ),
        colors = CardDefaults.cardColors(containerColor = Color.Transparent),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
            if (state.titleText.isNotEmpty()) {
                Text(
                    text = state.titleText,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (state.isHypoRisk) hypoColor else MaterialTheme.colorScheme.onSurface
                )
            }
            if (state.summaryText.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = state.summaryText,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 4
                )
            }
            if (state.metaText.isNotEmpty()) {
                Spacer(Modifier.height(3.dp))
                Text(
                    text = state.metaText,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                )
            }
            if (state.hintText.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = state.hintText,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f)
                )
            }
        }
    }
}

@Composable
internal fun TirPanel(
    state: TirUiState,
    modifier: Modifier = Modifier
) {
    val colorVeryLow  = Color(0xFFD50000)
    val colorLow      = Color(0xFFFF6D00)
    val colorInRange  = Color(0xFF00C853)
    val colorHigh     = Color(0xFFFFD600)
    val colorVeryHigh = Color(0xFFD50000)

    Column(
        modifier = modifier.padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Text(
            text = stringResource(CoreUiStrings.tir_series_shortname),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
        )
        Spacer(Modifier.height(4.dp))
        if (state.readingCount == 0) {
            Text(
                text = "—",
                style = MaterialTheme.typography.bodySmall.copy(
                    fontSize = TextUnit(9f, TextUnitType.Sp)
                ),
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f)
            )
        } else {
            val segments = listOf(
                state.veryLow  to colorVeryLow,
                state.low      to colorLow,
                state.inRange  to colorInRange,
                state.high     to colorHigh,
                state.veryHigh to colorVeryHigh
            )
            // Color bar — takes the height the panel has left, so a taller panel shows a taller
            // bar instead of empty space, and the labels stay under it.
            TirColorBar(
                segments = segments,
                modifier = Modifier.fillMaxWidth().weight(1f)
            )
            Spacer(Modifier.height(2.dp))
            // Percentage labels
            Row(modifier = Modifier.fillMaxWidth()) {
                for ((fraction, color) in segments) {
                    if (fraction > 0f) {
                        Box(modifier = Modifier.weight(fraction)) {
                            val pct = (fraction).toInt()
                            if (fraction >= 0.05f) {
                                Text(
                                    text = "$pct%",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontSize = TextUnit(9f, TextUnitType.Sp)
                                    ),
                                    color = color,
                                    modifier = Modifier.align(Alignment.Center)
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = formatTemplate("Avg %.0f mg/dL · A1C %.1f%%", listOf(state.avgMgDl, state.a1c)),
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = TextUnit(9f, TextUnitType.Sp)
                ),
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
            )
        }
    }
}

/**
 * The coloured TIR bar.
 *
 * It draws at the height it is given, so the caller decides how tall the bar is - the panel hands
 * it the height no other row needs. Each segment is as wide as its share of the readings.
 *
 * @param segments each range with its share of the readings (0..100) and its colour
 */
@Composable
internal fun TirColorBar(
    segments: List<Pair<Float, Color>>,
    modifier: Modifier = Modifier
) {
    Row(modifier = modifier) {
        for ((fraction, color) in segments) {
            if (fraction > 0f) {
                Box(
                    modifier = Modifier
                        .weight(fraction)
                        .fillMaxHeight()
                        .background(color)
                )
            }
        }
    }
}

// =========================================================================
// Graph series bottom sheet
// =========================================================================

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun GraphSeriesBottomSheet(
    title: String,
    selectedSeries: List<SeriesType>,
    availableSeries: List<SeriesType>,
    height: Int,
    onHeightChange: (Int) -> Unit,
    onToggle: (SeriesType) -> Unit,
    onDismiss: () -> Unit,
    onRemoveGraph: (() -> Unit)? = null,
    /** Label for a chip that restores a fixed graph (IOB/BAS), not a new secondary. */
    fixedGraphChipLabel: String? = null,
    onAddFixedGraph: (() -> Unit)? = null,
) {
    // Buffer height locally — committing on every keystroke crashed the parent
    // composition (Vico SubcomposeLayout + IME insets re-measurement raced with
    // the live height change). Commit only on dismiss.
    var pendingHeight by remember(height) { mutableIntStateOf(height) }
    val flushAndDismiss = {
        if (pendingHeight != height) onHeightChange(pendingHeight)
        onDismiss()
    }
    val sheetState = rememberModalBottomSheetState()
    ModalBottomSheet(
        onDismissRequest = flushAndDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium
                )
                if (onRemoveGraph != null) {
                    TextButton(onClick = onRemoveGraph) {
                        Icon(Icons.Filled.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(CoreUiStrings.remove))
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            NumberInputRow(
                labelRef = CoreUiStrings.graph_height,
                value = pendingHeight.toDouble(),
                onValueChange = { pendingHeight = it.toInt() },
                valueRange = GraphConfig.MIN_GRAPH_HEIGHT_DP.toDouble()..GraphConfig.MAX_GRAPH_HEIGHT_DP.toDouble(),
                step = 10.0
            )
            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.padding(bottom = 16.dp)
            ) {
                if (fixedGraphChipLabel != null && onAddFixedGraph != null) {
                    FilterChip(
                        selected = false,
                        onClick = onAddFixedGraph,
                        label = { Text(fixedGraphChipLabel) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    )
                }
                for (type in availableSeries) {
                    FilterChip(
                        selected = type in selectedSeries,
                        onClick = { onToggle(type) },
                        label = {
                            // IOB is only offered on the BG graph, where it is drawn multiplied by 10
                            val labelId = if (type == SeriesType.IOB) CoreUiStrings.iob_x10_shortname else seriesNameId(type)
                            Text(stringResource(labelId))
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    )
                }
            }
        }
    }
}


@Composable
private fun BoostDataCard(state: BoostPanelState, modifier: Modifier) {
    if (!state.enabled) return
    // Transparent: the glass card around the graph is the background, like on the other graphs
    Card(
        modifier = modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        colors = CardDefaults.cardColors(containerColor = Color.Transparent)
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
            // ── Row 1: numeric stats (Fast Carb | DynISF | TDD | Activity ) ──
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (state.fastCarbProtection) {
                    Surface(shape = RoundedCornerShape(8.dp), color = Color(0xFFFF9800).copy(alpha = 0.18f)) {
                        Text("Fast Carb", Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = Color(0xFFFF9800))
                    }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("DynISF", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (state.dynIsfLabel.isNotEmpty()) {
                        Text(state.dynIsfLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface)
                    }
                    else
                    {
                        Text(state.dynIsf, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface)
                    }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("TDD", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(state.tdd, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface)
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Activity", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(state.activityLabel, style = MaterialTheme.typography.labelSmall, color = Color(state.activityColor.toInt()))
                }
                // Surface(shape = RoundedCornerShape(12.dp), color = Color(state.statusColor.toInt()).copy(alpha = 0.15f)) {
                //     Text(state.status, Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                //         style = MaterialTheme.typography.labelMedium, color = Color(state.statusColor.toInt()))
                // }
            }

            // ── V5 state strip (only when V5 meal-hypothesis is active) ──
            if (state.v5Active) {
                Spacer(Modifier.height(6.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
                Spacer(Modifier.height(6.dp))

                // Row 2: state label + dose/budget
                if (state.v5StateLabel.isNotEmpty()) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            state.v5StateLabel,
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            color = Color(state.statusColor.toInt())
                        )
                        if (state.v5DoseBudget.isNotEmpty()) {
                            Text(
                                state.v5DoseBudget,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                // Row 3: score bar
                if (state.v5Score > 0f) {
                    Spacer(Modifier.height(4.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "SCORE",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, letterSpacing = 0.1.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.width(8.dp))
                        LinearProgressIndicator(
                            progress = { state.v5Score },
                            modifier = Modifier.weight(1f).height(6.dp),
                            color = Color(state.statusColor.toInt()),
                            trackColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            formatTemplate("%.2f", listOf(state.v5Score)),
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                // Row 4: active brakes
                if (state.v5Brakes.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        state.v5Brakes,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = Color(0xFFFB923C)
                    )
                }
            }
        }
    }
}

/** The pencil in the top right corner of a graph. It opens the graph's settings, the same on every graph. */
@Composable
private fun GraphEditButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    IconButton(onClick = onClick, modifier = modifier.size(32.dp)) {
        Icon(
            Icons.Filled.Edit,
            contentDescription = stringResource(CoreUiStrings.graph_edit),
            modifier = Modifier.size(16.dp),
            tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
        )
    }
}
