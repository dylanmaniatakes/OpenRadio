package com.roip.mobile.radio.cw

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * End-to-end proof for the CW feature: render audio with the encoder, run it through the decoder,
 * and require the text back. This is what makes the feature verifiable without a CJ-1 on the bench.
 */
class MorseCodecTest {

    @Test
    fun `pattern table round trips through the reverse map`() {
        assertEquals(".-", MorseCodec.patternFor('A'))
        assertEquals("----.", MorseCodec.patternFor('9'))
        assertEquals(".-.-.-", MorseCodec.patternFor('.'))
        assertEquals('A', MorseCodec.reverseTable[".-"])
        assertEquals('S', MorseCodec.reverseTable["..."])
        assertEquals('?', "..--..".let { MorseCodec.reverseTable[it] })
    }

    @Test
    fun `encode produces audio at the expected length`() {
        val settings = CwSettings(wpm = 20, toneHz = 700)
        val text = "PARIS"
        val pcm = MorseCodec.encode(text, settings)
        val expectedSeconds = MorseCodec.estimatedDurationSeconds(text, settings)
        assertEquals(expectedSeconds * MorseCodec.SAMPLE_RATE_HZ, pcm.size.toDouble(), 40.0)
        assertTrue("expected keyed audio", pcm.any { it.toInt() != 0 })
    }

    @Test
    fun `paris is 60 units by definition of wpm`() {
        // PARIS in standard timing is exactly 50 units of keying; at 20 WPM one unit is 60 ms.
        val settings = CwSettings(wpm = 20, amplitude = 4_000)
        val keyedMillis = MorseCodec.estimateMillis("PARIS", settings)
        // PARIS is the canonical 50-unit word; the encoder does not add the trailing word gap, so
        // what it keys is 43 units = 2580 ms at 20 WPM.
        assertEquals(2_580.0, keyedMillis, 60.0)
    }

    @Test
    fun `round trip decodes clean messages at several speeds`() {
        val messages = listOf("CQ DE N0CALL K", "SOS", "TEST 123", "QSL? 73")
        val speeds = listOf(5, 13, 20, 25, 35)
        for (wpm in speeds) {
            for (message in messages) {
                val decoded = roundTrip(message, CwSettings(wpm = wpm, toneHz = 700))
                assertEquals("wpm=$wpm message=$message", message, decoded)
            }
        }
    }

    @Test
    fun `round trip decodes other sidetones`() {
        listOf(450, 600, 800, 950).forEach { tone ->
            val decoded = roundTrip("QTH IS FN20", CwSettings(wpm = 18, toneHz = tone))
            assertEquals("tone=$tone", "QTH IS FN20", decoded)
        }
    }

    @Test
    fun `round trip survives noise`() {
        val settings = CwSettings(wpm = 18, toneHz = 700)
        val pcm = MorseCodec.encode("CQ CQ DE N0CALL", settings)
        val noisy = addNoise(pcm, noiseAmplitude = 700, seed = 7)
        val decoded = decodePcm(noisy).trim()
        assertEquals("CQ CQ DE N0CALL", decoded)
    }

    @Test
    fun `decoder reports a sane wpm`() {
        val settings = CwSettings(wpm = 22, toneHz = 700)
        val decoder = CwDecoder()
        decoder.feed(MorseCodec.encode("PARIS PARIS PARIS", settings))
        decoder.feed(ShortArray(12_000))
        val wpm = decoder.statusSnapshot().wpm
        assertEquals(22.0, wpm.toDouble(), 6.0)
    }

    @Test
    fun `prosigns are keyed from tokens`() {
        val pcm = MorseCodec.encode("N0CALL <SK>", CwSettings(wpm = 20))
        assertTrue(pcm.any { it.toInt() != 0 })
        assertEquals(emptyList<Char>(), MorseCodec.unsupportedCharacters("N0CALL <SK>"))
        assertEquals(listOf('#'), MorseCodec.unsupportedCharacters("TEST #"))
    }

    @Test
    fun `farnsworth stretches spacing without changing elements`() {
        val fast = MorseCodec.estimateMillis("AB AB", CwSettings(wpm = 20, farnsworthWpm = null))
        val farnsworth = MorseCodec.estimateMillis("AB AB", CwSettings(wpm = 20, farnsworthWpm = 12))
        assertTrue("farnsworth should be slower", farnsworth > fast)
    }

    private fun roundTrip(message: String, settings: CwSettings): String =
        decodePcm(MorseCodec.encode(message, settings)).trim()

    private fun decodePcm(pcm: ShortArray): String {
        val text = StringBuilder()
        val decoder = CwDecoder(onText = { character -> text.append(character) })
        var offset = 0
        while (offset < pcm.size) {
            val end = min(offset + 160, pcm.size)
            decoder.feed(pcm.copyOfRange(offset, end))
            offset = end
        }
        // Trailing silence so the last character is flushed by a character gap.
        decoder.feed(ShortArray(MorseCodec.SAMPLE_RATE_HZ * 5 / 2))
        return text.toString()
    }

    private fun addNoise(pcm: ShortArray, noiseAmplitude: Int, seed: Int): ShortArray {
        val random = Random(seed)
        return ShortArray(pcm.size) { index ->
            val noise = (random.nextDouble(-1.0, 1.0) * noiseAmplitude).toInt()
            (pcm[index] + noise).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }

    @Test
    fun `sine helper sanity`() {
        // Guards the encoder's phase math from silently producing a DC ramp instead of a tone.
        val settings = CwSettings(wpm = 10, toneHz = 1_000)
        val pcm = MorseCodec.encode("E E E", settings)
        val keyed = pcm.filter { it.toInt() != 0 }
        val peak = keyed.maxOfOrNull { kotlin.math.abs(it.toInt()) } ?: 0
        assertTrue("peak amplitude should be near the configured level", peak >= settings.amplitude / 2)
        val mean = keyed.sumOf { it.toDouble() } / max(keyed.size, 1)
        assertTrue("tone should be centered on zero, mean=$mean", kotlin.math.abs(mean) < 200.0)
    }
}
