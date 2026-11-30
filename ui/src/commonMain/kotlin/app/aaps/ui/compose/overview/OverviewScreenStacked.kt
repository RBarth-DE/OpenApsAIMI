package app.aaps.ui.compose.overview

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aaps.core.data.model.ActiveSceneState
import app.aaps.core.data.model.RM
import app.aaps.core.data.model.TT
import app.aaps.core.interfaces.navigation.ElementType
import app.aaps.core.interfaces.overview.AuditorDisplayState
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.AapsTheme
import app.aaps.core.ui.compose.LocalConfig
import app.aaps.core.ui.compose.LocalScreenOpener
import app.aaps.core.ui.compose.LocalSimpleAnnounceHost
import app.aaps.core.ui.compose.TonalIcon
import app.aaps.core.ui.compose.icons.IcAuditMonitor
import app.aaps.core.ui.compose.icons.IcDroplet
import app.aaps.core.ui.compose.icons.IcHeartRate
import app.aaps.core.ui.compose.icons.IcShoe
import app.aaps.core.ui.compose.icons.IcSyringe
import app.aaps.core.ui.compose.icons.IcWave
import app.aaps.core.ui.compose.navigation.NavigationRequest
import app.aaps.core.ui.compose.navigation.color
import app.aaps.core.ui.compose.navigation.icon
import app.aaps.core.ui.compose.preference.PreferenceSubScreenDef
import app.aaps.core.ui.compose.stringResource
import app.aaps.ui.compose.main.TempTargetChipState
import app.aaps.ui.compose.manageSheet.ManageViewModel
import app.aaps.ui.compose.overview.aapsClient.AapsClientStatusCard
import app.aaps.ui.compose.overview.chips.BoostChipState
import app.aaps.ui.compose.overview.chips.ChipsViewModel
import app.aaps.ui.compose.overview.graphs.GraphViewModel
import app.aaps.ui.compose.overview.graphs.GraphsSection
import app.aaps.ui.compose.overview.graphs.StatusPanelUiState
import app.aaps.ui.compose.overview.statusLights.StatusViewModel
import app.aaps.ui.compose.scenes.ActiveSceneBanner


@Composable
fun OverviewScreenStacked(
    tempTargetText: String,
    tempTargetState: TempTargetChipState,
    tempTargetProgress: Float,
    tempTargetReason: TT.Reason?,
    tempTargetSceneManaged: Boolean = false,
    runningMode: RM.Mode?,
    runningModeText: String,
    runningModeRemaining: String,
    runningModeProgress: Float,
    runningModeSceneManaged: Boolean = false,
    smbEnabled: Boolean,
    isSimpleMode: Boolean,
    graphViewModel: GraphViewModel,
    chipsViewModel: ChipsViewModel,
    manageViewModel: ManageViewModel,
    statusViewModel: StatusViewModel,
    statusLightsDef: PreferenceSubScreenDef,
    onNavigate: (NavigationRequest) -> Unit,
    paddingValues: PaddingValues,
    activeSceneState: ActiveSceneState? = null,
    sceneExpired: Boolean = false,
    activeSceneChainTargetName: String? = null,
    onEndScene: () -> Unit = {},
    onDismissScene: () -> Unit = {},
    endSceneEnabled: Boolean = true,
    commandsAllowed: Boolean = true,
    formatDuration: (Long) -> String = { ms -> "${(ms / 60000L).toInt()}m" },
    /** The "time to eat" bar, under the scene bar. */
    eatReminderBanner: @Composable () -> Unit = {},
    /** Height of the bars drawn over the content in preview mode (a short window, e.g. split screen); added to the end space. */
    overlaidBarsHeight: Dp = 0.dp,
    modifier: Modifier = Modifier
) {
    val config = LocalConfig.current
    val bgInfoState by graphViewModel.bgInfoState.collectAsStateWithLifecycle()
    val sensitivityUiState by chipsViewModel.sensitivityUiState.collectAsStateWithLifecycle()
    val iobUiState by chipsViewModel.iobUiState.collectAsStateWithLifecycle()
    val cobUiState by chipsViewModel.cobUiState.collectAsStateWithLifecycle()
    val statusState by statusViewModel.uiState.collectAsStateWithLifecycle()
    val statusPanelState by graphViewModel.statusPanelFlow.collectAsStateWithLifecycle()
    val auditorState by graphViewModel.auditorStateFlow.collectAsStateWithLifecycle()
    val screenOpener = LocalScreenOpener.current
    val simpleHost = LocalSimpleAnnounceHost.current
    var showSimpleSheet by rememberSaveable { mutableStateOf(false) }
    val glass = LocalOverviewGlass.current

    var statusExpanded by rememberSaveable { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(paddingValues)
            .verticalScroll(rememberScrollState())
    ) {
        ActiveSceneBanner(
            activeState = activeSceneState,
            expired = sceneExpired,
            chainTargetName = activeSceneChainTargetName,
            onEndClick = onEndScene,
            onDismiss = onDismissScene,
            endEnabled = endSceneEnabled,
            formatDuration = formatDuration
        )
        eatReminderBanner()

        // State sammeln
        val tirState by graphViewModel.tirFlow.collectAsStateWithLifecycle()
        val isAIMIActive by graphViewModel.isAIMIActiveFlow.collectAsStateWithLifecycle()
        val isAutoISFActive by graphViewModel.isAutoIsfActiveFlow.collectAsStateWithLifecycle()

        // With the glass look the top block and the cards below share one side inset, and the
        // four items in this row sit 4.dp apart. Classic keeps its old mixed spacing.
        val topSide = if (glass.enabled) OverviewGlassSideInset else 8.dp
        val cardSide = if (glass.enabled) OverviewGlassSideInset else 4.dp
        val midGap = if (glass.enabled) AapsSpacing.small else 8.dp
        val tirGap = if (glass.enabled) 0.dp else 2.dp
        // Glass shrinks the side blocks so the pills keep enough width for readable text.
        val bgMax = if (glass.enabled) 145.dp else 154.dp
        val tirWidth = if (glass.enabled) 32.dp else 36.dp
        val tilesWidth = if (glass.enabled) 48.dp else 52.dp

        // The ring card, the pill column and the TIR bar all get the height of the taller one of the two
        // blocks, so they end on the same line. Without autosens the ring card is the shorter one, with it
        // the pill column can be. The natural height of each block is measured on its content, which has no
        // minimum height, so the result cannot grow by itself. IntrinsicSize is not used, because the ring is
        // a custom Layout.
        var ringContentHeightPx by remember { mutableIntStateOf(0) }
        var chipsGroupHeightPx by remember { mutableIntStateOf(0) }
        val density = LocalDensity.current
        val ringPaddingPx: Int = if (glass.enabled) with(density) { (AapsSpacing.extraSmall * 2).roundToPx() } else 0
        val ringNaturalPx: Int = if (ringContentHeightPx > 0) ringContentHeightPx + ringPaddingPx else 0
        val statusPanelHeight: Dp = AapsSpacing.chipHeight * STATUS_CHIP_COUNT + 2.dp * (STATUS_CHIP_COUNT + 1)
        val statusPanelNaturalPx: Int = with(density) { statusPanelHeight.roundToPx() }
        val middleNaturalPx = if (chipsGroupHeightPx > 0) chipsGroupHeightPx + statusPanelNaturalPx else 0
        val rowContentHeightPx = maxOf(ringNaturalPx, middleNaturalPx)
        val rowContentHeight = with(density) { rowContentHeightPx.toDp() }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = topSide, vertical = 8.dp),
            verticalAlignment = Alignment.Top
        ) {
            Box (modifier = Modifier.widthIn(max = bgMax)) {
                // One glass card around ring + autosense values
                OverviewGlassPanel(
                    modifier = Modifier.heightIn(min = rowContentHeight),
                    contentPadding = PaddingValues(AapsSpacing.extraSmall)
                ) { panelModifier ->
                    Box(modifier = panelModifier) {
                        Column(
                            modifier = Modifier.onSizeChanged { ringContentHeightPx = it.height },
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            BgInfoSection(
                                bgInfo = bgInfoState.bgInfo,
                                timeAgoText = bgInfoState.timeAgoText
                            )
                            SensitivityChipBlock(state = sensitivityUiState)
                        }
                        if (isAIMIActive && screenOpener.isAvailable) {
                            AuditorIconButton(
                                state = auditorState,
                                modifier = Modifier.align(Alignment.TopEnd)
                            ) {
                                screenOpener.open("app.aaps.plugins.aps.openAPSAIMI.advisor.auditor.ui.AuditorVerdictActivity")
                            }
                        }
                    }
                }
            }

            // Middle: chips + status panel
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = midGap)
                    .heightIn(min = rowContentHeight),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                OverviewChipsColumn(
                    runningMode = runningMode,
                    runningModeText = runningModeText,
                    runningModeRemaining = runningModeRemaining,
                    runningModeProgress = runningModeProgress,
                    runningModeSceneManaged = runningModeSceneManaged,
                    smbEnabled = smbEnabled,
                    tempTargetText = tempTargetText,
                    tempTargetState = tempTargetState,
                    tempTargetProgress = tempTargetProgress,
                    tempTargetReason = tempTargetReason,
                    tempTargetSceneManaged = tempTargetSceneManaged,
                    sensitivityUiState = sensitivityUiState,
                    onNavigate = onNavigate,
                    commandsAllowed = commandsAllowed,
                    modifier = Modifier.onSizeChanged { chipsGroupHeightPx = it.height }
                )
                // HR, Steps,LastSMB, Basal, IOB
                // Takes the room left over, so the last chip ends where the ring card ends.
                OverviewStatusPanel(
                    state = statusPanelState,
                    modifier = Modifier.fillMaxWidth().weight(1f)
                )
            }

            VerticalTirPanel(
                state = tirState,
                modifier = Modifier
                    .padding(horizontal = tirGap)
                    .width(tirWidth)
                    .then(
                        if (rowContentHeightPx > 0) Modifier.height(rowContentHeight)
                        else Modifier.heightIn(min = 100.dp, max = 200.dp)
                    )
            )
            // Right: AIMI quick action tiles
            Column(
                modifier = Modifier
                    .padding(start = 4.dp)
                    .width(tilesWidth),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                if ( isAutoISFActive && screenOpener.isAvailable) {
                    AimiQuickTile(
                        elementType = ElementType.PROFILE_HELPER,
                        label = stringResource( app.aaps.core.ui.CoreUiStrings.autoisf_btn_advisor),
                    ) {
                        screenOpener.open("app.aaps.plugins.aps.openAPSAutoISF.advisor.AutoIsfProfileAdvisorActivity")
                    }
                }
                if ( isAIMIActive && screenOpener.isAvailable) {
                    AimiQuickTile(
                        elementType = ElementType.PROFILE_HELPER,
                        label = stringResource(app.aaps.core.ui.CoreUiStrings.aimi_btn_advisor),
                    ) {
                        screenOpener.open("app.aaps.plugins.aps.openAPSAIMI.advisor.AimiProfileAdvisorActivity")
                    }
                    AimiQuickTile(
                        elementType = ElementType.QUICK_WIZARD_MANAGEMENT,
                        label = stringResource(app.aaps.core.ui.CoreUiStrings.aimi_btn_meal),
                    ) {
                        screenOpener.open("app.aaps.plugins.aps.openAPSAIMI.advisor.meal.MealAdvisorActivity")
                    }
                    AimiQuickTile(
                        elementType = ElementType.USER_ENTRY,
                        label = stringResource(app.aaps.core.ui.CoreUiStrings.aimi_btn_context),
                    ) {
                        screenOpener.open("app.aaps.plugins.aps.openAPSAIMI.context.ui.ContextActivity")
                    }
                }
                if (simpleHost.isAvailable) {
                    AimiQuickTile(
                        elementType = ElementType.QUICK_WIZARD_MANAGEMENT,
                        label = stringResource(app.aaps.core.ui.CoreUiStrings.simple_btn),
                    ) {
                        showSimpleSheet = true
                    }
                }
            }
        }
        if (showSimpleSheet && simpleHost.isAvailable) simpleHost.Sheet { showSimpleSheet = false }

        OverviewStatusSection(
            sensorStatus = statusState.sensorStatus,
            insulinStatus = statusState.insulinStatus,
            cannulaStatus = statusState.cannulaStatus,
            batteryStatus = statusState.batteryStatus,
            showFill = statusState.showFill,
            showPumpBatteryChange = statusState.showPumpBatteryChange,
            commandsAllowed = commandsAllowed,
            onNavigate = onNavigate,
            statusLightsDef = statusLightsDef,
            expanded = statusExpanded,
            onExpandedChange = { statusExpanded = it },
            sidePadding = cardSide
        )

        if (config.AAPSCLIENT) {
            val nsClientStatus by graphViewModel.nsClientStatusFlow.collectAsStateWithLifecycle()
            val flavorTint = when {
                config.AAPSCLIENT3 -> AapsTheme.generalColors.flavorClient3Tint
                config.AAPSCLIENT2 -> AapsTheme.generalColors.flavorClient2Tint
                else               -> AapsTheme.generalColors.flavorClient1Tint
            }
            AapsClientStatusCard(
                statusData = nsClientStatus,
                flavorTint = flavorTint,
                sidePadding = cardSide
            )
        }

        GraphsSection(
            graphViewModel = graphViewModel, isSimpleMode = isSimpleMode, iobText = iobUiState.text, cobText = cobUiState.text,
            overlaidBarsHeight = overlaidBarsHeight
        )
    }
}

// =========================================================================
// AIMI panel composables — internal so OverviewScreenSplit can use them too
// =========================================================================

private val StatusChipStepsColor = Color(0xFF26A69A)  // teal
private val StatusChipHrColor    = Color(0xFFEF5350)  // red
private val StatusChipSmbColor   = Color(0xFFFF7043)  // orange
private val StatusChipBasalColor = Color(0xFF42A5F5)  // light blue
private val StatusChipIobColor   = Color(0xFF7E57C2)  // purple

/** The smallest font a status chip shrinks to. */
private val STATUS_CHIP_MIN_FONT = 8.sp

/** How many chips `OverviewStatusPanel` shows. The row height above is worked out from it, so keep both in step. */
private const val STATUS_CHIP_COUNT = 3

@Composable
internal fun OverviewStatusPanel(
    state: StatusPanelUiState,
    modifier: Modifier = Modifier
) {
    // SpaceBetween spreads the chips when the panel is given more height than they need. Each chip has
    // 1.dp above and below, so without extra room the gap is still 2.dp, as before.
    val chipGap = Modifier.padding(vertical = 1.dp)
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // Steps and HR are hidden for now (to see how the column looks without them).
        // StatusChip(
        //     icon = IcShoe,
        //     text = state.stepsText,
        //     chipColor = StatusChipStepsColor
        // )
        // StatusChip(
        //     icon = IcHeartRate,
        //     text = state.hrText,
        //     chipColor = StatusChipHrColor
        // )
        StatusChip(
            icon = IcDroplet,
            text = "${state.lastSmbTime} · ${state.lastSmbAmount}",
            chipColor = StatusChipSmbColor,
            modifier = chipGap
        )
        StatusChip(
            icon = IcWave,
            text = if ( state.basalPctText == state.basalRateText )
            {
                state.basalRateText
            }
            else{
                "${state.basalPctText} · ${state.basalRateText}"
            },
            chipColor = StatusChipBasalColor,
            modifier = chipGap
        )
        StatusChip(
            icon = IcSyringe,
            text = state.iobText,
            chipColor = StatusChipIobColor,
            modifier = chipGap
        )
    }
}

@Composable
private fun StatusChip(
    icon: ImageVector,
    text: String,
    chipColor: Color,
    modifier: Modifier = Modifier
) {
    val glass = LocalOverviewGlass.current
    val shape = RoundedCornerShape(AapsSpacing.chipCornerRadius)
    val content: @Composable () -> Unit = {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = AapsSpacing.small, vertical = 0.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = chipColor,
                modifier = Modifier.size(AapsSpacing.large)
            )
            // Own fit instead of TextAutoSize: that one sometimes kept a small size from an earlier text or
            // an earlier width until the screen was redrawn. Here the size starts at the maximum again for
            // every new text and every new width, and then shrinks one step at a time until it fits.
            val maxFontSize = MaterialTheme.typography.labelLarge.fontSize
            var widthPx by remember { mutableIntStateOf(0) }
            var fontSize by remember(text, widthPx) { mutableStateOf(maxFontSize) }
            Text(
                text = text,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip,
                style = MaterialTheme.typography.labelMedium.copy(fontSize = fontSize),
                onTextLayout = { result ->
                    if (result.hasVisualOverflow && fontSize > STATUS_CHIP_MIN_FONT) {
                        fontSize = (fontSize.value - 0.5f).coerceAtLeast(STATUS_CHIP_MIN_FONT.value).sp
                    }
                },
                modifier = Modifier
                    .padding(start = AapsSpacing.small)
                    .weight(1f)
                    .onSizeChanged { widthPx = it.width }
            )
        }
    }
    if (glass.enabled) {
        OverviewGlassChipFrame(
            modifier = modifier
                .fillMaxWidth()
                .height(AapsSpacing.chipHeight),
            shape = shape
        ) {
            content()
        }
    } else {
        Surface(
            shape = shape,
            modifier = modifier
                .fillMaxWidth()
                .height(AapsSpacing.chipHeight)
        ) {
            content()
        }
    }
}

@Composable
internal fun AuditorIconButton(
    state: AuditorDisplayState,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val tint = when (state) {
        AuditorDisplayState.IDLE       -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
        AuditorDisplayState.PROCESSING -> AapsTheme.generalColors.ttActivity
        AuditorDisplayState.READY      -> AapsTheme.generalColors.statusNormal
        AuditorDisplayState.WARNING    -> AapsTheme.generalColors.statusWarning
        AuditorDisplayState.ERROR      -> AapsTheme.generalColors.statusCritical
    }
    IconButton(
        onClick = onClick,
        modifier = modifier.size(36.dp)
    ) {
        Icon(
            imageVector = IcAuditMonitor,
            contentDescription = "Auditor",
            tint = tint,
            modifier = Modifier.size(AapsSpacing.auditorIconSize)
        )
    }
}

@Composable
internal fun AimiQuickTile(
    elementType: ElementType,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val accent = elementType.color()
    val content: @Composable () -> Unit = {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(horizontal = 4.dp)
        ) {
            TonalIcon(
                icon = elementType.icon(),
                color = accent,
                modifier = Modifier.size(36.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = MaterialTheme.typography.labelSmall.fontSize * 0.8
                ),
                color = accent,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    val glass = LocalOverviewGlass.current
    if (glass.enabled) {
        OverviewGlassChipFrame(
            modifier = modifier,
            shape = RoundedCornerShape(13.dp),
            onClick = onClick
        ) { content() }
    } else {
        Column(
            modifier = modifier.clickable(onClick = onClick),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            content()
        }
    }
}

@Composable
internal fun AimiActionButton(label: String, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = AapsSpacing.small, vertical = 0.dp),
        modifier = Modifier
            .height(26.dp)
            .widthIn(min = 56.dp)
    ) {
        Text(
            text = label,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.labelMedium
        )
    }
}

