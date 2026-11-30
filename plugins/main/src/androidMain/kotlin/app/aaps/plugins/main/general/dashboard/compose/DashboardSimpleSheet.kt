package app.aaps.plugins.main.general.dashboard.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.aaps.core.ui.R as CoreUiR
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.plugins.aps.openAPSSimple.SimpleAnnounce
import app.aaps.plugins.aps.openAPSSimple.SimpleContext
import app.aaps.plugins.aps.openAPSSimple.SimpleMealPlan
import app.aaps.plugins.main.R
import kotlinx.coroutines.launch

/**
 * What the Simple sheet needs from the app. The controller implements it with the persistence layer.
 * Both functions may take time, so they are `suspend`.
 */
interface SimpleAnnounceActions {
    /** The meal and the context that are active now (after the cancel notes). */
    suspend fun loadActive(): SimpleAnnounce.Summary

    /** Writes the given texts as Care Portal notes, one note each. */
    suspend fun send(notes: List<String>)

    /** The current time in ms. For the "time left" lines. */
    fun nowMs(): Long
}

/**
 * Bottom sheet for the Simple shadow: choose a meal size and a context, then send.
 * It only writes Care Portal notes (see [SimpleAnnounce]). It never gives insulin.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DashboardSimpleSheet(actions: SimpleAnnounceActions, onDismiss: () -> Unit) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var meal by remember { mutableStateOf<SimpleMealPlan.Preset?>(null) }
    var offsetMin by remember { mutableStateOf(0) }
    var kind by remember { mutableStateOf<SimpleContext.Kind?>(null) }
    var level by remember { mutableStateOf(SimpleContext.Level.MEDIUM) }
    var durationMin by remember { mutableStateOf<Int?>(null) }
    var active by remember { mutableStateOf<SimpleAnnounce.Summary?>(null) }
    var reload by remember { mutableStateOf(0) }

    LaunchedEffect(reload) { active = runCatching { actions.loadActive() }.getOrNull() }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = AapsSpacing.extraLarge, vertical = AapsSpacing.medium),
            verticalArrangement = Arrangement.spacedBy(AapsSpacing.large),
        ) {
            Text(stringResource(R.string.simple_sheet_title), style = MaterialTheme.typography.titleLarge)

            // ---- Active now, with a cancel button each ----
            val now = actions.nowMs()
            active?.meal?.let { a ->
                val minutes = ((a.eatMs - now) / 60_000L).toInt()
                val name = presetName(a.preset)
                ActiveLine(
                    text = if (minutes > 0) stringResource(R.string.simple_active_meal_future, name, minutes)
                    else stringResource(R.string.simple_active_meal_running, name, -minutes),
                    onCancel = {
                        scope.launch { actions.send(listOf(SimpleAnnounce.offNote(SimpleAnnounce.Scope.MEAL))); reload++ }
                    },
                )
            }
            active?.context?.let { c ->
                ActiveLine(
                    text = stringResource(
                        R.string.simple_active_context, contextName(c.kind), levelName(c.level), c.minutesLeft(now).toInt()
                    ),
                    onCancel = {
                        scope.launch { actions.send(listOf(SimpleAnnounce.offNote(SimpleAnnounce.Scope.CONTEXT))); reload++ }
                    },
                )
            }

            // ---- Meal ----
            Text(stringResource(R.string.simple_section_meal), style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(AapsSpacing.medium)) {
                FilterChip(selected = meal == null, onClick = { meal = null }, label = { Text(stringResource(R.string.simple_none)) })
                SimpleMealPlan.Preset.entries.forEach { p ->
                    FilterChip(selected = meal == p, onClick = { meal = p }, label = { Text(presetName(p)) })
                }
            }
            if (meal != null) {
                Text(stringResource(R.string.simple_eat_in), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(AapsSpacing.medium)) {
                    SimpleAnnounce.OFFSETS_MIN.forEach { m ->
                        FilterChip(
                            selected = offsetMin == m,
                            onClick = { offsetMin = m },
                            label = { Text(stringResource(CoreUiR.string.format_mins, m)) },
                        )
                    }
                }
            }

            // ---- Context ----
            Text(stringResource(R.string.simple_section_context), style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(AapsSpacing.medium)) {
                FilterChip(selected = kind == null, onClick = { kind = null; durationMin = null }, label = { Text(stringResource(R.string.simple_none)) })
                SimpleContext.Kind.entries.forEach { k ->
                    FilterChip(
                        selected = kind == k,
                        onClick = { kind = k; durationMin = k.defaultMinutes.takeIf { it in SimpleAnnounce.DURATIONS_MIN } ?: SimpleAnnounce.DURATIONS_MIN.last() },
                        label = { Text(contextName(k)) },
                    )
                }
            }
            if (kind != null) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(AapsSpacing.medium)) {
                    SimpleContext.Level.entries.forEach { l ->
                        FilterChip(selected = level == l, onClick = { level = l }, label = { Text(levelName(l)) })
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(AapsSpacing.medium)) {
                    SimpleAnnounce.DURATIONS_MIN.forEach { m ->
                        FilterChip(
                            selected = durationMin == m,
                            onClick = { durationMin = m },
                            label = { Text(stringResource(CoreUiR.string.format_mins, m)) },
                        )
                    }
                }
            }

            // ---- Send ----
            val chosenMeal = meal
            val chosenKind = kind
            Button(
                enabled = chosenMeal != null || chosenKind != null,
                onClick = {
                    val notes = buildList {
                        if (chosenMeal != null) add(SimpleAnnounce.mealNote(chosenMeal, offsetMin))
                        if (chosenKind != null) {
                            add(SimpleAnnounce.contextNote(chosenKind, level, durationMin ?: chosenKind.defaultMinutes))
                        }
                    }
                    scope.launch {
                        actions.send(notes)
                        sheetState.hide()
                        onDismiss()
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.simple_send)) }
            Text(
                stringResource(R.string.simple_shadow_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = AapsSpacing.extraLarge),
            )
        }
    }
}

@Composable
private fun ActiveLine(text: String, onCancel: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        TextButton(onClick = onCancel) { Text(stringResource(CoreUiR.string.cancel)) }
    }
}

@Composable
private fun presetName(p: SimpleMealPlan.Preset): String = stringResource(
    when (p) {
        SimpleMealPlan.Preset.SMALL -> R.string.simple_preset_small
        SimpleMealPlan.Preset.MEDIUM -> R.string.simple_preset_medium
        SimpleMealPlan.Preset.BIG -> R.string.simple_preset_big
        SimpleMealPlan.Preset.PIZZA -> R.string.simple_preset_pizza
    }
)

@Composable
private fun contextName(k: SimpleContext.Kind): String = stringResource(
    when (k) {
        SimpleContext.Kind.SPORT -> R.string.simple_context_sport
        SimpleContext.Kind.WORK -> R.string.simple_context_work
        SimpleContext.Kind.ILLNESS -> R.string.simple_context_ill
        SimpleContext.Kind.STRESS -> R.string.simple_context_stress
        SimpleContext.Kind.ALCOHOL -> R.string.simple_context_alcohol
    }
)

@Composable
private fun levelName(l: SimpleContext.Level): String = stringResource(
    when (l) {
        SimpleContext.Level.LOW -> R.string.simple_level_low
        SimpleContext.Level.MEDIUM -> R.string.simple_level_medium
        SimpleContext.Level.HIGH -> R.string.simple_level_high
    }
)
