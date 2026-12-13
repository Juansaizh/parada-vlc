package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.background.NotificationHelper
import com.example.data.local.BusAlertEntity
import com.example.data.remote.BusArrival
import com.example.ui.components.EmtLineStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `read app name from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("Parada VLC", appName)
    }

    @Test
    fun `emt line badge bitmap and night crescent rules match official network`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertTrue(EmtLineStyle.hasNightCrescent("28"))
        assertTrue(EmtLineStyle.hasNightCrescent("L81"))
        assertTrue(EmtLineStyle.hasNightCrescent("C3"))
        assertFalse(EmtLineStyle.hasNightCrescent("6"))
        assertFalse(EmtLineStyle.hasNightCrescent("95"))
        assertFalse(EmtLineStyle.hasNightCrescent("C1"))

        val singleDigit = EmtLineStyle.renderBadgeBitmap(context, "6", sizePx = 144)
        val nightTwoDigit = EmtLineStyle.renderBadgeBitmap(context, "28", sizePx = 144)
        assertEquals(144, singleDigit.width)
        assertEquals(144, singleDigit.height)
        assertEquals(144, nightTwoDigit.width)
        assertEquals(144, nightTwoDigit.height)

        val compactVerticalBar = EmtLineStyle.renderVerticalApproachBarBitmap(
            line = "28",
            minutesRemaining = 2,
            isArrivingNow = false,
            isDarkSurface = true,
            widthPx = 160,
            heightPx = 184
        )
        val expandedVerticalBar = EmtLineStyle.renderVerticalApproachBarBitmap(
            line = "6",
            minutesRemaining = 0,
            isArrivingNow = true,
            isDarkSurface = false,
            widthPx = 176,
            heightPx = 352
        )
        assertEquals(160, compactVerticalBar.width)
        assertEquals(184, compactVerticalBar.height)
        assertEquals(176, expandedVerticalBar.width)
        assertEquals(352, expandedVerticalBar.height)
        assertTrue(EmtLineStyle.formatApproachStopLabel(2, false).contains("1 parada"))
        assertTrue(EmtLineStyle.formatApproachStopLabel(0, true).contains("Llegando"))
        assertTrue(EmtLineStyle.formatCompactCollapsedEta(0, true).contains("Próximo"))
    }

    @Test
    fun `live bus notification builds custom collapsed and expanded views with official badges`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val alert = BusAlertEntity(
            id = 7L,
            stopId = 2223,
            stopName = "Tetuan",
            selectedLinesCsv = "6,28,81",
            daysMask = BusAlertEntity.WEEKDAYS_MASK,
            startHour = 8,
            startMinute = 0,
            endHour = 9,
            endMinute = 0,
            isEnabled = true
        )
        val arrivals = listOf(
            BusArrival(line = "6", destination = "Hosp. La Fe", minutesRemaining = 0, estimatedClockTime = "13:12", isArrivingNow = true),
            BusArrival(line = "28", destination = "Est. del Nord", minutesRemaining = 2, estimatedClockTime = "13:14", isArrivingNow = false),
            BusArrival(line = "81", destination = "Est. del Nord", minutesRemaining = 9, estimatedClockTime = "13:21", isArrivingNow = false)
        )

        val notification = NotificationHelper.buildLiveBusNotification(
            context = context,
            alert = alert,
            matchingArrivals = arrivals,
            statusError = null,
            progressElapsedMinutes = 10,
            progressTotalMinutes = 60,
            isTestMode = false,
            silentUpdate = true
        )

        assertNotNull(notification.contentView)
        assertNotNull(notification.bigContentView)
        assertEquals("Tetuan", notification.extras.getString("android.title"))
    }
}
