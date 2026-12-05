package com.roip.mobile.radio.cw

import android.content.Context
import android.util.Log
import com.roip.mobile.radio.comjot.ComjotRadioController
import com.roip.mobile.radio.comjot.ComjotWriteResult
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.currentCoroutineContext

/**
 * Keys synthesized Morse audio out of the CJ-1.
 *
 * It reuses the hotspot transmit path the app already ships for DMR/AllStar RF bridging: PTT is
 * raised with cmd 0x26 and external PCM is queued straight to the voice serial. The only job here is
 * feeding that queue at the bridge's 10 ms frame cadence — the bridge drops the oldest frame on
 * overflow, so under-feeding (silence gaps) and over-feeding (chopped elements) both need avoiding.
 */
class CwController(private val radioController: ComjotRadioController) {
    @Volatile
    private var cancelRequested = false

    fun cancel() {
        cancelRequested = true
    }

    /**
     * Key [text] on the current analog channel. Caller is responsible for the profile being an FM
     * profile already programmed to the wanted frequency — the RF section only plays audio here.
     */
    suspend fun transmit(
        context: Context,
        baudRate: Int,
        text: String,
        settings: CwSettings,
        onProgress: (Float) -> Unit = {}
    ): CwTransmitResult {
        val pcm = MorseCodec.encode(text, settings)
        if (pcm.isEmpty()) {
            return CwTransmitResult.Failed("Nothing to send")
        }
        cancelRequested = false

        val ptt = try {
            radioController.startHotspotTransmitAudio(context, baudRate)
        } catch (error: Exception) {
            // Opening the voice serial / raising PTT can fail outright (no CJ-1 audio path, port busy).
            return CwTransmitResult.Failed(error.message ?: "PTT and voice path unavailable")
        }
        if (ptt !is ComjotWriteResult.Sent) {
            return CwTransmitResult.Failed("PTT failed: ${ptt.message()}")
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
                if (index % 25 == 0 || index == totalFrames - 1) {
                    onProgress((index + 1).toFloat() / totalFrames)
                }
            }

            // Let the last element clear the modulator before unkeying.
            if (!cancelled) {
                awaitCadence(startNanos + totalFrames * FRAME_NANOS + TAIL_HOLD_NANOS)
            }
        } catch (error: Exception) {
            Log.w(TAG, "CW transmit failed", error)
            runCatching { radioController.stopHotspotTransmitAudio(context, baudRate) }
            return CwTransmitResult.Failed(error.message ?: "CW transmit failed")
        }

        val release = try {
            radioController.stopHotspotTransmitAudio(context, baudRate)
        } catch (error: Exception) {
            Log.w(TAG, "CW PTT release failed", error)
            ComjotWriteResult.Failed("", error.message ?: "PTT release failed")
        }
        if (release !is ComjotWriteResult.Sent && !cancelled) {
            return CwTransmitResult.Failed("PTT release failed: ${release.message()}")
        }
        return if (cancelled) CwTransmitResult.Cancelled else CwTransmitResult.Completed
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
                // Last couple of milliseconds: sleep() granularity is too coarse for 10 ms frames.
                while (deadlineNanos - System.nanoTime() > 0L) {
                    Thread.yield()
                }
                return
            }
        }
    }

    private fun ComjotWriteResult.message(): String = when (this) {
        is ComjotWriteResult.Sent -> "sent ${bytesWritten}B via ${deviceName}"
        is ComjotWriteResult.PermissionRequired -> "USB permission required for $deviceName"
        is ComjotWriteResult.NoDevice -> message
        is ComjotWriteResult.Failed -> message
    }

    private companion object {
        const val TAG = "CwController"
        const val FRAME_BYTES = 160
        const val FRAME_NANOS = 10_000_000L
        const val PREFILL_FRAMES = 4
        const val TAIL_HOLD_NANOS = 60_000_000L
        const val SPIN_WINDOW_NANOS = 3_000_000L
    }
}
