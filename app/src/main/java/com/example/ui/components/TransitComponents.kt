package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.local.BusAlertEntity
import com.example.data.local.TransitService
import com.example.ui.theme.AlicanteBusAccentDark
import com.example.ui.theme.AlicanteBusAccentLight
import com.example.ui.theme.ArrivalSoonContainerDark
import com.example.ui.theme.ArrivalSoonContainerLight
import com.example.ui.theme.LineBadgeAlicanteBusBlue
import com.example.ui.theme.LineBadgeEmtNight
import com.example.ui.theme.LineBadgeEmtRed
import com.example.ui.theme.LineBadgeMetroBusYellow
import com.example.ui.theme.LocalIsDarkTheme
import com.example.ui.theme.MetroBusAccentDark
import com.example.ui.theme.MetroBusAccentLight
import com.example.ui.theme.OnArrivalSoonDark
import com.example.ui.theme.OnArrivalSoonLight
import com.example.ui.theme.OnLineBadgeMetroBusYellow

@Composable
fun EmtLineBadge(
    line: String,
    modifier: Modifier = Modifier,
    size: Dp = 32.dp,
    outlined: Boolean = false,
    service: TransitService = TransitService.EMT
) {
    val dark = LocalIsDarkTheme.current
    val clean = EmtLineStyle.normalizeLineCode(line)
    val isMetroBus = service == TransitService.METROBUS
    val isMetroValencia = service == TransitService.METROVALENCIA
    val isAlicanteBus = service == TransitService.ALICANTE_BUS
    val isTramAlicante = service == TransitService.TRAM_ALICANTE
    val isNightOnly = service == TransitService.EMT && EmtLineStyle.isNightOnlyLine(clean)
    val hasNightCrescent = service == TransitService.EMT && EmtLineStyle.hasNightCrescent(clean)
    val mvLineColor = if (isMetroValencia) Color(EmtLineStyle.metroValenciaLineColorArgb(clean)) else Color.Unspecified
    val mvTextColor = if (isMetroValencia) Color(EmtLineStyle.metroValenciaLineTextColorArgb(clean)) else Color.White
    val tramLineColor = if (isTramAlicante) Color(EmtLineStyle.tramAlicanteLineColorArgb(clean)) else Color.Unspecified
    val tramTextColor = if (isTramAlicante) Color(EmtLineStyle.tramAlicanteLineTextColorArgb(clean)) else Color.White
    val badgeColor = when {
        isMetroValencia -> mvLineColor
        isTramAlicante -> tramLineColor
        isAlicanteBus -> LineBadgeAlicanteBusBlue
        isMetroBus -> LineBadgeMetroBusYellow
        isNightOnly -> LineBadgeEmtNight
        else -> LineBadgeEmtRed
    }
    val outlinedAccent = when {
        isMetroValencia -> mvLineColor
        isTramAlicante -> tramLineColor
        isAlicanteBus && dark -> AlicanteBusAccentDark
        isAlicanteBus -> AlicanteBusAccentLight
        isMetroBus && dark -> MetroBusAccentDark
        isMetroBus -> MetroBusAccentLight
        !dark -> badgeColor
        isNightOnly -> Color(0xFF8AB4F8)
        else -> Color(0xFFFF7B7E)
    }
    val outlinedBg = if (dark) {
        MaterialTheme.colorScheme.surfaceContainerHigh
    } else {
        MaterialTheme.colorScheme.surfaceContainerLowest
    }
    val fontSize = when {
        clean.length >= 4 -> (size.value * 0.30f).sp
        clean.length == 3 -> (size.value * 0.38f).sp
        clean.length == 2 -> (size.value * 0.49f).sp
        else -> (size.value * 0.58f).sp
    }

    val filledBorder = when {
        !outlined && isMetroBus && !dark -> BorderStroke(0.8.dp, MetroBusAccentLight.copy(alpha = 0.6f))
        !outlined && isMetroValencia && !dark && (clean == "1" || clean == "8" || clean == "10") ->
            BorderStroke(0.75.dp, Color.Black.copy(alpha = 0.16f))
        !outlined && isTramAlicante && !dark && clean == "3" ->
            BorderStroke(0.75.dp, Color.Black.copy(alpha = 0.18f))
        else -> null
    }

    Surface(
        modifier = modifier.size(size),
        shape = CircleShape,
        color = if (outlined) outlinedBg else badgeColor,
        border = if (outlined) BorderStroke(1.6.dp, outlinedAccent) else filledBorder
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(CircleShape),
            contentAlignment = Alignment.Center
        ) {
            if (!outlined && hasNightCrescent) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val radius = this.size.minDimension / 2f
                    drawCircle(color = LineBadgeEmtNight, radius = radius, center = center)
                    drawCircle(
                        color = LineBadgeEmtRed,
                        radius = radius * EmtLineStyle.CRESCENT_RED_RADIUS_FACTOR,
                        center = Offset(
                            x = center.x + radius * EmtLineStyle.CRESCENT_OFFSET_X_FACTOR,
                            y = center.y + radius * EmtLineStyle.CRESCENT_OFFSET_Y_FACTOR
                        )
                    )
                }
            } else if (outlined && hasNightCrescent) {
                val crescentTint = if (dark) Color(0xFF5B8DEF).copy(alpha = 0.38f) else LineBadgeEmtNight.copy(alpha = 0.22f)
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val radius = this.size.minDimension / 2f
                    drawCircle(color = crescentTint, radius = radius, center = center)
                    drawCircle(
                        color = outlinedBg,
                        radius = radius * EmtLineStyle.CRESCENT_RED_RADIUS_FACTOR,
                        center = Offset(
                            x = center.x + radius * EmtLineStyle.CRESCENT_OFFSET_X_FACTOR,
                            y = center.y + radius * EmtLineStyle.CRESCENT_OFFSET_Y_FACTOR
                        )
                    )
                }
            }

            Text(
                text = clean,
                style = MaterialTheme.typography.titleSmall.copy(
                    fontFamily = FontFamily.SansSerif,
                    fontSize = fontSize,
                    lineHeight = fontSize,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = if (clean.length >= 3) (-0.3).sp else 0.sp,
                    platformStyle = PlatformTextStyle(includeFontPadding = false)
                ),
                color = when {
                    outlined -> outlinedAccent
                    isMetroValencia -> mvTextColor
                    isTramAlicante -> tramTextColor
                    isMetroBus -> OnLineBadgeMetroBusYellow
                    else -> Color.White
                },
                textAlign = TextAlign.Center,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
fun ArrivalCountdownPill(
    minutesRemaining: Int,
    isArrivingNow: Boolean,
    modifier: Modifier = Modifier
) {
    val dark = LocalIsDarkTheme.current
    val isUrgent = isArrivingNow || minutesRemaining <= 7
    val containerColor = when {
        isUrgent && dark -> ArrivalSoonContainerDark
        isUrgent && !dark -> ArrivalSoonContainerLight
        else -> MaterialTheme.colorScheme.secondaryContainer
    }
    val contentColor = when {
        isUrgent && dark -> OnArrivalSoonDark
        isUrgent && !dark -> OnArrivalSoonLight
        else -> MaterialTheme.colorScheme.onSecondaryContainer
    }

    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = containerColor
    ) {
        Text(
            text = if (isArrivingNow) "Llegando" else "en $minutesRemaining min",
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
            color = contentColor,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
        )
    }
}

@Composable
fun WeekdayPillRow(
    daysMask: Int,
    interactive: Boolean = false,
    onToggleDay: ((Int) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val isDark = LocalIsDarkTheme.current
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        BusAlertEntity.DAY_SHORT_LABELS.forEachIndexed { index, label ->
            val selected = (daysMask and (1 shl index)) != 0
            val bg = when {
                selected -> MaterialTheme.colorScheme.primary
                isDark -> MaterialTheme.colorScheme.background
                else -> MaterialTheme.colorScheme.surfaceContainerHigh
            }
            val fg = if (selected) {
                MaterialTheme.colorScheme.onPrimary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .size(height = if (interactive) 42.dp else 32.dp, width = if (interactive) 44.dp else 32.dp)
                    .clip(CircleShape)
                    .background(bg)
                    .then(
                        if (interactive && onToggleDay != null) {
                            Modifier.clickable { onToggleDay(index) }
                        } else {
                            Modifier
                        }
                    )
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        fontSize = if (interactive) 13.5.sp else 12.sp
                    ),
                    color = fg
                )
            }
        }
    }
}

fun formatDistanceMeters(meters: Int?): String? {
    if (meters == null) return null
    return if (meters < 1000) {
        "A $meters m"
    } else {
        val km = meters / 1000.0
        String.format(java.util.Locale.getDefault(), "A %.1f km", km)
    }
}
