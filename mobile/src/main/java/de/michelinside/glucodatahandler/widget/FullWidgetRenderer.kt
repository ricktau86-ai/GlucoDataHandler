package de.michelinside.glucodatahandler.widget

import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * "Ring · Complete": glucose with trend and estimate, the pump's last 3 hours, and today's time in range.
 * Draws only what it is given, so it can be tested without the app running.
 */
object FullWidgetRenderer {
    const val HOURS = 3
    private const val MINUTE = 60_000L

    class Look(val ink: Int, val sub: Int, val track: Int, val accent: Int,
               val green: Int, val amber: Int, val red: Int, val filled: Boolean)

    class Point(val time: Long, val value: Float)

    class Data(
        val now: Long,
        val pt: Boolean,
        val name: String,
        val glucose: String,
        val unit: String,
        val stateText: String,                // "No alvo · estável"
        val ageMinutes: Int,
        val obsolete: Boolean,
        val rateDegrees: Int?,                // null = no arrow
        val in10: GlucoseForecast.Estimate?,
        val in30: GlucoseForecast.Estimate?,
        val points: List<Point>,              // last 3 hours, oldest first
        val targetMin: Float,
        val targetMax: Float,
        val pump: PumpSnapshot?,
        val pumpState: PumpDataSource.State,
        val low: Float, val ok: Float, val high: Float,  // shares of today, NaN = too few readings
        val readings: Int,
        val average: Float,
        val format: (Float) -> String,
        val colorOf: (Float) -> Int
    )

    private val heavy = Typeface.create("sans-serif-black", Typeface.NORMAL)
    private val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val regular = Typeface.create("sans-serif", Typeface.NORMAL)

    private fun paint(tf: Typeface, color: Int, size: Float, align: Paint.Align = Paint.Align.LEFT): Paint {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.typeface = tf
        p.color = color
        p.textSize = size
        p.textAlign = align
        return p
    }

    private fun Canvas.text(s: String, x: Float, y: Float, p: Paint, maxWidth: Float) {
        val tw = p.measureText(s)
        if (tw > maxWidth && tw > 0F) p.textSize = p.textSize * maxWidth / tw
        drawText(s, x, y, p)
    }

    private fun clock(t: Long) = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(t))
    private fun units(v: Float) = String.format(Locale.getDefault(), "%.2f u", v)
    private fun one(v: Float) = String.format(Locale.getDefault(), "%.1f", v)

    fun ago(minutes: Int, pt: Boolean): String {
        val t = if (minutes < 60) "$minutes min" else "${minutes / 60} h" + (if (minutes % 60 > 0) " ${minutes % 60}" else "")
        return if (pt) "há $t" else "$t ago"
    }

    /** cut, not rounded: 2.96 must not read "3.0" while it is still yellow */
    fun age(days: Float): String = one((days * 10F).toInt() / 10F) + " d"

    fun percent(share: Float): String = when {
        share <= 0F -> "0%"
        share < 0.005F -> "<1%"
        share < 1F && share > 0.995F -> ">99%"
        else -> Math.round(share * 100F).toString() + "%"
    }

    fun draw(canvas: Canvas, w: Float, h: Float, density: Float, data: Data, look: Look) {
        // heights in units; one unit is 1 dp at the usual width
        val rowsAll = data.pump?.events?.filter { it.time >= data.now - HOURS * 60 * MINUTE }?.sortedByDescending { it.time } ?: emptyList()
        val headH = 78F
        val dayH = 56F
        val pumpBase = 82F
        val rowH = 19F
        val gap = 12F
        val pad = 16F
        var u = density * (w / density / 340F).coerceIn(0.72F, 1.2F)
        var room = h / u - 2 * pad
        val wantedRows = max(1, min(rowsAll.size, 5))
        val full = headH + dayH + pumpBase + 2 * gap
        val showPump: Boolean
        if (room < full + rowH) {
            // a little too low: smaller type; much too low: leave the pump out
            val factor = room / (full + rowH)
            showPump = factor >= 0.74F
            if (showPump) {
                u *= factor
                room = h / u - 2 * pad
            }
        } else {
            showPump = true
            // slightly smaller type if that brings the pump list to 3 rows
            val factor = room / (full + min(3, wantedRows) * rowH)
            if (factor < 1F && factor >= 0.86F) {
                u *= factor
                room = h / u - 2 * pad
            }
        }
        val left = pad * u
        val right = w - pad * u
        var rows = 0
        var chartH = 0F
        if (showPump) {
            val free = room - full
            rows = min(wantedRows, (free / rowH + 0.01F).toInt()).coerceAtLeast(1)
            chartH = free - rows * rowH - gap
            if (chartH < 48F && rows > 2) {
                // a chart says more than the oldest rows
                val fewer = max(2, ((free - gap - 48F) / rowH).toInt())
                if (free - fewer * rowH - gap >= 48F) {
                    rows = fewer
                    chartH = free - rows * rowH - gap
                }
            }
        } else {
            chartH = room - headH - dayH - 2 * gap
        }
        var y = pad * u
        drawHead(canvas, left, right, y, u, data, look)
        y += headH * u
        if (chartH >= 48F) {
            y += gap * u
            drawChart(canvas, left, right, y, y + chartH * u, u, data, look)
            y += chartH * u
        }
        if (showPump) {
            y += gap * u
            line(canvas, left, right, y - gap * u / 2F, u, look)
            drawPump(canvas, left, right, y, u, rows, rowH, rowsAll, data, look)
        }
        val dayTop = h - (pad + dayH) * u
        line(canvas, left, right, dayTop - gap * u / 2F, u, look)
        drawDay(canvas, left, right, dayTop, u, data, look)
    }

    private fun line(canvas: Canvas, left: Float, right: Float, y: Float, u: Float, look: Look) {
        val p = Paint()
        p.color = look.track
        p.strokeWidth = max(1F, u)
        canvas.drawLine(left, y, right, y, p)
    }

    // ---------- glucose, trend, estimate ----------
    private fun drawHead(canvas: Canvas, left: Float, right: Float, top: Float, u: Float, d: Data, look: Look) {
        val mid = left + (right - left) * 0.52F
        val dot = Paint(Paint.ANTI_ALIAS_FLAG)
        dot.color = look.accent
        canvas.drawCircle(left + 4 * u, top + 8 * u, 4 * u, dot)
        val state = (if (d.name.isNotEmpty()) d.name + " · " else "") + d.stateText
        canvas.text(state, left + 14 * u, top + 12.5F * u, paint(medium, look.sub, 13 * u), mid - left - 18 * u)
        val num = paint(heavy, look.ink, 46 * u)
        num.isStrikeThruText = d.obsolete
        val numY = top + 56 * u
        val nw = num.measureText(d.glucose)
        canvas.drawText(d.glucose, left - 1 * u, numY, num)
        if (d.rateDegrees != null)
            arrow(canvas, left + nw + 21 * u, numY - 17 * u, 24 * u, d.rateDegrees, look.accent)
        val old = d.ageMinutes >= 10
        canvas.text(d.unit + " · " + ago(d.ageMinutes, d.pt), left, top + 74 * u,
            paint(if (old) medium else regular, if (old && !look.filled) look.amber else look.sub, 13 * u), mid - left - 4 * u)

        val x = mid + 6 * u
        canvas.text(if (d.pt) "Previsão pela tendência" else "Estimate from trend", x, top + 12.5F * u, paint(medium, look.sub, 13 * u), right - x)
        if (d.in10 == null || d.in30 == null) {
            canvas.text(if (d.pt) "Sem dados que cheguem" else "Not enough data", x, top + 44 * u, paint(medium, look.sub, 13 * u), right - x)
            return
        }
        estimate(canvas, "10 min", d.in10, x, right, top + 40 * u, u, d, look)
        estimate(canvas, "30 min", d.in30, x, right, top + 71 * u, u, d, look)
    }

    private fun estimate(canvas: Canvas, label: String, e: GlucoseForecast.Estimate, x: Float, right: Float, y: Float, u: Float, d: Data, look: Look) {
        canvas.drawText(label, x, y - 3 * u, paint(regular, look.sub, 13 * u))
        val vx = x + 44 * u
        val color = if (look.filled) look.ink else d.colorOf(e.value)
        val vp = paint(heavy, color, 22 * u)
        val v = "≈" + d.format(e.value)
        canvas.text(v, vx, y, vp, right - vx)
        if (!e.hasRange) return
        val rx = vx + vp.measureText(v) + 5 * u
        val range = d.format(e.low) + "–" + d.format(e.high)
        val rp = paint(regular, look.sub, 12 * u)
        if (right - rx >= rp.measureText(range) * 0.75F)
            canvas.text(range, rx, y - 2 * u, rp, right - rx)
    }

    private fun arrow(canvas: Canvas, cx: Float, cy: Float, size: Float, degrees: Int, color: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = color
        p.style = Paint.Style.STROKE
        p.strokeWidth = size * 0.15F
        p.strokeCap = Paint.Cap.ROUND
        p.strokeJoin = Paint.Join.ROUND
        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(-degrees.toFloat())
        val half = size / 2F
        val head = size * 0.36F
        val path = Path()
        path.moveTo(-half, 0F)
        path.lineTo(half, 0F)
        path.moveTo(half - head, -head)
        path.lineTo(half, 0F)
        path.lineTo(half - head, head)
        canvas.drawPath(path, p)
        canvas.restore()
    }

    // ---------- 3 hours and the estimate ----------
    private fun drawChart(canvas: Canvas, left: Float, right: Float, top: Float, bottom: Float, u: Float, d: Data, look: Look) {
        val start = d.now - HOURS * 60 * MINUTE
        val end = d.now + 32 * MINUTE
        val base = bottom - 14 * u
        var lo = d.targetMin - 15F
        var hi = d.targetMax + 15F
        d.points.forEach { lo = min(lo, it.value - 8F); hi = max(hi, it.value + 8F) }
        d.in30?.let {
            lo = min(lo, (if (it.hasRange) it.low else it.value) - 4F)
            hi = max(hi, (if (it.hasRange) it.high else it.value) + 4F)
        }
        fun xOf(t: Long) = left + (t - start).toFloat() / (end - start) * (right - left)
        fun yOf(v: Float) = base - (v - lo) / (hi - lo) * (base - top)

        val band = Paint()
        band.color = if (look.filled) look.ink else look.green
        band.alpha = 26
        canvas.drawRect(left, yOf(d.targetMax), right, yOf(d.targetMin), band)
        val lp = paint(regular, look.sub, 11 * u)
        canvas.drawText(d.format(d.targetMax), left + 3 * u, yOf(d.targetMax) + 11 * u, lp)
        if (yOf(d.targetMin) - yOf(d.targetMax) >= 26 * u)
            canvas.drawText(d.format(d.targetMin), left + 3 * u, yOf(d.targetMin) - 3 * u, lp)
        canvas.drawText(clock(start), left, bottom - 1 * u, lp)
        val nowX = xOf(d.now)
        lp.textAlign = Paint.Align.CENTER
        canvas.drawText(if (d.pt) "agora" else "now", nowX, bottom - 1 * u, lp)
        lp.textAlign = Paint.Align.RIGHT
        canvas.drawText("+30", right, bottom - 1 * u, lp)

        // boluses stand on the time axis
        val mark = Paint(Paint.ANTI_ALIAS_FLAG)
        d.pump?.events?.filter { !it.isStop && it.time in start..d.now }?.forEach {
            mark.color = look.ink
            mark.alpha = if (it.carbs > 0) 255 else 120
            val x = xOf(it.time)
            canvas.drawRoundRect(RectF(x - 1.5F * u, base - (if (it.carbs > 0) 12 else 7) * u, x + 1.5F * u, base), 1.5F * u, 1.5F * u, mark)
        }

        val dot = Paint(Paint.ANTI_ALIAS_FLAG)
        d.points.forEach {
            dot.color = if (look.filled) look.ink else d.colorOf(it.value)
            canvas.drawCircle(xOf(it.time), yOf(it.value), 2.2F * u, dot)
        }
        val last = d.points.lastOrNull() ?: return
        val lx = xOf(last.time)
        val ly = yOf(last.value)
        if (d.in10 != null && d.in30 != null) {
            val x1 = xOf(d.now + 10 * MINUTE)
            val x2 = xOf(d.now + 30 * MINUTE)
            if (d.in10.hasRange && d.in30.hasRange) {
                val cone = Path()
                cone.moveTo(lx, ly)
                cone.lineTo(x1, yOf(d.in10.high))
                cone.lineTo(x2, yOf(d.in30.high))
                cone.lineTo(x2, yOf(d.in30.low))
                cone.lineTo(x1, yOf(d.in10.low))
                cone.close()
                val cp = Paint(Paint.ANTI_ALIAS_FLAG)
                cp.color = look.accent
                cp.alpha = 50
                canvas.drawPath(cone, cp)
            }
            val fp = Paint(Paint.ANTI_ALIAS_FLAG)
            fp.color = look.accent
            fp.style = Paint.Style.STROKE
            fp.strokeWidth = 2 * u
            fp.pathEffect = DashPathEffect(floatArrayOf(4 * u, 3 * u), 0F)
            val path = Path()
            path.moveTo(lx, ly)
            path.lineTo(x1, yOf(d.in10.value))
            path.lineTo(x2, yOf(d.in30.value))
            canvas.drawPath(path, fp)
        }
        dot.color = look.accent
        canvas.drawCircle(lx, ly, 4.2F * u, dot)
    }

    // ---------- pump ----------
    private fun drawPump(canvas: Canvas, left: Float, right: Float, top: Float, u: Float, rows: Int, rowH: Float, all: List<PumpEvent>, d: Data, look: Look) {
        val titleY = top + 12 * u
        canvas.drawText(if (d.pt) "Tandem · últimas $HOURS h" else "Tandem · last $HOURS h", left, titleY, paint(medium, look.ink, 13 * u))
        val pump = d.pump
        if (pump == null) {
            val msg = when (d.pumpState) {
                PumpDataSource.State.NO_URL -> if (d.pt) "Falta o endereço: Definições > Widgets" else "Address missing: Settings > Widgets"
                PumpDataSource.State.BAD_URL -> if (d.pt) "O endereço tem de começar por https://" else "The address must start with https://"
                PumpDataSource.State.FAILED -> if (d.pt) "Sem ligação à Tandem" else "No connection to the pump data"
                else -> if (d.pt) "A ler os dados da bomba" else "Reading pump data"
            }
            canvas.text(msg, left, top + 44 * u, paint(regular, look.sub, 14 * u), right - left)
            return
        }
        // the age of the upload decides how far the list can be trusted
        val age = ((d.now - pump.uploadTime) / MINUTE).toInt()
        val late = pump.uploadTime == 0L || age >= 90
        val offline = if (d.pumpState == PumpDataSource.State.FAILED) (if (d.pt) "sem rede · " else "offline · ") else ""
        val up = offline + if (pump.uploadTime == 0L) (if (d.pt) "upload desconhecido" else "upload unknown")
            else "upload " + clock(pump.uploadTime) + " (" + ago(max(0, age), d.pt) + ")"
        canvas.text(up, right, titleY, paint(if (late) medium else regular, if (late && !look.filled) look.amber else look.sub, 12 * u, Paint.Align.RIGHT), (right - left) * 0.56F)

        val boluses = all.filter { !it.isStop }
        // with an upload older than the whole window "0" would be a claim nobody can make
        val unknown = boluses.isEmpty() && (pump.uploadTime == 0L || age >= HOURS * 60)
        val tiles = listOf(
            Pair(if (d.pt) "Hidratos" else "Carbs", if (unknown) "–" else boluses.sumOf { it.carbs }.toString() + " g"),
            Pair((if (d.pt) "Bólus" else "Bolus") + (if (unknown) "" else " (${boluses.size})"), if (unknown) "–" else units(boluses.sumOf { it.units.toDouble() }.toFloat())),
            Pair((if (d.pt) "Ativa " else "IOB ") + pump.iobTime, if (pump.iob.isNaN()) "–" else one(pump.iob) + " u"),
            Pair(if (d.pt) "Cartucho" else "Reservoir", if (pump.reservoir < 0) "–" else "${pump.reservoir} u")
        )
        val tw = (right - left) / 4F
        tiles.forEachIndexed { i, t ->
            val x = left + i * tw
            canvas.text(t.first.trim(), x, top + 31 * u, paint(regular, look.sub, 12 * u), tw - 6 * u)
            canvas.text(t.second, x, top + 49 * u, paint(heavy, look.ink, 17 * u), tw - 6 * u)
        }

        var y = top + 57 * u
        if (all.isEmpty()) {
            val msg = if (late) (if (d.pt) "Sem upload recente: pode haver bólus por mostrar" else "No recent upload: boluses can be missing")
                else (if (d.pt) "Sem bólus registados até ao upload" else "No bolus up to the upload")
            canvas.text(msg, left, y + 14 * u, paint(regular, look.sub, 13 * u), right - left)
        }
        val hidden = all.size - rows
        all.take(rows).forEachIndexed { i, e ->
            val by = y + 14 * u
            canvas.drawText(clock(e.time), left, by, paint(regular, look.sub, 13 * u))
            val more = if (i == rows - 1 && hidden > 0) "  +$hidden" else ""
            val amount = if (e.isStop) (if (e.stopMinutes > 0) "${e.stopMinutes} min" else "") else units(e.units)
            val ap = paint(heavy, look.ink, 13 * u, Paint.Align.RIGHT)
            canvas.drawText(amount, right, by, ap)
            val label = when {
                e.isStop && e.stopMinutes == 0 -> if (d.pt) "Bomba parada, sem retoma registada" else "Pump stopped, no resume logged"
                e.isStop -> if (d.pt) "Bomba parada" else "Pump stopped"
                e.carbs > 0 && e.correction -> if (d.pt) "${e.carbs} g + correção" else "${e.carbs} g + correction"
                e.carbs > 0 -> if (d.pt) "${e.carbs} g" else "${e.carbs} g"
                else -> if (d.pt) "Correção auto ou manual" else "Correction, auto or manual"
            } + (if (e.bg > 0) " · BG " + d.format(e.bg.toFloat()) else "") + more
            val lx = left + 44 * u
            val lp = paint(medium, if (e.isStop && !look.filled) look.amber else look.ink, 13 * u)
            canvas.text(label, lx, by, lp, right - lx - ap.measureText(amount) - 8 * u)
            y += rowH * u
        }
        // the ages of site and sensor turn yellow and red
        val foot = ArrayList<Pair<String, AgeLevel>>()
        if (!pump.dayTotal.isNaN() && d.now - pump.dayStart < 24 * 60 * MINUTE) foot.add(Pair((if (d.pt) "Hoje " else "Today ") + one(pump.dayTotal) + " u", AgeLevel.OK))
        val site = pump.infusionAge(d.now)
        if (!site.isNaN()) foot.add(Pair((if (d.pt) "Cateter " else "Site ") + age(site), AgeLevel.infusion(site)))
        val sensor = pump.sensorAge(d.now)
        if (!sensor.isNaN()) foot.add(Pair("Sensor " + age(sensor), AgeLevel.sensor(sensor)))
        if (pump.battery.isNotEmpty()) foot.add(Pair((if (d.pt) "Bateria " else "Battery ") + pump.battery, AgeLevel.OK))
        if (pump.mode.isNotEmpty() && pump.mode != "normal") foot.add(Pair(pump.mode, AgeLevel.OK))
        fun footPaint(level: AgeLevel, size: Float) = if (level == AgeLevel.OK) paint(regular, look.sub, size)
            else paint(heavy, if (look.filled) look.ink else if (level == AgeLevel.DUE) look.red else look.amber, size)
        val parts = foot.flatMapIndexed { i, p -> if (i == 0) listOf(p) else listOf(Pair(" · ", AgeLevel.OK), p) }
        var size = 12 * u
        val width = parts.map { footPaint(it.second, size).measureText(it.first) }.sum()
        if (width > right - left) size *= (right - left) / width
        var fx = left
        val fy = top + (57 + max(1, rows) * rowH + 17) * u
        parts.forEach {
            val fp = footPaint(it.second, size)
            canvas.drawText(it.first, fx, fy, fp)
            fx += fp.measureText(it.first)
        }
    }

    // ---------- today ----------
    private fun drawDay(canvas: Canvas, left: Float, right: Float, top: Float, u: Float, d: Data, look: Look) {
        canvas.drawText(if (d.pt) "Hoje, desde as 00:00" else "Today, since 00:00", left, top + 12 * u, paint(medium, look.ink, 13 * u))
        if (d.ok.isNaN()) {
            canvas.text(if (d.pt) "Ainda há poucas leituras" else "Too few readings yet", left, top + 36 * u, paint(regular, look.sub, 13 * u), right - left)
            return
        }
        val info = (if (d.pt) "média " else "average ") + d.format(d.average) + " · ${d.readings} " + (if (d.pt) "leituras" else "readings")
        canvas.text(info, right, top + 12 * u, paint(regular, look.sub, 12 * u, Paint.Align.RIGHT), (right - left) * 0.5F)

        val bt = top + 21 * u
        val bb = bt + 9 * u
        val clip = Path()
        clip.addRoundRect(RectF(left, bt, right, bb), 4.5F * u, 4.5F * u, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clip)
        val seg = Paint()
        val lowC = if (look.filled) (look.ink and 0x00FFFFFF) or 0x66000000 else look.red
        val okC = if (look.filled) look.ink else look.green
        val highC = if (look.filled) (look.ink and 0x00FFFFFF) or 0x99000000.toInt() else look.amber
        // a share above 0 always shows
        val least = 3 * u / (right - left)
        val shares = listOf(Pair(d.low, lowC), Pair(d.ok, okC), Pair(d.high, highC)).map { Pair(if (it.first > 0F) max(it.first, least) else 0F, it.second) }
        val sum = shares.map { it.first }.sum()
        var x = left
        shares.forEach {
            seg.color = it.second
            val sw = (right - left) * it.first / sum
            canvas.drawRect(x, bt, x + sw, bb, seg)
            x += sw
        }
        canvas.restore()

        val y = top + 50 * u
        fun label(name: String, share: Float, color: Int, align: Paint.Align, px: Float) {
            val np = paint(regular, look.sub, 13 * u)
            val vp = paint(heavy, if (look.filled) look.ink else color, 16 * u)
            val v = percent(share)
            val total = np.measureText("$name ") + vp.measureText(v)
            val sx = when (align) {
                Paint.Align.LEFT -> px
                Paint.Align.CENTER -> px - total / 2F
                else -> px - total
            }
            canvas.drawText("$name ", sx, y, np)
            canvas.drawText(v, sx + np.measureText("$name "), y, vp)
        }
        label("Hipo", d.low, look.red, Paint.Align.LEFT, left)
        label(if (d.pt) "No alvo" else "In range", d.ok, look.green, Paint.Align.CENTER, (left + right) / 2F)
        label(if (d.pt) "Hiper" else "Hyper", d.high, look.amber, Paint.Align.RIGHT, right)
    }
}
