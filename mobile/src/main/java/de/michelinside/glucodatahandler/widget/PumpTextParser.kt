package de.michelinside.glucodatahandler.widget

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/** One line of the pump list: a bolus or a pump stop. */
class PumpEvent(
    val time: Long,
    val units: Float,          // NaN for a stop
    val carbs: Int,            // 0 = bolus without carbs
    val bg: Int,               // 0 = unknown
    val correction: Boolean,
    val stopMinutes: Int = -1  // >= 0: the pump was stopped; 0 = still stopped or unknown duration
) {
    val isStop: Boolean get() = stopMinutes >= 0
}

/** The totals of one day; events hold only that day, oldest first. */
class PumpDay(val start: Long, val total: Float, val basal: Float, val bolus: Float, val events: List<PumpEvent>)

class PumpSnapshot(
    val events: List<PumpEvent>,   // oldest first
    val iob: Float,
    val iobTime: String,
    val reservoir: Int,
    val battery: String,
    val mode: String,
    val infusionDays: Float,
    val sensorDays: Float,
    val dayTotal: Float,
    val uploadTime: Long,          // 0 = unknown
    val dayStart: Long,            // the day that the day values belong to
    val dayBasal: Float,
    val dayBolus: Float,
    val cartridgeSince: String,
    val cartridgeDays: Float,
    val infusionSince: String,
    val sensorSince: String,
    val days: List<PumpDay>        // the days that were read, today's first
) {
    /** age in days counted from the date of the change, so it is right to the minute; else the server's own number */
    private fun days(since: String, fallback: Float, now: Long): Float {
        val m = Regex("""(\d{2})/(\d{2}) (\d{2}):(\d{2})""").matchEntire(since) ?: return fallback
        val (day, month, hour, minute) = m.destructured
        val cal = Calendar.getInstance()
        cal.timeInMillis = now
        val year = cal.get(Calendar.YEAR)
        cal.clear()
        cal.set(year, month.toInt() - 1, day.toInt(), hour.toInt(), minute.toInt())
        if (cal.timeInMillis > now + 86_400_000L) cal.set(Calendar.YEAR, year - 1)
        return ((now - cal.timeInMillis) / 86_400_000F).coerceAtLeast(0F)
    }
    fun infusionAge(now: Long) = days(infusionSince, infusionDays, now)
    fun sensorAge(now: Long) = days(sensorSince, sensorDays, now)
    fun cartridgeAge(now: Long) = days(cartridgeSince, cartridgeDays, now)
}

/** Ricardo's limits for the age of the site and the sensor, in days */
enum class AgeLevel {
    OK, WARN, DUE;

    companion object {
        private fun of(days: Float, warn: Float, due: Float) = when {
            days.isNaN() -> OK
            days >= due -> DUE
            days >= warn -> WARN
            else -> OK
        }
        fun infusion(days: Float) = of(days, 2.5F, 3F)
        fun sensor(days: Float) = of(days, 9F, 10F)
    }
}

/**
 * Turns the plain text answers of the user's own pump server (MCP tools tandem_dia,
 * tandem_linha_tempo and tandem_estado) into numbers. No Android classes, so it can be unit tested.
 */
object PumpTextParser {
    private val BOLUS = Regex("""^•\s*(\d{1,2}):(\d{2})\s+(?:(\d+(?:[.,]\d+)?)\s*g|sem hidratos|—|-)\s*·(.*)$""")
    private val UNITS = Regex("""(\d+(?:[.,]\d+)?)\s*u\b""")
    private val BG = Regex("""BG\s+(\d+)""")
    private val STOP = Regex("""^•\s*(\d{1,2}):(\d{2})\s.*Bomba parada(?:\s*\((?:(\d+)\s*h\s*)?(?:(\d+)\s*(?:min)?)?\))?""")
    private val RESUME = Regex("""^•\s*(\d{1,2}):(\d{2})\s.*Bomba retomada""")

    private fun num(s: String?): Float = s?.replace(',', '.')?.toFloatOrNull() ?: Float.NaN

    /** true if the text is an answer for a day (also "no data yet" shortly after midnight) */
    fun isDayAnswer(text: String): Boolean = text.contains("Bomba da ") || text.startsWith("Sem dados da bomba")
    fun isTimelineAnswer(text: String): Boolean = text.contains("Linha do tempo") || text.startsWith("Sem eventos")
    fun isStateAnswer(text: String): Boolean = text.contains("Estado da bomba")

    private fun at(dayStart: Long, h: String, m: String): Long {
        val cal = Calendar.getInstance()
        cal.timeInMillis = dayStart
        cal.set(Calendar.HOUR_OF_DAY, h.toInt())
        cal.set(Calendar.MINUTE, m.toInt())
        return cal.timeInMillis
    }

    fun parseBoluses(dayText: String, dayStart: Long): List<PumpEvent> =
        dayText.lines().mapNotNull { line ->
            val m = BOLUS.find(line.trim()) ?: return@mapNotNull null
            val rest = m.groupValues[4]
            val units = num(UNITS.findAll(rest).lastOrNull()?.groupValues?.get(1))
            if (units.isNaN()) return@mapNotNull null
            val carbs = num(m.groupValues[3].ifEmpty { null })
            PumpEvent(
                at(dayStart, m.groupValues[1], m.groupValues[2]),
                units,
                if (carbs.isNaN()) 0 else Math.round(carbs),
                BG.find(rest)?.groupValues?.get(1)?.toIntOrNull() ?: 0,
                rest.contains("+corr")
            )
        }

    fun parseStops(timelineText: String, dayStart: Long): List<PumpEvent> {
        val result = ArrayList<PumpEvent>()
        timelineText.lines().map { it.trim() }.forEach { line ->
            STOP.find(line)?.let { m ->
                val h = m.groupValues[3].toIntOrNull() ?: 0
                val min = m.groupValues[4].toIntOrNull() ?: 0
                result.add(PumpEvent(at(dayStart, m.groupValues[1], m.groupValues[2]), Float.NaN, 0, 0, false, h * 60 + min))
                return@forEach
            }
            RESUME.find(line)?.let { m ->
                // a stop without a duration gets it from the resume that follows
                val last = result.lastOrNull()
                if (last != null && last.stopMinutes == 0) {
                    val min = ((at(dayStart, m.groupValues[1], m.groupValues[2]) - last.time) / 60_000L).toInt()
                    if (min > 0) {
                        result.removeAt(result.size - 1)
                        result.add(PumpEvent(last.time, Float.NaN, 0, 0, false, min))
                    }
                }
            }
        }
        return result
    }

    fun parseUpload(stateText: String): Long {
        val m = Regex("""upload[^:]*:\s*(\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2})(?:\.\d+)?Z""").find(stateText) ?: return 0L
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("UTC")
        return try { fmt.parse(m.groupValues[1])?.time ?: 0L } catch (_: Exception) { 0L }
    }

    fun parse(stateText: String, today: String, todayTimeline: String, todayStart: Long,
              yesterday: String?, yesterdayTimeline: String?, yesterdayStart: Long): PumpSnapshot {
        val events = ArrayList<PumpEvent>()
        if (yesterday != null) events.addAll(parseBoluses(yesterday, yesterdayStart))
        if (yesterdayTimeline != null) events.addAll(parseStops(yesterdayTimeline, yesterdayStart))
        events.addAll(parseBoluses(today, todayStart))
        events.addAll(parseStops(todayTimeline, todayStart))
        fun find(regex: String): MatchResult? = Regex(regex).find(stateText)
        val iob = find("""IOB\):\s*≈?\s*(\d+(?:[.,]\d+)?)\s*u(?:[^\n]*?(\d{1,2}:\d{2}))?""")
        fun dayOf(text: String, line: String?, start: Long) = PumpDay(start,
            num(Regex("""TDD\s*(\d+(?:[.,]\d+)?)\s*u""").find(text)?.groupValues?.get(1)),
            num(Regex("""basal\s*(\d+(?:[.,]\d+)?)""").find(text)?.groupValues?.get(1)),
            num(Regex("""\+\s*bólus\s*(\d+(?:[.,]\d+)?)""").find(text)?.groupValues?.get(1)),
            (parseBoluses(text, start) + (if (line == null) emptyList() else parseStops(line, start))).sortedBy { it.time })
        val current = dayOf(today, todayTimeline, todayStart)
        return PumpSnapshot(
            events.sortedBy { it.time },
            num(iob?.groupValues?.get(1)),
            iob?.groupValues?.get(2) ?: "",
            find("""cartucho:\s*(\d+)\s*u""")?.groupValues?.get(1)?.toIntOrNull() ?: -1,
            find("""Bateria:\s*([\d/%]+)""")?.groupValues?.get(1) ?: "",
            find("""Modo ativo:\s*([^\s(—·]+)""")?.groupValues?.get(1) ?: "",
            num(find("""infusão:[^\n]*há\s*(\d+(?:[.,]\d+)?)\s*dias?""")?.groupValues?.get(1)),
            num(find("""Sensor[^\n]*há\s*(\d+(?:[.,]\d+)?)\s*dias?""")?.groupValues?.get(1)),
            current.total,
            parseUpload(stateText),
            todayStart,
            current.basal,
            current.bolus,
            find("""Último cartucho:\s*(\d{2}/\d{2} \d{2}:\d{2})""")?.groupValues?.get(1) ?: "",
            num(find("""Último cartucho:[^\n]*há\s*(\d+(?:[.,]\d+)?)\s*dias?""")?.groupValues?.get(1)),
            find("""troca de infusão:\s*(\d{2}/\d{2} \d{2}:\d{2})""")?.groupValues?.get(1) ?: "",
            find("""Sensor[^\n]*desde\s*(\d{2}/\d{2} \d{2}:\d{2})""")?.groupValues?.get(1) ?: "",
            listOf(current) + (if (yesterday == null) emptyList() else listOf(dayOf(yesterday, yesterdayTimeline, yesterdayStart)))
        )
    }
}
