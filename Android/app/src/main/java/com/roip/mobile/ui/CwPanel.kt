package com.roip.mobile.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.roip.mobile.radio.cw.CwUiState

/**
 * CW / Morse page: compose and key MCW, and watch the decoder run on the RF audio path.
 *
 * Styling mirrors the radio OS panels (glass surface, primary-tinted border) without reusing the
 * private composables from RoipApp.
 */
@Composable
fun CwPanel(
    state: CwUiState,
    onMessageChange: (String) -> Unit,
    onWpmChange: (Int) -> Unit,
    onToneChange: (Int) -> Unit,
    onFarnsworthChange: (Boolean) -> Unit,
    onSend: () -> Unit,
    onStopSend: () -> Unit,
    onStartDecode: () -> Unit,
    onStopDecode: () -> Unit,
    onClearDecoded: () -> Unit,
    onSelfTest: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        CwCard(title = "KEYER") {
            TextField(
                value = state.message,
                onValueChange = onMessageChange,
                modifier = Modifier.fillMaxWidth(),
                textStyle = TextStyle(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold
                ),
                label = { Text("Message") },
                placeholder = { Text("CQ CQ DE N0CALL K") },
                singleLine = false,
                maxLines = 3,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f)
                )
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CwStepper(
                    label = "WPM",
                    value = state.wpm.toString(),
                    modifier = Modifier.weight(1f),
                    onMinus = { onWpmChange(state.wpm - 1) },
                    onPlus = { onWpmChange(state.wpm + 1) }
                )
                CwStepper(
                    label = "TONE",
                    value = "${state.toneHz} Hz",
                    modifier = Modifier.weight(1f),
                    onMinus = { onToneChange(state.toneHz - 25) },
                    onPlus = { onToneChange(state.toneHz + 25) }
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Farnsworth spacing",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Slower character gaps, same element speed",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(checked = state.farnsworth, onCheckedChange = onFarnsworthChange)
            }

            val unsupported = state.unsupportedCharacters()
            Text(
                text = buildString {
                    append("Carrier hold ${"%.1f".format(state.estimatedSeconds())} s")
                    if (unsupported.isNotEmpty()) {
                        append(" · skipped: ")
                        append(unsupported.joinToString(" "))
                    }
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (unsupported.isEmpty()) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.error
                }
            )

            if (state.sending) {
                LinearProgressIndicator(
                    progress = { state.sendProgress.coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onSend,
                    enabled = !state.sending,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary
                    )
                ) {
                    Text(if (state.sending) "KEYING…" else "SEND CW", fontWeight = FontWeight.Black)
                }
                OutlinedButton(
                    onClick = onStopSend,
                    enabled = state.sending,
                    modifier = Modifier.width(104.dp)
                ) {
                    Text("STOP")
                }
            }

            Text(
                text = "MCW on the FM channel: program an FM profile to the frequency first. " +
                    "The CJ-1 tunes 136–174 and 400–480 MHz, so there is no HF here — keyed-carrier CW " +
                    "needs an HF rig, this keys a tone.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        CwCard(title = "DECODER") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = if (state.decoding) onStopDecode else onStartDecode,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (state.decoding) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.primary
                        }
                    )
                ) {
                    Text(if (state.decoding) "STOP LISTENING" else "LISTEN", fontWeight = FontWeight.Black)
                }
                OutlinedButton(onClick = onClearDecoded, modifier = Modifier.width(104.dp)) {
                    Text("CLEAR")
                }
                OutlinedButton(onClick = onSelfTest, modifier = Modifier.width(104.dp)) {
                    Text("TEST")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                CwReadout("WPM", if (state.decodeWpm > 0) state.decodeWpm.toString() else "—")
                CwReadout("TONE", if (state.decodeToneHz > 0) "${state.decodeToneHz} Hz" else "—")
                CwReadout("KEY", if (state.decodeKeyed) "KEYED" else "—")
                CwReadout("LVL", "${(state.decodeLevel * 100).toInt()}%")
            }

            CwSpectrum(
                spectrum = state.spectrum,
                active = state.decoding,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 96.dp, max = 220.dp)
                    .background(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.28f),
                        shape = RoundedCornerShape(10.dp)
                    )
                    .border(
                        width = 1.dp,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.25f),
                        shape = RoundedCornerShape(10.dp)
                    )
                    .padding(10.dp)
            ) {
                Text(
                    text = state.decodedText.ifEmpty {
                        if (state.decoding) "Waiting for a tone-keyed signal…" else "Decoder idle"
                    },
                    fontFamily = FontFamily.Monospace,
                    fontSize = 15.sp,
                    color = if (state.decodedText.isEmpty()) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    maxLines = 12,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Text(
                text = "Speaks for MCW / tone-keyed CW (repeater IDs, beacons, ROIP audio). " +
                    "A raw keyed carrier arrives as clicks through FM and will not decode.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        state.statusMessage?.let { message ->
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary
            )
        }
        state.errorMessage?.let { message ->
            CwCard(title = "FAULT") {
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

@Composable
private fun CwCard(title: String, content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.32f),
                shape = RoundedCornerShape(16.dp)
            )
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.30f),
                shape = RoundedCornerShape(16.dp)
            )
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Black,
            color = MaterialTheme.colorScheme.primary
        )
        content()
    }
}

@Composable
private fun CwStepper(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    onMinus: () -> Unit,
    onPlus: () -> Unit
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(onClick = onMinus, modifier = Modifier.width(48.dp)) { Text("−") }
            Text(
                text = value,
                modifier = Modifier.weight(1f),
                fontFamily = FontFamily.Monospace,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1
            )
            OutlinedButton(onClick = onPlus, modifier = Modifier.width(48.dp)) { Text("+") }
        }
    }
}

@Composable
private fun CwReadout(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            fontFamily = FontFamily.Monospace,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        )
    }
}

@Composable
private fun CwSpectrum(spectrum: List<Float>, active: Boolean, modifier: Modifier = Modifier) {
    val barColor = MaterialTheme.colorScheme.primary
    val idleColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
    Canvas(
        modifier = modifier
            .background(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.22f),
                shape = RoundedCornerShape(8.dp)
            )
            .padding(6.dp)
    ) {
        if (spectrum.isEmpty()) {
            return@Canvas
        }
        val gap = 2f
        val barWidth = (size.width - gap * (spectrum.size - 1)) / spectrum.size
        spectrum.forEachIndexed { index, magnitude ->
            val height = (magnitude.coerceIn(0f, 1f) * size.height).coerceAtLeast(1.5f)
            drawRect(
                color = if (active) barColor.copy(alpha = 0.35f + 0.65f * magnitude) else idleColor,
                topLeft = Offset(index * (barWidth + gap), size.height - height),
                size = Size(barWidth, height)
            )
        }
    }
}
