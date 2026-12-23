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

    /** with old data (no connection since yesterday) the title names that day instead of today */
    fun title(s: PumpSnapshot?, now: Long, pt: Boolean): String = "Tandem · " +
        if (s == null || sameDay(s.dayStart, now)) (if (pt) "hoje" else "today") else date(s.dayStart, "dd/MM")

    fun rows(s: PumpSnapshot?, state: PumpDataSource.State, now: Long, pt: Boolean): List<Row> {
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
        val total = s.dayTotal
        fun share(v: Float) = if (total > 0F) " (${Math.round(v * 100F / total)}%)" else ""
        if (total.isNaN()) {
            add("Insulina", "Insulin", if (pt) "Ainda sem dados" else "No data yet")
        } else {
            add("Total de insulina", "Total insulin", dec(total, 2) + " u")
            if (!s.dayBasal.isNaN()) add("Basal", "Basal", dec(s.dayBasal, 2) + " u" + share(s.dayBasal))
            if (!s.dayBolus.isNaN()) add("Bólus", "Bolus", dec(s.dayBolus, 2) + " u" + share(s.dayBolus))
        }
        val day = s.events.filter { it.time >= s.dayStart }
        val meals = day.filter { !it.isStop && it.carbs > 0 }
        val corrections = day.filter { !it.isStop && it.carbs == 0 }
        fun sum(l: List<PumpEvent>) = "${l.size} · " + dec(l.sumOf { it.units.toDouble() }.toFloat(), 2) + " u"
        if (!total.isNaN()) {
            add("Com hidratos", "With carbs", sum(meals))
            add("Só correção", "Correction only", sum(corrections))
            add("Hidratos", "Carbs", "${meals.sumOf { it.carbs }} g")
        }
        if (!s.iob.isNaN()) add("Insulina ativa", "Insulin on board", dec(s.iob, 1) + " u" + (if (s.iobTime.isEmpty()) "" else (if (pt) " às " else " at ") + s.iobTime))
        fun since(at: String, days: Float) = listOf(at, if (days.isNaN()) "" else FullWidgetRenderer.age(days)).filter { it.isNotEmpty() }.joinToString(" · ")
        if (s.reservoir >= 0) add("Cartucho", "Reservoir", "${s.reservoir} u")
        if (s.cartridgeSince.isNotEmpty()) add("Cartucho desde", "Reservoir since", since(s.cartridgeSince, s.cartridgeAge(now)))
        if (s.infusionSince.isNotEmpty() || !s.infusionDays.isNaN()) add("Cateter desde", "Site since", since(s.infusionSince, s.infusionAge(now)), AgeLevel.infusion(s.infusionAge(now)))
        if (s.sensorSince.isNotEmpty() || !s.sensorDays.isNaN()) add("Sensor desde", "Sensor since", since(s.sensorSince, s.sensorAge(now)), AgeLevel.sensor(s.sensorAge(now)))
        if (s.battery.isNotEmpty()) add("Bateria", "Battery", s.battery)
        val stops = day.filter { it.isStop }
        if (stops.isNotEmpty()) {
            val open = stops.any { it.stopMinutes == 0 }
            add("Bomba parada", "Pump stopped", "${stops.size} · ${stops.sumOf { it.stopMinutes }} min" + (if (open) "+" else ""))
        }
        if (s.mode.isNotEmpty() && s.mode != "normal") add("Modo", "Mode", s.mode)
        add("Último upload", "Last upload", if (s.uploadTime == 0L) (if (pt) "desconhecido" else "unknown")
            else date(s.uploadTime, if (sameDay(s.uploadTime, now)) "HH:mm" else "dd/MM HH:mm") + " · " +
                FullWidgetRenderer.ago(((now - s.uploadTime) / 60_000L).coerceAtLeast(0L).toInt(), pt))
        if (state == PumpDataSource.State.FAILED) add("Ligação", "Connection", if (pt) "Sem ligação agora" else "No connection now")
        return rows
    }
}
