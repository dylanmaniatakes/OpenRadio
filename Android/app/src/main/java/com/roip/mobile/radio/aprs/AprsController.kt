package com.roip.mobile.radio.aprs

import android.content.Context
import android.util.Log
import com.roip.mobile.radio.comjot.ComjotRadioController
import com.roip.mobile.radio.comjot.ComjotWriteResult
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/**
 * Keys APRS packets out of the CJ-1 on the analog channel.
 *
 * Same shape as the CW keyer: build audio, raise PTT through the hotspot transmit path, feed the
 * bridge at its 10 ms cadence, then unkey with a tail so the receiver sees the closing flags.
 */
class AprsController(private val radioController: ComjotRadioController) {
    @Volatile
    private var cancelRequested = false

    fun cancel() {
        cancelRequested = true
    }

    /**
     * Transmit one APRS frame.
     *
     * @param info the APRS information field, e.g. `!3947.46N/07559.00W>OpenRadio`.
     */
    suspend fun transmit(
        context: Context,
        baudRate: Int,
        sourceCallsign: String,
        sourceSsid: Int,
        info: String,
        destination: String = "APRS",
        via: List<Pair<String, Int>> = listOf("WIDE1" to 1, "WIDE2" to 1),
        onProgress: (Float) -> Unit = {}
    ): AprsTransmitResult {
        val callsign = sourceCallsign.trim().uppercase()
        if (callsign.length !in 1..6) {
            return AprsTransmitResult.Failed("Callsign must be 1-6 characters")
        }
        val frame = Ax25.buildUiFrame(
            destination = destination,
            source = callsign,
            sourceSsid = sourceSsid.coerceIn(0, 15),
            digipeaters = via,
            info = info.toByteArray()
        )
        val pcm = AfskModulator.modulate(frame)
        if (pcm.isEmpty()) {
            return AprsTransmitResult.Failed("Nothing to send")
        }
        cancelRequested = false

        val ptt = try {
            radioController.startHotspotTransmitAudio(context, baudRate)
        } catch (error: Exception) {
            return AprsTransmitResult.Failed(error.message ?: "PTT and voice path unavailable")
        }
        if (ptt !is ComjotWriteResult.Sent) {
            return AprsTransmitResult.Failed("PTT failed: ${ptt.describe()}")
        }

        var cancelled = false
        try {
            val frameSamples = FRAME_BYTES / 2
            val totalFrames = (pcm.size + frameSamples - 1) / frameSamples
            val startNanos = System.nanoTime() - PREFILL_FRAMES * FRAME_NANOS

            for (index in 0 until totalFrames) {
                if (cancelRequested || !currentCoroutineContext().isActive) {
                    cancelled = true
                    break
                }
                awaitCadence(startNanos + index * FRAME_NANOS)
                val offset = index * frameSamples
                val end = (offset + frameSamples).coerceAtMost(pcm.size)
                radioController.enqueueHotspotTransmitPcm(pcm.copyOfRange(offset, end))
                if (index % 20 == 0 || index == totalFrames - 1) {
                    onProgress((index + 1).toFloat() / totalFrames)
                }
            }
            if (!cancelled) {
                awaitCadence(startNanos + totalFrames * FRAME_NANOS + TAIL_HOLD_NANOS)
            }
        } catch (error: Exception) {
            Log.w(TAG, "APRS transmit failed", error)
            runCatching { radioController.stopHotspotTransmitAudio(context, baudRate) }
            return AprsTransmitResult.Failed(error.message ?: "APRS transmit failed")
        }

        val release = try {
            radioController.stopHotspotTransmitAudio(context, baudRate)
        } catch (error: Exception) {
            ComjotWriteResult.Failed("", error.message ?: "PTT release failed")
        }
        if (release !is ComjotWriteResult.Sent && !cancelled) {
            return AprsTransmitResult.Failed("PTT release failed: ${release.describe()}")
        }
        return if (cancelled) AprsTransmitResult.Cancelled else AprsTransmitResult.Completed
    }

    private suspend fun awaitCadence(deadlineNanos: Long) {
        while (true) {
            val remaining = deadlineNanos - System.nanoTime()
            if (remaining <= 0L) {
                return
            }
            if (remaining > SPIN_WINDOW_NANOS) {
                delay(remaining / 1_000_000L - 1L)
            } else {
                while (deadlineNanos - System.nanoTime() > 0L) {
                    Thread.yield()
                }
                return
            }
        }
    }

    private fun ComjotWriteResult.describe(): String = when (this) {
        is ComjotWriteResult.Sent -> "sent ${bytesWritten}B via $deviceName"
        is ComjotWriteResult.PermissionRequired -> "USB permission required for $deviceName"
        is ComjotWriteResult.NoDevice -> message
        is ComjotWriteResult.Failed -> message
    }

    private companion object {
        const val TAG = "AprsController"
        const val FRAME_BYTES = 160
        const val FRAME_NANOS = 10_000_000L
        const val PREFILL_FRAMES = 4
        const val TAIL_HOLD_NANOS = 120_000_000L
        const val SPIN_WINDOW_NANOS = 3_000_000L
    }
}

sealed class AprsTransmitResult {
    object Completed : AprsTransmitResult()
    object Cancelled : AprsTransmitResult()
    data class Failed(val message: String) : AprsTransmitResult()
}
