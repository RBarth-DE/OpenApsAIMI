package app.aaps.core.ui.compose

import androidx.compose.ui.unit.dp
import app.aaps.core.ui.compose.AapsSpacing.extraLarge
import app.aaps.core.ui.compose.AapsSpacing.extraSmall
import app.aaps.core.ui.compose.AapsSpacing.large
import app.aaps.core.ui.compose.AapsSpacing.medium
import app.aaps.core.ui.compose.AapsSpacing.small
import app.aaps.core.ui.compose.AapsSpacing.xxLarge

/**
 * Centralized spacing and dimension constants for AAPS Compose UI.
 *
 * **Generic spacing scale** — use for padding, margins, arrangement spacing:
 * - [extraSmall] (2.dp), [small] (4.dp), [medium] (8.dp),
 *   [large] (12.dp), [extraLarge] (16.dp), [xxLarge] (24.dp)
 *
 * **Domain-specific dimensions** — named constants for specific UI elements.
 *
 * This is a plain object (no CompositionLocal) because spacing values are
 * static and theme-independent.
 *
 * **Usage:**
 * ```kotlin
 * Modifier.padding(AapsSpacing.medium)  // 8.dp
 * Modifier.size(AapsSpacing.bgCircleSize)  // 126.dp
 * ```
 */
object AapsSpacing {

    // Generic spacing scale
    val extraSmall = 2.dp
    val small = 4.dp
    val medium = 8.dp
    val large = 12.dp
    val extraLarge = 16.dp
    val xxLarge = 24.dp

    // BG circle dimensions
    val bgCircleSize = 126.dp
    val bgRingStrokeWidth = 8.dp

    // Trend arrow drawn next to a BG value
    val trendArrowSize = 20.dp

    // Space below the last item of a list on a screen with a FloatingActionButton (56 dp button, 16 dp margin,
    // 16 dp gap), so the button never covers that item when the list is scrolled to the end
    val fabClearance = 88.dp

    // Ring drawn inside the small FAB that shows pump communication. Smaller than the 40 dp button,
    // so it sits between the button edge and the 24 dp icon without touching either
    val pumpFabRingSize = 36.dp
    val pumpFabRingStrokeWidth = 2.dp

    // Chip dimensions
    val chipCornerRadius = 8.dp
    val chipHeight = 30.dp
    val chipIconSize = 20.dp
    val chipProgressHeight = 3.dp

    val auditorIconSize = 28.dp

    // Responsive layout dimensions
    /**
     * Widest a column of running text should get. Beyond this a line becomes hard to follow, so a
     * screen on a tablet centres its content at this width instead of stretching edge to edge.
     */
    val readableContentMaxWidth = 560.dp

    /** Below this width a screen keeps one column instead of splitting into two panes. */
    val paneMinWidth = 360.dp

    /** Minimum height of a tappable row in a list (Material touch target). */
    val listRowMinHeight = 56.dp

    // Warm-up ring: sized from the space the parent gives, clamped to stay usable
    val warmupRingMin = 120.dp
    val warmupRingMax = 240.dp

    // Small trend chart drawn inside a card (for example the CGM pre-soak curve)
    /** Tall enough to read a trend, short enough to leave the card it sits in scannable. */
    val chartHeight = 140.dp

    /** The trace itself. */
    val chartLineStroke = 2.dp

    /** A guide line behind the trace. Thin on purpose, so it never competes with the trace. */
    val chartGuideStroke = 1.dp
}
