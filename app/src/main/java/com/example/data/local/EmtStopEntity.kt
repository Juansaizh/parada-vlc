package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "emt_stops")
data class EmtStopEntity(
    @PrimaryKey val stopId: Int,
    val name: String,
    val linesCsv: String,
    val latitude: Double,
    val longitude: Double,
    val proximasLlegadasUrl: String,
    val isFavorite: Boolean = false,
    val customName: String = "",
    val updatedAt: Long = System.currentTimeMillis(),
    val service: String = TransitService.EMT.code,
    val externalStopId: String = "",
    val stopCode: String = ""
) {
    fun transitService(): TransitService = TransitService.fromCode(service)

    fun isMetroBus(): Boolean = transitService() == TransitService.METROBUS

    fun isMetroValencia(): Boolean = transitService() == TransitService.METROVALENCIA

    fun isAlicanteBus(): Boolean = transitService() == TransitService.ALICANTE_BUS

    fun isTramAlicante(): Boolean = transitService() == TransitService.TRAM_ALICANTE

    fun isRailService(): Boolean = transitService().isRail

    fun displayStopCode(): String = when (transitService()) {
        TransitService.EMT -> stopId.toString()
        TransitService.METROBUS -> stopCode.trim()
            .ifBlank { externalStopId.trim() }
            .ifBlank { (stopId - TransitService.METROBUS_STOP_ID_BASE).coerceAtLeast(1).toString() }
        TransitService.METROVALENCIA -> stopCode.trim()
            .ifBlank { externalStopId.substringBefore("|").trim() }
            .ifBlank { (stopId - TransitService.METROVALENCIA_STOP_ID_BASE).coerceAtLeast(1).toString() }
        TransitService.ALICANTE_BUS -> stopCode.trim()
            .ifBlank { externalStopId.substringBefore("|").trim() }
            .ifBlank { (stopId - TransitService.ALICANTE_BUS_STOP_ID_BASE).coerceAtLeast(1).toString() }
        TransitService.TRAM_ALICANTE -> stopCode.trim()
            .ifBlank { externalStopId.substringBefore("|").trim() }
            .ifBlank { (stopId - TransitService.TRAM_ALICANTE_STOP_ID_BASE).coerceAtLeast(1).toString() }
    }

    fun hasCustomName(): Boolean = customName.isNotBlank()

    fun displayName(): String = customName.trim().ifEmpty { name }

    fun parsedLines(): List<String> =
        linesCsv
            .split(",", ";", " ", "|", "/")
            .map { it.trim().uppercase() }
            .filter { it.isNotEmpty() }
            .distinct()

    fun validRealtimeUrlOrBlank(): String {
        val raw = proximasLlegadasUrl.trim()
        if (raw.isEmpty() || raw.contains("mod_tiempos", ignoreCase = true)) {
            return ""
        }
        return if (raw.startsWith("http://")) {
            raw.replaceFirst("http://", "https://")
        } else if (raw.startsWith("https://")) {
            raw
        } else {
            ""
        }
    }

    fun effectiveWebUrl(): String {
        if (isMetroBus()) return "https://metgovalencia.com/"
        if (isMetroValencia()) {
            val valid = validRealtimeUrlOrBlank()
            return valid.ifEmpty { "https://www.metrovalencia.es/" }
        }
        if (isAlicanteBus()) {
            val valid = validRealtimeUrlOrBlank()
            return valid.ifEmpty { "https://alicante.vectalia.es/" }
        }
        if (isTramAlicante()) {
            val valid = validRealtimeUrlOrBlank()
            return valid.ifEmpty { "https://www.tramalacant.es/" }
        }
        val valid = validRealtimeUrlOrBlank()
        return if (valid.isNotEmpty() && !valid.contains("MapUtilsPetitions", ignoreCase = true)) {
            valid
        } else {
            "https://emtvalencia.info/"
        }
    }
}
