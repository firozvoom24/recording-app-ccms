package com.example.recording

import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Bounded gain for audio already captured with consent. Not speaker separation. */
internal class PcmGainProcessor {
    private var gain = 1.0

    fun process(samples: ShortArray, offset: Int = 0, count: Int = samples.size - offset) {
        require(offset >= 0 && count >= 0 && offset <= samples.size - count)
        if (count == 0) return
        var sumSquares = 0.0
        var peak = 0
        for (i in offset until offset + count) {
            val value = samples[i].toInt()
            peak = maxOf(peak, abs(value))
            sumSquares += value.toDouble() * value
        }
        val rms = sqrt(sumSquares / count)
        if (rms < 90.0) {
            gain = 1.0
            return
        }
        val desired = (3500.0 / rms).coerceIn(1.0, 3.0)
        // Increase slowly; decrease immediately to avoid clipping loud transients.
        gain = min(desired, gain + 0.25)
        val limited = min(gain, 30000.0 / peak)
        for (i in offset until offset + count) {
            samples[i] = (samples[i] * limited).roundToInt().coerceIn(-30000, 30000).toShort()
        }
    }
}
