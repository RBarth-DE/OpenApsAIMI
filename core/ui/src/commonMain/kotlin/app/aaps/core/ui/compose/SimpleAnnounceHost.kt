package app.aaps.core.ui.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf

/**
 * The Simple input sheet (meal size and context), supplied by the host app.
 *
 * Shared screens (overview, bolus wizard) show a "Simple" control only when [isAvailable] is true,
 * and show the sheet with [Sheet]. The sheet lives in a plugin module that the shared screens cannot
 * see, so the host provides it through [LocalSimpleAnnounceHost]. Same idea as [ScreenOpener].
 */
interface SimpleAnnounceHost {

    /** True when the Simple shadow can run now (the active algorithm has it). Read it while composing. */
    val isAvailable: Boolean

    /** The sheet. The caller shows it while its own flag is true and hides it in [onDismiss]. */
    @Composable
    fun Sheet(onDismiss: () -> Unit)

    /** The default where nobody provides a host: no control is shown. */
    object Unavailable : SimpleAnnounceHost {
        override val isAvailable = false

        @Composable
        override fun Sheet(onDismiss: () -> Unit) = Unit
    }
}

/** The [SimpleAnnounceHost] of this composition, [SimpleAnnounceHost.Unavailable] by default. */
val LocalSimpleAnnounceHost = compositionLocalOf<SimpleAnnounceHost> { SimpleAnnounceHost.Unavailable }
