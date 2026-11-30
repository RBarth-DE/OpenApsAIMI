package app.aaps.plugins.sync.nsclientV3.data

import android.text.Spanned
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.aps.APSResult
import app.aaps.core.interfaces.nsclient.NSSettingsStatus
import app.aaps.core.interfaces.nsclient.ProcessedDeviceStatusData
import app.aaps.core.interfaces.nsclient.ProcessedDeviceStatusDataAndroid
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.Round
import app.aaps.core.keys.IntKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.utils.HtmlHelper
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding

/**
 * The old overview screen's view of the device status, as HTML.
 *
 * This is the Android-only half of [ProcessedDeviceStatusData]. It holds no state of its own: every
 * value is read from and written through the injected [ProcessedDeviceStatusData], which is the one
 * object [NSDeviceStatusHandler] fills. Only the text assembly needs `ResourceHelper` and
 * `HtmlHelper`, so only that lives here - the state holder itself is upstream's class in commonMain
 * and builds for every target.
 *
 * It is an Android decorator rather than the holder itself, because two holders would mean the
 * screen reading one object while the sync writes the other, and the status row would quietly stop
 * moving. There is exactly one binding for [ProcessedDeviceStatusData] on every target.
 */
@ContributesBinding(AppScope::class, binding = binding<ProcessedDeviceStatusDataAndroid>())
@SingleIn(AppScope::class)
@Inject
class ProcessedDeviceStatusDataAndroidImpl(
    private val delegate: ProcessedDeviceStatusData,
    private val rh: ResourceHelper,
    private val dateUtil: DateUtil,
    private val preferences: Preferences
) : ProcessedDeviceStatusDataAndroid {

    override var pumpData: ProcessedDeviceStatusData.PumpData?
        get() = delegate.pumpData
        set(value) {
            delegate.pumpData = value
        }

    override var device: ProcessedDeviceStatusData.Device?
        get() = delegate.device
        set(value) {
            delegate.device = value
        }

    override val uploaderMap: HashMap<String, ProcessedDeviceStatusData.Uploader>
        get() = delegate.uploaderMap

    override val activeUploaders: Map<String, ProcessedDeviceStatusData.Uploader>
        get() = delegate.activeUploaders

    override var openAPSData: ProcessedDeviceStatusData.OpenAPSData
        get() = delegate.openAPSData
        set(value) {
            delegate.openAPSData = value
        }

    override val openApsTimestamp: Long
        get() = delegate.openApsTimestamp

    override fun getAPSResult(): APSResult? = delegate.getAPSResult()

    override val uploaderStatus: String
        get() = delegate.uploaderStatus

    override fun pumpStatus(nsSettingsStatus: NSSettingsStatus): Spanned = HtmlHelper.fromHtml(pumpStatusHtml(nsSettingsStatus))

    override fun pumpStatusHtml(nsSettingsStatus: NSSettingsStatus): String {
        val string = StringBuilder()
            .append("<span style=\"color:${rh.gac(app.aaps.core.ui.R.attr.nsTitleColor)}\">")
            .append(rh.gs(app.aaps.core.ui.R.string.pump))
            .append(": </span>")

        val pumpData = pumpData ?: return string.toString()

        val level = when {
            pumpData.clock + nsSettingsStatus.extendedPumpSettings("urgentClock") * 60 * 1000L < dateUtil.now()                    -> ProcessedDeviceStatusData.Levels.URGENT
            pumpData.reservoir?.let { it < nsSettingsStatus.extendedPumpSettings("urgentRes") } == true                                               -> ProcessedDeviceStatusData.Levels.URGENT
            pumpData.isPercent && pumpData.percent < nsSettingsStatus.extendedPumpSettings("urgentBattP")                          -> ProcessedDeviceStatusData.Levels.URGENT
            !pumpData.isPercent && pumpData.voltage > 0 && pumpData.voltage < nsSettingsStatus.extendedPumpSettings("urgentBattV") -> ProcessedDeviceStatusData.Levels.URGENT
            pumpData.clock + nsSettingsStatus.extendedPumpSettings("warnClock") * 60 * 1000L < dateUtil.now()                      -> ProcessedDeviceStatusData.Levels.WARN
            pumpData.reservoir?.let { it < nsSettingsStatus.extendedPumpSettings("warnRes") } == true                                                 -> ProcessedDeviceStatusData.Levels.WARN
            pumpData.isPercent && pumpData.percent < nsSettingsStatus.extendedPumpSettings("warnBattP")                            -> ProcessedDeviceStatusData.Levels.WARN
            !pumpData.isPercent && pumpData.voltage > 0 && pumpData.voltage < nsSettingsStatus.extendedPumpSettings("warnBattV")   -> ProcessedDeviceStatusData.Levels.WARN
            else                                                                                                                    -> ProcessedDeviceStatusData.Levels.INFO
        }

        string.append("<span style=\"color:${level.toColor()}\">")
        if (pumpData.isPercent) string.append(pumpData.percent).append("% ")
        if (!pumpData.isPercent && pumpData.voltage > 0) string.append(Round.roundTo(pumpData.voltage, 0.001)).append(" ")
        string.append(dateUtil.minAgo(rh, pumpData.clock)).append(" ")
        string.append(pumpData.status).append(" ")
        string.append("</span>")
        return string.toString()
    }

    override val extendedPumpStatusHtml: String
        get() = pumpData?.extended ?: ""

    override val extendedOpenApsStatusHtml: String
        get() {
            val string = StringBuilder()
            val enacted = openAPSData.enacted
            val suggested = openAPSData.suggested
            if (enacted != null && openAPSData.clockEnacted != openAPSData.clockSuggested) {
                string.append("<b>")
                    .append("Enacted: </br>")
                    .append(dateUtil.minAgo(rh, openAPSData.clockEnacted))
                    .append("</b> ")
                    .append(enacted.reason)
                    .append("<br>")
            }
            if (suggested != null) {
                string.append("<b>")
                    .append("Suggested: </br>")
                    .append(dateUtil.minAgo(rh, openAPSData.clockSuggested))
                    .append("</b> ")
                    .append(suggested.reason)
                    .append("<br>")
            }
            return string.toString()
        }

    override val openApsStatus: Spanned
        get() = HtmlHelper.fromHtml(openApsStatusHtml)

    override val openApsStatusHtml: String
        get() {
            val string = StringBuilder()
                .append("<span style=\"color:${rh.gac(app.aaps.core.ui.R.attr.nsTitleColor)}\">")
                .append(rh.gs(app.aaps.core.ui.R.string.openaps_short))
                .append(": </span>")

            val level = when {
                openAPSData.clockSuggested + T.mins(preferences.get(IntKey.NsClientUrgentAlarmStaleData).toLong()).msecs() < dateUtil.now() -> ProcessedDeviceStatusData.Levels.URGENT
                openAPSData.clockSuggested + T.mins(preferences.get(IntKey.NsClientAlarmStaleData).toLong()).msecs() < dateUtil.now()       -> ProcessedDeviceStatusData.Levels.WARN
                else                                                                                                                         -> ProcessedDeviceStatusData.Levels.INFO
            }
            string.append("<span style=\"color:${level.toColor()}\">")
            if (openAPSData.clockSuggested != 0L) string.append(dateUtil.minOrSecAgo(rh, openAPSData.clockSuggested)).append(" ")
            string.append("</span>")
            return string.toString()
        }

    override val uploaderStatusSpanned: Spanned
        get() = HtmlHelper.fromHtml(uploaderStatusHtml)

    override val uploaderStatusHtml: String
        get() {
            var isCharging = false
            val string = StringBuilder()
                .append("<span style=\"color:${rh.gac(app.aaps.core.ui.R.attr.nsTitleColor)}\">")
                .append(rh.gs(app.aaps.core.ui.R.string.uploader_short))
                .append(": </span>")

            var minBattery = 100
            var found = false
            for ((_, uploader) in uploaderMap) {
                if (minBattery >= uploader.battery) {
                    minBattery = uploader.battery
                    isCharging = uploader.isCharging == true
                    found = true
                }
            }
            if (found) {
                if (isCharging) string.append("ᴪ ")
                string.append(minBattery).append("%")
            }
            return string.toString()
        }

    override val extendedUploaderStatusHtml: String
        get() {
            val string = StringBuilder()
            for ((device, uploader) in uploaderMap) {
                string.append("<b>").append(device).append(":</b> ").append(uploader.battery).append("%<br>")
            }
            return string.toString()
        }

    private fun ProcessedDeviceStatusData.Levels.toColor(): String =
        when (this) {
            ProcessedDeviceStatusData.Levels.INFO   -> "white"
            ProcessedDeviceStatusData.Levels.WARN   -> "yellow"
            ProcessedDeviceStatusData.Levels.URGENT -> "red"
        }
}
