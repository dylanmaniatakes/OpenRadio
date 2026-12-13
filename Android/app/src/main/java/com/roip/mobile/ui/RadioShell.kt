package com.roip.mobile.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Visual language for OpenRadio.
 *
 * One rule holds the whole thing together: the screen is quiet, and colour is information. Background
 * and surfaces stay near-black and nearly invisible; the accent only appears where it means something
 * (transmitting, active mode, the live meter). Type carries the hierarchy — one huge monospaced
 * frequency, small wide-tracked uppercase labels for everything else.
 */

private val ShellBackground = Color(0xFF080B10)
private val ShellBackgroundTop = Color(0xFF131C26)
private val CardFill = Color(0x0BFFFFFF)
private val CardLine = Color(0x12FFFFFF)
val RadioLabelColor = Color(0xFF75849A)

val RadioLabelStyle = androidx.compose.ui.text.TextStyle(
    fontFamily = FontFamily.SansSerif,
    fontWeight = FontWeight.ExtraBold,
    fontSize = 9.5.sp,
    letterSpacing = 1.4.sp
)

val RadioMonoStyle = androidx.compose.ui.text.TextStyle(
    fontFamily = FontFamily.Monospace,
    fontWeight = FontWeight.Light
)

@Composable
fun RadioShellBackground(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ShellBackground)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(ShellBackgroundTop, ShellBackground),
                    center = Offset(size.width * 0.5f, size.height * 0.12f),
                    radius = size.height * 0.85f
                )
            )
        }
        content()
    }
}

@Composable
fun RadioCard(
    modifier: Modifier = Modifier,
    radius: Int = 20,
    padding: Int = 14,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(color = CardFill, shape = RoundedCornerShape(radius.dp))
            .border(width = 1.dp, color = CardLine, shape = RoundedCornerShape(radius.dp))
            .padding(padding.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content
    )
}

@Composable
fun RadioTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    accent: Boolean = false,
    onClick: (() -> Unit)? = null
) {
    val valueColor = if (accent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
    Column(
        modifier = modifier
            .background(color = CardFill, shape = RoundedCornerShape(14.dp))
            .border(width = 1.dp, color = CardLine, shape = RoundedCornerShape(14.dp))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = label,
            style = RadioLabelStyle,
            color = RadioLabelColor,
            maxLines = 1
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleLarge.copy(
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold
            ),
            color = valueColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** Label with a –/value/+ control, used for squelch and mic gain on the operating screen. */
@Composable
fun RadioStepperTile(
    label: String,
    value: String,
    min: Int,
    max: Int,
    modifier: Modifier = Modifier,
    onChange: (Int) -> Unit
) {
    val current = value.toIntOrNull() ?: min
    Column(
        modifier = modifier
            .background(color = CardFill, shape = RoundedCornerShape(14.dp))
            .border(width = 1.dp, color = CardLine, shape = RoundedCornerShape(14.dp))
            .padding(horizontal = 8.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Text(text = label, style = RadioLabelStyle, color = RadioLabelColor, maxLines = 1)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            StepperKey(
                label = "–",
                enabled = current > min,
                onClick = { onChange((current - 1).coerceAtLeast(min)) }
            )
            Text(
                text = current.toString(),
                style = MaterialTheme.typography.titleLarge.copy(
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold
                ),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                textAlign = TextAlign.Center,
                modifier = Modifier.width(22.dp)
            )
            StepperKey(
                label = "+",
                enabled = current < max,
                onClick = { onChange((current + 1).coerceAtMost(max)) }
            )
        }
    }
}

@Composable
private fun StepperKey(label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(28.dp)
            .background(
                color = if (enabled) Color(0x1FFFFFFF) else Color(0x0AFFFFFF),
                shape = RoundedCornerShape(9.dp)
            )
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (enabled) MaterialTheme.colorScheme.onSurface else RadioLabelColor.copy(alpha = 0.5f),
            fontWeight = FontWeight.Black,
            fontSize = 15.sp
        )
    }
}

/** Horizontal segmented chips — mode switching and page navigation. */
@Composable
fun RadioChip(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val fill = if (selected) MaterialTheme.colorScheme.primary else Color(0x0DFFFFFF)
    val text = if (selected) MaterialTheme.colorScheme.onPrimary else RadioLabelColor
    Box(
        modifier = modifier
            .height(36.dp)
            .background(color = fill, shape = RoundedCornerShape(11.dp))
            .border(
                width = 1.dp,
                color = if (selected) Color.Transparent else CardLine,
                shape = RoundedCornerShape(11.dp)
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = RadioLabelStyle.copy(fontSize = 11.sp, letterSpacing = 1.1.sp),
            color = text,
            maxLines = 1
        )
    }
}

/** Signal / activity bars. Lit bars follow [level] out of [bars]. */
@Composable
fun RadioSignalBars(
    level: Int,
    bars: Int = 9,
    modifier: Modifier = Modifier,
    active: Boolean = true
) {
    val accent = MaterialTheme.colorScheme.primary
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.Bottom
    ) {
        repeat(bars) { index ->
            val lit = active && index < level
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height((8 + index * 3).dp)
                    .background(
                        color = if (lit) accent else Color(0x14FFFFFF),
                        shape = RoundedCornerShape(3.dp)
                    )
            )
        }
    }
}

/** The frequency block: name, giant readout, and the transmit line under it. */
@Composable
fun RadioHeroFrequency(
    name: String,
    frequency: String,
    detail: String,
    modifier: Modifier = Modifier,
    transmitting: Boolean = false,
    readoutSp: Int = 58
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        if (name.isNotBlank()) {
            Text(
                text = name.uppercase(),
                style = RadioLabelStyle.copy(fontSize = 10.5.sp, letterSpacing = 2.2.sp),
                color = if (transmitting) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            text = frequency,
            style = RadioMonoStyle.copy(fontSize = readoutSp.sp, lineHeight = (readoutSp + 6).sp),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = detail,
            style = MaterialTheme.typography.bodySmall.copy(letterSpacing = 0.4.sp),
            color = RadioLabelColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** Small uppercase line used for status messages. */
@Composable
fun RadioStatusLine(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = RadioLabelColor,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
    )
}
