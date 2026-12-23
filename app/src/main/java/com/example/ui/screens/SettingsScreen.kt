package com.example.ui.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.BatterySaver
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.R
import com.example.data.local.ThemeMode
import com.example.data.local.UserPreferences
import com.example.ui.components.hasValidGoogleMapsKey
import com.example.ui.theme.LocalIsDarkTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SettingsScreen(
    preferences: UserPreferences,
    emtStopCount: Int,
    metroBusStopCount: Int,
    metroValenciaStopCount: Int,
    alicanteBusStopCount: Int,
    tramAlicanteStopCount: Int,
    isSyncingCatalog: Boolean,
    canScheduleExactAlarms: Boolean,
    onToggleDynamicColor: (Boolean) -> Unit,
    onSelectThemeMode: (ThemeMode) -> Unit,
    onSelectRefreshInterval: (Int) -> Unit,
    onSyncCatalogNow: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val notificationsGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    } else {
        true
    }

    val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    val isIgnoringBatteryOpt = powerManager?.isIgnoringBatteryOptimizations(context.packageName) == true

    val isDark = LocalIsDarkTheme.current
    val settingsCardColor = if (isDark) {
        MaterialTheme.colorScheme.surfaceContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }
    val settingsCardBorder = if (isDark) {
        BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.42f))
    } else null

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp)
                .statusBarsPadding(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            item {
                Text(
                    text = stringResource(R.string.settings_title),
                    style = MaterialTheme.typography.displaySmall,
                    color = MaterialTheme.colorScheme.onBackground
                )
            }

            // Section 1: Pixel 9 Alert Health Diagnostics
            item {
                SectionHeader(stringResource(R.string.settings_section_pixel))
                Spacer(modifier = Modifier.height(8.dp))
                Card(
                    shape = RoundedCornerShape(24.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = settingsCardColor
                    ),
                    border = settingsCardBorder
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        HealthRow(
                            icon = Icons.Outlined.Notifications,
                            title = "Notificaciones del sistema",
                            subtitle = if (notificationsGranted) "Permitidas · Listas para pantalla de bloqueo"
                            else "Desactivadas · Necesarias para ver los avisos",
                            isHealthy = notificationsGranted,
                            actionLabel = "Ajustes",
                            onAction = {
                                val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                    putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                }
                                runCatching { context.startActivity(intent) }
                            }
                        )
                        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                        HealthRow(
                            icon = Icons.Outlined.Alarm,
                            title = "Alarmas exactas",
                            subtitle = if (canScheduleExactAlarms) "Activas · Disparo exacto al minuto"
                            else "Sin permiso · Android podría retrasar el inicio",
                            isHealthy = canScheduleExactAlarms,
                            actionLabel = "Configurar",
                            onAction = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                    runCatching {
                                        context.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM))
                                    }
                                }
                            }
                        )
                        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                        HealthRow(
                            icon = Icons.Outlined.BatterySaver,
                            title = stringResource(R.string.settings_battery_title),
                            subtitle = if (isIgnoringBatteryOpt) "Sin restricciones · Ideal para Pixel Doze"
                            else stringResource(R.string.settings_battery_sub),
                            isHealthy = isIgnoringBatteryOpt,
                            actionLabel = "Abrir",
                            onAction = {
                                val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                                runCatching { context.startActivity(intent) }
                                    .onFailure {
                                        val fallback = Intent(
                                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                            Uri.parse("package:${context.packageName}")
                                        )
                                        runCatching { context.startActivity(fallback) }
                                    }
                            }
                        )
                    }
                }
            }

            // Section 2: Appearance (Material You Dynamic Color + Theme + Refresh interval)
            item {
                SectionHeader(stringResource(R.string.settings_section_appearance))
                Spacer(modifier = Modifier.height(8.dp))
                Card(
                    shape = RoundedCornerShape(24.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = settingsCardColor
                    ),
                    border = settingsCardBorder
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Palette,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.settings_dynamic_color),
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    text = stringResource(R.string.settings_dynamic_color_sub),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = preferences.useDynamicColor,
                                onCheckedChange = onToggleDynamicColor,
                                modifier = Modifier.testTag("dynamic_color_switch")
                            )
                        }

                        HorizontalDivider()

                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = stringResource(R.string.settings_theme_mode),
                                style = MaterialTheme.typography.titleSmall
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                SettingsOptionPill(
                                    label = stringResource(R.string.settings_theme_system),
                                    selected = preferences.themeMode == ThemeMode.SYSTEM,
                                    onClick = { onSelectThemeMode(ThemeMode.SYSTEM) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("theme_mode_system")
                                )
                                SettingsOptionPill(
                                    label = stringResource(R.string.settings_theme_light),
                                    selected = preferences.themeMode == ThemeMode.LIGHT,
                                    onClick = { onSelectThemeMode(ThemeMode.LIGHT) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("theme_mode_light")
                                )
                                SettingsOptionPill(
                                    label = stringResource(R.string.settings_theme_dark),
                                    selected = preferences.themeMode == ThemeMode.DARK,
                                    onClick = { onSelectThemeMode(ThemeMode.DARK) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("theme_mode_dark")
                                )
                            }
                        }

                        HorizontalDivider()

                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Timer,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = stringResource(R.string.settings_refresh_interval),
                                    style = MaterialTheme.typography.titleSmall
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                listOf(30, 60, 90).forEach { seconds ->
                                    SettingsOptionPill(
                                        label = "Cada ${seconds}s",
                                        selected = preferences.refreshIntervalSeconds == seconds,
                                        onClick = { onSelectRefreshInterval(seconds) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("refresh_interval_$seconds")
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Section 3: EMT València Catalog & Google Maps Status
            item {
                SectionHeader(stringResource(R.string.settings_section_data))
                Spacer(modifier = Modifier.height(8.dp))
                Card(
                    shape = RoundedCornerShape(24.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = settingsCardColor
                    ),
                    border = settingsCardBorder
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        val fmt = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())
                        val latestSync = listOf(
                            preferences.lastCatalogSyncEpoch,
                            preferences.lastMetroBusSyncEpoch,
                            preferences.lastMetroValenciaSyncEpoch,
                            preferences.lastAlicanteBusSyncEpoch,
                            preferences.lastTramAlicanteSyncEpoch
                        ).max()
                        val lastSyncText = if (latestSync > 0L) {
                            "Última sincronización: ${fmt.format(Date(latestSync))}"
                        } else {
                            "Pendiente de sincronización con València y Alicante"
                        }
                        val stopsSummary = buildList {
                            if (emtStopCount > 0) add("$emtStopCount EMT")
                            if (metroBusStopCount > 0) add("$metroBusStopCount MetroBus")
                            if (metroValenciaStopCount > 0) add("$metroValenciaStopCount Metro")
                            if (alicanteBusStopCount > 0) add("$alicanteBusStopCount Bus ALC")
                            if (tramAlicanteStopCount > 0) add("$tramAlicanteStopCount TRAM")
                        }.let { parts ->
                            if (parts.isEmpty()) {
                                "Catálogos de València y Alicante listos para descargar"
                            } else {
                                "${parts.joinToString(" · ")} en caché"
                            }
                        }

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Outlined.CloudSync,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stopsSummary,
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    text = lastSyncText,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        FilledTonalButton(
                            onClick = onSyncCatalogNow,
                            enabled = !isSyncingCatalog,
                            shape = CircleShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("sync_catalog_button")
                        ) {
                            if (isSyncingCatalog) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(stringResource(R.string.map_syncing_catalog))
                            } else {
                                Text(stringResource(R.string.settings_sync_now))
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = if (hasValidGoogleMapsKey()) {
                                    "Google Maps SDK activo con MAPS_API_KEY."
                                } else {
                                    "Motor de mapa interactivo activo. Para ver teselas de Google Maps, añade MAPS_API_KEY en el panel Secrets de AI Studio."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsOptionPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (selected) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.45f)
        },
        contentColor = if (selected) {
            MaterialTheme.colorScheme.onSecondaryContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        border = if (selected) {
            null
        } else {
            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
        },
        modifier = modifier.heightIn(min = 40.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge.copy(
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                ),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(horizontal = 4.dp)
    )
}

@Composable
private fun HealthRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    isHealthy: Boolean,
    actionLabel: String,
    onAction: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(text = title, style = MaterialTheme.typography.titleSmall)
                Icon(
                    imageVector = if (isHealthy) Icons.Outlined.CheckCircle else Icons.Outlined.WarningAmber,
                    contentDescription = if (isHealthy) "Activo" else "Requiere atención",
                    tint = if (isHealthy) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(16.dp)
                )
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        TextButton(onClick = onAction) {
            Text(actionLabel)
        }
    }
}
