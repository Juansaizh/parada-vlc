package com.example.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.Typeface

/**
 * Shared visual spec and bitmap renderer for official EMT València bus line badges,
 * used by both Jetpack Compose UI and Android RemoteViews live notifications.
 */
object EmtLineStyle {
    const val EMT_RED_ARGB: Int = 0xFFD40A2E.toInt()
    const val EMT_NIGHT_BLUE_ARGB: Int = 0xFF154687.toInt()
    const val EMT_URGENT_GREEN_ARGB: Int = 0xFF008F5A.toInt()
    const val EMT_URGENT_GREEN_DARK_ARGB: Int = 0xFF34D399.toInt()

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

    fun isNightOnlyLine(line: String): Boolean =
        normalizeLineCode(line).startsWith("N")

    fun hasNightCrescent(line: String): Boolean {
        val clean = normalizeLineCode(line)
        return !clean.startsWith("N") && clean in NIGHT_SERVICE_LINES
    }

    /**
     * Renders a crisp, high-legibility circular EMT line badge bitmap specifically tuned
     * for small Android notification sizes (uses clean non-condensed bold sans-serif numerals
     * without fake-bold smearing, while preserving the official red circle & night crescent).
     */
    fun renderBadgeBitmap(
        context: Context,
        line: String,
        sizePx: Int = 144
    ): Bitmap {
        val clean = normalizeLineCode(line)
        val nightOnly = isNightOnlyLine(clean)
        val nightCrescent = hasNightCrescent(clean)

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
            clean.length >= 3 -> sizePx * 0.39f
            clean.length == 2 -> sizePx * 0.49f
            else -> sizePx * 0.58f
        }

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            color = Color.WHITE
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
     * for the next arriving bus.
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
     * Renders a Google Maps-style vertical transit approach indicator for the next arriving bus:
     * a vertical route stem with the last 3 stop markers from top (3 stops away) down to bottom
     * (your stop) and a glowing white-ringed circular bus line badge sliding down in real time.
     */
    fun renderVerticalApproachBarBitmap(
        line: String,
        minutesRemaining: Int,
        isArrivingNow: Boolean,
        isDarkSurface: Boolean,
        widthPx: Int = 176,
        heightPx: Int = 352
    ): Bitmap {
        val clean = normalizeLineCode(line)
        val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val progress = computeLastThreeStopsProgress(minutesRemaining, isArrivingNow)
        val isFinalStretch = isArrivingNow || minutesRemaining <= 2
        val activeColor = when {
            isFinalStretch -> if (isDarkSurface) 0xFF10B981.toInt() else 0xFF009B63.toInt()
            isNightOnlyLine(clean) -> EMT_NIGHT_BLUE_ARGB
            else -> EMT_RED_ARGB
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

        // 3. Four stop milestone dots along the vertical track (3 stops, 2 stops, 1 stop, Your stop)
        val dotTop = trackTop + stemHalfW
        val dotBottom = trackBottom - stemHalfW
        val dotRadius = stemHalfW * 0.46f
        for (i in 0..3) {
            val dotY = dotTop + (dotBottom - dotTop) * (i / 3f)
            // Skip dots obscured by the moving bus halo so they never half-peek awkwardly
            if (kotlin.math.abs(dotY - busY) <= haloR - 4f) continue

            val isPassed = dotY < busY
            val isDestination = i == 3
            if (isDestination) {
                // Destination stop marker at bottom when bus has not arrived yet
                paint.color = activeColor
                canvas.drawCircle(cx, dotY, stemHalfW * 0.78f, paint)
                paint.color = Color.WHITE
                canvas.drawCircle(cx, dotY, stemHalfW * 0.42f, paint)
            } else {
                paint.color = if (isPassed) Color.WHITE else unreachedDotColor
                canvas.drawCircle(cx, dotY, dotRadius, paint)
            }
        }

        // 4. Google Maps-style moving bus badge: translucent outer halo + subtle shadow + white ring + colored circle
        paint.color = (activeColor and 0x00FFFFFF) or (if (isDarkSurface) 0x55000000 else 0x44000000)
        canvas.drawCircle(cx, busY, haloR, paint)

        // Subtle elevation rim under white ring for crisp separation on light/dark cards
        paint.color = if (isDarkSurface) 0x55000000 else 0x26000000
        canvas.drawCircle(cx, busY + 2f, ringR + 1.5f, paint)

        paint.color = Color.WHITE
        canvas.drawCircle(cx, busY, ringR, paint)

        paint.color = activeColor
        canvas.drawCircle(cx, busY, badgeR, paint)

        // 5. Crisp non-condensed bold bus number inside the circle (no "L")
        val badgeDiameter = badgeR * 2f
        val textSizePx = when {
            clean.length >= 3 -> badgeDiameter * 0.41f
            clean.length == 2 -> badgeDiameter * 0.52f
            else -> badgeDiameter * 0.62f
        }
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            color = Color.WHITE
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
