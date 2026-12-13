package com.roip.mobile.radio.aprs

/**
 * AX.25 UI frames and their X.25 FCS.
 *
 * This is the framing APRS uses on the air: flags, bit-stuffed payload, 16-bit FCS, and 7-bit
 * shifted-ASCII addresses. Kept free of android.* so it can be proved on the JVM.
 *
 * [buildUiFrame] returns the bytes of the *HDLC bit stream*: a leading flag byte, the bit-stuffed
 * body packed LSB-first, zero padding to the next byte boundary, and a closing flag byte. That is
 * exactly the order a TNC hands to its NRZI encoder, so [AfskModulator] can take it as-is.
 */
object Ax25 {
    const val FLAG = 0x7E
    const val PID_NO_LAYER3 = 0xF0
    const val CONTROL_UI = 0x03

    /** X.25 / CRC-16-CCITT (reflected), as used for the AX.25 frame check sequence. */
    fun crc16(data: ByteArray): Int {
        var crc = 0xFFFF
        for (byte in data) {
            crc = crc xor (byte.toInt() and 0xFF)
            repeat(8) {
                crc = if (crc and 1 != 0) {
                    (crc ushr 1) xor 0x8408
                } else {
                    crc ushr 1
                }
            }
        }
        return crc.inv() and 0xFFFF
    }

    /** Callsign + SSID as the 7-byte address field (characters shifted left by one). */
    fun encodeAddress(callsign: String, ssid: Int = 0, last: Boolean = false): ByteArray {
        val out = ByteArray(7)
        val upper = callsign.uppercase().padEnd(6, ' ').take(6)
        for (index in 0 until 6) {
            out[index] = (upper[index].code shl 1).toByte()
        }
        var ssidByte = 0x60 or ((ssid and 0x0F) shl 1)
        if (last) {
            ssidByte = ssidByte or 0x01
        }
        out[6] = ssidByte.toByte()
        return out
    }

    fun decodeAddress(bytes: ByteArray, offset: Int = 0): Pair<String, Int> {
        val sb = StringBuilder()
        for (index in 0 until 6) {
            sb.append(((bytes[offset + index].toInt() and 0xFF) ushr 1).toChar())
        }
        val ssid = (bytes[offset + 6].toInt() and 0xFE) ushr 1 and 0x0F
        return sb.toString().trim() to ssid
    }

    /**
     * The frame body: addresses, control, PID and info — everything the FCS covers, before
     * bit stuffing. A receiver that has destuffed correctly gets these bytes back unchanged.
     */
    fun uiBody(
        destination: String,
        destinationSsid: Int = 0,
        source: String,
        sourceSsid: Int = 0,
        digipeaters: List<Pair<String, Int>> = emptyList(),
        info: ByteArray,
        control: Int = CONTROL_UI,
        pid: Int = PID_NO_LAYER3
    ): ByteArray {
        val body = java.io.ByteArrayOutputStream()
        // Only the LAST address in the field carries the extension bit. Marking the destination as
        // last (which this used to do for the no-digipeater case) makes a receiver stop after one
        // address, so every direct frame failed to parse.
        body.write(encodeAddress(destination, destinationSsid, last = false))
        body.write(
            encodeAddress(
                source,
                sourceSsid,
                last = digipeaters.isEmpty()
            )
        )
        digipeaters.forEachIndexed { index, (call, ssid) ->
            body.write(encodeAddress(call, ssid, last = index == digipeaters.lastIndex))
        }
        body.write(control)
        body.write(pid)
        body.write(info)
        return body.toByteArray()
    }

    /**
     * Builds a complete UI frame including the opening and closing flags.
     *
     * @param digipeaters optional via path, applied in order.
     */
    fun buildUiFrame(
        destination: String,
        destinationSsid: Int = 0,
        source: String,
        sourceSsid: Int = 0,
        digipeaters: List<Pair<String, Int>> = emptyList(),
        info: ByteArray,
        control: Int = CONTROL_UI,
        pid: Int = PID_NO_LAYER3
    ): ByteArray {
        val body = uiBody(
            destination = destination,
            destinationSsid = destinationSsid,
            source = source,
            sourceSsid = sourceSsid,
            digipeaters = digipeaters,
            info = info,
            control = control,
            pid = pid
        )
        val fcs = crc16(body)
        val data = body + byteArrayOf((fcs and 0xFF).toByte(), ((fcs ushr 8) and 0xFF).toByte())
        return hdlcStream(data)
    }

    /**
     * Flag + bit-stuffed [data] + zero padding to a byte boundary + flag, packed LSB-first.
     *
     * Padding with zeros (never with a partial flag) is what keeps the receiver's destuffed byte
     * count equal to the real body length: after destuffing, the stream between the flags is
     * exactly `data.size * 8` bits plus at most seven trailing zero bits, which the receiver drops
     * as an incomplete byte.
     */
    private fun hdlcStream(data: ByteArray): ByteArray {
        val bits = ArrayList<Int>(data.size * 9 + 32)
        fun addBitsRaw(value: Int) {
            for (bit in 0 until 8) {
                bits.add((value ushr bit) and 1)
            }
        }
        addBitsRaw(FLAG)
        var ones = 0
        for (byte in data) {
            for (bit in 0 until 8) {
                val value = (byte.toInt() ushr bit) and 1
                bits.add(value)
                if (value == 1) {
                    ones++
                    if (ones == 5) {
                        bits.add(0)
                        ones = 0
                    }
                } else {
                    ones = 0
                }
            }
        }
        while (bits.size % 8 != 0) {
            bits.add(0)
        }
        addBitsRaw(FLAG)

        val packed = ByteArray(bits.size / 8)
        bits.forEachIndexed { index, bit ->
            if (bit == 1) {
                packed[index / 8] = (packed[index / 8].toInt() or (1 shl (index % 8))).toByte()
            }
        }
        return packed
    }
}
