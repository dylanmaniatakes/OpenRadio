package com.roip.mobile.radio.aprs

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt
import kotlin.random.Random

class AprsTest {
    private fun positionInfo(comment: String): ByteArray =
        AprsPacket.position(39.7910, -75.9833, comment = comment).toByteArray()

    private fun beacon(comment: String = "loopback", digipeaters: List<Pair<String, Int>> = emptyList()) =
        Ax25.buildUiFrame(
            destination = "APRS",
            source = "N0CALL",
            sourceSsid = 7,
            digipeaters = digipeaters,
            info = positionInfo(comment)
        )

    private fun bodyOf(comment: String = "loopback", digipeaters: List<Pair<String, Int>> = emptyList()) =
        Ax25.uiBody(
            destination = "APRS",
            source = "N0CALL",
            sourceSsid = 7,
            digipeaters = digipeaters,
            info = positionInfo(comment)
        )

    /** Adds uniform noise at [fraction] of full scale, from a fixed seed so failures reproduce. */
    private fun withNoise(pcm: ShortArray, fraction: Double, seed: Int = 0x5EED): ShortArray {
        val random = Random(seed)
        val peak = 32_768.0 * fraction
        return ShortArray(pcm.size) { index ->
            val noisy = pcm[index] + (random.nextDouble(-peak, peak)).roundToInt()
            noisy.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }

    @Test
    fun `crc16 matches the x25 check value`() {
        // "123456789" is the standard check string: X.25 FCS comes out 0x906E.
        assertEquals(0x906E, Ax25.crc16("123456789".toByteArray()))
    }

    @Test
    fun `address encoding round trips`() {
        val encoded = Ax25.encodeAddress("N0CALL", 7, last = false)
        val (call, ssid) = Ax25.decodeAddress(encoded)
        assertEquals("N0CALL", call)
        assertEquals(7, ssid)
    }

    @Test
    fun `frame starts and ends with a flag and carries the fcs`() {
        val info = positionInfo("test")
        val frame = beacon("test")
        assertEquals(Ax25.FLAG, frame.first().toInt() and 0xFF)
        assertEquals(Ax25.FLAG, frame.last().toInt() and 0xFF)
        assertTrue(frame.size > info.size + 20)
    }

    @Test
    fun `bit stuffing keeps runs of ones below six`() {
        // Every byte between the flags must contain at most five consecutive one bits.
        val frame = Ax25.buildUiFrame(
            destination = "APRS",
            source = "N0CALL",
            sourceSsid = 7,
            info = byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0x7F, 0xFF.toByte())
        )
        var run = 0
        for (index in 1 until frame.size - 1) {
            for (bit in 0 until 8) {
                run = if ((frame[index].toInt() ushr bit) and 1 == 1) run + 1 else 0
                assertTrue("run of $run ones inside the stuffed frame", run <= 5)
            }
        }
    }

    @Test
    fun `position formats to the aprs 8 character form`() {
        assertEquals("3947.46N", AprsPacket.formatCoordinate(39.7910, true, true))
        assertEquals("07559.00W", AprsPacket.formatCoordinate(75.9833, false, false))
        val info = AprsPacket.position(39.7910, -75.9833, comment = "hi")
        assertTrue(info.startsWith("!3947.46N/07559.00W"))
        val parsed = AprsPacket.parsePosition(info)!!
        assertEquals(39.7910, parsed.first, 0.002)
        assertEquals(-75.9833, parsed.second, 0.002)
    }

    @Test
    fun `modulator produces mark and space tones at the right rate`() {
        // NRZI: a run of one bits holds the tone. The level starts at mark, so an all-ones byte is
        // a mark tone; a leading zero bit flips the level and the ones after it are a space tone.
        val marks = AfskModulator.modulate(
            frame = byteArrayOf(0xFF.toByte()),
            txDelayFlags = 0,
            tailFlags = 0
        )
        assertEquals(AfskModulator.MARK_HZ, AfskModulator.estimateToneHz(marks), 200.0)

        val spaces = AfskModulator.modulate(
            frame = byteArrayOf(0xFE.toByte()),
            txDelayFlags = 0,
            tailFlags = 0
        )
        assertEquals(AfskModulator.SPACE_HZ, AfskModulator.estimateToneHz(spaces), 220.0)
        // Bit timing: 8 bits at 6.667 samples per bit.
        assertTrue(spaces.size in 52..54)

        // And the tone really changes under a zero bit: 0x00 toggles the level every bit, so the
        // signal crosses zero far more often than a constant tone would.
        val toggling = AfskModulator.modulate(
            frame = byteArrayOf(0x00),
            txDelayFlags = 0,
            tailFlags = 0
        )
        assertTrue(toggling.size == marks.size)
        assertTrue(AfskModulator.estimateToneHz(toggling) > AfskModulator.MARK_HZ)
    }

    @Test
    fun `modulator output demodulates back to the same frame`() {
        val frame = beacon("loopback")
        val pcm = AfskModulator.modulate(frame, txDelayFlags = 20, tailFlags = 2)
        val frames = AfskDemodulator().feedFrames(pcm)
        assertTrue("expected one frame, got ${frames.size}", frames.size == 1)
        val decoded = frames.first()
        // The demodulator returns the frame with the FCS stripped: body bytes, byte for byte.
        assertArrayEquals(bodyOf("loopback"), decoded)
    }

    @Test
    fun `two frames back to back separated only by flags both decode`() {
        val first = beacon("first")
        val second = beacon("second", digipeaters = listOf("WIDE2" to 2))
        val pcm = AfskModulator.modulateFrames(
            frames = listOf(first, second),
            txDelayFlags = 20,
            tailFlags = 2
        )
        val frames = AfskDemodulator().feedFrames(pcm)
        assertEquals("expected two frames, got ${frames.size}", 2, frames.size)
        assertArrayEquals(bodyOf("first"), frames[0])
        assertArrayEquals(bodyOf("second", digipeaters = listOf("WIDE2" to 2)), frames[1])
    }

    @Test
    fun `frame with a long run of ones survives destuffing`() {
        // 0xFF is eight one bits: two of them, plus 0x7F, force the sender to stuff in several
        // places, so a receiver that gets destuffing wrong cannot land on this payload.
        val info = positionInfo("stuff") + byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0x7F)
        val frame = Ax25.buildUiFrame(
            destination = "APRS",
            source = "N0CALL",
            sourceSsid = 7,
            info = info
        )
        val expected = Ax25.uiBody(
            destination = "APRS",
            source = "N0CALL",
            sourceSsid = 7,
            info = info
        )
        val pcm = AfskModulator.modulate(frame, txDelayFlags = 20, tailFlags = 2)
        val frames = AfskDemodulator().feedFrames(pcm)
        assertTrue("expected one frame, got ${frames.size}", frames.size == 1)
        assertArrayEquals(expected, frames.first())
    }

    @Test
    fun `decodes under ten percent noise`() {
        val frame = beacon("noisy")
        val clean = AfskModulator.modulate(frame, txDelayFlags = 20, tailFlags = 2)
        val noisy = withNoise(clean, fraction = 0.10)
        val frames = AfskDemodulator().feedFrames(noisy)
        assertTrue("expected at least one frame through noise, got ${frames.size}", frames.isNotEmpty())
        assertArrayEquals(bodyOf("noisy"), frames.first())
    }

    @Test
    fun `survives a sender clock offset`() {
        // A sender 2 percent off our 1200 baud must not walk out of the bit: this is the drift a
        // free-running samplesPerBit counter could not survive, and the reason the loop exists.
        val frame = beacon("drift")
        val pcm = AfskModulator.modulateFrames(
            frames = listOf(frame),
            txDelayFlags = 20,
            tailFlags = 2,
            baud = 1176
        )
        val frames = AfskDemodulator().feedFrames(pcm)
        assertTrue("expected a frame from a slow sender, got ${frames.size}", frames.isNotEmpty())
        assertArrayEquals(bodyOf("drift"), frames.first())
    }

    @Test
    fun `decodes across chunked audio like the live audio sink`() {
        // The radio feeds the demodulator in buffers, not one array; state must survive the seams.
        val frame = beacon("chunked")
        val pcm = AfskModulator.modulate(frame, txDelayFlags = 20, tailFlags = 2)
        val demod = AfskDemodulator()
        val frames = ArrayList<ByteArray>()
        var offset = 0
        while (offset < pcm.size) {
            val end = (offset + 300).coerceAtMost(pcm.size)
            frames.addAll(demod.feedFrames(pcm.copyOfRange(offset, end)))
            offset = end
        }
        assertEquals("expected one frame across chunks, got ${frames.size}", 1, frames.size)
        assertArrayEquals(bodyOf("chunked"), frames.first())
    }

    @Test
    fun `silence produces no frames and does not throw`() {
        val silence = ShortArray(4_000)
        assertTrue(AfskDemodulator().feedFrames(silence).isEmpty())
    }

    @Test
    fun `beacon interval follows speed`() {
        assertTrue(AprsPacket.beaconIntervalSeconds(0.0, 40.0) < AprsPacket.beaconIntervalSeconds(0.0, 1.0))
        assertEquals(600, AprsPacket.beaconIntervalSeconds(0.0, 0.0))
    }
}
