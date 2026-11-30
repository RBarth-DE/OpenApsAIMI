package app.aaps.plugins.aps.loop

/**
 * True when a loop run was started by a new glucose value.
 *
 * `PostCalculationRunner` starts these runs with the text `Calculation for <glucose value>`.
 * The text has no `cause=` part, so the old check for `cause=EventNewBG` never matched.
 * Then the periodic fallback thought that no glucose run ever happened and started an extra
 * loop run every few minutes, and each run could talk to the pump again.
 */
internal fun isGlucoseLoopInitiator(initiator: String): Boolean = initiator.startsWith("Calculation for ")
