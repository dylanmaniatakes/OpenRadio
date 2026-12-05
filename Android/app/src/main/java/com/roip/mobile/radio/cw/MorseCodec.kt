package com.roip.mobile.radio.cw

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Renders Morse (MCW) audio for the CJ-1 voice path.
 *
 * The radio hardware is FM-only, so CW leaves the antenna as a keyed tone (MCW), not a keyed
 * carrier. Everything here is plain 8 kHz PCM at the same cadence the bridge already streams.
 */
object MorseCodec {
    const val SAMPLE_RATE_HZ = 8_000
    const val DEFAULT_AMPLITUDE = 4_200
    const val DEFAULT_TONE_HZ = 700
    const val DEFAULT_WPM = 20
    const val LEAD_IN_MS = 250.0
    const val TAIL_MS = 200.0

    private val table: Map<Char, String> = mapOf(
        'A' to ".-", 'B' to "-...", 'C' to "-.-.", 'D' to "-..", 'E' to ".", 'F' to "..-.",
        'G' to "--.", 'H' to "....", 'I' to "..", 'J' to ".---", 'K' to "-.-", 'L' to ".-..",
        'M' to "--", 'N' to "-.", 'O' to "---", 'P' to ".--.", 'Q' to "--.-", 'R' to ".-.",
        'S' to "...", 'T' to "-", 'U' to "..-", 'V' to "...-", 'W' to ".--", 'X' to "-..-",
        'Y' to "-.--", 'Z' to "--..",
        '0' to "-----", '1' to ".----", '2' to "..---", '3' to "...--", '4' to "....-",
        '5' to ".....", '6' to "-....", '7' to "--...", '8' to "---..", '9' to "----.",
        '.' to ".-.-.-", ',' to "--..--", '?' to "..--..", '\'' to ".----.", '!' to "-.-.--",
        '/' to "-..-.", '(' to "-.--.", ')' to "-.--.-", '&' to ".-...", ':' to "---...",
        ';' to "-.-.-.", '=' to "-...-", '+' to ".-.-.", '-' to "-....-", '_' to "..--.-",
        '"' to ".-..-.", '$' to "...-..-", '@' to ".--.-."
    )

    /** Prosigns are written as tokens, e.g. "<SK>" or "<AR>", so they cannot collide with text. */
    private val prosigns: Map<String, String> = mapOf(
        "<AR>" to ".-.-.",
        "<AS>" to ".-...",
        "<BT>" to "-...-",
        "<KA>" to "-.-.-",
        "<KN>" to "-.--.",
        "<SK>" to "...-.-",
        "<VE>" to "...-."
    )

    val reverseTable: Map<String, Char> = table.entries.associate { (char, pattern) -> pattern to char }

    fun patternFor(char: Char): String? = table[char.uppercaseChar()]

    /** Characters this codec cannot key, so the UI can flag them instead of dropping silently. */
    fun unsupportedCharacters(text: String): List<Char> {
        val unknown = LinkedHashSet<Char>()
        tokenize(text).forEach { token ->
            if (token is CwToken.Unknown) {
                unknown.add(token.char)
            }
        }
        return unknown.toList()
    }

    /** Element (dot) length in milliseconds for a given speed. 1200 / WPM is the standard. */
    fun unitMillis(wpm: Int): Double = 1_200.0 / wpm.coerceIn(3, 60)

    fun ditMillis(wpm: Int): Int = unitMillis(wpm).roundToInt()

    /**
     * Renders [text] as keyed sine audio.
     *
     * @param settings element speed; [CwSettings.farnsworthWpm] (when lower) only stretches
     *   character and word spacing, which is how Farnsworth practice teaches head copy.
     * @return PCM samples at [SAMPLE_RATE_HZ], 16-bit, mono.
     */
    fun encode(text: String, settings: CwSettings): ShortArray {
        val amplitude = settings.amplitude.coerceIn(500, 12_000)
        val toneHz = settings.toneHz.coerceIn(300, 1_500)
        val totalMs = LEAD_IN_MS + TAIL_MS + estimateMillis(text, settings)
        val samples = ShortArray(msToSamples(totalMs))
        val characters = characterList(text)
        var cursor = msToSamples(LEAD_IN_MS)

        for ((index, character) in characters.withIndex()) {
            val pattern = (character as? CharToken.Character)?.pattern ?: continue
            if (index > 0) {
                cursor += msToSamples(gapBefore(characters, index, settings))
            }
            pattern.forEachIndexed { position, symbol ->
                if (position > 0) {
                    cursor += msToSamples(elementGapMs(settings))
                }
                cursor = renderMark(
                    samples = samples,
                    start = cursor,
                    markMs = markMillis(symbol, settings),
                    toneHz = toneHz,
                    amplitude = amplitude,
                    rampMs = settings.rampMs
                )
            }
        }
        return samples
    }

    /** Keyed duration including lead-in and tail, in milliseconds. */
    fun estimateMillis(text: String, settings: CwSettings): Double {
        val characters = characterList(text)
        var total = 0.0
        for ((index, character) in characters.withIndex()) {
            val pattern = (character as? CharToken.Character)?.pattern ?: continue
            if (index > 0) {
                total += gapBefore(characters, index, settings)
            }
            pattern.forEachIndexed { position, symbol ->
                if (position > 0) {
                    total += elementGapMs(settings)
                }
                total += markMillis(symbol, settings)
            }
        }
        return total
    }

    /** Convenience for the UI: how long a message will hold the carrier. */
    fun estimatedDurationSeconds(text: String, settings: CwSettings): Double =
        (estimateMillis(text, settings) + LEAD_IN_MS + TAIL_MS) / 1_000.0

    fun msToSamples(ms: Double): Int = (ms * SAMPLE_RATE_HZ / 1_000.0).roundToInt()

    private fun elementGapMs(settings: CwSettings): Double =
        unitMillis(settings.wpm.coerceIn(3, 60))

    private fun markMillis(symbol: Char, settings: CwSettings): Double {
        val unit = unitMillis(settings.wpm.coerceIn(3, 60))
        val weight = settings.weight.coerceIn(0.5, 2.0)
        return if (symbol == '-') unit * 3.0 * weight else unit * weight
    }

    private fun gapBefore(characters: List<CharToken>, index: Int, settings: CwSettings): Double {
        val spacingWpm = settings.effectiveSpacingWpm()
        val unit = unitMillis(spacingWpm)
        val previousIsSpace = characters[index - 1] is CharToken.Space
        return if (previousIsSpace) unit * 7.0 else unit * 3.0
    }

    private fun renderMark(
        samples: ShortArray,
        start: Int,
        markMs: Double,
        toneHz: Int,
        amplitude: Int,
        rampMs: Int
    ): Int {
        val length = msToSamples(markMs).coerceAtLeast(1)
        val ramp = msToSamples(rampMs.toDouble()).coerceIn(0, length / 2)
        val step = 2.0 * PI * toneHz / SAMPLE_RATE_HZ
        for (index in 0 until length) {
            val position = start + index
            if (position >= samples.size) {
                return position
            }
            val envelope = when {
                ramp <= 0 -> 1.0
                index < ramp -> raisedCosine(index.toDouble() / ramp)
                index >= length - ramp -> raisedCosine((length - 1 - index).toDouble() / ramp)
                else -> 1.0
            }
            samples[position] = (amplitude * envelope * sin(step * index))
                .roundToInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                .toShort()
        }
        return start + length
    }

    private fun raisedCosine(fraction: Double): Double {
        val clamped = fraction.coerceIn(0.0, 1.0)
        return 0.5 - 0.5 * cos(PI * clamped)
    }

    /** Text rendered as per-character tokens, including spaces, so spacing math stays explicit. */
    private fun characterList(text: String): List<CharToken> {
        val characters = ArrayList<CharToken>()
        val upper = text.uppercase()
        var index = 0
        while (index < upper.length) {
            val char = upper[index]
            if (char.isWhitespace()) {
                if (characters.lastOrNull() !is CharToken.Space) {
                    characters.add(CharToken.Space)
                }
                index++
                continue
            }
            val prosign = prosigns.entries.firstOrNull { upper.startsWith(it.key, index) }
            if (prosign != null) {
                characters.add(CharToken.Character(prosign.value))
                index += prosign.key.length
                continue
            }
            val pattern = table[char]
            if (pattern != null) {
                characters.add(CharToken.Character(pattern))
            } else {
                characters.add(CharToken.Unknown(char))
            }
            index++
        }
        return characters
    }

    private fun tokenize(text: String): List<CwToken> = characterList(text).map { character ->
        when (character) {
            is CharToken.Space -> CwToken.Space
            is CharToken.Character -> CwToken.Symbols(character.pattern)
            is CharToken.Unknown -> CwToken.Unknown(character.char)
        }
    }

    private sealed interface CharToken {
        data object Space : CharToken
        data class Character(val pattern: String) : CharToken
        data class Unknown(val char: Char) : CharToken
    }

    private sealed interface CwToken {
        data object Space : CwToken
        data class Symbols(val pattern: String) : CwToken
        data class Unknown(val char: Char) : CwToken
    }

    /** Clamps a user-entered amplitude into the range the CJ-1 modulator handles cleanly. */
    fun clampAmplitude(amplitude: Int): Int = min(amplitude, 9_000)
}
