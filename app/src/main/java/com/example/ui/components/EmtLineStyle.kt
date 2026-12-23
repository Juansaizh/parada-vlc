package com.example.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.Typeface

import com.example.data.local.TransitService

/**
 * Shared visual spec and bitmap renderer for official EMT València and MetroBus (ATMV)
 * bus line badges, used by both Jetpack Compose UI and Android RemoteViews live notifications.
 */
object EmtLineStyle {
    const val EMT_RED_ARGB: Int = 0xFFD40A2E.toInt()
    const val EMT_NIGHT_BLUE_ARGB: Int = 0xFF154687.toInt()
    const val METROBUS_YELLOW_ARGB: Int = 0xFFF2B705.toInt()
    const val METROBUS_INK_ARGB: Int = 0xFF1C1604.toInt()
    const val EMT_URGENT_GREEN_ARGB: Int = 0xFF008F5A.toInt()
    const val EMT_URGENT_GREEN_DARK_ARGB: Int = 0xFF34D399.toInt()
    const val METROVALENCIA_HUB_ARGB: Int = 0xFF068E63.toInt()
    const val ALICANTE_BUS_BLUE_ARGB: Int = 0xFF0066B3.toInt()
    const val TRAM_ALICANTE_HUB_ARGB: Int = 0xFFE04F16.toInt()

    // Official Metrovalencia (FGV) line colors (L1–L10)
    private val METROVALENCIA_LINE_COLORS: Map<String, Pair<Int, Int>> = mapOf(
        "1" to (0xFFE1A92A.toInt() to 0xFF1C1604.toInt()),   // Yellow
        "2" to (0xFFB3257D.toInt() to Color.WHITE),          // Pink / Magenta
        "3" to (0xFFC41833.toInt() to Color.WHITE),          // Red
        "4" to (0xFF1E4B90.toInt() to Color.WHITE),          // Blue (Tram)
        "5" to (0xFF068E63.toInt() to Color.WHITE),          // Green
        "6" to (0xFF7657AA.toInt() to Color.WHITE),          // Purple (Tram)
        "7" to (0xFFDA7A18.toInt() to Color.WHITE),          // Orange
        "8" to (0xFF52BACC.toInt() to 0xFF07242A.toInt()),   // Cyan (Tram)
        "9" to (0xFFA16E42.toInt() to Color.WHITE),          // Brown
        "10" to (0xFFB3CB6D.toInt() to 0xFF1B2407.toInt())   // Light Green (Tram)
    )

    // Official TRAM d'Alacant (FGV) line colors (L1, L2, L3, L4, L5, L9)
    private val TRAM_ALICANTE_LINE_COLORS: Map<String, Pair<Int, Int>> = mapOf(
        "1" to (0xFFE2001A.toInt() to Color.WHITE),          // Red (Luceros - Benidorm)
        "2" to (0xFF009036.toInt() to Color.WHITE),          // Green (Luceros - Sant Vicent)
        "3" to (0xFFF2B705.toInt() to 0xFF1C1604.toInt()),   // Yellow (Luceros - El Campello)
        "4" to (0xFF7B3FA0.toInt() to Color.WHITE),          // Purple (Luceros - Plaza La Coruña)
        "5" to (0xFF1B4B9B.toInt() to Color.WHITE),          // Navy Blue (Porta del Mar - Plaza La Coruña)
        "9" to (0xFF6B7280.toInt() to Color.WHITE)           // Slate Grey (Benidorm - Dénia)
    )

    // Official EMT València daytime lines that also run the night network ("red nocturna"),
    // marked by the navy blue crescent moon on the lower-right edge of the crimson circle.
    val NIGHT_SERVICE_LINES: Set<String> = setOf(
        "4", "7", "8", "9", "10", "14", "16", "19",
        "24", "25", "26", "27", "28", "60", "62", "64",
        "67", "70", "72", "73", "81", "93", "99", "C3"
    )

    // Exact offset ratios for the inner red circle over the navy base to produce
    // EMT València's lower-right crescent moon (horns at ~12:45 and ~6:45, thickest at ~4:00).
    const val CRESCENT_RED_RADIUS_FACTOR = 1.10f
    const val CRESCENT_OFFSET_X_FACTOR = -0.42f
    const val CRESCENT_OFFSET_Y_FACTOR = -0.23f

    fun normalizeLineCode(line: String): String {
        val raw = line.trim().uppercase()
        return if (raw.startsWith("L") && raw.length > 1 && raw[1].isDigit()) {
            raw.removePrefix("L")
        } else {
            raw
        }
    }

    fun metroValenciaLineColorArgb(line: String): Int {
        val clean = normalizeLineCode(line)
        return METROVALENCIA_LINE_COLORS[clean]?.first ?: METROVALENCIA_HUB_ARGB
    }

    fun metroValenciaLineTextColorArgb(line: String): Int {
        val clean = normalizeLineCode(line)
        return METROVALENCIA_LINE_COLORS[clean]?.second ?: Color.WHITE
    }

    fun tramAlicanteLineColorArgb(line: String): Int {
        val clean = normalizeLineCode(line)
        return TRAM_ALICANTE_LINE_COLORS[clean]?.first ?: TRAM_ALICANTE_HUB_ARGB
    }

    fun tramAlicanteLineTextColorArgb(line: String): Int {
        val clean = normalizeLineCode(line)
        return TRAM_ALICANTE_LINE_COLORS[clean]?.second ?: Color.WHITE
    }

    fun isNightOnlyLine(line: String): Boolean =
        normalizeLineCode(line).startsWith("N")

    fun hasNightCrescent(line: String): Boolean {
        val clean = normalizeLineCode(line)
        return !clean.startsWith("N") && clean in NIGHT_SERVICE_LINES
    }

    /**
     * Renders a crisp, high-legibility circular line badge bitmap specifically tuned
     * for small Android notification sizes, supporting EMT València, MetroBus, and Metrovalencia.
     */
    fun renderBadgeBitmap(
        context: Context,
        line: String,
        sizePx: Int = 144,
        service: TransitService = TransitService.EMT
    ): Bitmap {
        val clean = normalizeLineCode(line)
        val isMetroBus = service == TransitService.METROBUS
        val isMetroValencia = service == TransitService.METROVALENCIA
        val isAlicanteBus = service == TransitService.ALICANTE_BUS
        val isTramAlicante = service == TransitService.TRAM_ALICANTE
        val nightOnly = service == TransitService.EMT && isNightOnlyLine(clean)
        val nightCrescent = service == TransitService.EMT && hasNightCrescent(clean)

        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val cx = sizePx / 2f
        val cy = sizePx / 2f
        val radius = sizePx / 2f

        val clipPath = Path().apply {
            addCircle(cx, cy, radius, Path.Direction.CW)
        }
        canvas.save()
        canvas.clipPath(clipPath)

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }

        when {
            isMetroValencia -> {
                bgPaint.color = metroValenciaLineColorArgb(clean)
                canvas.drawCircle(cx, cy, radius, bgPaint)
            }
            isTramAlicante -> {
                bgPaint.color = tramAlicanteLineColorArgb(clean)
                canvas.drawCircle(cx, cy, radius, bgPaint)
            }
            isAlicanteBus -> {
                bgPaint.color = ALICANTE_BUS_BLUE_ARGB
                canvas.drawCircle(cx, cy, radius, bgPaint)
            }
            isMetroBus -> {
                bgPaint.color = METROBUS_YELLOW_ARGB
                canvas.drawCircle(cx, cy, radius, bgPaint)
            }
            nightOnly -> {
                bgPaint.color = EMT_NIGHT_BLUE_ARGB
                canvas.drawCircle(cx, cy, radius, bgPaint)
            }
            nightCrescent -> {
                bgPaint.color = EMT_NIGHT_BLUE_ARGB
                canvas.drawCircle(cx, cy, radius, bgPaint)
                bgPaint.color = EMT_RED_ARGB
                canvas.drawCircle(
                    cx + radius * CRESCENT_OFFSET_X_FACTOR,
                    cy + radius * CRESCENT_OFFSET_Y_FACTOR,
                    radius * CRESCENT_RED_RADIUS_FACTOR,
                    bgPaint
                )
            }
            else -> {
                bgPaint.color = EMT_RED_ARGB
                canvas.drawCircle(cx, cy, radius, bgPaint)
            }
        }
        canvas.restore()

        val textSizePx = when {
            clean.length >= 4 -> sizePx * 0.31f
            clean.length == 3 -> sizePx * 0.39f
            clean.length == 2 -> sizePx * 0.49f
            else -> sizePx * 0.58f
        }

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            color = when {
                isMetroValencia -> metroValenciaLineTextColorArgb(clean)
                isTramAlicante -> tramAlicanteLineTextColorArgb(clean)
                isMetroBus -> METROBUS_INK_ARGB
                else -> Color.WHITE
            }
            textSize = textSizePx
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            isFakeBoldText = false
            textAlign = Paint.Align.CENTER
            letterSpacing = if (clean.length >= 3) -0.02f else 0f
        }

        val bounds = Rect()
        textPaint.getTextBounds(clean, 0, clean.length, bounds)
        val textX = cx
        val textY = cy - bounds.exactCenterY()
        canvas.drawText(clean, textX, textY, textPaint)

        return bitmap
    }

    /**
     * Computes progress (0f..1f) across the last 3 approach tranches (~6 min -> 0 min)
     * for the next arriving vehicle.
     */
    fun computeLastThreeStopsProgress(minutesRemaining: Int, isArrivingNow: Boolean): Float {
        if (isArrivingNow || minutesRemaining <= 0) return 1f
        if (minutesRemaining > 6) return 0f
        return ((6f - minutesRemaining) / 6f).coerceIn(0f, 1f)
    }

    fun formatApproachStopLabel(minutesRemaining: Int, isArrivingNow: Boolean): String = when {
        isArrivingNow || minutesRemaining <= 0 -> "Llegando a tu parada"
        minutesRemaining <= 2 -> "Queda ~1 parada"
        minutesRemaining <= 4 -> "Quedan ~2 paradas"
        minutesRemaining <= 6 -> "Quedan ~3 paradas"
        else -> "A más de 3 paradas"
    }

    fun formatCompactCollapsedEta(minutesRemaining: Int, isArrivingNow: Boolean): String = when {
        isArrivingNow || minutesRemaining <= 0 -> "Próximo (Ahora)"
        minutesRemaining <= 2 -> "En $minutesRemaining min · ~1 parada"
        minutesRemaining <= 4 -> "En $minutesRemaining min · ~2 paradas"
        minutesRemaining <= 6 -> "En $minutesRemaining min · ~3 paradas"
        else -> "En $minutesRemaining min · +3 paradas"
    }

    /**
     * Renders a Google Maps-style vertical transit approach indicator for the next arriving vehicle.
     */
    fun renderVerticalApproachBarBitmap(
        line: String,
        minutesRemaining: Int,
        isArrivingNow: Boolean,
        isDarkSurface: Boolean,
        widthPx: Int = 176,
        heightPx: Int = 352,
        service: TransitService = TransitService.EMT
    ): Bitmap {
        val clean = normalizeLineCode(line)
        val isMetroBus = service == TransitService.METROBUS
        val isMetroValencia = service == TransitService.METROVALENCIA
        val isAlicanteBus = service == TransitService.ALICANTE_BUS
        val isTramAlicante = service == TransitService.TRAM_ALICANTE
        val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val progress = computeLastThreeStopsProgress(minutesRemaining, isArrivingNow)
        val isFinalStretch = isArrivingNow || minutesRemaining <= 2
        val activeColor = when {
            isFinalStretch -> if (isDarkSurface) 0xFF10B981.toInt() else 0xFF009B63.toInt()
            isMetroValencia -> metroValenciaLineColorArgb(clean)
            isTramAlicante -> tramAlicanteLineColorArgb(clean)
            isAlicanteBus -> ALICANTE_BUS_BLUE_ARGB
            isMetroBus -> METROBUS_YELLOW_ARGB
            isNightOnlyLine(clean) -> EMT_NIGHT_BLUE_ARGB
            else -> EMT_RED_ARGB
        }
        val badgeTextColor = when {
            isFinalStretch -> Color.WHITE
            isMetroValencia -> metroValenciaLineTextColorArgb(clean)
            isTramAlicante -> tramAlicanteLineTextColorArgb(clean)
            isMetroBus -> METROBUS_INK_ARGB
            else -> Color.WHITE
        }
        val trackColor = if (isDarkSurface) 0xFF4B5362.toInt() else 0xFFCBD2DC.toInt()
        val unreachedDotColor = if (isDarkSurface) 0xFF98A2B3.toInt() else Color.WHITE

        val isCompact = heightPx < 240
        val cx = widthPx / 2f
        val haloR = if (isCompact) widthPx * 0.325f else widthPx * 0.352f
        val ringR = haloR * 0.84f
        val badgeR = haloR * 0.71f
        val stemHalfW = if (isCompact) widthPx * 0.075f else widthPx * 0.080f

        val trackTop = if (isCompact) 10f else 14f
        val trackBottom = heightPx - trackTop
        val busTopY = haloR + 2f
        val busBottomY = heightPx - haloR - 2f
        val busY = busTopY + (busBottomY - busTopY) * progress

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

        // 1. Full vertical route track (remaining stops)
        paint.color = trackColor
        canvas.drawRoundRect(
            cx - stemHalfW,
            trackTop,
            cx + stemHalfW,
            trackBottom,
            stemHalfW,
            stemHalfW,
            paint
        )

        // 2. Active filled vertical bar from top down to the bus position
        paint.color = activeColor
        val filledBottom = (busY + stemHalfW).coerceAtMost(trackBottom)
        canvas.drawRoundRect(
            cx - stemHalfW,
            trackTop,
            cx + stemHalfW,
            filledBottom,
            stemHalfW,
            stemHalfW,
            paint
        )

        // 3. Four stop milestone dots along the vertical track
        val dotTop = trackTop + stemHalfW
        val dotBottom = trackBottom - stemHalfW
        val dotRadius = stemHalfW * 0.46f
        for (i in 0..3) {
            val dotY = dotTop + (dotBottom - dotTop) * (i / 3f)
            if (kotlin.math.abs(dotY - busY) <= haloR - 4f) continue

            val isPassed = dotY < busY
            val isDestination = i == 3
            if (isDestination) {
                paint.color = activeColor
                canvas.drawCircle(cx, dotY, stemHalfW * 0.78f, paint)
                paint.color = Color.WHITE
                canvas.drawCircle(cx, dotY, stemHalfW * 0.42f, paint)
            } else {
                paint.color = if (isPassed) Color.WHITE else unreachedDotColor
                canvas.drawCircle(cx, dotY, dotRadius, paint)
            }
        }

        // 4. Google Maps-style moving bus badge
        paint.color = (activeColor and 0x00FFFFFF) or (if (isDarkSurface) 0x55000000 else 0x44000000)
        canvas.drawCircle(cx, busY, haloR, paint)

        paint.color = if (isDarkSurface) 0x55000000 else 0x26000000
        canvas.drawCircle(cx, busY + 2f, ringR + 1.5f, paint)

        paint.color = Color.WHITE
        canvas.drawCircle(cx, busY, ringR, paint)

        paint.color = activeColor
        canvas.drawCircle(cx, busY, badgeR, paint)

        // 5. Crisp bold bus number inside the circle
        val badgeDiameter = badgeR * 2f
        val textSizePx = when {
            clean.length >= 4 -> badgeDiameter * 0.32f
            clean.length == 3 -> badgeDiameter * 0.41f
            clean.length == 2 -> badgeDiameter * 0.52f
            else -> badgeDiameter * 0.62f
        }
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            color = badgeTextColor
            textSize = textSizePx
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            isFakeBoldText = false
            textAlign = Paint.Align.CENTER
            letterSpacing = if (clean.length >= 3) -0.02f else 0f
        }
        val bounds = Rect()
        textPaint.getTextBounds(clean, 0, clean.length, bounds)
        canvas.drawText(clean, cx, busY - bounds.exactCenterY(), textPaint)

        return bitmap
    }
}
