package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.DirectionsBus
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LargeFloatingActionButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxState
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.R
import com.example.background.AlertScheduler
import com.example.data.local.BusAlertEntity
import com.example.ui.components.EmtLineBadge
import com.example.ui.theme.AlicanteBusAccentDark
import com.example.ui.theme.AlicanteBusAccentLight
import com.example.ui.theme.LineBadgeAlicanteBusBlue
import com.example.ui.theme.LineBadgeMetroBusYellow
import com.example.ui.theme.LineBadgeMetroValenciaHub
import com.example.ui.theme.LineBadgeTramAlicanteHub
import com.example.ui.theme.LocalIsDarkTheme
import com.example.ui.theme.MetroBusAccentDark
import com.example.ui.theme.MetroValenciaBrandDark
import com.example.ui.theme.MetroValenciaBrandLight
import com.example.ui.theme.OnLineBadgeMetroBusYellow
import com.example.ui.theme.OnSwipeDeleteDark
import com.example.ui.theme.OnSwipeDeleteLight
import com.example.ui.theme.SwipeDeleteContainerDark
import com.example.ui.theme.SwipeDeleteContainerLight
import com.example.ui.theme.TabularClockLargeStyle
import com.example.ui.theme.TramAlicanteBrandDark
import com.example.ui.theme.TramAlicanteBrandLight
import kotlin.math.abs

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlertsScreen(
    alerts: List<BusAlertEntity>,
    activeLiveAlertIds: Set<Long>,
    canScheduleExactAlarms: Boolean,
    onCreateNewAlert: () -> Unit,
    onEditAlert: (BusAlertEntity) -> Unit,
    onToggleAlert: (BusAlertEntity, Boolean) -> Unit,
    onDeleteAlert: (BusAlertEntity) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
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

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotificationPermission = granted
    }

    val nextTriggerSummary = remember(alerts) {
        alerts
            .filter { it.isEnabled }
            .mapNotNull { alert ->
                val ts = AlertScheduler.computeNextTriggerMillis(alert) ?: return@mapNotNull null
                ts to AlertScheduler.formatNextTriggerLabel(alert)
            }
            .minByOrNull { it.first }
            ?.second
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp)
                .statusBarsPadding(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 18.dp,
                bottom = 112.dp
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Calm Google Clock-style top header
            item(key = "header") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = stringResource(R.string.home_title),
                        style = MaterialTheme.typography.headlineLarge,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = if (nextTriggerSummary != null) {
                            "Próximo aviso · $nextTriggerSummary"
                        } else {
                            stringResource(R.string.home_subtitle_none)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Notification permission banner (Android 13+)
            if (!hasNotificationPermission && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                item(key = "notif_perm_banner") {
                    PermissionInlineBanner(
                        title = stringResource(R.string.perm_notif_title),
                        body = stringResource(R.string.perm_notif_body),
                        actionLabel = stringResource(R.string.perm_notif_action),
                        icon = Icons.Outlined.NotificationsActive,
                        testTag = "request_notifications_button",
                        onAction = {
                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    )
                }
            }

            // Exact alarm permission banner (Android 12+)
            if (hasNotificationPermission && !canScheduleExactAlarms && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                item(key = "exact_alarm_banner") {
                    PermissionInlineBanner(
                        title = stringResource(R.string.perm_exact_title),
                        body = stringResource(R.string.perm_exact_body),
                        actionLabel = stringResource(R.string.perm_exact_action),
                        icon = Icons.Outlined.Alarm,
                        testTag = "request_exact_alarm_button",
                        onAction = {
                            val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM)
                            runCatching { context.startActivity(intent) }
                        }
                    )
                }
            }

            if (alerts.isEmpty()) {
                item(key = "empty_state") {
                    EmptyAlertsCard(onCreateNewAlert = onCreateNewAlert)
                }
            } else {
                items(alerts, key = { it.id }) { alert ->
                    val isLiveRunning = activeLiveAlertIds.contains(alert.id)
                    val isDark = LocalIsDarkTheme.current
                    val density = LocalDensity.current
                    var pendingUserDismiss by remember(alert.id) { mutableStateOf(false) }
                    var deleteDispatched by remember(alert.id) { mutableStateOf(false) }
                    val dismissState = remember(alert.id, density) {
                        SwipeToDismissBoxState(
                            initialValue = SwipeToDismissBoxValue.Settled,
                            density = density,
                            positionalThreshold = { totalDistance -> totalDistance * 0.36f },
                            confirmValueChange = { target ->
                                if (target == SwipeToDismissBoxValue.StartToEnd ||
                                    target == SwipeToDismissBoxValue.EndToStart
                                ) {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    pendingUserDismiss = true
                                    true
                                } else {
                                    false
                                }
                            }
                        )
                    }

                    LaunchedEffect(dismissState.currentValue) {
                        if (dismissState.currentValue == SwipeToDismissBoxValue.StartToEnd ||
                            dismissState.currentValue == SwipeToDismissBoxValue.EndToStart
                        ) {
                            if (pendingUserDismiss && !deleteDispatched) {
                                deleteDispatched = true
                                pendingUserDismiss = false
                                onDeleteAlert(alert)
                            } else if (!deleteDispatched) {
                                dismissState.snapTo(SwipeToDismissBoxValue.Settled)
                            }
                        }
                    }

                    val isPastThreshold = dismissState.targetValue != SwipeToDismissBoxValue.Settled
                    LaunchedEffect(isPastThreshold) {
                        if (isPastThreshold) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                    }

                    SwipeToDismissBox(
                        state = dismissState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .animateItem(),
                        enableDismissFromStartToEnd = true,
                        enableDismissFromEndToStart = true,
                        backgroundContent = {
                            val offsetPx = runCatching { dismissState.requireOffset() }.getOrDefault(0f)
                            val swipingRight = offsetPx > 1f
                            val swipingLeft = offsetPx < -1f
                            val gapDp = 6.dp
                            val revealedWidthDp = with(density) {
                                (abs(offsetPx).toDp() - gapDp).coerceAtLeast(0.dp)
                            }
                            val pillColor = if (isDark) SwipeDeleteContainerDark else SwipeDeleteContainerLight
                            val iconTint = if (isDark) OnSwipeDeleteDark else OnSwipeDeleteLight
                            val iconScale by animateFloatAsState(
                                targetValue = if (isPastThreshold) 1.14f else 0.96f,
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioMediumBouncy,
                                    stiffness = Spring.StiffnessMedium
                                ),
                                label = "swipe_delete_icon_scale"
                            )
                            val iconAlpha = ((revealedWidthDp.value - 36f) / 30f).coerceIn(0f, 1f)

                            Box(modifier = Modifier.fillMaxSize()) {
                                if ((swipingRight || swipingLeft) && revealedWidthDp > 0.dp) {
                                    Box(
                                        modifier = Modifier
                                            .align(if (swipingRight) Alignment.CenterStart else Alignment.CenterEnd)
                                            .fillMaxHeight()
                                            .width(revealedWidthDp)
                                            .clip(RoundedCornerShape(30.dp))
                                            .background(pillColor),
                                        contentAlignment = if (swipingRight) Alignment.CenterStart else Alignment.CenterEnd
                                    ) {
                                        if (iconAlpha > 0.01f) {
                                            Icon(
                                                imageVector = Icons.Filled.Delete,
                                                contentDescription = stringResource(R.string.home_delete_alert),
                                                tint = iconTint,
                                                modifier = Modifier
                                                    .padding(
                                                        start = if (swipingRight) 26.dp else 0.dp,
                                                        end = if (swipingLeft) 26.dp else 0.dp
                                                    )
                                                    .size(24.dp)
                                                    .alpha(iconAlpha)
                                                    .scale(iconScale)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    ) {
                        BusRoutineCard(
                            alert = alert,
                            isLiveRunning = isLiveRunning,
                            onToggleEnabled = { enabled -> onToggleAlert(alert, enabled) },
                            onOpenSheet = { onEditAlert(alert) }
                        )
                    }
                }
            }
        }

        // Google Clock-style centered circular "+" FAB
        LargeFloatingActionButton(
            onClick = onCreateNewAlert,
            shape = CircleShape,
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 18.dp)
                .size(68.dp)
                .testTag("new_alert_fab")
        ) {
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = stringResource(R.string.home_new_alert),
                modifier = Modifier.size(30.dp)
            )
        }
    }
}

@Composable
private fun PermissionInlineBanner(
    title: String,
    body: String,
    actionLabel: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    testTag: String,
    onAction: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(24.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f)
                )
            }
            FilledTonalButton(
                onClick = onAction,
                modifier = Modifier.testTag(testTag)
            ) {
                Text(actionLabel)
            }
        }
    }
}

@Composable
private fun EmptyAlertsCard(onCreateNewAlert: () -> Unit) {
    val isDark = LocalIsDarkTheme.current
    Card(
        shape = RoundedCornerShape(28.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isDark) {
                MaterialTheme.colorScheme.surfaceContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            }
        ),
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(64.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Outlined.DirectionsBus,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(32.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = stringResource(R.string.home_empty_title),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.home_empty_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(22.dp))
            Button(
                onClick = onCreateNewAlert,
                shape = CircleShape,
                modifier = Modifier.testTag("empty_create_alert_button")
            ) {
                Icon(Icons.Rounded.Add, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.home_empty_cta))
            }
        }
    }
}

@Composable
private fun BusRoutineCard(
    alert: BusAlertEntity,
    isLiveRunning: Boolean,
    onToggleEnabled: (Boolean) -> Unit,
    onOpenSheet: () -> Unit
) {
    val isDark = LocalIsDarkTheme.current
    val isActive = alert.isEnabled || isLiveRunning
    val contentAlpha = if (isActive) 1f else 0.54f

    val containerColor = when {
        isLiveRunning -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = if (isDark) 0.72f else 0.85f)
        alert.isEnabled && isDark -> MaterialTheme.colorScheme.surfaceContainer
        !alert.isEnabled && isDark -> MaterialTheme.colorScheme.surfaceContainerLow
        alert.isEnabled -> MaterialTheme.colorScheme.surfaceContainerLow
        else -> MaterialTheme.colorScheme.surfaceContainerLowest
    }

    val cardBorder = if (isLiveRunning) {
        BorderStroke(1.2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.65f))
    } else null

    val daysSummary = remember(alert.daysMask) { formatCompactDays(alert.daysMask) }
    val topCaption = remember(alert.label, daysSummary) {
        if (alert.label.isNotBlank()) "${alert.label} · $daysSummary" else daysSummary
    }
    val lines = remember(alert.selectedLinesCsv) { alert.selectedLines() }

    Card(
        onClick = onOpenSheet,
        shape = RoundedCornerShape(26.dp),
        colors = CardDefaults.cardColors(containerColor = containerColor),
        border = cardBorder,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("routine_card_${alert.id}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 16.dp)
        ) {
            // Row 1: Subtle label / days summary + Google Clock-style expand indicator
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .alpha(contentAlpha),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = topCaption,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    AnimatedVisibility(
                        visible = isLiveRunning,
                        enter = fadeIn(),
                        exit = fadeOut()
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primary
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.NotificationsActive,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(11.dp)
                                )
                                Text(
                                    text = stringResource(R.string.home_live_badge),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = if (isDark) 0.9f else 0.7f),
                    modifier = Modifier.size(28.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = stringResource(R.string.home_edit_alert),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            // Row 2: Expressive Google Clock time window + Switch
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = alert.formattedWindow(),
                    style = TabularClockLargeStyle.copy(
                        fontSize = 31.sp,
                        lineHeight = 36.sp,
                        fontWeight = if (isActive) FontWeight.Normal else FontWeight.Light
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier
                        .weight(1f)
                        .alpha(contentAlpha)
                )

                Spacer(modifier = Modifier.width(12.dp))

                Switch(
                    checked = alert.isEnabled,
                    onCheckedChange = onToggleEnabled,
                    modifier = Modifier.testTag("routine_switch_${alert.id}")
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Row 3: Structured single-line transit footer (EMT/MetroBus badges + stop name)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .alpha(contentAlpha),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (alert.isMetroBus()) {
                    Surface(
                        shape = CircleShape,
                        color = LineBadgeMetroBusYellow.copy(alpha = if (isDark) 0.24f else 0.34f)
                    ) {
                        Text(
                            text = "MetroBus",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = if (isDark) MetroBusAccentDark else OnLineBadgeMetroBusYellow,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                } else if (alert.isMetroValencia()) {
                    Surface(
                        shape = CircleShape,
                        color = LineBadgeMetroValenciaHub.copy(alpha = if (isDark) 0.28f else 0.16f)
                    ) {
                        Text(
                            text = "Metro",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = if (isDark) MetroValenciaBrandDark else MetroValenciaBrandLight,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                } else if (alert.isAlicanteBus()) {
                    Surface(
                        shape = CircleShape,
                        color = LineBadgeAlicanteBusBlue.copy(alpha = if (isDark) 0.26f else 0.16f)
                    ) {
                        Text(
                            text = "Bus ALC",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = if (isDark) AlicanteBusAccentDark else AlicanteBusAccentLight,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                } else if (alert.isTramAlicante()) {
                    Surface(
                        shape = CircleShape,
                        color = LineBadgeTramAlicanteHub.copy(alpha = if (isDark) 0.28f else 0.16f)
                    ) {
                        Text(
                            text = "TRAM",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = if (isDark) TramAlicanteBrandDark else TramAlicanteBrandLight,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                }
                if (lines.isEmpty()) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh
                    ) {
                        Text(
                            text = stringResource(R.string.home_all_lines),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                } else {
                    val alertService = alert.transitService()
                    lines.take(4).forEach { line ->
                        EmtLineBadge(
                            line = line,
                            size = 22.dp,
                            service = alertService
                        )
                    }
                    if (lines.size > 4) {
                        Text(
                            text = "+${lines.size - 4}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Spacer(modifier = Modifier.width(2.dp))

                Text(
                    text = alert.stopName.ifBlank { "#${alert.stopId}" },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

internal fun formatCompactDays(daysMask: Int): String {
    if (daysMask == BusAlertEntity.ALL_DAYS_MASK) return "Todos los días"
    val names = listOf("lun", "mar", "mié", "jue", "vie", "sáb", "dom")
    val selected = (0..6).filter { (daysMask and (1 shl it)) != 0 }
    if (selected.isEmpty()) return "Sin días"

    val isContiguousRange = selected.size >= 3 &&
        (selected.last() - selected.first() + 1 == selected.size)

    val raw = if (isContiguousRange) {
        "${names[selected.first()]}-${names[selected.last()]}"
    } else {
        selected.joinToString(" ") { names[it] }
    }

    return raw.replaceFirstChar { it.uppercaseChar() }
}
