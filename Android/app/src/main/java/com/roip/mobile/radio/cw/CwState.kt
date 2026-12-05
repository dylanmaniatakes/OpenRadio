package com.roip.mobile.radio.cw

/** How a message is keyed: speed, sidetone and element shaping. */
data class CwSettings(
    val wpm: Int = MorseCodec.DEFAULT_WPM,
    val toneHz: Int = MorseCodec.DEFAULT_TONE_HZ,
    val amplitude: Int = MorseCodec.DEFAULT_AMPLITUDE,
    val weight: Double = 1.0,
    val rampMs: Int = 5,
    val farnsworthWpm: Int? = null
) {
    /**
     * Farnsworth only stretches character and word gaps; element speed stays at [wpm]. When the
     * value is absent or not actually slower, spacing follows the element speed.
     */
    fun effectiveSpacingWpm(): Int {
        val farnsworth = farnsworthWpm ?: return wpm.coerceIn(3, 60)
        return if (farnsworth in 3 until wpm) farnsworth else wpm.coerceIn(3, 60)
    }
}

/** State for the CW page: compose side of the encoder plus the live decoder readout. */
data class CwUiState(
    val message: String = "CQ CQ CQ DE N0CALL N0CALL K",
    val wpm: Int = MorseCodec.DEFAULT_WPM,
    val toneHz: Int = MorseCodec.DEFAULT_TONE_HZ,
    val farnsworth: Boolean = false,
    val sending: Boolean = false,
    val sendProgress: Float = 0f,
    val decoding: Boolean = false,
    val decodedText: String = "",
    val decodeWpm: Int = 0,
    val decodeToneHz: Int = 0,
    val decodeLevel: Float = 0f,
    val decodeKeyed: Boolean = false,
    val spectrum: List<Float> = emptyList(),
    val statusMessage: String? = null,
    val errorMessage: String? = null
) {
    fun settings(): CwSettings = CwSettings(
        wpm = wpm,
        toneHz = toneHz,
        farnsworthWpm = if (farnsworth) (wpm * 6 / 10).coerceAtLeast(3) else null
    )

    /** How long the next send will hold the carrier. */
    fun estimatedSeconds(): Double = MorseCodec.estimatedDurationSeconds(message, settings())

    fun unsupportedCharacters(): List<Char> = MorseCodec.unsupportedCharacters(message)
}

/** Result of keying one message. */
sealed interface CwTransmitResult {
    data object Completed : CwTransmitResult
    data object Cancelled : CwTransmitResult
    data class Failed(val message: String) : CwTransmitResult
}
