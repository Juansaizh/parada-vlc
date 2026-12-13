package com.example

import com.example.background.AlertScheduler
import com.example.data.local.BusAlertEntity
import com.example.data.remote.EmtRealtimeClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class ExampleUnitTest {

    @Test
    fun `realtime parser handles nested XML, multi-bus lines, CDATA, XML attributes, and nested HTML`() {
        val client = EmtRealtimeClient()

        // 1. Nested <estimacion> wrapper around multiple <bus> elements (previously collapsed to 1 bus)
        val nestedSaeXml = """
            <solo_parada>
              <estimacion>
                <bus>
                  <linea><![CDATA[70]]></linea>
                  <destino><![CDATA[Alboraia]]></destino>
                  <minutos><![CDATA[6 min.]]></minutos>
                </bus>
                <bus>
                  <linea><![CDATA[70]]></linea>
                  <destino><![CDATA[Alboraia]]></destino>
                  <minutos><![CDATA[18 min.]]></minutos>
                </bus>
                <bus linea="93" destino="Passeig Marítim" minutos="Próximo" />
                <bus linea="10" destino="Sant Marcel·lí" minutos="11" />
              </estimacion>
            </solo_parada>
        """.trimIndent()
        val xmlArrivals = client.parseAnyFormat(nestedSaeXml)
        assertEquals(4, xmlArrivals.size)
        assertEquals("93", xmlArrivals[0].line)
        assertTrue(xmlArrivals[0].isArrivingNow)
        assertEquals("70", xmlArrivals[1].line)
        assertEquals(6, xmlArrivals[1].minutesRemaining)
        assertEquals("10", xmlArrivals[2].line)
        assertEquals(11, xmlArrivals[2].minutesRemaining)
        assertEquals("70", xmlArrivals[3].line)
        assertEquals(18, xmlArrivals[3].minutesRemaining)

        // 2. <arribo> XML with estimacion1 and estimacion2 per line
        val dualSlotXml = """
            <response>
              <arribos>
                <arribo>
                  <linea>9</linea>
                  <destino>Forn d'Alcedo</destino>
                  <estimacion1>4</estimacion1>
                  <estimacion2>19</estimacion2>
                </arribo>
                <arribo>
                  <linea>27</linea>
                  <destino>La Torre</destino>
                  <estimacion1>Próximo</estimacion1>
                  <estimacion2>14</estimacion2>
                </arribo>
              </arribos>
            </response>
        """.trimIndent()
        val dualArrivals = client.parseAnyFormat(dualSlotXml)
        assertEquals(4, dualArrivals.size)
        assertEquals(listOf("27", "9", "27", "9"), dualArrivals.map { it.line })
        assertEquals(listOf(0, 4, 14, 19), dualArrivals.map { it.minutesRemaining })

        // 3. Nested <div><table> HTML with multiple rows and multiple times per line
        val nestedHtml = """
            <div id="solo_parada">
              <table>
                <tr>
                  <td><img alt="Línea C1" src="linea_C1.png" /></td>
                  <td>Centre Històric</td>
                  <td>3 min. · 15 min.</td>
                </tr>
                <tr>
                  <td><img alt="70" src="linea_70.png" /></td>
                  <td>La Fontsanta</td>
                  <td>Próximo</td>
                </tr>
                <tr>
                  <td><img alt="10" src="linea_10.png" /></td>
                  <td>Sant Marcel·lí</td>
                  <td>8 min.</td>
                </tr>
              </table>
            </div>
        """.trimIndent()
        val htmlArrivals = client.parseAnyFormat(nestedHtml)
        assertEquals(4, htmlArrivals.size)
        assertEquals(listOf("70", "C1", "10", "C1"), htmlArrivals.map { it.line })
        assertEquals(listOf(0, 3, 8, 15), htmlArrivals.map { it.minutesRemaining })
    }

    @Test
    fun `alert scheduler computes future trigger on matching weekday`() {
        val mondayMorning = Calendar.getInstance().apply {
            set(2026, Calendar.NOVEMBER, 30, 7, 30, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val alert = BusAlertEntity(
            id = 1L,
            stopId = 508,
            stopName = "Pl. de l'Ajuntament",
            startHour = 7,
            startMinute = 50,
            endHour = 8,
            endMinute = 20,
            daysMask = BusAlertEntity.WEEKDAYS_MASK,
            isEnabled = true
        )

        val next = AlertScheduler.computeNextTriggerMillis(alert, mondayMorning)
        assertNotNull(next)
        assertTrue(next!! > mondayMorning)
        assertEquals("Hoy · 07:50", AlertScheduler.formatNextTriggerLabel(alert, mondayMorning))
    }
}
