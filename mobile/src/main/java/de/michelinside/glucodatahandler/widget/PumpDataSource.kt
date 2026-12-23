package de.michelinside.glucodatahandler.widget

import android.content.Context
import de.michelinside.glucodatahandler.common.Constants
import de.michelinside.glucodatahandler.common.notifier.InternalNotifier
import de.michelinside.glucodatahandler.common.notifier.NotifySource
import de.michelinside.glucodatahandler.common.utils.Log
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * Reads the pump data for the "Ring · Complete" widget from the user's own MCP server.
 * The address is a secret (it may be all that protects the data): it is only kept in the app settings
 * and is never written to the log.
 */
object PumpDataSource {
    private const val LOG_ID = "GDH.widget.PumpDataSource"
    const val PREF_URL = "widget_pump_mcp_url"
    private const val REFRESH_MS = 10 * 60_000L
    private const val RETRY_MS = 3 * 60_000L
    private const val CACHE_FILE = "pump_widget.json"

    enum class State { NO_URL, BAD_URL, LOADING, OK, FAILED }
    class Result(val snapshot: PumpSnapshot?, val state: State)

    private val running = AtomicBoolean(false)
    @Volatile private var lastAttempt = 0L
    @Volatile private var lastUrl = ""
    @Volatile private var failed = false
    @Volatile private var snapshot: PumpSnapshot? = null
    @Volatile private var cacheRead = false
    @Volatile private var lastCache: JSONObject? = null

    private fun url(context: Context): String =
        context.getSharedPreferences(Constants.SHARED_PREF_TAG, Context.MODE_PRIVATE)
            .getString(PREF_URL, "")!!.trim()

    fun get(context: Context): Result {
        val url = url(context)
        if (url != lastUrl) {
            if (lastUrl.isNotEmpty() || url.isEmpty()) {
                // other server or switched off: forget what the old one said
                snapshot = null
                lastCache = null
                File(context.noBackupFilesDir, CACHE_FILE).delete()
            }
            lastUrl = url
            lastAttempt = 0L
            failed = false
        }
        if (url.isEmpty()) return Result(null, State.NO_URL)
        if (!url.startsWith("https://", true)) return Result(null, State.BAD_URL)
        if (!cacheRead) {
            cacheRead = true
            readCache(context)
        }
        return Result(snapshot, when {
            failed -> State.FAILED
            snapshot == null -> State.LOADING
            else -> State.OK
        })
    }

    /** starts a read in the background if the data is old; the widget and the main screen are updated after it */
    fun refreshIfNeeded(context: Context) {
        get(context)  // notices a new address
        val url = url(context)
        if (!url.startsWith("https://", true)) return
        val age = System.currentTimeMillis() - lastAttempt
        if (age in 0 until (if (failed) RETRY_MS else REFRESH_MS)) return
        if (!running.compareAndSet(false, true)) return
        lastAttempt = System.currentTimeMillis()
        val appContext = context.applicationContext
        thread(name = "pump-widget") {
            try {
                val cache = load(url)
                val parsed = fromCache(cache)
                if (url == url(appContext)) {
                    snapshot = parsed
                    lastCache = cache
                    failed = false
                    File(appContext.noBackupFilesDir, CACHE_FILE).writeText(cache.toString())
                }
            } catch (exc: Exception) {
                // no exception text: it can hold the address
                Log.w(LOG_ID, "Reading pump data failed: " + exc.javaClass.simpleName)
                failed = true
            } finally {
                running.set(false)
            }
            GlucoseBaseWidget.updateWidgets(appContext, WidgetType.RING_FULL)
            InternalNotifier.notify(appContext, NotifySource.UPDATE_MAIN, null)
        }
    }

    private fun readCache(context: Context) {
        try {
            val file = File(context.noBackupFilesDir, CACHE_FILE)
            if (file.exists()) {
                val cache = JSONObject(file.readText())
                snapshot = fromCache(cache)
                lastCache = cache
            }
        } catch (exc: Exception) {
            Log.w(LOG_ID, "Cache not readable: " + exc.javaClass.simpleName)
        }
    }

    private fun dayStart(daysAgo: Int): Calendar {
        val cal = Calendar.getInstance()
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        cal.add(Calendar.DAY_OF_YEAR, -daysAgo)
        return cal
    }

    private fun iso(cal: Calendar): String = String.format(java.util.Locale.US, "%04d-%02d-%02d",
        cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH))

    private fun load(url: String): JSONObject {
        val session = McpSession(url)
        val today = dayStart(0)
        val result = JSONObject()
        fun tool(key: String, name: String, day: Calendar?, valid: (String) -> Boolean) {
            val args = JSONObject()
            if (day != null) args.put("data", iso(day))
            val text = session.call(name, args)
            if (!valid(text)) throw IllegalStateException("unexpected answer")
            result.put(key, text)
        }
        tool("state", "tandem_estado", null, PumpTextParser::isStateAnswer)
        tool("today", "tandem_dia", today, PumpTextParser::isDayAnswer)
        tool("todayLine", "tandem_linha_tempo", today, PumpTextParser::isTimelineAnswer)
        result.put("todayStart", today.timeInMillis)
        val yesterday = dayStart(1)
        val old = lastCache
        val keys = listOf("yesterday", "yesterdayLine")
        if (old != null && old.optLong("yesterdayStart") == yesterday.timeInMillis && old.optBoolean("yesterdayFinal")) {
            keys.forEach { result.put(it, old.getString(it)) }
            result.put("yesterdayFinal", true)
        } else {
            tool("yesterday", "tandem_dia", yesterday, PumpTextParser::isDayAnswer)
            tool("yesterdayLine", "tandem_linha_tempo", yesterday, PumpTextParser::isTimelineAnswer)
            // an upload made today, before these answers, already holds the whole of yesterday
            result.put("yesterdayFinal", PumpTextParser.parseUpload(result.getString("state")) > today.timeInMillis)
        }
        result.put("yesterdayStart", yesterday.timeInMillis)
        return result
    }

    private fun fromCache(c: JSONObject): PumpSnapshot = PumpTextParser.parse(
        c.getString("state"), c.getString("today"), c.getString("todayLine"), c.getLong("todayStart"),
        if (c.has("yesterday")) c.getString("yesterday") else null,
        if (c.has("yesterdayLine")) c.getString("yesterdayLine") else null,
        c.optLong("yesterdayStart", 0L)
    )
}

/** Minimal MCP client (streamable HTTP): initialize, then tools/call. Reads JSON and event-stream answers. */
class McpSession(private val url: String) {
    private var sessionId: String? = null
    private var protocol = "2025-06-18"
    private var nextId = 1
    private var ready = false

    private fun open() {
        val result = request("initialize", JSONObject()
            .put("protocolVersion", protocol)
            .put("capabilities", JSONObject())
            .put("clientInfo", JSONObject().put("name", "GDH Ring").put("version", "1")))
        protocol = result.optString("protocolVersion", protocol)
        ready = true
        send(JSONObject().put("jsonrpc", "2.0").put("method", "notifications/initialized"), null)
    }

    fun call(tool: String, args: JSONObject): String {
        if (!ready) open()
        val result = request("tools/call", JSONObject().put("name", tool).put("arguments", args))
        if (result.optBoolean("isError", false)) throw IllegalStateException("tool error")
        val content = result.getJSONArray("content")
        return (0 until content.length()).map { content.getJSONObject(it) }
            .filter { it.optString("type") == "text" }
            .joinToString("\n") { it.getString("text") }
    }

    private fun request(method: String, params: JSONObject): JSONObject {
        val id = nextId++
        val answer = send(JSONObject().put("jsonrpc", "2.0").put("id", id).put("method", method).put("params", params), id)
            ?: throw IllegalStateException("no answer")
        if (answer.has("error")) throw IllegalStateException("server error")
        return answer.getJSONObject("result")
    }

    private fun send(message: JSONObject, id: Int?): JSONObject? {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 10_000
            conn.readTimeout = 30_000
            conn.instanceFollowRedirects = false
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("Accept", "application/json, text/event-stream")
            if (ready) conn.setRequestProperty("MCP-Protocol-Version", protocol)
            sessionId?.let { conn.setRequestProperty("Mcp-Session-Id", it) }
            conn.outputStream.use { it.write(message.toString().toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode !in 200..299) throw IllegalStateException("HTTP " + conn.responseCode)
            conn.getHeaderField("Mcp-Session-Id")?.let { sessionId = it }
            if (id == null) return null
            val reader = conn.inputStream.bufferedReader(Charsets.UTF_8)
            if (conn.contentType?.startsWith("text/event-stream") != true)
                return JSONObject(reader.use { it.readText() })
            reader.use {
                val data = StringBuilder()
                while (true) {
                    val line = it.readLine()
                    if (line != null && line.startsWith("data:")) {
                        if (data.isNotEmpty()) data.append('\n')
                        data.append(line.substring(5).removePrefix(" "))
                    } else if (line == null || line.isEmpty()) {
                        if (data.isNotEmpty()) {
                            val obj = JSONObject(data.toString())
                            if (obj.optInt("id", -1) == id) return obj
                            data.setLength(0)
                        }
                        if (line == null) return null
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
    }
}
