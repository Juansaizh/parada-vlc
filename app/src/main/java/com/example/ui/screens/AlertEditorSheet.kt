package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AltRoute
import androidx.compose.material.icons.outlined.DirectionsBus
import androidx.compose.material.icons.outlined.DirectionsSubway
import androidx.compose.material.icons.outlined.Label
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.StopCircle
import androidx.compose.material.icons.outlined.Tram
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.R
import com.example.background.AlertScheduler
import com.example.data.local.BusAlertEntity
import com.example.data.local.EmtStopEntity
import com.example.data.local.TransitService
import com.example.ui.AlertEditorState
import com.example.ui.components.EmtLineBadge
import com.example.ui.components.WeekdayPillRow
import com.example.ui.theme.AlicanteBusAccentDark
import com.example.ui.theme.AlicanteBusAccentLight
import com.example.ui.theme.LineBadgeAlicanteBusBlue
import com.example.ui.theme.LineBadgeEmtRed
import com.example.ui.theme.LineBadgeMetroBusYellow
import com.example.ui.theme.LineBadgeMetroValenciaHub
import com.example.ui.theme.LineBadgeTramAlicanteHub
import com.example.ui.theme.LocalIsDarkTheme
import com.example.ui.theme.MetroBusAccentDark
import com.example.ui.theme.MetroBusAccentLight
import com.example.ui.theme.MetroValenciaBrandDark
import com.example.ui.theme.MetroValenciaBrandLight
import com.example.ui.theme.OnLineBadgeMetroBusYellow
import com.example.ui.theme.TabularClockLargeStyle
import com.example.ui.theme.TramAlicanteBrandDark
import com.example.ui.theme.TramAlicanteBrandLight
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AlertEditorSheet(
    state: AlertEditorState,
    editingAlert: BusAlertEntity?,
    allStops: List<EmtStopEntity>,
    isLiveRunning: Boolean,
    isRefreshing: Boolean,
    onDismiss: () -> Unit,
    onLabelChange: (String) -> Unit,
    onStopSearchChange: (String) -> Unit,
    onSelectStop: (EmtStopEntity) -> Unit,
    onClearStop: () -> Unit,
    onJumpToMapPicker: () -> Unit,
    onOpenStopOnMap: (Int) -> Unit,
    onToggleLine: (String) -> Unit,
    onClearLines: () -> Unit,
    onStartTimeChange: (Int, Int) -> Unit,
    onEndTimeChange: (Int, Int) -> Unit,
    onToggleDay: (Int) -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onRefreshNow: () -> Unit,
    onTestOrStopLive: () -> Unit,
    onDelete: () -> Unit,
    onSave: () -> Unit
) {
    if (!state.isOpen) return

    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val isDark = LocalIsDarkTheme.current
    val isEditingExisting = state.editingAlertId != 0L && editingAlert != null
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val labelFocusRequester = remember { FocusRequester() }

    var showStartPicker by remember { mutableStateOf(false) }
    var showEndPicker by remember { mutableStateOf(false) }

    var hasNotificationPermission by remember {
        mutableStateOf(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
            } else {
                true
            }
        )
    }

    var pendingSaveAfterPermission by remember { mutableStateOf(false) }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotificationPermission = granted
        if (pendingSaveAfterPermission) {
            pendingSaveAfterPermission = false
            onSave()
        } else if (granted) {
            onTestOrStopLive()
        }
    }

    val startText = remember(state.startHour, state.startMinute) {
        String.format(Locale.getDefault(), "%02d:%02d", state.startHour, state.startMinute)
    }
    val endText = remember(state.endHour, state.endMinute) {
        String.format(Locale.getDefault(), "%02d:%02d", state.endHour, state.endMinute)
    }

    val previewEntity = remember(
        state.selectedStop,
        state.startHour,
        state.startMinute,
        state.endHour,
        state.endMinute,
        state.daysMask,
        state.isEnabled
    ) {
        BusAlertEntity(
            stopId = state.selectedStop?.stopId ?: 0,
            stopName = state.selectedStop?.displayName().orEmpty(),
            startHour = state.startHour,
            startMinute = state.startMinute,
            endHour = state.endHour,
            endMinute = state.endMinute,
            daysMask = state.daysMask,
            isEnabled = state.isEnabled
        )
    }

    val isPreviewInActiveWindow = remember(previewEntity) {
        previewEntity.isEnabled && AlertScheduler.isCurrentlyInActiveWindow(previewEntity)
    }

    val statusCaption = remember(
        previewEntity,
        isPreviewInActiveWindow,
        endText,
        editingAlert?.lastSummary
    ) {
        val summary = editingAlert?.lastSummary.orEmpty()
        when {
            summary.isNotBlank() -> summary
            !previewEntity.isEnabled -> "Aviso desactivado"
            isPreviewInActiveWindow -> "En curso ahora · Seguimiento hasta $endText"
            else -> {
                val next = AlertScheduler.formatNextTriggerLabel(previewEntity)
                if (next != null) "Próximo · $next" else formatCompactDays(previewEntity.daysMask)
            }
        }
    }

    val tileColor = if (isDark) {
        MaterialTheme.colorScheme.surfaceContainerHigh
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = if (isDark) {
            MaterialTheme.colorScheme.surfaceContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerLowest
        },
        dragHandle = {
            BottomSheetDefaults.DragHandle(
                width = 36.dp,
                height = 4.dp,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. Google Clock Hero Time Window Row ("07:50 – 08:20" + "Horario" pill)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = startText,
                        style = TabularClockLargeStyle.copy(
                            fontSize = 34.sp,
                            lineHeight = 40.sp,
                            fontWeight = FontWeight.Normal
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { showStartPicker = true }
                            .padding(horizontal = 4.dp, vertical = 2.dp)
                            .testTag("editor_start_time_button")
                    )
                    Text(
                        text = "–",
                        style = TabularClockLargeStyle.copy(fontSize = 26.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = endText,
                        style = TabularClockLargeStyle.copy(
                            fontSize = 34.sp,
                            lineHeight = 40.sp,
                            fontWeight = FontWeight.Normal
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { showEndPicker = true }
                            .padding(horizontal = 4.dp, vertical = 2.dp)
                            .testTag("editor_end_time_button")
                    )
                }

                Surface(
                    onClick = { showStartPicker = true },
                    shape = CircleShape,
                    color = tileColor
                ) {
                    Text(
                        text = "Horario",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
                    )
                }
            }

            // 2. Full-width 7-day circular/pill selector (Google Clock M3 Expressive)
            WeekdayPillRow(
                daysMask = state.daysMask,
                interactive = true,
                onToggleDay = onToggleDay,
                modifier = Modifier.fillMaxWidth()
            )

            // 3. Status + Quick Refresh strip
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = statusCaption,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                if (isEditingExisting) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(onClick = onRefreshNow)
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                            .testTag("sheet_refresh_now")
                    ) {
                        if (isRefreshing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Outlined.Refresh,
                                contentDescription = stringResource(R.string.home_refresh_now),
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        Text(
                            text = stringResource(R.string.home_refresh_now),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            // 4. Standalone Live Test Notification tile
            if (isEditingExisting) {
                ExpressiveSettingTile(
                    icon = if (isLiveRunning) Icons.Outlined.StopCircle else Icons.Rounded.PlayArrow,
                    title = if (isLiveRunning) "Detener notificación en vivo" else "Probar notificación en vivo",
                    shape = RoundedCornerShape(18.dp),
                    containerColor = if (isLiveRunning) {
                        MaterialTheme.colorScheme.errorContainer
                    } else {
                        tileColor
                    },
                    contentColor = if (isLiveRunning) {
                        MaterialTheme.colorScheme.onErrorContainer
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    onClick = {
                        if (!isLiveRunning && !hasNotificationPermission && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            onTestOrStopLive()
                        }
                    },
                    testTag = "sheet_test_live_button",
                    trailing = {
                        Icon(
                            imageVector = if (isLiveRunning) Icons.Outlined.StopCircle else Icons.Rounded.Add,
                            contentDescription = null,
                            tint = if (isLiveRunning) {
                                MaterialTheme.colorScheme.onErrorContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(20.dp)
                        )
                    }
                )
            }

            // 5. Grouped Expressive Settings Card Stack — direct inline controls (no accordion clicks)
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                // Tile A: Etiqueta — tapping anywhere places the cursor directly on "Opcional"
                Surface(
                    shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 6.dp, bottomEnd = 6.dp),
                    color = tileColor,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { labelFocusRequester.requestFocus() }
                            .padding(horizontal = 16.dp, vertical = 15.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Label,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(14.dp))
                        Text(
                            text = "Etiqueta",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Box(
                            modifier = Modifier.weight(1f),
                            contentAlignment = Alignment.CenterEnd
                        ) {
                            BasicTextField(
                                value = state.label,
                                onValueChange = onLabelChange,
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodyLarge.copy(
                                    color = MaterialTheme.colorScheme.onSurface,
                                    textAlign = TextAlign.End
                                ),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(labelFocusRequester)
                                    .testTag("editor_label_input"),
                                decorationBox = { innerTextField ->
                                    Box(
                                        modifier = Modifier.fillMaxWidth(),
                                        contentAlignment = Alignment.CenterEnd
                                    ) {
                                        if (state.label.isEmpty()) {
                                            Text(
                                                text = "Opcional",
                                                style = MaterialTheme.typography.bodyLarge,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                                                textAlign = TextAlign.End
                                            )
                                        }
                                        innerTextField()
                                    }
                                }
                            )
                        }
                    }
                }

                // Tile B: Parada (EMT o MetroBus) — shows chosen stop directly with 1-tap Map & Cambiar, or direct search if empty
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = tileColor,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    val chosenStop = state.selectedStop
                    if (chosenStop != null) {
                        val chosenCode = chosenStop.displayStopCode()
                        val chosenService = chosenStop.transitService()
                        val chosenServiceLabel = when (chosenService) {
                            TransitService.METROVALENCIA -> "Metrovalencia"
                            TransitService.METROBUS -> "MetroBus"
                            TransitService.ALICANTE_BUS -> "Bus Alicante"
                            TransitService.TRAM_ALICANTE -> "TRAM d'Alacant"
                            TransitService.EMT -> "EMT"
                        }
                        val chosenIcon = when (chosenService) {
                            TransitService.METROVALENCIA -> Icons.Outlined.DirectionsSubway
                            TransitService.TRAM_ALICANTE -> Icons.Outlined.Tram
                            else -> Icons.Outlined.DirectionsBus
                        }
                        val chosenTint = when (chosenService) {
                            TransitService.METROVALENCIA -> if (isDark) MetroValenciaBrandDark else MetroValenciaBrandLight
                            TransitService.METROBUS -> if (isDark) MetroBusAccentDark else MetroBusAccentLight
                            TransitService.ALICANTE_BUS -> if (isDark) AlicanteBusAccentDark else AlicanteBusAccentLight
                            TransitService.TRAM_ALICANTE -> if (isDark) TramAlicanteBrandDark else TramAlicanteBrandLight
                            TransitService.EMT -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        val stopNoun = if (chosenService.isRail) "Estación" else "Parada"
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = chosenIcon,
                                contentDescription = null,
                                tint = chosenTint,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = chosenStop.displayName(),
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = if (chosenStop.hasCustomName()) {
                                        "$chosenServiceLabel · ${chosenStop.name} · #$chosenCode"
                                    } else {
                                        "$chosenServiceLabel · $stopNoun #$chosenCode"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            IconButton(
                                onClick = { onOpenStopOnMap(chosenStop.stopId) },
                                modifier = Modifier.size(40.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Map,
                                    contentDescription = "Ver en mapa",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            TextButton(
                                onClick = onClearStop,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Text("Cambiar")
                            }
                        }
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Outlined.DirectionsBus,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Text(
                                    text = "Parada o estación",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }

                            OutlinedTextField(
                                value = state.stopSearchQuery,
                                onValueChange = onStopSearchChange,
                                placeholder = { Text(stringResource(R.string.map_search_placeholder)) },
                                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("editor_stop_search_input")
                            )

                            val suggestions = remember(allStops, state.stopSearchQuery) {
                                val q = state.stopSearchQuery.trim().lowercase()
                                if (q.isEmpty()) {
                                    allStops.take(4)
                                } else {
                                    allStops.filter { stop ->
                                        stop.stopId.toString().contains(q) ||
                                            stop.displayStopCode().lowercase().contains(q) ||
                                            stop.customName.lowercase().contains(q) ||
                                            stop.name.lowercase().contains(q) ||
                                            stop.transitService().shortName.lowercase().contains(q) ||
                                            stop.transitService().displayName.lowercase().contains(q) ||
                                            stop.parsedLines().any { it.lowercase() == q }
                                    }.take(5)
                                }
                            }

                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = if (isDark) {
                                    MaterialTheme.colorScheme.surfaceContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerLowest
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column {
                                    suggestions.forEachIndexed { idx, stop ->
                                        val service = stop.transitService()
                                        val badgeBg = when (service) {
                                            TransitService.METROVALENCIA -> LineBadgeMetroValenciaHub
                                            TransitService.METROBUS -> LineBadgeMetroBusYellow
                                            TransitService.ALICANTE_BUS -> LineBadgeAlicanteBusBlue
                                            TransitService.TRAM_ALICANTE -> LineBadgeTramAlicanteHub
                                            TransitService.EMT -> LineBadgeEmtRed
                                        }
                                        val badgeLabel = when (service) {
                                            TransitService.METROVALENCIA -> "MV"
                                            TransitService.METROBUS -> "MB"
                                            TransitService.ALICANTE_BUS -> "ALC"
                                            TransitService.TRAM_ALICANTE -> "TRAM"
                                            TransitService.EMT -> "EMT"
                                        }
                                        val badgeFg = if (service == TransitService.METROBUS) {
                                            OnLineBadgeMetroBusYellow
                                        } else {
                                            androidx.compose.ui.graphics.Color.White
                                        }
                                        val codeTint = when (service) {
                                            TransitService.METROVALENCIA -> if (isDark) MetroValenciaBrandDark else MetroValenciaBrandLight
                                            TransitService.METROBUS -> if (isDark) MetroBusAccentDark else MetroBusAccentLight
                                            TransitService.ALICANTE_BUS -> if (isDark) AlicanteBusAccentDark else AlicanteBusAccentLight
                                            TransitService.TRAM_ALICANTE -> if (isDark) TramAlicanteBrandDark else TramAlicanteBrandLight
                                            TransitService.EMT -> MaterialTheme.colorScheme.primary
                                        }
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable { onSelectStop(stop) }
                                                .padding(horizontal = 12.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Surface(
                                                shape = CircleShape,
                                                color = badgeBg
                                            ) {
                                                Text(
                                                    text = badgeLabel,
                                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                                    color = badgeFg,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                            }
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = "#${stop.displayStopCode()}",
                                                style = MaterialTheme.typography.labelLarge,
                                                color = codeTint
                                            )
                                            Spacer(modifier = Modifier.width(10.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = stop.displayName(),
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = if (stop.hasCustomName()) {
                                                        "${stop.name} · ${stop.parsedLines().take(5).joinToString(", ")}"
                                                    } else {
                                                        stop.parsedLines().take(6).joinToString(", ")
                                                    },
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                        if (idx < suggestions.lastIndex) {
                                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                                        }
                                    }
                                }
                            }

                            OutlinedButton(
                                onClick = onJumpToMapPicker,
                                shape = CircleShape,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Outlined.Map, contentDescription = null, modifier = Modifier.size(17.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(stringResource(R.string.editor_pick_stop))
                            }
                        }
                    }
                }

                // Tile C: Líneas — always directly interactive with large tappable EMT circles
                val availableLines = remember(state.selectedStop) {
                    state.selectedStop?.parsedLines().orEmpty()
                }
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = tileColor,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Outlined.AltRoute,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(14.dp))
                                Text(
                                    text = "Líneas",
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }

                            if (availableLines.isNotEmpty()) {
                                val allSelected = state.selectedLines.isEmpty()
                                Surface(
                                    onClick = onClearLines,
                                    shape = CircleShape,
                                    color = if (allSelected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainer
                                    }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        if (allSelected) {
                                            Icon(
                                                imageVector = Icons.Rounded.Check,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onPrimary,
                                                modifier = Modifier.size(14.dp)
                                            )
                                        }
                                        Text(
                                            text = "Todas",
                                            style = MaterialTheme.typography.labelMedium.copy(
                                                fontWeight = if (allSelected) FontWeight.SemiBold else FontWeight.Medium
                                            ),
                                            color = if (allSelected) {
                                                MaterialTheme.colorScheme.onPrimary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        if (availableLines.isEmpty()) {
                            Text(
                                text = "Selecciona primero una parada para elegir líneas",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                availableLines.forEach { line ->
                                    val isSelected = state.selectedLines.contains(line)
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .size(48.dp)
                                            .clip(CircleShape)
                                            .then(
                                                if (isSelected) {
                                                    Modifier.border(
                                                        width = 2.dp,
                                                        color = MaterialTheme.colorScheme.onSurface,
                                                        shape = CircleShape
                                                    )
                                                } else Modifier
                                            )
                                            .clickable { onToggleLine(line) }
                                            .testTag("editor_line_chip_$line")
                                    ) {
                                        EmtLineBadge(
                                            line = line,
                                            size = 40.dp,
                                            outlined = !isSelected,
                                            service = state.selectedStop?.transitService() ?: TransitService.EMT
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Tile D: Aviso activo switch (Bottom rounded)
                Surface(
                    shape = RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp, bottomStart = 18.dp, bottomEnd = 18.dp),
                    color = tileColor,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onToggleEnabled(!state.isEnabled) }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.NotificationsActive,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(14.dp))
                        Text(
                            text = "Aviso activo",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = state.isEnabled,
                            onCheckedChange = onToggleEnabled
                        )
                    }
                }
            }

            // 6. Google Clock M3 Expressive Footer ("Eliminar" left pill + "Guardar" right pill)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp, bottom = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                if (isEditingExisting) {
                    Surface(
                        onClick = onDelete,
                        shape = CircleShape,
                        color = tileColor,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("sheet_delete_alert_button")
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.home_delete_alert),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                } else {
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text("Cancelar")
                    }
                }

                Button(
                    onClick = {
                        if (isPreviewInActiveWindow &&
                            !hasNotificationPermission &&
                            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                        ) {
                            pendingSaveAfterPermission = true
                            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            onSave()
                        }
                    },
                    enabled = state.selectedStop != null,
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isDark) {
                            MaterialTheme.colorScheme.tertiary
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                        contentColor = if (isDark) {
                            MaterialTheme.colorScheme.onTertiary
                        } else {
                            MaterialTheme.colorScheme.onPrimary
                        }
                    ),
                    contentPadding = PaddingValues(horizontal = 28.dp, vertical = 12.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("save_alert_button")
                ) {
                    Text(
                        text = "Guardar",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
                    )
                }
            }
        }
    }

    if (showStartPicker) {
        MaterialTimePickerDialog(
            title = stringResource(R.string.editor_start_time),
            initialHour = state.startHour,
            initialMinute = state.startMinute,
            confirmLabel = "Siguiente",
            onDismiss = { showStartPicker = false },
            onConfirm = { h, m ->
                onStartTimeChange(h, m)
                showStartPicker = false
                showEndPicker = true
            }
        )
    }

    if (showEndPicker) {
        MaterialTimePickerDialog(
            title = stringResource(R.string.editor_end_time),
            initialHour = state.endHour,
            initialMinute = state.endMinute,
            confirmLabel = "Aceptar",
            onDismiss = { showEndPicker = false },
            onConfirm = { h, m ->
                onEndTimeChange(h, m)
                showEndPicker = false
            }
        )
    }
}

@Composable
private fun ExpressiveSettingTile(
    icon: ImageVector,
    title: String,
    shape: Shape,
    containerColor: androidx.compose.ui.graphics.Color,
    contentColor: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit,
    testTag: String? = null,
    trailing: @Composable () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = shape,
        color = containerColor,
        modifier = Modifier
            .fillMaxWidth()
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 15.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor.copy(alpha = 0.85f),
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(14.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = contentColor,
                modifier = Modifier.weight(1f)
            )
            trailing()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MaterialTimePickerDialog(
    title: String,
    initialHour: Int,
    initialMinute: Int,
    confirmLabel: String = "Aceptar",
    onDismiss: () -> Unit,
    onConfirm: (Int, Int) -> Unit
) {
    val pickerState = rememberTimePickerState(
        initialHour = initialHour,
        initialMinute = initialMinute,
        is24Hour = true
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { TimePicker(state = pickerState) },
        confirmButton = {
            Button(onClick = { onConfirm(pickerState.hour, pickerState.minute) }) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancelar")
            }
        }
    )
}
