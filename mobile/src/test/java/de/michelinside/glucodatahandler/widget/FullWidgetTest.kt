package de.michelinside.glucodatahandler.widget

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.Calendar
import kotlin.concurrent.thread
import kotlin.math.sin

/** All values here are made up. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "pt")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FullWidgetTest {
    private val dayText = """💉 Bomba da X — 05/03/2026
Insulina: TDD 12.34u (basal 7.00 + bólus 5.34)
Alarmes: 0 · alertas: 1

Bólus (4):
• 08:10  40g · BG 140 · 3.20u +correção
• 13:20  sem hidratos · BG 190 · 0.46u +correção
• 14:05  25g · BG 110 · 1.68u
• 15:30  sem hidratos · BG 201 · 0.30u +correção"""
    private val lineText = """🕒 Linha do tempo da bomba — 05/03/2026 (3 eventos)
• 08:10 💉 Bólus 40g, BG 140, 3.20u
• 14:40 ⏸️ Bomba parada (12 min) · manual (utilizador)
• 14:52 ▶️ Bomba retomada
• 15:35 ⏸️ Bomba parada · manual (utilizador)"""
    private val stateText = """💉 Estado da bomba da X
Bateria: 3/5 · insulina no cartucho: 140u (barras 3/3) — registo de 05/03 15:32
Insulina ativa (IOB): ≈ 1.4u — registo de 05/03 15:40
Modo ativo: normal (sem Sono nem Exercício) — último modo terminou às 05/03 07:31
Última troca de infusão: 03/03 22:58 (há 1.6 dias)
Último cartucho: 03/03 22:58 (há 1.6 dias)
Sensor CGM atual: desde 28/02 11:33 (há 5.1 dias)
Último upload da bomba: 2026-03-05T15:41:29Z (UTC)"""

    private fun day(): Long {
        val c = Calendar.getInstance()
        c.clear()
        c.set(2026, 2, 5, 0, 0, 0)
        return c.timeInMillis
    }
    private fun at(h: Int, m: Int) = day() + (h * 60L + m) * 60_000L
    private fun snapshot() = PumpTextParser.parse(stateText, dayText, lineText, day(), null, null, 0L)

    @Test fun parsesPump() {
        val s = snapshot()
        assertEquals(6, s.events.size)
        val meal = s.events.first()
        assertEquals(at(8, 10), meal.time)
        assertEquals(40, meal.carbs)
        assertEquals(3.2F, meal.units, 0.001F)
        assertEquals(140, meal.bg)
        assertTrue(meal.correction)
        val auto = s.events[1]
        assertEquals(0, auto.carbs)
        assertEquals(0.46F, auto.units, 0.001F)
        assertFalse(s.events[2].correction)
        assertEquals(12, s.events.first { it.isStop }.stopMinutes)
        assertEquals(0, s.events.last().stopMinutes)
        assertEquals(1.4F, s.iob, 0.001F)
        assertEquals("15:40", s.iobTime)
        assertEquals(140, s.reservoir)
        assertEquals("3/5", s.battery)
        assertEquals("normal", s.mode)
        assertEquals(1.6F, s.infusionDays, 0.001F)
        assertEquals(5.1F, s.sensorDays, 0.001F)
        assertEquals(12.34F, s.dayTotal, 0.001F)
        assertEquals(1772725289000L, s.uploadTime)
    }

    @Test fun daySummary() {
        java.util.Locale.setDefault(java.util.Locale("pt", "PT"))
        val ok = PumpDataSource.State.OK
        val rows = PumpDaySummary.rows(snapshot(), ok, at(16, 2), true).associate { it.name to it.value }
        assertEquals("12,34 u", rows["Total de insulina"])
        assertEquals("7,00 u (57%)", rows["Basal"])
        assertEquals("5,34 u (43%)", rows["Bólus"])
        assertEquals("2 · 4,88 u", rows["Com hidratos"])
        assertEquals("2 · 0,76 u", rows["Só correção"])
        assertEquals("65 g", rows["Hidratos"])
        assertEquals("1,4 u às 15:40", rows["Insulina ativa"])
        assertEquals("140 u", rows["Cartucho"])
        assertEquals("03/03 22:58 · 1,7 d", rows["Cartucho desde"])
        assertEquals("03/03 22:58 · 1,7 d", rows["Cateter desde"])
        assertEquals("28/02 11:33 · 5,1 d", rows["Sensor desde"])
        assertEquals("2 · 12 min+", rows["Bomba parada"])
        assertEquals("Definições > Widgets", PumpDaySummary.rows(null, PumpDataSource.State.NO_URL, at(16, 2), true).first().value)
    }

    private val yesterdayText = """💉 Bomba da X — 04/03/2026
Insulina: TDD 28.10u (basal 15.10 + bólus 13.00)

Bólus (4):
• 08:05  45g · BG 120 · 4.10u
• 13:10  60g · BG 160 · 5.20u +correção
• 17:30  sem hidratos · BG 210 · 0.40u +correção
• 20:15  50g · BG 130 · 3.30u"""
    private fun twoDays() = PumpTextParser.parse(stateText, dayText, lineText, day(), yesterdayText, "Sem eventos relevantes", day() - 86_400_000L)

    @Test fun todayAndYesterday() {
        java.util.Locale.setDefault(java.util.Locale("pt", "PT"))
        val ok = PumpDataSource.State.OK
        val now = at(16, 2)
        val s = twoDays()
        fun table(t: Long, y: Boolean) = PumpDaySummary.boluses(s, t, true, y).map { it.time + "|" + it.carbs + "|" + it.units }
        assertEquals(listOf("08:10|40 g + corr.|3,20 u", "13:20|Correção|0,46 u", "14:05|25 g|1,68 u", "15:30|Correção|0,30 u"), table(now, false))
        assertEquals(listOf("08:05|45 g|4,10 u", "13:10|60 g + corr.|5,20 u", "17:30|Correção|0,40 u", "20:15|50 g|3,30 u"), table(now, true))
        val old = PumpDaySummary.rows(s, ok, now, true, true).associate { it.name to it.value }
        assertEquals("28,10 u", old["Total de insulina"])
        assertEquals("155 g", old["Hidratos"])
        assertFalse(old.containsKey("Cartucho"))
        assertFalse(old.containsKey("Dados até às"))
        // today's totals do not pick up yesterday
        assertEquals("65 g", PumpDaySummary.rows(s, ok, now, true).associate { it.name to it.value }["Hidratos"])
        // after midnight without a connection: what was today is now yesterday, and not complete
        val next = at(24, 30)
        assertEquals("Ainda sem dados", PumpDaySummary.rows(s, ok, next, true).first().value)
        assertEquals(0, table(next, false).size)
        assertEquals(4, table(next, true).size)
        assertTrue(PumpDaySummary.rows(s, ok, next, true, true).any { it.name == "Dados até às" })
    }

    private fun card(name: String, yesterday: Boolean) {
        val context = android.view.ContextThemeWrapper(org.robolectric.RuntimeEnvironment.getApplication(), de.michelinside.glucodatahandler.R.style.Theme_GlucoDataHandler)
        val parent = android.widget.LinearLayout(context)
        parent.orientation = android.widget.LinearLayout.VERTICAL
        parent.setBackgroundColor(0xFFFFFFFF.toInt())
        android.view.LayoutInflater.from(context).inflate(de.michelinside.glucodatahandler.R.layout.pump_card, parent, true)
        val table = parent.getChildAt(0) as android.widget.TableLayout
        if (yesterday) table.findViewById<android.widget.RadioButton>(de.michelinside.glucodatahandler.R.id.btnPumpYesterday).isChecked = true
        PumpCard.fill(table, twoDays(), PumpDataSource.State.OK, at(16, 2), true, yesterday)
        val w = (390 * context.resources.displayMetrics.density).toInt()
        parent.measure(android.view.View.MeasureSpec.makeMeasureSpec(w, android.view.View.MeasureSpec.EXACTLY), android.view.View.MeasureSpec.UNSPECIFIED)
        parent.layout(0, 0, w, parent.measuredHeight)
        val bmp = Bitmap.createBitmap(w, parent.measuredHeight, Bitmap.Config.ARGB_8888)
        parent.draw(Canvas(bmp))
        File("build/widget-pictures").mkdirs()
        File("build/widget-pictures/$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test @Config(qualifiers = "pt-rPT-w390dp-h900dp-xhdpi") fun cardPictures() {
        java.util.Locale.setDefault(java.util.Locale("pt", "PT"))
        card("cartao_hoje", false)
        card("cartao_ontem", true)
    }

    @Test fun agesChangeColourOnTime() {
        assertEquals(AgeLevel.OK, AgeLevel.infusion(2.49F))
        assertEquals(AgeLevel.WARN, AgeLevel.infusion(2.5F))
        assertEquals(AgeLevel.WARN, AgeLevel.infusion(2.99F))
        assertEquals(AgeLevel.DUE, AgeLevel.infusion(3F))
        assertEquals(AgeLevel.OK, AgeLevel.sensor(8.99F))
        assertEquals(AgeLevel.WARN, AgeLevel.sensor(9F))
        assertEquals(AgeLevel.DUE, AgeLevel.sensor(10F))
        assertEquals(AgeLevel.OK, AgeLevel.sensor(Float.NaN))
        val s = snapshot()
        // site changed 03/03 22:58, sensor 28/02 11:33
        assertEquals(2.5F, s.infusionAge(at(34, 58)), 0.001F)
        assertEquals(3F, s.infusionAge(at(46, 58)), 0.001F)
        assertEquals(9F, s.sensorAge(at(4 * 24 + 11, 33)), 0.001F)
    }

    @Test fun cardIsInEveryMainLayout() {
        for (dir in listOf("layout", "layout-land", "layout-sw600dp-land")) {
            val xml = File("src/main/res/$dir/activity_main.xml").readText()
            assertTrue(dir, xml.contains("@layout/pump_card"))
        }
    }

    @Test fun emptyDayIsNoFailure() {
        assertTrue(PumpTextParser.isDayAnswer("Sem dados da bomba em 06/03/2026."))
        assertTrue(PumpTextParser.isTimelineAnswer("Sem eventos relevantes em 06/03/2026."))
        assertFalse(PumpTextParser.isDayAnswer("Erro: sessão expirada"))
        assertEquals(0, PumpTextParser.parseBoluses("Sem dados da bomba em 06/03/2026.", day()).size)
    }

    private fun history(days: Int): Pair<LongArray, FloatArray> {
        val n = days * 288
        val end = at(15, 58)
        val t = LongArray(n) { end - (n - 1 - it) * 300_000L }
        val v = FloatArray(n) { 135F + 45F * sin(it / 9.0).toFloat() + 12F * sin(it / 2.3).toFloat() }
        return Pair(t, v)
    }

    @Test fun forecastRangeHoldsOnItsHistory() {
        val (t, v) = history(7)
        val f = GlucoseForecast(t, v)
        var inside = 0
        var all = 0
        for (i in 10 until t.size - 6) {
            val e = f.estimate(v[i], GlucoseForecast.slopeAt(t, v, i), 30F)
            assertTrue(e.hasRange)
            all++
            if (v[i + 6] in e.low..e.high) inside++
        }
        assertEquals(0.8, inside.toDouble() / all, 0.05)
        assertFalse(GlucoseForecast(t.copyOf(50), v.copyOf(50)).estimate(120F, 1F, 10F).hasRange)
        assertTrue(GlucoseForecast.slopeAt(t, v, 1).isNaN())
    }

    @Test fun percentNeverHidesALow() {
        assertEquals("0%", FullWidgetRenderer.percent(0F))
        assertEquals("<1%", FullWidgetRenderer.percent(1 / 288F))
        assertEquals(">99%", FullWidgetRenderer.percent(287 / 288F))
        assertEquals("100%", FullWidgetRenderer.percent(1F))
    }

    private fun mcp(eventStream: Boolean) {
        val server = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        var badSession = false
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val socket = try { server.accept() } catch (_: Exception) { break }
                socket.use { sock ->
                    val input = sock.getInputStream()
                    val head = StringBuilder()
                    while (!head.endsWith("\r\n\r\n")) {
                        val b = input.read()
                        if (b < 0) return@use
                        head.append(b.toChar())
                    }
                    val lower = head.toString().lowercase()
                    val length = Regex("content-length: (\\d+)").find(lower)!!.groupValues[1].toInt()
                    val raw = ByteArray(length)
                    var read = 0
                    while (read < length) read += input.read(raw, read, length - read)
                    val req = JSONObject(String(raw, Charsets.UTF_8))
                    val method = req.getString("method")
                    if (method != "initialize" && !lower.contains("mcp-session-id: abc")) badSession = true
                    val out = sock.getOutputStream()
                    if (!req.has("id")) {
                        out.write("HTTP/1.1 202 Accepted\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                    } else {
                        val result = if (method == "initialize") JSONObject().put("protocolVersion", "2025-03-26")
                            else JSONObject("""{"content":[{"type":"text","text":"olá ${req.getJSONObject("params").getString("name")}"}]}""")
                        val json = JSONObject().put("jsonrpc", "2.0").put("id", req.getInt("id")).put("result", result).toString()
                        val body = (if (eventStream) "event: message\r\ndata: $json\r\n\r\n" else json).toByteArray()
                        val type = if (eventStream) "text/event-stream" else "application/json"
                        out.write("HTTP/1.1 200 OK\r\nMcp-Session-Id: abc\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
                        out.write(body)
                    }
                    out.flush()
                }
            }
        }
        try {
            val s = McpSession("http://127.0.0.1:${server.localPort}/mcp")
            assertEquals("olá um", s.call("um", JSONObject()))
            assertEquals("olá dois", s.call("dois", JSONObject()))
            assertFalse(badSession)
        } finally {
            server.close()
        }
    }
    @Test fun mcpJson() = mcp(false)
    @Test fun mcpEventStream() = mcp(true)

    private val green = 0xFF15803D.toInt()
    private val amber = 0xFFD97706.toInt()
    private val red = 0xFFB91C1C.toInt()

    private fun picture(name: String, wDp: Int, hDp: Int, card: Int, look: FullWidgetRenderer.Look, pump: PumpSnapshot?,
                        state: PumpDataSource.State, glucose: Float = 128F, now: Long = at(16, 2)) {
        val d = 2.625F
        val bmp = Bitmap.createBitmap((wDp * d).toInt(), (hDp * d).toInt(), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = card
        canvas.drawRoundRect(RectF(0F, 0F, bmp.width.toFloat(), bmp.height.toFloat()), 28 * d, 28 * d, p)
        val points = (0..34).map { FullWidgetRenderer.Point(now - 174 * 60_000L + it * 300_000L, glucose + 60F * sin((34 - it) / 7.0).toFloat()) }
        val colorOf = { v: Float -> if (v < 70 || v > 250) red else if (v < 80 || v > 180) amber else look.green }
        FullWidgetRenderer.draw(canvas, bmp.width.toFloat(), bmp.height.toFloat(), d, FullWidgetRenderer.Data(
            now, true, "Exemplo", Math.round(glucose).toString(), "mg/dL", "No alvo · a descer", 4, false, -20,
            GlucoseForecast.Estimate(glucose - 11, glucose - 22, glucose), GlucoseForecast.Estimate(glucose - 24, glucose - 55, glucose + 7),
            points, 70F, 180F, pump, state, 1 / 192F, 171 / 192F, 20 / 192F, 192, 134F,
            { Math.round(it).toString() }, colorOf), look)
        val dir = File("build/widget-pictures")
        dir.mkdirs()
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun pictures() {
        val light = FullWidgetRenderer.Look(0xFF1C1917.toInt(), 0xFF57534E.toInt(), 0xFFE7E5E4.toInt(), green, green, amber, red, false)
        val dark = FullWidgetRenderer.Look(0xFFF5F5F4.toInt(), 0xFFB5AFA9.toInt(), 0xFF3A3836.toInt(), 0xFF4ADE80.toInt(), 0xFF4ADE80.toInt(), 0xFFFBBF24.toInt(), 0xFFF87171.toInt(), false)
        val pink = FullWidgetRenderer.Look(0xFF500724.toInt(), 0xFF6B0F3A.toInt(), 0xFFFBCFE8.toInt(), 0xFF831843.toInt(), 0xFF831843.toInt(), 0xFFB45309.toInt(), 0xFFDC2626.toInt(), false)
        val alarm = FullWidgetRenderer.Look(0xFFFFFFFF.toInt(), 0xFFFECACA.toInt(), 0x55FFFFFF, 0xFFFFFFFF.toInt(), green, amber, red, true)
        val ok = PumpDataSource.State.OK
        picture("claro", 370, 480, 0xFFFFFFFF.toInt(), light, snapshot(), ok)
        picture("escuro", 370, 480, 0xFF1E1D1C.toInt(), dark, snapshot(), ok)
        picture("rosa", 370, 480, 0xFFF9A8D4.toInt(), pink, snapshot(), ok)
        picture("alarme", 370, 480, 0xFF7F1D1D.toInt(), alarm, snapshot(), PumpDataSource.State.FAILED, 62F)
        picture("atraso", 370, 400, 0xFFFFFFFF.toInt(), light, snapshot(), ok, 128F, at(20, 30))
        picture("sem_endereco", 370, 400, 0xFFFFFFFF.toInt(), light, null, PumpDataSource.State.NO_URL)
        picture("amarelo", 370, 480, 0xFFFFFFFF.toInt(), light, snapshot(), ok, 128F, at(35, 30))
        picture("vermelho", 370, 480, 0xFF1E1D1C.toInt(), dark, snapshot(), ok, 128F, at(5 * 24 + 12, 0))
        picture("vermelho_rosa", 370, 480, 0xFFF9A8D4.toInt(), pink, snapshot(), ok, 128F, at(5 * 24 + 12, 0))
        picture("medio", 370, 330, 0xFFFFFFFF.toInt(), light, snapshot(), ok)
        picture("baixo", 340, 200, 0xFFFFFFFF.toInt(), light, snapshot(), ok)
        picture("estreito", 250, 400, 0xFFFFFFFF.toInt(), light, snapshot(), ok)
    }
}
