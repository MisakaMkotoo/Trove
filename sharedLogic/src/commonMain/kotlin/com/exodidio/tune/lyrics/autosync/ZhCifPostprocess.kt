package com.exodidio.tune.lyrics.autosync

import kotlin.math.floor

/**
 * Chinese `fa-zh` post-processing: `us_alphas` / `us_peaks` -> per-token times.
 */
object ZhCifPostprocess {

    /** 10.0 * 6 / 1000 / 3: seconds per up-sampled frame. */
    const val TIME_RATE = 0.02

    private const val START_END_THRESHOLD = 5.0
    private const val MAX_TOKEN_DURATION = 12.0
    private const val FORCE_TIME_SHIFT = -1.5
    private const val PEAK_THRESHOLD = 1.0 - 1e-4

    data class TokenSpan(val startMs: Long, val endMs: Long)

    fun tokens(alphasIn: FloatArray, peaksIn: FloatArray, tokenCount: Int): List<TokenSpan> {
        if (tokenCount <= 0 || alphasIn.isEmpty() || peaksIn.isEmpty()) return emptyList()

        var alphas = alphasIn
        var peaks = peaksIn
        var firePlace = firePlace(peaks)
        if (firePlace.size != tokenCount + 1) {
            val mass = alphas.sum().toDouble()
            if (mass <= 0.0) return emptyList()
            val scale = mass / (tokenCount + 1)
            alphas = FloatArray(alphas.size) { (alphas[it] / scale).toFloat() }
            peaks = cifWoHidden(alphas)
            firePlace = firePlace(peaks)
        }
        if (firePlace.isEmpty()) return emptyList()

        val numFrames = peaks.size.toDouble()
        val starts = ArrayList<Double>(tokenCount + 2)
        val ends = ArrayList<Double>(tokenCount + 2)
        val silence = ArrayList<Boolean>(tokenCount + 2)

        if (firePlace[0] > START_END_THRESHOLD) {
            starts.add(0.0)
            ends.add(firePlace[0] * TIME_RATE)
            silence.add(true)
        }

        for (index in 0 until firePlace.size - 1) {
            starts.add(firePlace[index] * TIME_RATE)
            ends.add(firePlace[index + 1] * TIME_RATE)
            silence.add(false)
            if (firePlace[index + 1] - firePlace[index] > MAX_TOKEN_DURATION) {
                val split = firePlace[index] + MAX_TOKEN_DURATION
                ends[ends.size - 1] = split * TIME_RATE
                starts.add(split * TIME_RATE)
                ends.add(firePlace[index + 1] * TIME_RATE)
                silence.add(true)
            }
        }
        if (starts.isEmpty()) return emptyList()

        if (numFrames - firePlace.last() > START_END_THRESHOLD) {
            val tail = (numFrames + firePlace.last()) * 0.5
            ends[ends.size - 1] = tail * TIME_RATE
            starts.add(tail * TIME_RATE)
            ends.add(numFrames * TIME_RATE)
            silence.add(true)
        } else {
            ends[ends.size - 1] = numFrames * TIME_RATE
        }

        val result = ArrayList<TokenSpan>(tokenCount)
        for (index in starts.indices) {
            if (silence[index]) continue
            result.add(
                TokenSpan(
                    startMs = (starts[index] * 1000.0).toLong(),
                    endMs = (ends[index] * 1000.0).toLong(),
                ),
            )
        }
        return result
    }

    private fun firePlace(peaks: FloatArray): DoubleArray {
        val hits = ArrayList<Double>(peaks.size)
        for (index in peaks.indices) {
            if (peaks[index] >= PEAK_THRESHOLD) hits.add(index + FORCE_TIME_SHIFT)
        }
        return hits.toDoubleArray()
    }

    private fun cifWoHidden(alphas: FloatArray): FloatArray {
        val fires = FloatArray(alphas.size)
        var integrate = 0.0
        for (index in alphas.indices) {
            integrate += alphas[index]
            fires[index] = integrate.toFloat()
            if (integrate >= PEAK_THRESHOLD) integrate -= PEAK_THRESHOLD
        }
        return fires
    }

    fun cifWoHiddenClosedForm(alphas: FloatArray): FloatArray {
        val fires = FloatArray(alphas.size)
        var sum = 0.0
        var completedBefore = 0.0
        for (index in alphas.indices) {
            sum += alphas[index]
            fires[index] = (sum - completedBefore * PEAK_THRESHOLD).toFloat()
            completedBefore = floor(sum / PEAK_THRESHOLD)
        }
        return fires
    }
}
