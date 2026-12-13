package com.roip.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.roip.mobile.data.AprsUiState

/**
 * APRS page: a radio, not a gateway. Beacon on the channel that is already programmed, and decode
 * whatever the receiver hears. Nothing here talks to APRS-IS.
 */
@Composable
fun AprsPanel(
    state: AprsUiState,
    gridSquare: String,
    hasFix: Boolean,
    modeLabel: String,
    onStationChanged: (callsign: String?, ssid: Int?, comment: String?) -> Unit,
    onSendBeacon: () -> Unit,
    onToggleListen: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    var callsignDraft by remember(state.callsign) { mutableStateOf(state.callsign) }
    var commentDraft by remember(state.comment) { mutableStateOf(state.comment) }

    Column(
        // The page lives inside the app's LazyColumn, so this scrolls with the page: a nested
        // verticalScroll here measures the column with infinite height and crashes the layout.
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        AprsCard {
            AprsSectionLabel("STATION")
            OutlinedTextField(
                value = callsignDraft,
                onValueChange = { value ->
                    callsignDraft = value.uppercase().take(6)
                    onStationChanged(callsignDraft, null, null)
                },
                label = { Text("Callsign", style = AprsSmallStyle) },
                singleLine = true,
                textStyle = AprsValueStyle,
                colors = AprsFieldColors(),
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("SSID", style = AprsSmallStyle, color = RadioLabelColor)
                AprsStepper(
                    value = state.ssid.toString(),
                    onMinus = { onStationChanged(null, state.ssid - 1, null) },
                    onPlus = { onStationChanged(null, state.ssid + 1, null) }
                )
                Text("${state.callsign.ifEmpty { "--" }}-${state.ssid}", style = AprsValueStyle, color = RadioLabelColor)
            }
            OutlinedTextField(
                value = commentDraft,
                onValueChange = { value ->
                    commentDraft = value.take(40)
                    onStationChanged(null, null, commentDraft)
                },
                label = { Text("Beacon comment", style = AprsSmallStyle) },
                singleLine = true,
                textStyle = AprsValueStyle,
                colors = AprsFieldColors(),
                modifier = Modifier.fillMaxWidth()
            )
        }

        AprsCard {
            AprsSectionLabel("BEACON")
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (hasFix) "GRID $gridSquare" else "NO GPS FIX",
                    style = AprsValueStyle.copy(fontFamily = FontFamily.Monospace),
                    color = RadioLabelColor
                )
                Spacer(Modifier.weight(1f))
                Text(modeLabel.uppercase(), style = AprsSmallStyle, color = RadioLabelColor)
            }
            AprsActionButton(
                label = if (state.sending) "SENDING ${(state.sendProgress * 100).toInt()}%" else "SEND BEACON",
                enabled = !state.sending && !state.callsign.isBlank() && hasFix,
                onClick = onSendBeacon
            )
            AprsActionButton(
                label = if (state.listening) "STOP DECODE" else "START DECODE",
                enabled = !state.sending,
                onClick = onToggleListen
            )
            state.errorMessage?.let {
                Text(it, style = AprsSmallStyle, color = Color(0xFFFF8A80), maxLines = 3)
            }
            state.statusMessage?.takeIf { state.errorMessage == null }?.let {
                Text(it, style = AprsSmallStyle, color = RadioLabelColor, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }

        AprsCard {
            AprsSectionLabel("HEARD / SENT")
            if (state.heard.isEmpty()) {
                Text(
                    text = "Nothing yet. Start decode with the radio on an APRS frequency (144.390 MHz in the US).",
                    style = AprsSmallStyle,
                    color = RadioLabelColor
                )
            } else {
                state.heard.forEach { line ->
                    Text(
                        text = line,
                        style = AprsValueStyle.copy(fontSize = 11.sp, fontFamily = FontFamily.Monospace),
                        color = RadioLabelColor,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun AprsCard(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0x14FFFFFF), RoundedCornerShape(18.dp))
            .border(1.dp, Color(0x1FFFFFFF), RoundedCornerShape(18.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content
    )
}

@Composable
private fun AprsSectionLabel(text: String) {
    Text(
        text = text,
        style = AprsSmallStyle,
        color = RadioLabelColor,
        fontWeight = FontWeight.SemiBold
    )
}

@Composable
private fun AprsStepper(value: String, onMinus: () -> Unit, onPlus: () -> Unit) {
    Row(
        modifier = Modifier
            .background(Color(0x1AFFFFFF), RoundedCornerShape(10.dp))
            .border(1.dp, Color(0x22FFFFFF), RoundedCornerShape(10.dp)),
        verticalAlignment = Alignment.CenterVertically
    ) {
        listOf("-" to onMinus, "+" to onPlus).forEach { (label, action) ->
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clickable(onClick = action),
                contentAlignment = Alignment.Center
            ) {
                Text(label, style = AprsValueStyle, color = RadioLabelColor)
            }
            if (label == "-") {
                Text(value, style = AprsValueStyle, color = RadioLabelColor, modifier = Modifier.padding(horizontal = 2.dp))
            }
        }
    }
}

@Composable
private fun AprsActionButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(40.dp)
            .background(
                if (enabled) Color(0x3322C55E) else Color(0x14FFFFFF),
                RoundedCornerShape(12.dp)
            )
            .border(
                1.dp,
                if (enabled) Color(0x6622C55E) else Color(0x1FFFFFFF),
                RoundedCornerShape(12.dp)
            )
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = AprsValueStyle,
            color = if (enabled) RadioLabelColor else RadioLabelColor.copy(alpha = 0.45f)
        )
    }
}

@Composable
private fun AprsFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = RadioLabelColor,
    unfocusedTextColor = RadioLabelColor,
    focusedBorderColor = Color(0x66FFFFFF),
    unfocusedBorderColor = Color(0x22FFFFFF),
    cursorColor = RadioLabelColor,
    focusedLabelColor = RadioLabelColor,
    unfocusedLabelColor = RadioLabelColor
)

private val AprsSmallStyle = TextStyle(fontSize = 9.sp, letterSpacing = 0.8.sp, fontWeight = FontWeight.Medium)
private val AprsValueStyle = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium)
