package app.aaps.plugins.main.general.dashboard.compose

import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.model.TE
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.ui.compose.SimpleAnnounceHost
import app.aaps.core.interfaces.aps.APS
import app.aaps.plugins.aps.openAPSBoost.OpenAPSBoostPlugin
import app.aaps.plugins.aps.openAPSBoostV5.OpenAPSBoostV5Plugin
import app.aaps.plugins.aps.openAPSSimple.OpenAPSSimplePlugin
import app.aaps.plugins.aps.openAPSSimple.SimpleAnnounce
import androidx.compose.runtime.Composable

/**
 * Writes and reads the Care Portal notes of the Simple sheet. The notes are the same text a user types by hand,
 * so Nightscout sync and the shadow parsers need no change. Only Care Portal notes are read here: the Notes field
 * of a carbs entry is not shown in the "Active now" lines.
 */
class SimpleAnnounceActionsImpl(
    private val persistenceLayer: PersistenceLayer,
    private val dateUtil: DateUtil,
) : SimpleAnnounceActions {

    override suspend fun loadActive(): SimpleAnnounce.Summary {
        val now = dateUtil.now()
        val notes = persistenceLayer
            .getTherapyEventDataFromTime(now - 24L * 60 * 60_000L, TE.Type.NOTE, true)
            .map { te -> te.timestamp to te.note }
        return SimpleAnnounce.summary(notes, now)
    }

    override suspend fun send(notes: List<String>) {
        val now = dateUtil.now()
        // One millisecond apart, so two notes of one send never share a timestamp.
        notes.forEachIndexed { index, text ->
            persistenceLayer.insertOrUpdateTherapyEvent(
                TE(
                    timestamp = now + index,
                    type = TE.Type.NOTE,
                    glucoseUnit = GlucoseUnit.MGDL,
                    note = text,
                    enteredBy = "Simple",
                )
            )
        }
    }

    override fun nowMs(): Long = dateUtil.now()
}

/**
 * True when the active APS runs the shared Boost engine, where the Simple shadow lives:
 * the original "Boost" plugin, the "Boost V6" plugin (`OpenAPSBoostV5Plugin`) and the "Simple" plugin, which all call the same engine.
 */
fun isSimpleShadowHost(aps: APS?, shadowEnabled: Boolean): Boolean =
    aps is OpenAPSSimplePlugin || (shadowEnabled && (aps is OpenAPSBoostPlugin || aps is OpenAPSBoostV5Plugin))

/**
 * The host for shared screens (overview tiles, bolus wizard). Available while an APS with the Boost engine is active
 * (see [isSimpleShadowHost]).
 */
class SimpleAnnounceHostImpl(
    private val activePlugin: ActivePlugin,
    private val actions: SimpleAnnounceActions,
    private val preferences: Preferences,
) : SimpleAnnounceHost {

    override val isAvailable: Boolean
        get() = isSimpleShadowHost(activePlugin.activeAPS, preferences.get(BooleanKey.ApsSimpleShadow))

    @Composable
    override fun Sheet(onDismiss: () -> Unit) = DashboardSimpleSheet(actions = actions, onDismiss = onDismiss)
}
