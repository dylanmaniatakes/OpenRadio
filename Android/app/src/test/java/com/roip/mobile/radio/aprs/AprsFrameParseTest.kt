package com.roip.mobile.radio.aprs

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Received-frame parsing is what the heard list shows, so it is pinned rather than eyeballed.
 * These feed the deframed AX.25 body (what the demodulator hands over), not the HDLC bit stream.
 */
class AprsFrameParseTest {

    private fun body(
        source: String,
        ssid: Int,
        info: String,
        digipeaters: List<Pair<String, Int>> = emptyList(),
        control: Int = Ax25.CONTROL_UI
    ): ByteArray = Ax25.uiBody(
        destination = "APRS",
        source = source,
        sourceSsid = ssid,
        digipeaters = digipeaters,
        info = info.toByteArray(),
        control = control
    )

    @Test
    fun `a ui position frame becomes one readable line`() {
        val line = AprsPacket.parseFrame(body("N0CALL", 7, AprsPacket.position(39.7910, -75.9833, comment = "test")))
        assertNotNull(line)
        assertTrue(line!!, line.startsWith("N0CALL-7"))
        assertTrue(line, line.contains("3947.46N"))
    }

    @Test
    fun `a via path is shown with the digipeaters`() {
        val line = AprsPacket.parseFrame(
            body("W1AW", 0, ">hello", digipeaters = listOf("WIDE1" to 1, "WIDE2" to 2))
        )
        assertNotNull(line)
        assertTrue(line!!, line.contains("via "))
        assertTrue(line, line.contains("WIDE1-1"))
        assertTrue(line, line.contains("WIDE2-2"))
        assertTrue(line, line.contains("hello"))
    }

    @Test
    fun `a non ui frame is rejected instead of listed`() {
        val frame = body("N0CALL", 1, ">x", control = 0x00)
        assertNull(AprsPacket.parseFrame(frame))
    }

    @Test
    fun `noise and truncated frames are rejected`() {
        assertNull(AprsPacket.parseFrame(ByteArray(0)))
        assertNull(AprsPacket.parseFrame(ByteArray(12) { 0x55 }))
        assertNull(AprsPacket.parseFrame(ByteArray(40) { 0x00 }))
    }
}
