package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey
import java.util.Calendar
import java.util.Locale

@Entity(tableName = "bus_alerts")
data class BusAlertEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val label: String = "",
    val stopId: Int,
    val stopName: String,
    val proximasLlegadasUrl: String = "",
    val selectedLinesCsv: String = "",
    val startHour: Int,
    val startMinute: Int,
    val endHour: Int,
    val endMinute: Int,
    val daysMask: Int = WEEKDAYS_MASK,
    val isEnabled: Boolean = true,
    val lastSummary: String = "",
    val lastUpdatedEpoch: Long = 0L,
    val service: String = TransitService.EMT.code
) {
    fun transitService(): TransitService = TransitService.fromCode(service)

    fun isMetroBus(): Boolean = transitService() == TransitService.METROBUS

    fun isMetroValencia(): Boolean = transitService() == TransitService.METROVALENCIA

    fun isAlicanteBus(): Boolean = transitService() == TransitService.ALICANTE_BUS

    fun isTramAlicante(): Boolean = transitService() == TransitService.TRAM_ALICANTE

    fun isRailService(): Boolean = transitService().isRail

    fun selectedLines(): List<String> =
        selectedLinesCsv
            .split(",")
            .map { it.trim().uppercase() }
            .filter { it.isNotEmpty() }
            .distinct()

    fun formattedStart(): String = String.format(Locale.getDefault(), "%02d:%02d", startHour, startMinute)

    fun formattedEnd(): String = String.format(Locale.getDefault(), "%02d:%02d", endHour, endMinute)

    fun formattedWindow(): String = "${formattedStart()} – ${formattedEnd()}"

    fun isDayActive(dayIndexMonZero: Int): Boolean = (daysMask and (1 shl dayIndexMonZero)) != 0

    fun windowDurationMinutes(): Int {
        val startTotal = startHour * 60 + startMinute
        val endTotal = endHour * 60 + endMinute
        val diff = if (endTotal > startTotal) endTotal - startTotal else (24 * 60 - startTotal) + endTotal
        return diff.coerceIn(5, 360)
    }

    companion object {
        const val MON = 1 shl 0
        const val TUE = 1 shl 1
        const val WED = 1 shl 2
        const val THU = 1 shl 3
        const val FRI = 1 shl 4
        const val SAT = 1 shl 5
        const val SUN = 1 shl 6

        const val WEEKDAYS_MASK = MON or TUE or WED or THU or FRI
        const val WEEKEND_MASK = SAT or SUN
        const val ALL_DAYS_MASK = WEEKDAYS_MASK or WEEKEND_MASK

        val DAY_SHORT_LABELS = listOf("L", "M", "X", "J", "V", "S", "D")
        val DAY_FULL_SHORT_LABELS = listOf("Lun", "Mar", "Mié", "Jue", "Vie", "Sáb", "Dom")

        fun calendarDayToMonZeroIndex(calendarDayOfWeek: Int): Int = when (calendarDayOfWeek) {
            Calendar.MONDAY -> 0
            Calendar.TUESDAY -> 1
            Calendar.WEDNESDAY -> 2
            Calendar.THURSDAY -> 3
            Calendar.FRIDAY -> 4
            Calendar.SATURDAY -> 5
            Calendar.SUNDAY -> 6
            else -> 0
        }
    }
}
