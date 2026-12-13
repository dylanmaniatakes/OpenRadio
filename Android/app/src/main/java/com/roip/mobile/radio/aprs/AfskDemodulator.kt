package com.roip.mobile.radio.aprs

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Bell 202 AFSK demodulator: audio in, AX.25 frames out.
 *
 * Correlator method rather than zero-crossing counting: two quadrature references per tone at the
 * bit rate, sampled at the middle of each bit. That is what survives the CJ-1's audio chain, which
 * band-limits and AGCs the signal before we ever see it.
 */
class AfskDemodulator(
    private val sampleRateHz: Int = AfskModulator.SAMPLE_RATE_HZ,
    private val baud: Int = AfskModulator.BAUD,
    private val markHz: Double = AfskModulator.MARK_HZ,
    private val spaceHz: Double = AfskModulator.SPACE_HZ
) {
    private val samplesPerBit = sampleRateHz.toDouble() / baud

    private val markCos = DoubleArray(WINDOW) { cos(2.0 * PI * markHz * it / sampleRateHz) }
    private val markSin = DoubleArray(WINDOW) { sin(2.0 * PI * markHz * it / sampleRateHz) }
    private val spaceCos = DoubleArray(WINDOW) { cos(2.0 * PI * spaceHz * it / sampleRateHz) }
    private val spaceSin = DoubleArray(WINDOW) { sin(2.0 * PI * spaceHz * it / sampleRateHz) }

    private val window = DoubleArray(WINDOW)
    private var windowFill = 0
    private var samplesSinceSample = 0.0
    private var started = false

    private val bitStream = StringBuilder()
    private var previousBit = 1
    private var onesRun = 0
    private var inFrame = false
    private var pendingByte = 0
    private var pendingBits = 0
    private val frameBytes = ArrayList<Int>()

    /** Frames completed since construction, oldest first, as raw AX.25 (with FCS). */
    private val completed = ArrayList<ByteArray>()

    fun feed(pcm: ShortArray): List<ByteArray> {
        completed.clear()
        for (sample in pcm) {
            pushSample(sample / 32_768.0)
        }
        return ArrayList(completed)
    }

    private fun pushSample(sample: Double) {
        window[windowFill % WINDOW] = sample
        windowFill++

        if (!started) {
            // Wait for a full window before trusting a decision.
            if (windowFill < WINDOW) {
                return
            }
            started = true
            samplesSinceSample = 0.0
        }

        samplesSinceSample += 1.0
        if (samplesSinceSample < samplesPerBit) {
            return
        }
        samplesSinceSample -= samplesPerBit

        val bit = decideBit()
        handleBit(bit)
    }

    /** Correlate the last window against both tones and take the stronger one. */
    private fun decideBit(): Int {
        var markI = 0.0
        var markQ = 0.0
        var spaceI = 0.0
        var spaceQ = 0.0
        for (index in 0 until WINDOW) {
            val sample = window[(windowFill - WINDOW + index).mod(WINDOW)]
            markI += sample * markCos[index]
            markQ += sample * markSin[index]
            spaceI += sample * spaceCos[index]
            spaceQ += sample * spaceSin[index]
        }
        val markEnergy = markI * markI + markQ * markQ
        val spaceEnergy = spaceI * spaceI + spaceQ * spaceQ
        return if (markEnergy >= spaceEnergy) 1 else 0
    }

    private fun handleBit(rawBit: Int) {
        // HDLC: five ones in a row means the next bit is a stuffed zero or a flag.
        val bit = if (onesRun == 5) rawBit else rawBit
        if (onesRun == 5 && bit == 0) {
            onesRun = 0
            return
        }
        if (rawBit == 1) {
            onesRun++
        } else {
            onesRun = 0
        }

        // NRZI: a zero bit is a transition, a one bit is no change.
        val level = if (rawBit == 0) previousBit xor 1 else previousBit
        previousBit = level
        appendDecodedBit(level)
    }

    private fun appendDecodedBit(level: Int) {
        pendingByte = pendingByte shr 1
        if (level == 1) {
            pendingByte = pendingByte or 0x80
        }
        pendingBits++
        if (pendingBits < 8) {
            return
        }
        pendingBits = 0
        val value = pendingByte and 0xFF

        if (value == Ax25.FLAG) {
            if (inFrame && frameBytes.size > 16) {
                emitFrame()
            }
            frameBytes.clear()
            inFrame = true
            return
        }
        if (inFrame) {
            frameBytes.add(value)
        }
    }

    private fun emitFrame() {
        val bytes = ByteArray(frameBytes.size) { frameBytes[it].toByte() }
        if (bytes.size < 17) {
            return
        }
        val payload = bytes.copyOfRange(0, bytes.size - 2)
        val expected = (bytes[bytes.size - 2].toInt() and 0xFF) or
            ((bytes[bytes.size - 1].toInt() and 0xFF) shl 8)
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
        windowFill = 0
        started = false
        samplesSinceSample = 0.0
        onesRun = 0
        previousBit = 1
        inFrame = false
        pendingBits = 0
        pendingByte = 0
        frameBytes.clear()
        completed.clear()
    }

    companion object {
        /** One bit of audio at 1200 baud: enough for a clean tone decision without smearing bits. */
        private val WINDOW = 8
    }
}
