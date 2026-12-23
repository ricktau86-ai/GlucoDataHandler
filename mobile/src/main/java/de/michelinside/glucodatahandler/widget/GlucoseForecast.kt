package de.michelinside.glucodatahandler.widget

import kotlin.math.abs
import kotlin.math.exp

/**
 * Trend estimate: the slope of the last 15 minutes, fading out over time (glucose rarely keeps its slope).
 * It knows nothing about carbs or insulin. How fast the slope fades and how wide the range must be
 * is measured on the user's own readings of the last days: 8 of 10 past estimates were inside the range.
 */
class GlucoseForecast(times: LongArray, values: FloatArray) {
    class Estimate(val value: Float, val low: Float, val high: Float) {
        val hasRange: Boolean get() = !low.isNaN()
    }

    private class Fit(val tau: Float, val errFlat: Float, val errMoving: Float)

    private val fits = HashMap<Int, Fit>()

    init {
        val slopes = FloatArray(times.size) { slopeAt(times, values, it) }
        for (h in STEP..MAX_HORIZON step STEP) {
            var best: Fit? = null
            var bestMean = Float.MAX_VALUE
            for (tau in TAUS) {
                val flat = ArrayList<Float>()
                val moving = ArrayList<Float>()
                var sum = 0F
                var j = 0
                for (i in times.indices) {
                    if (slopes[i].isNaN()) continue
                    val target = times[i] + h * MINUTE
                    while (j < times.size - 1 && times[j] < target - TOLERANCE) j++
                    if (abs(times[j] - target) > TOLERANCE) continue
                    val err = abs(project(values[i], slopes[i], h.toFloat(), tau) - values[j])
                    sum += err
                    if (abs(slopes[i]) < FLAT) flat.add(err) else moving.add(err)
                }
                val n = flat.size + moving.size
                if (n < MIN_SAMPLES) break
                val mean = sum / n
                if (mean < bestMean) {
                    bestMean = mean
                    best = Fit(tau, quantile(flat), quantile(moving))
                }
            }
            if (best != null) fits[h] = best
        }
    }

    fun estimate(value: Float, slope: Float, minutes: Float): Estimate {
        val h = (Math.round(minutes / STEP) * STEP).coerceIn(STEP, MAX_HORIZON)
        val fit = fits[h]
        val v = project(value, slope, minutes, fit?.tau ?: DEFAULT_TAU)
        val err = if (fit == null) Float.NaN else if (abs(slope) < FLAT) fit.errFlat else fit.errMoving
        return if (err.isNaN()) Estimate(v, Float.NaN, Float.NaN)
        else Estimate(v, clamp(v - err), clamp(v + err))
    }

    companion object {
        private const val MINUTE = 60_000L
        private const val STEP = 5
        private const val MAX_HORIZON = 45
        private const val TOLERANCE = 150_000L
        private const val MIN_SAMPLES = 200
        private const val MIN_BIN = 40
        private const val FLAT = 0.7F
        private const val DEFAULT_TAU = 20F
        private val TAUS = floatArrayOf(5F, 10F, 15F, 20F, 30F, 45F, 80F)

        private fun clamp(v: Float): Float = v.coerceIn(39F, 400F)

        fun project(value: Float, slope: Float, minutes: Float, tau: Float): Float =
            clamp(value + slope * tau * (1F - exp(-minutes / tau)))

        private fun quantile(errors: MutableList<Float>): Float {
            if (errors.size < MIN_BIN) return Float.NaN
            errors.sort()
            return errors[(errors.size * 8 / 10).coerceAtMost(errors.size - 1)]
        }

        /** least squares slope (mg/dL per minute) of the 16 minutes up to index i, NaN with too few readings */
        fun slopeAt(times: LongArray, values: FloatArray, i: Int): Float {
            var first = i
            while (first > 0 && times[i] - times[first - 1] <= 16 * MINUTE) first--
            val n = i - first + 1
            if (n < 3 || times[i] - times[first] < 9 * MINUTE) return Float.NaN
            var mx = 0F
            var my = 0F
            for (k in first..i) {
                mx += (times[k] - times[first]) / MINUTE.toFloat()
                my += values[k]
            }
            mx /= n
            my /= n
            var num = 0F
            var den = 0F
            for (k in first..i) {
                val dx = (times[k] - times[first]) / MINUTE.toFloat() - mx
                num += dx * (values[k] - my)
                den += dx * dx
            }
            return if (den > 0F) num / den else Float.NaN
        }
    }
}
