package com.roip.mobile.radio.cw

import org.junit.Test

class CwDebugTraceTest {

    @Test
    fun `trace paris at 22 wpm`() {
        trace("PARIS", CwSettings(wpm = 22, toneHz = 700))
    }

    @Test
    fun `trace call at 20 wpm`() {
        trace("N0CALL", CwSettings(wpm = 20, toneHz = 700))
    }

    @Test
    fun `trace paris at 13 wpm`() {
        trace("TEST 123", CwSettings(wpm = 13, toneHz = 700))
    }

    @Test
    fun `trace slow sender`() {
        trace("PARIS", CwSettings(wpm = 5, toneHz = 700))
        trace("E E", CwSettings(wpm = 5, toneHz = 700))
        trace("TEST 123", CwSettings(wpm = 5, toneHz = 700))
    }

    private fun trace(text: String, settings: CwSettings) {
        val out = StringBuilder()
        val runs = StringBuilder()
        val decoder = CwDecoder(
            onText = { out.append(it) },
            onRun = { duration, isMark ->
                runs.append(if (isMark) "M" else "S").append("%.0f".format(duration)).append(" ")
            }
        )
        val pcm = MorseCodec.encode(text, settings)
        val firstKeyed = pcm.indexOfFirst { it.toInt() != 0 }
        val lastKeyed = pcm.indexOfLast { it.toInt() != 0 }
        decoder.feed(pcm)
        decoder.feed(ShortArray(MorseCodec.SAMPLE_RATE_HZ * 2))
        println("TRACE $text @${settings.wpm}wpm -> [$out]")
        println("PLAN  estimate=%.0fms rendered=%.0fms lead=%d tail=%d".format(
            MorseCodec.estimateMillis(text, settings),
            (lastKeyed - firstKeyed) * 1000.0 / MorseCodec.SAMPLE_RATE_HZ,
            firstKeyed,
            lastKeyed
        ))
        println("RUNS  $runs")
        println("STATUS ${decoder.statusSnapshot().wpm} wpm")
    }
}
