package com.example.data.local

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

enum class TransitCity(
    val code: String,
    val displayName: String,
    val centerLat: Double,
    val centerLon: Double
) {
    VALENCIA(
        code = "VALENCIA",
        displayName = "València",
        centerLat = 39.4699,
        centerLon = -0.3763
    ),
    ALICANTE(
        code = "ALICANTE",
        displayName = "Alicante",
        centerLat = 38.3452,
        centerLon = -0.4810
    );

    val services: List<TransitService>
        get() = TransitService.entries.filter { it.city == this }

    val defaultService: TransitService
        get() = when (this) {
            VALENCIA -> TransitService.EMT
            ALICANTE -> TransitService.ALICANTE_BUS
        }

    companion object {
        fun nearestTo(latitude: Double, longitude: Double): TransitCity {
            return entries.minByOrNull { city ->
                haversineMeters(latitude, longitude, city.centerLat, city.centerLon)
            } ?: VALENCIA
        }

        private fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val r = 6_371_000.0
            val dLat = Math.toRadians(lat2 - lat1)
            val dLon = Math.toRadians(lon2 - lon1)
            val a = sin(dLat / 2) * sin(dLat / 2) +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
                sin(dLon / 2) * sin(dLon / 2)
            val c = 2 * atan2(sqrt(a), sqrt(1 - a))
            return r * c
        }
    }
}

enum class TransitService(
    val code: String,
    val displayName: String,
    val shortName: String,
    val subtitle: String,
    val city: TransitCity,
    val isRail: Boolean = false
) {
    EMT(
        code = "EMT",
        displayName = "EMT València",
        shortName = "EMT",
        subtitle = "Autobuses urbanos · Tiempo real",
        city = TransitCity.VALENCIA,
        isRail = false
    ),
    METROBUS(
        code = "METROBUS",
        displayName = "MetroBus",
        shortName = "MetroBus",
        subtitle = "Interurbanos ATMV · Horario oficial",
        city = TransitCity.VALENCIA,
        isRail = false
    ),
    METROVALENCIA(
        code = "METROVALENCIA",
        displayName = "Metrovalencia",
        shortName = "Metro",
        subtitle = "Metro y tranvía FGV · Tiempo real",
        city = TransitCity.VALENCIA,
        isRail = true
    ),
    ALICANTE_BUS(
        code = "ALICANTE_BUS",
        displayName = "Bus Alicante",
        shortName = "Bus ALC",
        subtitle = "Vectalia TAM · Tiempo real / horario",
        city = TransitCity.ALICANTE,
        isRail = false
    ),
    TRAM_ALICANTE(
        code = "TRAM_ALICANTE",
        displayName = "TRAM d'Alacant",
        shortName = "TRAM",
        subtitle = "Tranvía FGV · Tiempo real",
        city = TransitCity.ALICANTE,
        isRail = true
    );

    companion object {
        const val METROBUS_STOP_ID_BASE = 1_000_000
        const val METROVALENCIA_STOP_ID_BASE = 3_000_000
        const val ALICANTE_BUS_STOP_ID_BASE = 5_000_000
        const val TRAM_ALICANTE_STOP_ID_BASE = 7_000_000

        fun fromCode(code: String?): TransitService =
            entries.firstOrNull { it.code.equals(code?.trim(), ignoreCase = true) } ?: EMT

        fun metroBusInternalStopId(externalStopId: String): Int {
            val cleaned = externalStopId.trim()
            val numeric = cleaned.toIntOrNull()
            return if (numeric != null && numeric in 1..899_999) {
                METROBUS_STOP_ID_BASE + numeric
            } else {
                2_000_000 + (abs(cleaned.hashCode()) % 900_000)
            }
        }

        fun metroValenciaInternalStopId(externalStopId: String): Int {
            val cleaned = externalStopId.trim()
            val numeric = cleaned.toIntOrNull()
            return if (numeric != null && numeric in 1..899_999) {
                METROVALENCIA_STOP_ID_BASE + numeric
            } else {
                4_000_000 + (abs(cleaned.hashCode()) % 900_000)
            }
        }

        fun alicanteBusInternalStopId(externalStopId: String): Int {
            val cleaned = externalStopId.trim()
            val numeric = cleaned.toIntOrNull()
            return if (numeric != null && numeric in 1..899_999) {
                ALICANTE_BUS_STOP_ID_BASE + numeric
            } else {
                6_000_000 + (abs(cleaned.hashCode()) % 900_000)
            }
        }

        fun tramAlicanteInternalStopId(externalStopId: String): Int {
            val cleaned = externalStopId.trim()
            val numeric = cleaned.toIntOrNull()
            return if (numeric != null && numeric in 1..899_999) {
                TRAM_ALICANTE_STOP_ID_BASE + numeric
            } else {
                8_000_000 + (abs(cleaned.hashCode()) % 900_000)
            }
        }
    }
}

