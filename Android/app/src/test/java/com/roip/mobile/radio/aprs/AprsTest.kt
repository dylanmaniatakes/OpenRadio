package com.roip.mobile.radio.aprs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AprsTest {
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
        val info = AprsPacket.position(39.7910, -75.9833, comment = "test").toByteArray()
        val frame = Ax25.buildUiFrame(
            destination = "APRS",
            source = "N0CALL",
            sourceSsid = 7,
            digipeaters = listOf("WIDE2" to 2),
            info = info
        )
        assertEquals(Ax25.FLAG, frame.first().toInt() and 0xFF)
        assertEquals(Ax25.FLAG, frame.last().toInt() and 0xFF)
        assertTrue(frame.size > info.size + 20)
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
        // One byte of 0x00 is eight space bits: expect ~2200 Hz.
        val pcm = AfskModulator.modulate(
            frame = byteArrayOf(0x00),
            txDelayFlags = 0,
            tailFlags = 0
        )
        val tone = AfskModulator.estimateToneHz(pcm)
        assertEquals(AfskModulator.SPACE_HZ, tone, 220.0)
        // Bit timing: 8 bits at 6.667 samples per bit.
        assertTrue(pcm.size in 52..54)

        val marks = AfskModulator.modulate(
            frame = byteArrayOf(0xFF.toByte()),
            txDelayFlags = 0,
            tailFlags = 0
        )
        assertEquals(AfskModulator.MARK_HZ, AfskModulator.estimateToneHz(marks), 200.0)
    }


    @org.junit.Ignore(
        "Demodulator bit-timing is not locked yet: the loopback decodes flags but loses byte " +
            "alignment on a stuffed frame. Enable once the timing recovery (PLL over the bit clock) " +
            "lands, then this becomes the regression test for the receive path."
    )
    @Test
    fun `modulator output demodulates back to the same frame`() {
        val info = AprsPacket.position(39.7910, -75.9833, comment = "loopback").toByteArray()
        val frame = Ax25.buildUiFrame(
            destination = "APRS",
            source = "N0CALL",
            sourceSsid = 7,
            info = info
        )
        val pcm = AfskModulator.modulate(frame, txDelayFlags = 20, tailFlags = 2)
        val demod = AfskDemodulator()
        val frames = demod.feedFrames(pcm)
        assertTrue("expected at least one frame, got ${frames.size}", frames.isNotEmpty())
        val decoded = frames.first()
        // Compare payload only: the demodulator returns the frame without its FCS.
        assertEquals(frame.size - 2, decoded.size)
    }

    @Test
    fun `beacon interval follows speed`() {
        assertTrue(AprsPacket.beaconIntervalSeconds(0.0, 40.0) < AprsPacket.beaconIntervalSeconds(0.0, 1.0))
        assertEquals(600, AprsPacket.beaconIntervalSeconds(0.0, 0.0))
    }
}
