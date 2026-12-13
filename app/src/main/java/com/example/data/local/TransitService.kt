package com.example.data.local

import kotlin.math.abs

enum class TransitService(
    val code: String,
    val displayName: String,
    val shortName: String,
    val subtitle: String
) {
    EMT(
        code = "EMT",
        displayName = "EMT València",
        shortName = "EMT",
        subtitle = "Autobuses urbanos · Tiempo real"
    ),
    METROBUS(
        code = "METROBUS",
        displayName = "MetroBus",
        shortName = "MetroBus",
        subtitle = "Interurbanos ATMV · Horario oficial"
    );

    companion object {
        const val METROBUS_STOP_ID_BASE = 1_000_000

        fun fromCode(code: String?): TransitService =
            entries.firstOrNull { it.code.equals(code?.trim(), ignoreCase = true) } ?: EMT

        fun metroBusInternalStopId(externalStopId: String): Int {
            val cleaned = externalStopId.trim()
            val numeric = cleaned.toIntOrNull()
            return if (numeric != null && numeric in 1..899_999) {
                METROBUS_STOP_ID_BASE + numeric
            } else {
                2_000_000 + (abs(cleaned.hashCode()) % 500_000_000)
            }
        }
    }
}
