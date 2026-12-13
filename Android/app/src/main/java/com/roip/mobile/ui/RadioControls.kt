package com.roip.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Tiles on the operating screen. Each shows its current state and only reveals its control when
 * tapped, so the face stays readable and one-handed use does not need pixel-perfect aiming.
 */
@Composable
fun RadioNumericTile(
    label: String,
    value: String,
    min: Int,
    max: Int,
    modifier: Modifier = Modifier,
    onChange: (Int) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val current = value.toIntOrNull() ?: min

    Column(
        modifier = modifier
            .background(color = Color(0x0BFFFFFF), shape = RoundedCornerShape(16.dp))
            .border(width = 1.dp, color = Color(0x14FFFFFF), shape = RoundedCornerShape(16.dp))
            .clickable { expanded = !expanded }
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(text = label, style = RadioLabelStyle, color = RadioLabelColor, maxLines = 1)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            if (expanded) {
                TileStepButton("–", enabled = current > min) {
                    onChange((current - 1).coerceAtLeast(min))
                }
            }
            Text(
                text = current.toString(),
                style = MaterialTheme.typography.titleLarge.copy(
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold
                ),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1
            )
            if (expanded) {
                TileStepButton("+", enabled = current < max) {
                    onChange((current + 1).coerceAtMost(max))
                }
            }
        }
    }
}

@Composable
private fun TileStepButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(34.dp)
            .background(
                color = if (enabled) MaterialTheme.colorScheme.primary.copy(alpha = 0.22f) else Color(0x0AFFFFFF),
                shape = RoundedCornerShape(10.dp)
            )
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (enabled) MaterialTheme.colorScheme.primary else RadioLabelColor.copy(alpha = 0.5f),
            fontWeight = FontWeight.Black,
            fontSize = 17.sp
        )
    }
}

/** Tile whose tap opens a set of options (bandwidth, power). */
@Composable
fun <T> RadioOptionTile(
    label: String,
    selected: T,
    options: List<T>,
    title: (T) -> String,
    modifier: Modifier = Modifier,
    onSelected: (T) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .background(color = Color(0x0BFFFFFF), shape = RoundedCornerShape(16.dp))
            .border(width = 1.dp, color = Color(0x14FFFFFF), shape = RoundedCornerShape(16.dp))
            .clickable { expanded = !expanded }
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(text = label, style = RadioLabelStyle, color = RadioLabelColor, maxLines = 1)
        if (expanded) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                options.forEach { option ->
                    val isSelected = option == selected
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(34.dp)
                            .background(
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.30f)
                                } else {
                                    Color(0x0FFFFFFF)
                                },
                                shape = RoundedCornerShape(10.dp)
                            )
                            .clickable {
                                onSelected(option)
                                expanded = false
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = title(option).uppercase(),
                            style = RadioLabelStyle.copy(fontSize = 9.sp, letterSpacing = 0.6.sp),
                            color = if (isSelected) MaterialTheme.colorScheme.primary else RadioLabelColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        } else {
            Text(
                text = title(selected).uppercase(),
                style = MaterialTheme.typography.titleLarge.copy(
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 17.sp
                ),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * RX/TX entry. Two large fields, a sync action that copies RX into TX for simplex, and one apply.
 */
@Composable
fun FrequencyEntryDialog(
    rxFrequency: String,
    txFrequency: String,
    simplexLikely: Boolean,
    onDismiss: () -> Unit,
    onApply: (rx: String, tx: String) -> Unit
) {
    var rx by remember { mutableStateOf(rxFrequency) }
    var tx by remember { mutableStateOf(txFrequency) }

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = { onApply(rx.trim(), tx.trim()) }) {
                Text("APPLY", fontWeight = FontWeight.Black)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("CANCEL") }
        },
        title = { Text("Frequency", fontWeight = FontWeight.Black) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = rx,
                    onValueChange = {
                        rx = it
                        if (simplexLikely) {
                            tx = it
                        }
                    },
                    label = { Text("RX (MHz)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    textStyle = androidx.compose.ui.text.TextStyle(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 20.sp
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = tx,
                    onValueChange = { tx = it },
                    label = { Text("TX (MHz)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    textStyle = androidx.compose.ui.text.TextStyle(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 20.sp
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                            .background(
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                                shape = RoundedCornerShape(12.dp)
                            )
                            .clickable { tx = rx },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "SYNC TX → RX",
                            style = RadioLabelStyle.copy(fontSize = 10.sp),
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    if (tx.isNotBlank()) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp)
                                .background(Color(0x0FFFFFFF), shape = RoundedCornerShape(12.dp))
                                .clickable { tx = "" },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "CLEAR TX",
                                style = RadioLabelStyle.copy(fontSize = 10.sp),
                                color = RadioLabelColor
                            )
                        }
                    }
                }
            }
        }
    )
}
