package com.roip.mobile.radio.roip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The master's rejection reason is the only thing that tells an operator what to fix, so it is
 * pinned here: these strings go straight onto the ROIP face.
 */
class DmrNakReasonTest {

    private fun nak(vararg reason: Int): ByteArray {
        val head = "MSTNAK".toByteArray(Charsets.US_ASCII)
        return head + ByteArray(reason.size) { reason[it].toByte() }
    }

    @Test
    fun `invalid login names the hotspot id`() {
        val text = decodeNakReason(nak(0x01))
        assertTrue(text, text.contains("invalid login"))
        assertTrue(text, text.contains("hotspot ID"))
    }

    @Test
    fun `invalid password points at selfcare hotspot security not the website login`() {
        val text = decodeNakReason(nak(0x02))
        assertTrue(text, text.contains("invalid password"))
        assertTrue(text, text.contains("Hotspot Security"))
        assertTrue(text, text.contains("not your website login"))
    }

    @Test
    fun `invalid repeater id explains the essid requirement`() {
        val text = decodeNakReason(nak(0x04))
        assertTrue(text, text.contains("invalid repeater ID"))
        assertTrue(text, text.contains("ESSID"))
    }

    @Test
    fun `invalid callsign and talkgroup are distinct`() {
        assertTrue(decodeNakReason(nak(0x05)).contains("invalid callsign"))
        assertTrue(decodeNakReason(nak(0x06)).contains("invalid talkgroup"))
    }

    @Test
    fun `unknown reason keeps the code and names the usual cause`() {
        val text = decodeNakReason(nak(0x5C))
        assertTrue(text, text.contains("0x5C"))
        assertTrue(text, text.contains("already logged in"))
    }

    @Test
    fun `missing reason byte is reported rather than throwing`() {
        val text = decodeNakReason("MSTNAK".toByteArray(Charsets.US_ASCII))
        assertEquals("reason missing from the response", text)
    }
}
