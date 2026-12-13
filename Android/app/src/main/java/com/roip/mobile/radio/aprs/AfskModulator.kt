package com.roip.mobile.radio.aprs

import kotlin.math.PI
import kotlin.math.sin

/**
 * Bell 202 AFSK modulator for APRS (1200 baud, 1200 Hz mark, 2200 Hz space).
 *
 * Phase is continuous across tone changes, which is what a real TNC does and what keeps the
 * transmitted spectrum clean through the CJ-1's FM modulator. Output is 8 kHz mono PCM in the same
 * shape the CW keyer feeds to `enqueueExternalPcm`.
 */
object AfskModulator {
    const val SAMPLE_RATE_HZ = 8_000
    const val BAUD = 1_200
    const val MARK_HZ = 1_200.0
    const val SPACE_HZ = 2_200.0

    /** Samples per bit at 8 kHz / 1200 baud = 6.667, so the phase carries the fraction. */
    const val SAMPLES_PER_BIT = SAMPLE_RATE_HZ.toDouble() / BAUD

    /**
     * Modulates a full AX.25 frame (flags included) to PCM.
     *
     * @param txDelayBits leading flag bytes, the equivalent of a TNC TXDELAY.
     * @param tailBits trailing flags so the receiver can see the end of frame.
     */
    fun modulate(
        frame: ByteArray,
        amplitude: Int = 12_000,
        txDelayFlags: Int = 30,
        tailFlags: Int = 2
    ): ShortArray {
        val bits = ArrayList<Int>(frame.size * 8 + (txDelayFlags + tailFlags) * 8)
        repeat(txDelayFlags) { bits.addAll(byteBits(Ax25.FLAG).toList()) }
        for (byte in frame) {
            bits.addAll(byteBits(byte.toInt() and 0xFF).toList())
        }
        repeat(tailFlags) { bits.addAll(byteBits(Ax25.FLAG).toList()) }

        val out = ShortArray((bits.size * SAMPLES_PER_BIT).toInt())
        var phase = 0.0
        var index = 0
        for (bit in bits) {
            val frequency = if (bit == 1) MARK_HZ else SPACE_HZ
            val samples = SAMPLES_PER_BIT
            var produced = 0.0
            while (produced < samples && index < out.size) {
                out[index] = (sin(phase) * amplitude).toInt().toShort()
                phase += 2.0 * PI * frequency / SAMPLE_RATE_HZ
                if (phase > 2.0 * PI) {
                    phase -= 2.0 * PI
                }
                index++
                produced += 1.0
            }
        }
        return out
    }

    /** LSB-first, the order AX.25 sends bits. */
    private fun byteBits(value: Int): IntArray = IntArray(8) { bit -> (value ushr bit) and 1 }

    /** Rough tone estimate from zero crossings; used by tests and the on-device self test. */
    fun estimateToneHz(pcm: ShortArray): Double {
        var crossings = 0
        var previousSign = false
        var firstCross = -1
        var lastCross = -1
        pcm.forEachIndexed { index, sample ->
            val positive = sample > 0
            if (index > 0 && positive != previousSign) {
                crossings++
                if (firstCross < 0) firstCross = index
                lastCross = index
            }
            previousSign = positive
        }
        if (crossings < 2 || lastCross <= firstCross) {
            return 0.0
        }
        val seconds = (lastCross - firstCross).toDouble() / SAMPLE_RATE_HZ
        return crossings / 2.0 / seconds
    }
}
