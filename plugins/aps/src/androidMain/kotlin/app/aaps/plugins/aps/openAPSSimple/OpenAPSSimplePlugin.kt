package app.aaps.plugins.aps.openAPSSimple

import app.aaps.core.data.plugin.PluginType
import app.aaps.core.interfaces.aps.APS
import app.aaps.core.interfaces.aps.APSResult
import app.aaps.core.interfaces.aps.GlucoseStatus
import app.aaps.core.interfaces.aps.Loop
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.constraints.Constraint
import app.aaps.core.interfaces.constraints.PluginConstraints
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.plugin.PluginDescription
import app.aaps.core.interfaces.profile.Profile
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.ui.compose.icons.IcPluginOpenAPS
import app.aaps.plugins.aps.ApsStrings
import app.aaps.plugins.aps.compose.OpenAPSComposeContent
import app.aaps.plugins.aps.openAPSBoost.OpenAPSBoostPlugin
import app.aaps.plugins.aps.openAPSBoostV5.OpenAPSBoostV5Plugin
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import org.json.JSONObject

/**
 * "Simple" APS plugin: the selectable face of the shared Boost engine with the Boost V6 override AND the ACTIVE Simple layer
 * (design step 6, `docs/SIMPLE_APS_DESIGN.md`).
 *
 * Like "Boost V6" ([app.aaps.plugins.aps.openAPSBoostV5.OpenAPSBoostV5Plugin]) it owns no basal or prediction logic: it calls
 * [OpenAPSBoostPlugin.runEngine] with `v5Active = true`. The only difference is `simpleActive = true`: at the end of the cycle
 * the engine lets [SimpleActive] scale the SMB (0.5x to 1.5x of the engine dose) and add the preset flow doses (mini pre-bolus
 * and burst), inside the limits of `SimpleActive`. Boost and Boost V6 only log what Simple would do (shadow) and never change a dose.
 *
 * Simple has no settings of its own. It is controlled by Care Portal notes (the dashboard sheet writes them).
 * The Boost V6 settings are the same ones that Boost V6 uses, because the engine is the same.
 *
 * Not tried on a device yet. Select it only after the shadow data looks right.
 */
@SingleIn(AppScope::class)
class OpenAPSSimplePlugin @Inject constructor(
    aapsLogger: AAPSLogger,
    rh: ResourceHelper,
    config: Config,
    rxBus: RxBus,
    dateUtil: DateUtil,
    // A provider breaks the DI cycle: the engine also injects a provider of this plugin.
    private val openAPSBoostEngine: () -> OpenAPSBoostPlugin,
    // The settings of the engine are the Boost V6 settings. Simple has none of its own, so it shows the V6 screen.
    private val boostV6Plugin: () -> OpenAPSBoostV5Plugin,
    private val loopProvider: () -> Loop,
    notificationManager: NotificationManager,
) : PluginBase(
    PluginDescription()
        .mainType(PluginType.APS)
        .icon(IcPluginOpenAPS)
        .composeContent { plugin ->
            OpenAPSComposeContent(apsPlugin = plugin as APS, loop = loopProvider(), rxBus = rxBus, rh = rh, dateUtil = dateUtil)
        }
        .pluginName(ApsStrings.openaps_simple)
        .preferencesVisibleInSimpleMode(false)
        .showInList { config.APS }
        .description(ApsStrings.description_simple),
    aapsLogger, rh, notificationManager
), APS, PluginConstraints {

    /** Boost family: the overview panels and the other checks that look at the algorithm treat Simple like Boost. */
    override val algorithm = APSResult.Algorithm.BOOST

    // Same live delegation as Boost V6: runEngine fires its finished event before invoke() returns.
    override var lastAPSResult: APSResult?
        get() = openAPSBoostEngine().lastAPSResult
        set(_) {}
    override var lastAPSRun: Long
        get() = openAPSBoostEngine().lastAPSRun
        set(_) {}

    // While "Simple" is the active APS, Boost V6 is not, so its settings screen would be gone. The same preferences
    // drive the engine, so Simple shows the V6 screen.
    override fun getPreferenceScreenContent() = boostV6Plugin().getPreferenceScreenContent()

    override suspend fun invoke(initiator: String, tempBasalFallback: Boolean) {
        openAPSBoostEngine().runEngine(initiator, tempBasalFallback, v5Active = true, simpleActive = true)
    }

    // Everything below is forwarded to the engine, for the same reason as in Boost V6: while this plugin is the active APS the
    // engine plugin itself is disabled, so the constraint framework would not ask it.
    override fun getGlucoseStatusData(allowOldData: Boolean): GlucoseStatus? = openAPSBoostEngine().getGlucoseStatusData(allowOldData)
    override fun supportsDynamicIc(): Boolean = openAPSBoostEngine().supportsDynamicIc()
    override fun getIc(profile: Profile): Double? = openAPSBoostEngine().getIc(profile)
    override fun getIc(timestamp: Long, profile: Profile): Double? = openAPSBoostEngine().getIc(timestamp, profile)
    override fun getIsfMgdl(profile: Profile, caller: String): Double? = openAPSBoostEngine().getIsfMgdl(profile, caller)
    override fun getSensitivityOverviewString(): String? = openAPSBoostEngine().getSensitivityOverviewString()

    override suspend fun isSMBModeEnabled(value: Constraint<Boolean>): Constraint<Boolean> = openAPSBoostEngine().isSMBModeEnabled(value)
    override fun isUAMEnabled(value: Constraint<Boolean>): Constraint<Boolean> = openAPSBoostEngine().isUAMEnabled(value)
    override fun isAutosensModeEnabled(value: Constraint<Boolean>): Constraint<Boolean> = openAPSBoostEngine().isAutosensModeEnabled(value)
    override fun isSuperBolusEnabled(value: Constraint<Boolean>): Constraint<Boolean> = openAPSBoostEngine().isSuperBolusEnabled(value)
    override suspend fun applyMaxIOBConstraints(maxIob: Constraint<Double>): Constraint<Double> = openAPSBoostEngine().applyMaxIOBConstraints(maxIob)
    override fun applyBasalConstraints(absoluteRate: Constraint<Double>, profile: Profile): Constraint<Double> =
        openAPSBoostEngine().applyBasalConstraints(absoluteRate, profile)

    override suspend fun onStart() { super.onStart(); openAPSBoostEngine().onStart() }
    override suspend fun onStop() { openAPSBoostEngine().onStop(); super.onStop() }

    fun configuration(): JSONObject = openAPSBoostEngine().configuration()

    fun applyConfiguration(configuration: JSONObject) = openAPSBoostEngine().applyConfiguration(configuration)
}
