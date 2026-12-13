package com.roip.mobile.radio.aprs

import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Bell 202 AFSK modulator for APRS (1200 baud, 1200 Hz mark, 2200 Hz space).
 *
 * The frame bytes are emitted LSB-first as an HDLC bit stream and NRZI encoded the way a TNC does
 * it: a 0 bit changes the tone level, a 1 bit holds it. Mark is the high level. Phase is continuous
 * across tone changes, which keeps the transmitted spectrum clean through the CJ-1's FM modulator.
 * Output is 8 kHz mono PCM in the same shape the CW keyer feeds to `enqueueExternalPcm`.
 */
object AfskModulator {
    const val SAMPLE_RATE_HZ = 8_000
    const val BAUD = 1_200
    const val MARK_HZ = 1_200.0
    const val SPACE_HZ = 2_200.0

    /** Samples per bit at 8 kHz / 1200 baud = 6.667, so the phase carries the fraction. */
    const val SAMPLES_PER_BIT = SAMPLE_RATE_HZ.toDouble() / BAUD

    /**
     * Modulates one or more AX.25 frames (flags included) to PCM as a single continuous stream.
     *
     * Passing several frames emits them back to back through one phase/level state, which is how a
     * real TNC sends two packets separated only by their flags.
     *
     * @param txDelayBits leading flag bytes, the equivalent of a TNC TXDELAY.
     * @param tailBits trailing flags so the receiver can see the end of frame.
     * @param baud bit rate to render; only non-default to model a sender whose clock is off.
     */
    fun modulateFrames(
        frames: List<ByteArray>,
        amplitude: Int = 12_000,
        txDelayFlags: Int = 30,
        tailFlags: Int = 2,
        baud: Int = BAUD
    ): ShortArray {
        val bits = ArrayList<Int>(frames.sumOf { it.size } * 8 + (txDelayFlags + tailFlags) * 8)
        repeat(txDelayFlags) { bits.addAll(byteBits(Ax25.FLAG).toList()) }
        for (frame in frames) {
            for (byte in frame) {
                bits.addAll(byteBits(byte.toInt() and 0xFF).toList())
            }
        }
        repeat(tailFlags) { bits.addAll(byteBits(Ax25.FLAG).toList()) }
        return renderBits(bits, amplitude, SAMPLE_RATE_HZ.toDouble() / baud)
    }

    fun modulate(
        frame: ByteArray,
        amplitude: Int = 12_000,
        txDelayFlags: Int = 30,
        tailFlags: Int = 2
    ): ShortArray = modulateFrames(listOf(frame), amplitude, txDelayFlags, tailFlags)

    /** LSB-first, the order AX.25 sends bits. */
    fun byteBits(value: Int): IntArray = IntArray(8) { bit -> (value ushr bit) and 1 }

    /**
     * One tone per bit, NRZI encoded, with the bit boundaries carried by a sample-count
     * accumulator so a 6.667-sample bit does not round up to 7 and run fast.
     */
    private fun renderBits(bits: List<Int>, amplitude: Int, samplesPerBit: Double): ShortArray {
        val total = (bits.size * samplesPerBit).roundToInt()
        val out = ShortArray(total)
        var phase = 0.0
        var index = 0
        var level = 1
        for (bitIndex in bits.indices) {
            if (bits[bitIndex] == 0) {
                level = level xor 1
            }
            val frequency = if (level == 1) MARK_HZ else SPACE_HZ
            val step = 2.0 * PI * frequency / SAMPLE_RATE_HZ
            val end = (((bitIndex + 1) * samplesPerBit).roundToInt()).coerceAtMost(total)
            while (index < end) {
                out[index] = (sin(phase) * amplitude).toInt().toShort()
                phase += step
                if (phase > 2.0 * PI) {
                    phase -= 2.0 * PI
                }
                index++
            }
        }
        return out
    }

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
