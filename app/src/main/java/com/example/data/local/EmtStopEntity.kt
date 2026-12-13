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
    val updatedAt: Long = System.currentTimeMillis()
) {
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
        val valid = validRealtimeUrlOrBlank()
        return if (valid.isNotEmpty() && !valid.contains("MapUtilsPetitions", ignoreCase = true)) {
            valid
        } else {
            "https://emtvalencia.info/"
        }
    }
}
