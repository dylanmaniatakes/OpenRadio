package com.roip.mobile.radio.cw

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Streaming CW (MCW) decoder for the CJ-1 audio path.
 *
 * The radio is FM-only, so what arrives here is tone-keyed audio: a keyed sine. That makes this a
 * tone-presence problem rather than a spectrum-estimation problem — detect the tone, find the keying
 * edges, then segment those edges into characters by element timing.
 *
 * Timing is the hard part, not detection. Three things make it work:
 *
 * 1. **Edge placement from window overlap.** The analysis window is 20 ms and the hop is 5 ms, so at
 *    a keying edge the window is only partly filled with tone. The filled fraction locates the edge
 *    inside the window (tone at the end of the window = rising edge, at the start = falling edge),
 *    which is far more accurate than snapping to hop boundaries.
 * 2. **Speed estimate from run pairs.** A mark and the gap after it are either (3 units, 1 unit) —
 *    dash plus element gap — or (1 unit, 3+ units) — dot plus character/word gap. A wide ratio
 *    therefore identifies the 1-unit run within the first two runs; the sliding-window minimum then
 *    keeps it honest.
 * 3. **Deferred segmentation.** Until that estimate has been confirmed, a character boundary is not
 *    acted on — runs accumulate and the decision is re-evaluated as evidence arrives. Without this,
 *    a slow sender's first character is decided against the 20 WPM default and misread.
 *
 * Feed it 8 kHz mono PCM (the bridge hands over 160-sample frames) and it reports decoded characters
 * through [onText] plus a status snapshot for the UI.
 */
class CwDecoder(
    private val sampleRateHz: Int = MorseCodec.SAMPLE_RATE_HZ,
    private val onText: (String) -> Unit = {},
    private val onStatus: (CwDecoderStatus) -> Unit = {},
    /** Optional diagnostics hook: (durationMs, isMark). */
    private val onRun: ((Double, Boolean) -> Unit)? = null
) {
    private val tones: FloatArray = buildTones()
    private val cosTables: Array<FloatArray> = Array(tones.size) { index -> cosineTable(tones[index]) }
    private val sinTables: Array<FloatArray> = Array(tones.size) { index -> sineTable(tones[index]) }

    private val history = FloatArray(WINDOW_SAMPLES)
    private val pending = FloatArray(HOP_SAMPLES)
    private val binEnergies = DoubleArray(tones.size)
    private var sinceLastHop = 0

    private var noiseFloor = INITIAL_NOISE_FLOOR
    private var envelope = 0.0
    private var peakEnvelope = INITIAL_PEAK
    private var keyed = false
    private var runSamples = 0

    /** Runs (marks and spaces) of the character(s) still being decided. */
    private val runs = ArrayList<Run>()
    private val recentRuns = ArrayDeque<Double>()
    private var previousRunMillis = 0.0
    private var unitMillis = MorseCodec.unitMillis(MorseCodec.DEFAULT_WPM)
    private var unitSettled = false

    private var lastCharWasSpace = false
    private var lastToneHz = 0
    private var lastLevel = 0f
    private var spectrum = FloatArray(SPECTRUM_BINS)
    private var charactersDecoded = 0
    private var lastStatus = CwDecoderStatus()

    val decodedCharacterCount: Int get() = charactersDecoded

    fun reset() {
        history.fill(0f)
        pending.fill(0f)
        sinceLastHop = 0
        noiseFloor = INITIAL_NOISE_FLOOR
        envelope = 0.0
        peakEnvelope = INITIAL_PEAK
        keyed = false
        runSamples = 0
        runs.clear()
        recentRuns.clear()
        previousRunMillis = 0.0
        unitMillis = MorseCodec.unitMillis(MorseCodec.DEFAULT_WPM)
        unitSettled = false
        lastCharWasSpace = false
        lastToneHz = 0
        lastLevel = 0f
        spectrum = FloatArray(SPECTRUM_BINS)
        charactersDecoded = 0
        lastStatus = CwDecoderStatus()
    }

    /** Current decoder readout without waiting for the next hop. */
    fun statusSnapshot(): CwDecoderStatus = lastStatus

    /** Feed PCM as it arrives. Any frame size works; hops are taken every 5 ms internally. */
    fun feed(pcm: ShortArray) {
        for (sample in pcm) {
            pending[sinceLastHop] = sample.toFloat()
            sinceLastHop += 1
            if (sinceLastHop >= HOP_SAMPLES) {
                sinceLastHop = 0
                history.copyInto(history, 0, HOP_SAMPLES, history.size)
                pending.copyInto(history, history.size - HOP_SAMPLES)
                processHop()
            }
        }
    }

    private fun processHop() {
        var bestEnergy = 0.0
        var bestIndex = -1
        for (toneIndex in tones.indices) {
            val cosTable = cosTables[toneIndex]
            val sinTable = sinTables[toneIndex]
            var inPhase = 0.0
            var quadrature = 0.0
            for (index in history.indices) {
                val sample = history[index]
                inPhase += sample * cosTable[index]
                quadrature += sample * sinTable[index]
            }
            val magnitude = 2.0 * sqrt(inPhase * inPhase + quadrature * quadrature) / history.size
            binEnergies[toneIndex] = magnitude
            if (magnitude > bestEnergy) {
                bestEnergy = magnitude
                bestIndex = toneIndex
            }
        }

        spectrum = downsampleSpectrum(binEnergies)
        envelope = bestEnergy
        lastLevel = (envelope / 32_768.0).toFloat().coerceIn(0f, 1f)
        if (bestIndex >= 0) {
            lastToneHz = tones[bestIndex].roundToInt()
        }
        peakEnvelope = maxOf(envelope, peakEnvelope * PEAK_DECAY).coerceAtLeast(MIN_PEAK)
        if (!keyed) {
            adaptNoiseFloor(envelope)
        }

        // Keying thresholds sit near half the local signal level, so the transition happens while the
        // window straddles the edge — which is what makes the boundary estimate below meaningful.
        val onThreshold = maxOf(noiseFloor * ON_FACTOR, peakEnvelope * KEY_ON_FRACTION)
        val offThreshold = maxOf(noiseFloor * OFF_FACTOR, peakEnvelope * KEY_OFF_FRACTION)
        val shouldBeKeyed = if (keyed) envelope > offThreshold else envelope > onThreshold

        runSamples += HOP_SAMPLES
        if (shouldBeKeyed != keyed) {
            val split = splitAtEdge(envelope, peakEnvelope, runSamples, rising = shouldBeKeyed)
            val finishedMillis = split.finished.toDouble() * 1_000.0 / sampleRateHz
            if (keyed) onMarkFinished(finishedMillis) else onSpaceFinished(finishedMillis)
            keyed = shouldBeKeyed
            runSamples = split.newRun
        }

        // Nothing follows the last element of a message, so close the trailing silent run ourselves
        // once it is clearly longer than a word gap; otherwise the final character never flushes.
        if (!keyed && runs.any { it.isMark } && runSamples >= silentFlushSamples()) {
            onSpaceFinished(runSamples.toDouble() * 1_000.0 / sampleRateHz)
            runSamples = 0
        }

        val status = CwDecoderStatus(
            keyed = keyed,
            toneHz = lastToneHz,
            wpm = (1_200.0 / unitMillis).roundToInt().coerceIn(3, 60),
            level = lastLevel,
            toneActive = envelope > onThreshold,
            spectrum = spectrum
        )
        lastStatus = status
        onStatus(status)
    }

    /**
     * Splits the finished run from the new one at the real keying edge.
     *
     * `envelope / peak` is the fraction of the window still filled by tone. On a rising edge the tone
     * sits at the end of the window, so the edge is that fraction back; on a falling edge the tone
     * sits at the start, so it is `1 - fraction` back. Getting the direction right keeps marks and
     * gaps from both drifting long.
     */
    private fun splitAtEdge(envelope: Double, peak: Double, runSamples: Int, rising: Boolean): RunSplit {
        val fraction = if (peak <= 0.0) 0.0 else (envelope / peak).coerceIn(0.0, 1.0)
        val edgeFraction = if (rising) fraction else 1.0 - fraction
        val edge = (edgeFraction * WINDOW_SAMPLES).roundToInt().coerceIn(0, WINDOW_SAMPLES)
        val finished = (runSamples - edge).coerceAtLeast(1)
        return RunSplit(finished = finished, newRun = edge)
    }

    private fun adaptNoiseFloor(envelope: Double) {
        noiseFloor = if (envelope < noiseFloor) {
            noiseFloor + (envelope - noiseFloor) * NOISE_FALL
        } else {
            noiseFloor + (envelope - noiseFloor) * NOISE_RISE
        }
        noiseFloor = noiseFloor.coerceAtLeast(MIN_NOISE_FLOOR)
    }

    private fun onMarkFinished(markMillis: Double) {
        if (markMillis < MIN_RUN_MS) {
            return
        }
        runs.add(Run(markMillis, isMark = true))
        noteRun(markMillis)
        onRun?.invoke(markMillis, true)
        evaluateRuns()
    }

    private fun onSpaceFinished(spaceMillis: Double) {
        if (spaceMillis < MIN_RUN_MS) {
            return
        }
        if (runs.none { it.isMark }) {
            // Leading silence, or the tail of a gap already acted on: never let it into the speed
            // estimate, where the lead-in would look like one very slow element.
            return
        }
        runs.add(Run(spaceMillis, isMark = false))
        noteRun(spaceMillis)
        onRun?.invoke(spaceMillis, false)
        evaluateRuns()
    }

    /**
     * Element-length tracking.
     *
     * 1. **Pair ratio.** A mark and the gap after it are either (3 units, 1 unit) or (1 unit, 3+
     *    units); when the ratio is wide the shorter of the pair is the unit. This resolves the speed
     *    within the first two runs instead of waiting for a dot.
     * 2. **Window minimum.** Every character contains a 1-unit run, so the minimum of the recent runs
     *    is the unit. It may always pull the estimate down; it may push it up only when several runs
     *    agree the sender is slower (a lone long mark is a dash, not a slower speed).
     */
    private fun noteRun(millis: Double) {
        recentRuns.addLast(millis)
        while (recentRuns.size > UNIT_WINDOW) {
            recentRuns.removeFirst()
        }

        val previous = previousRunMillis
        previousRunMillis = millis
        if (previous > 0.0) {
            val shorter = minOf(previous, millis)
            val longer = maxOf(previous, millis)
            if (longer / shorter.coerceAtLeast(1.0) >= PAIR_RATIO) {
                unitMillis = clampToObservedRuns(shorter)
                unitSettled = true
                return
            }
        }

        val minimum = recentRuns.min()
        unitMillis = when {
            minimum < unitMillis -> minimum.coerceIn(MIN_UNIT_MS, MAX_UNIT_MS)
            recentRuns.size >= SETTLE_RUNS && minimum > unitMillis * SLOWER_RUN_RATIO ->
                clampToObservedRuns(minimum)

            else -> unitMillis
        }
        if (recentRuns.size >= SETTLE_RUNS) {
            unitSettled = true
        }
    }

    /**
     * No estimate may exceed the shortest run actually observed (plus tolerance): a long trailing gap
     * paired with a dash looks like a 3:1 pair, and without this clamp it would inflate the unit and
     * turn every dash into a dot.
     */
    private fun clampToObservedRuns(candidate: Double): Double {
        val ceiling = recentRuns.min() * RUN_CEILING_RATIO
        return candidate.coerceAtMost(ceiling).coerceIn(MIN_UNIT_MS, MAX_UNIT_MS)
    }

    /**
     * Splits completed characters out of [runs].
     *
     * Runs stay queued until the speed estimate is settled, because a boundary decided against the
     * default speed can merge two characters (or split one). Re-running this after every run means a
     * deferred boundary is picked up as soon as the evidence arrives.
     */
    private fun evaluateRuns() {
        if (!unitSettled) {
            return
        }
        while (true) {
            val gapIndex = runs.indexOfFirst { run ->
                !run.isMark && (run.millis / unitMillis) >= CHAR_GAP_UNITS
            }
            if (gapIndex < 0) {
                return
            }
            val marks = runs.subList(0, gapIndex).filter { it.isMark }.map { it.millis }
            val gapUnits = runs[gapIndex].millis / unitMillis
            repeat(gapIndex + 1) { runs.removeAt(0) }

            if (marks.isNotEmpty()) {
                emitCharacter(marks)
                if (gapUnits >= WORD_GAP_UNITS && !lastCharWasSpace) {
                    onText(" ")
                    lastCharWasSpace = true
                }
            }
        }
    }

    private fun emitCharacter(marks: List<Double>) {
        val pattern = buildString {
            marks.forEach { millis -> append(if (millis < unitMillis * DASH_SPLIT) '.' else '-') }
        }
        val character = MorseCodec.reverseTable[pattern] ?: UNKNOWN_CHARACTER
        charactersDecoded += 1
        lastCharWasSpace = false
        onText(character.toString())
    }

    /**
     * Idle length that closes the trailing run of a message.
     *
     * Must sit above the 7-unit word gap, or it would cut a real gap in half and lose the space.
     * While the speed estimate is still unsettled the default would be far too short, so wait for a
     * clearly idle channel instead.
     */
    private fun silentFlushSamples(): Int {
        val millis = if (unitSettled) unitMillis * SILENT_FLUSH_UNITS else UNSETTLED_FLUSH_MS
        return (millis / 1_000.0 * sampleRateHz).roundToInt().coerceAtLeast(HOP_SAMPLES * 8)
    }

    private fun downsampleSpectrum(energies: DoubleArray): FloatArray {
        val output = FloatArray(SPECTRUM_BINS)
        val peak = energies.maxOrNull()?.takeIf { it > 0.0 } ?: 1.0
        for (index in output.indices) {
            val start = index * energies.size / output.size
            val end = ((index + 1) * energies.size / output.size).coerceAtLeast(start + 1)
            var maximum = 0.0
            for (bin in start until end.coerceAtMost(energies.size)) {
                if (energies[bin] > maximum) {
                    maximum = energies[bin]
                }
            }
            output[index] = (maximum / peak).toFloat().coerceIn(0f, 1f)
        }
        return output
    }

    private fun buildTones(): FloatArray {
        val list = ArrayList<Float>()
        var frequency = MIN_TONE_HZ
        while (frequency <= MAX_TONE_HZ) {
            list.add(frequency)
            frequency += TONE_STEP_HZ
        }
        return list.toFloatArray()
    }

    private fun cosineTable(frequency: Float): FloatArray = FloatArray(WINDOW_SAMPLES) { index ->
        cos(2.0 * PI * frequency * index / sampleRateHz).toFloat()
    }

    private fun sineTable(frequency: Float): FloatArray = FloatArray(WINDOW_SAMPLES) { index ->
        sin(2.0 * PI * frequency * index / sampleRateHz).toFloat()
    }

    private data class Run(val millis: Double, val isMark: Boolean)

    private data class RunSplit(val finished: Int, val newRun: Int)

    companion object {
        const val UNKNOWN_CHARACTER = '?'

        private const val WINDOW_SAMPLES = 160 // 20 ms analysis window at 8 kHz
        private const val HOP_SAMPLES = 40 // 5 ms hop keeps keying edges off the 10 ms grid
        private const val MIN_TONE_HZ = 350f
        private const val MAX_TONE_HZ = 1_200f
        private const val TONE_STEP_HZ = 25f
        private const val SPECTRUM_BINS = 24

        private const val INITIAL_NOISE_FLOOR = 120.0
        private const val MIN_NOISE_FLOOR = 40.0
        private const val NOISE_FALL = 0.25
        private const val NOISE_RISE = 0.002
        private const val ON_FACTOR = 3.0
        private const val OFF_FACTOR = 1.6

        /** Keying thresholds relative to the tracked peak level, i.e. half-window overlap. */
        private const val KEY_ON_FRACTION = 0.55
        private const val KEY_OFF_FRACTION = 0.45
        private const val PEAK_DECAY = 0.97
        private const val MIN_PEAK = 300.0
        private const val INITIAL_PEAK = 3_000.0

        private const val DASH_SPLIT = 2.0
        private const val CHAR_GAP_UNITS = 1.8
        private const val WORD_GAP_UNITS = 5.0

        /** Runs shorter than this are key clicks or noise, not elements (50 WPM dot is 24 ms). */
        private const val MIN_RUN_MS = 12.0
        private const val MIN_UNIT_MS = 15.0
        private const val MAX_UNIT_MS = 320.0

        /** Window of recent runs used for the element-length estimate. */
        private const val UNIT_WINDOW = 8

        /** Runs needed before the speed estimate is trusted enough to act on boundaries. */
        private const val SETTLE_RUNS = 3

        /** Idle this many units after the last element and the pending character is flushed. */
        private const val SILENT_FLUSH_UNITS = 8.0

        /** Idle before flushing when the speed is still unknown (covers the slowest senders). */
        private const val UNSETTLED_FLUSH_MS = 3_000.0

        /** mark/gap ratio that identifies which of the pair is the 1-unit run (3:1 either way). */
        private const val PAIR_RATIO = 2.5

        /** How far above the current estimate a run must sit to read as a slower speed. */
        private const val SLOWER_RUN_RATIO = 1.8

        /** Tolerance when capping the unit estimate against the shortest observed run. */
        private const val RUN_CEILING_RATIO = 1.15
    }
}

/** Snapshot handed to the UI: tone, speed, keying state and a coarse spectrum for the display. */
data class CwDecoderStatus(
    val keyed: Boolean = false,
    val toneHz: Int = 0,
    val wpm: Int = 0,
    val level: Float = 0f,
    val toneActive: Boolean = false,
    val spectrum: FloatArray = FloatArray(0)
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CwDecoderStatus) return false
        return keyed == other.keyed &&
            toneHz == other.toneHz &&
            wpm == other.wpm &&
            level == other.level &&
            toneActive == other.toneActive &&
            spectrum.contentEquals(other.spectrum)
    }

    override fun hashCode(): Int {
        var result = keyed.hashCode()
        result = 31 * result + toneHz
        result = 31 * result + wpm
        result = 31 * result + level.hashCode()
        result = 31 * result + spectrum.contentHashCode()
        return result
    }
}
