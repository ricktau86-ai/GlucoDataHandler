package de.michelinside.glucodatahandler.widget

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** The rows of the pump card on the main screen. */
object PumpDaySummary {
    class Row(val name: String, val value: String, val level: AgeLevel)

    private fun dec(v: Float, digits: Int) = String.format(Locale.getDefault(), "%.${digits}f", v)
    private fun date(t: Long, format: String) = SimpleDateFormat(format, Locale.getDefault()).format(Date(t))

    private fun sameDay(a: Long, b: Long): Boolean {
        val x = Calendar.getInstance()
        val y = Calendar.getInstance()
        x.timeInMillis = a
        y.timeInMillis = b
        return x.get(Calendar.YEAR) == y.get(Calendar.YEAR) && x.get(Calendar.DAY_OF_YEAR) == y.get(Calendar.DAY_OF_YEAR)
    }

    class BolusRow(val time: String, val carbs: String, val units: String, val meal: Boolean)

    /** the day by its date: after midnight without a connection, the last day read is yesterday, not today */
    private fun dayOf(s: PumpSnapshot, now: Long, yesterday: Boolean): PumpDay? {
        val cal = Calendar.getInstance()
        cal.timeInMillis = now
        if (yesterday) cal.add(Calendar.DAY_OF_YEAR, -1)
        return s.days.firstOrNull { sameDay(it.start, cal.timeInMillis) }
    }

    /** every bolus of the day, the first one first */
    fun boluses(s: PumpSnapshot?, now: Long, pt: Boolean, yesterday: Boolean): List<BolusRow> =
        s?.let { dayOf(it, now, yesterday) }?.events?.filter { !it.isStop }?.map {
            BolusRow(date(it.time, "HH:mm"), when {
                it.carbs == 0 -> if (pt) "Correção" else "Correction"
                it.correction -> "${it.carbs} g + corr."
                else -> "${it.carbs} g"
            }, dec(it.units, 2) + " u", it.carbs > 0)
        } ?: emptyList()

    fun rows(s: PumpSnapshot?, state: PumpDataSource.State, now: Long, pt: Boolean, yesterday: Boolean = false): List<Row> {
        val rows = ArrayList<Row>()
        fun add(ptName: String, enName: String, value: String, level: AgeLevel = AgeLevel.OK) = rows.add(Row(if (pt) ptName else enName, value, level))
        if (s == null) {
            when (state) {
                PumpDataSource.State.NO_URL -> add("Falta o endereço", "Address missing", if (pt) "Definições > Widgets" else "Settings > Widgets")
                PumpDataSource.State.BAD_URL -> add("Endereço errado", "Wrong address", if (pt) "Tem de começar por https://" else "Must start with https://")
                PumpDataSource.State.FAILED -> add("Ligação", "Connection", if (pt) "Sem ligação à Tandem" else "No connection to the pump data")
                else -> add("Ligação", "Connection", if (pt) "A ler os dados" else "Reading data")
            }
            return rows
        }
        val shown = dayOf(s, now, yesterday)
        val total = shown?.total ?: Float.NaN
        fun share(v: Float) = if (total > 0F) " (${Math.round(v * 100F / total)}%)" else ""
        if (total.isNaN()) {
            add("Insulina", "Insulin", if (yesterday) (if (pt) "Sem dados" else "No data") else if (pt) "Ainda sem dados" else "No data yet")
        } else if (shown != null) {
            add("Total de insulina", "Total insulin", dec(total, 2) + " u")
            if (!shown.basal.isNaN()) add("Basal", "Basal", dec(shown.basal, 2) + " u" + share(shown.basal))
            if (!shown.bolus.isNaN()) add("Bólus", "Bolus", dec(shown.bolus, 2) + " u" + share(shown.bolus))
        }
        val day = shown?.events ?: emptyList()
        val meals = day.filter { !it.isStop && it.carbs > 0 }
        val corrections = day.filter { !it.isStop && it.carbs == 0 }
        fun sum(l: List<PumpEvent>) = "${l.size} · " + dec(l.sumOf { it.units.toDouble() }.toFloat(), 2) + " u"
        if (!total.isNaN()) {
            add("Com hidratos", "With carbs", sum(meals))
            add("Só correção", "Correction only", sum(corrections))
            add("Hidratos", "Carbs", "${meals.sumOf { it.carbs }} g")
        }
        val stops = day.filter { it.isStop }
        if (stops.isNotEmpty()) {
            val open = stops.any { it.stopMinutes == 0 }
            add("Bomba parada", "Pump stopped", "${stops.size} · ${stops.sumOf { it.stopMinutes }} min" + (if (open) "+" else ""))
        }
        if (yesterday) {
            // without an upload since midnight, yesterday is not complete
            if (shown != null && s.uploadTime > 0L && sameDay(s.uploadTime, shown.start))
                add("Dados até às", "Data until", date(s.uploadTime, "HH:mm"))
            return rows
        }
        if (!s.iob.isNaN()) add("Insulina ativa", "Insulin on board", dec(s.iob, 1) + " u" + (if (s.iobTime.isEmpty()) "" else (if (pt) " às " else " at ") + s.iobTime))
        fun since(at: String, days: Float) = listOf(at, if (days.isNaN()) "" else FullWidgetRenderer.age(days)).filter { it.isNotEmpty() }.joinToString(" · ")
        if (s.reservoir >= 0) add("Cartucho", "Reservoir", "${s.reservoir} u")
        if (s.cartridgeSince.isNotEmpty()) add("Cartucho desde", "Reservoir since", since(s.cartridgeSince, s.cartridgeAge(now)))
        if (s.infusionSince.isNotEmpty() || !s.infusionDays.isNaN()) add("Cateter desde", "Site since", since(s.infusionSince, s.infusionAge(now)), AgeLevel.infusion(s.infusionAge(now)))
        if (s.sensorSince.isNotEmpty() || !s.sensorDays.isNaN()) add("Sensor desde", "Sensor since", since(s.sensorSince, s.sensorAge(now)), AgeLevel.sensor(s.sensorAge(now)))
        if (s.battery.isNotEmpty()) add("Bateria", "Battery", s.battery)
        if (s.mode.isNotEmpty() && s.mode != "normal") add("Modo", "Mode", s.mode)
        add("Último upload", "Last upload", if (s.uploadTime == 0L) (if (pt) "desconhecido" else "unknown")
            else date(s.uploadTime, if (sameDay(s.uploadTime, now)) "HH:mm" else "dd/MM HH:mm") + " · " +
                FullWidgetRenderer.ago(((now - s.uploadTime) / 60_000L).coerceAtLeast(0L).toInt(), pt))
        if (state == PumpDataSource.State.FAILED) add("Ligação", "Connection", if (pt) "Sem ligação agora" else "No connection now")
        return rows
    }
}
