package de.michelinside.glucodatahandler.widget

import android.content.Context
import android.content.res.Configuration
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TableLayout
import android.widget.TextView
import de.michelinside.glucodatahandler.common.utils.Utils

/** Fills the pump card of the main screen: the day's values, then a table with every bolus. */
object PumpCard {
    private fun cell(context: Context, text: String, gravity: Int, weight: Float, bold: Boolean = false): TextView {
        val view = TextView(context)
        view.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, weight)
        view.text = text
        view.textSize = 18F
        view.gravity = Gravity.CENTER_VERTICAL or gravity
        if (bold) view.setTypeface(view.typeface, Typeface.BOLD)
        return view
    }

    private fun line(context: Context, vararg cells: TextView): LinearLayout {
        val row = LinearLayout(context)
        row.orientation = LinearLayout.HORIZONTAL
        val pad = Utils.dpToPx(5F, context)
        row.setPadding(pad, pad, pad, pad)
        cells.forEach { row.addView(it) }
        return row
    }

    fun fill(table: TableLayout, s: PumpSnapshot?, state: PumpDataSource.State, now: Long, pt: Boolean, yesterday: Boolean) {
        val context = table.context
        val dark = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        table.removeViews(1, maxOf(0, table.childCount - 1))
        PumpDaySummary.rows(s, state, now, pt, yesterday).forEach {
            val value = cell(context, it.value, Gravity.END, 1F, it.level != AgeLevel.OK)
            if (it.level != AgeLevel.OK) {
                val due = it.level == AgeLevel.DUE
                value.setTextColor((if (dark) (if (due) 0xFFF87171 else 0xFFFBBF24) else (if (due) 0xFFB91C1C else 0xFFB45309)).toInt())
            }
            table.addView(line(context, cell(context, it.name, Gravity.START, 1F), value))
        }
        if (s != null) {
            val boluses = PumpDaySummary.boluses(s, now, pt, yesterday)
            if (boluses.isEmpty()) {
                table.addView(line(context, cell(context, if (pt) "Sem bólus registados" else "No bolus logged", Gravity.START, 1F)))
            } else {
                val head = line(context,
                    cell(context, if (pt) "Hora" else "Time", Gravity.START, 2F, true),
                    cell(context, if (pt) "Hidratos" else "Carbs", Gravity.START, 4F, true),
                    cell(context, if (pt) "Unidades" else "Units", Gravity.END, 3F, true))
                head.setBackgroundColor(0x22808080)
                table.addView(head)
                boluses.forEach {
                    table.addView(line(context,
                        cell(context, it.time, Gravity.START, 2F),
                        cell(context, it.carbs, Gravity.START, 4F, it.meal),
                        cell(context, it.units, Gravity.END, 3F, it.meal)))
                }
            }
        }
        table.visibility = View.VISIBLE
    }
}
