package com.roip.mobile.radio.aprs

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Bell 202 AFSK demodulator: audio in, AX.25 frames out.
 *
 * Front end: the audio is mixed down to baseband around the centre of the two tones, low-pass
 * filtered, and differentiated in phase. That gives a per-sample frequency estimate — positive is
 * space (2200 Hz), negative is mark (1200 Hz) — which is a much sharper measurement than comparing
 * tone energies over a window: a one-bit tone is only 6.7 samples long at 8 kHz, too short for two
 * correlators to tell apart, but it is plenty for a discriminator.
 *
 * Timing is recovered, not assumed. At 8 kHz a bit is 6.667 samples, so a free-running counter
 * drifts out of the bit within a few dozen bits and the byte alignment is lost. A phase-locked loop
 * keeps a bit clock (0.0 = bit boundary, 0.5 = bit centre), samples the discriminator at the centre,
 * and every tone transition nudges the clock: in NRZI a tone change *is* a bit boundary, so each
 * mark/space edge measures the sender's clock and the loop follows it for the whole packet.
 *
 * Back end is textbook AX.25: NRZI decode, flag detection on the raw bit stream (so the frame is
 * found at any bit offset), HDLC destuffing, FCS check.
 */
class AfskDemodulator(
    private val sampleRateHz: Int = AfskModulator.SAMPLE_RATE_HZ,
    private val baud: Int = AfskModulator.BAUD,
    private val markHz: Double = AfskModulator.MARK_HZ,
    private val spaceHz: Double = AfskModulator.SPACE_HZ,
    /** How hard the loop pulls per tone transition; 0.5 locks in well under a flag's worth of bits. */
    private val timingGain: Double = 0.5
) {
    private val centreHz = (markHz + spaceHz) / 2.0
    private val clockStep = baud.toDouble() / sampleRateHz
    private val mixerStep = 2.0 * PI * centreHz / sampleRateHz

    /** Discriminator gain: the deviation of either tone from centre maps to +-1. */
    private val deviationScale = 1.0 / sin(2.0 * PI * (spaceHz - centreHz) / sampleRateHz)

    private val lowpass = windowedSincLowpass(TAPS, CUTOFF_HZ, sampleRateHz)

    private val inPhase = DoubleArray(TAPS)
    private val quadrature = DoubleArray(TAPS)
    private var filterFill = 0L
    private var mixerPhase = 0.0
    private var sampleIndex = 0L

    private var previousI = 0.0
    private var previousQ = 0.0

    /** Bit clock: 0.0 at a bit boundary, 0.5 at the bit centre. */
    private var clock = 0.5
    private var previousClock = 0.5
    private var previousDiscriminator: Double? = null

    private var previousRawBit = 1
    private var onesRun = 0
    private var inFrame = false
    private var flagWindow = 0

    /** Destuffed bits of the frame being received, earliest first. */
    private val frameBits = ArrayList<Int>()

    /** Frames completed since the last [feed] call, oldest first, as raw AX.25 (with FCS). */
    private val completed = ArrayList<ByteArray>()

    fun feed(pcm: ShortArray): List<ByteArray> {
        completed.clear()
        for (sample in pcm) {
            pushSample(sample / 32_768.0)
        }
        return ArrayList(completed)
    }

    private fun pushSample(sample: Double) {
        // Mix down to baseband: I = x*cos, Q = -x*sin at the centre frequency.
        val mixedI = sample * cos(mixerPhase)
        val mixedQ = -sample * sin(mixerPhase)
        mixerPhase += mixerStep
        if (mixerPhase >= 2.0 * PI) {
            mixerPhase -= 2.0 * PI
        }

        inPhase[(filterFill % TAPS).toInt()] = mixedI
        quadrature[(filterFill % TAPS).toInt()] = mixedQ
        filterFill++
        sampleIndex++

        if (filterFill < TAPS) {
            return
        }

        // Causal FIR: the newest TAPS samples, oldest first, dot the coefficients.
        var filteredI = 0.0
        var filteredQ = 0.0
        for (index in 0 until TAPS) {
            val slot = (filterFill - TAPS + index).mod(TAPS).toInt()
            filteredI += lowpass[index] * inPhase[slot]
            filteredQ += lowpass[index] * quadrature[slot]
        }

        val discriminators = if (sampleIndex > TAPS) {
            val power = filteredI * filteredI + filteredQ * filteredQ
            if (power <= 1e-14) {
                0.0
            } else {
                val frequency = (previousI * filteredQ - filteredI * previousQ) / power
                (frequency * deviationScale).coerceIn(-1.0, 1.0)
            }
        } else {
            null
        }
        previousI = filteredI
        previousQ = filteredQ

        if (discriminators != null) {
            previousClock = clock
            clock += clockStep
            if (clock >= 1.0) {
                clock -= 1.0
            }
            if (previousClock < 0.5 && clock >= 0.5) {
                handleBit(if (discriminators < 0.0) 1 else 0)
            }
            recoverTiming(discriminators)
            previousDiscriminator = discriminators
        }
    }

    /**
     * Nudge the bit clock from a tone transition.
     *
     * The instant the discriminator changes sign is interpolated between the two samples straddling
     * it, and the residual against the nearest bit boundary — in fractional bits — is what the loop
     * takes out. A minimum magnitude keeps noise around zero from counting as an edge.
     */
    private fun recoverTiming(discriminator: Double) {
        val previous = previousDiscriminator ?: return
        if (abs(previous) + abs(discriminator) <= EDGE_MAGNITUDE) {
            return
        }
        if ((previous < 0.0) == (discriminator < 0.0)) {
            return
        }
        val fraction = abs(previous) / (abs(previous) + abs(discriminator))
        var delta = clock - previousClock
        if (delta < 0.0) {
            delta += 1.0
        }
        var crossing = previousClock + fraction * delta
        if (crossing >= 1.0) {
            crossing -= 1.0
        }
        var error = crossing
        if (error > 0.5) {
            error -= 1.0
        }
        clock -= timingGain * error
        if (clock < 0.0) {
            clock += 1.0
        } else if (clock >= 1.0) {
            clock -= 1.0
        }
    }

    private fun handleBit(rawBit: Int) {
        // NRZI: a tone change is a 0 bit, no change is a 1 bit.
        val bit = if (rawBit == previousRawBit) 1 else 0
        previousRawBit = rawBit

        // Flag detection runs on the raw bit stream, so a frame is found at any bit offset and the
        // byte alignment comes out of the flag rather than out of luck.
        flagWindow = ((flagWindow shl 1) or bit) and 0xFF
        if (flagWindow == Ax25.FLAG) {
            if (inFrame) {
                emitFrame()
            }
            frameBits.clear()
            inFrame = true
            onesRun = 0
            return
        }
        if (!inFrame) {
            return
        }

        // HDLC: after five ones the sender inserts a zero; drop it, it is not data.
        if (onesRun == 5 && bit == 0) {
            onesRun = 0
            return
        }
        onesRun = if (bit == 1) onesRun + 1 else 0
        frameBits.add(bit)
    }

    private fun emitFrame() {
        // The last seven bits of the sliding window are the flag itself, not payload.
        val usableBits = frameBits.size - (FLAG_BITS - 1)
        if (usableBits < MIN_FRAME_BYTES * 8) {
            return
        }
        val size = usableBits / 8
        val bytes = ByteArray(size)
        for (index in 0 until size * 8) {
            if (frameBits[index] == 1) {
                bytes[index / 8] = (bytes[index / 8].toInt() or (1 shl (index % 8))).toByte()
            }
        }
        if (size < MIN_FRAME_BYTES) {
            return
        }
        val payload = bytes.copyOfRange(0, size - 2)
        val expected = (bytes[size - 2].toInt() and 0xFF) or
            ((bytes[size - 1].toInt() and 0xFF) shl 8)
        if (Ax25.crc16(payload) != expected) {
            return
        }
        completed.add(bytes)
    }

    /** Decoded frames since the last [feed] call, with the FCS stripped. */
    fun feedFrames(pcm: ShortArray): List<ByteArray> {
        return feed(pcm).map { it.copyOfRange(0, it.size - 2) }
    }

    fun reset() {
        inPhase.fill(0.0)
        quadrature.fill(0.0)
        filterFill = 0
        mixerPhase = 0.0
        sampleIndex = 0
        previousI = 0.0
        previousQ = 0.0
        clock = 0.5
        previousClock = 0.5
        previousDiscriminator = null
        onesRun = 0
        previousRawBit = 1
        inFrame = false
        flagWindow = 0
        frameBits.clear()
        completed.clear()
    }

    companion object {
        /** Band-limiting for the baseband discriminator: wide enough for 1200 baud, tight on the image. */
        private const val CUTOFF_HZ = 900.0

        /** FIR length; group delay is (TAPS - 1) / 2 samples, which the loop simply follows. */
        private const val TAPS = 13

        /** Discriminator sign changes below this magnitude are noise, not tone transitions. */
        private const val EDGE_MAGNITUDE = 0.15

        private const val FLAG_BITS = 8

        /** Smallest AX.25 frame we accept: two addresses, control, PID and the FCS. */
        private const val MIN_FRAME_BYTES = 19

        private fun windowedSincLowpass(taps: Int, cutoffHz: Double, sampleRateHz: Int): DoubleArray {
            val last = taps - 1
            val coefficients = DoubleArray(taps)
            var sum = 0.0
            for (index in 0 until taps) {
                val offset = index - last / 2.0
                val sinc = if (abs(offset) < 1e-9) {
                    2.0 * cutoffHz / sampleRateHz
                } else {
                    sin(2.0 * PI * cutoffHz * offset / sampleRateHz) / (PI * offset)
                }
                val window = 0.54 - 0.46 * cos(2.0 * PI * index / last)
                coefficients[index] = sinc * window
                sum += coefficients[index]
            }
            for (index in 0 until taps) {
                coefficients[index] /= sum
            }
            return coefficients
        }
    }
}
