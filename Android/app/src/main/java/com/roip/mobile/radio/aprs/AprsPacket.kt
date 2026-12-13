package com.roip.mobile.radio.aprs

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * APRS packet payloads. Only what the radio needs on its own: position beacons, status and messages.
 * No APRS-IS gating — this builds frames to transmit, and formats frames received over RF.
 */
object AprsPacket {
    /** Position without timestamp: `!` + lat + symbol table + lon + symbol + comment. */
    fun position(
        latitude: Double,
        longitude: Double,
        symbolTable: Char = '/',
        symbol: Char = '>',
        comment: String = ""
    ): String {
        val lat = formatCoordinate(abs(latitude), latitude >= 0, isLatitude = true)
        val lon = formatCoordinate(abs(longitude), longitude >= 0, isLatitude = false)
        return buildString {
            append('!')
            append(lat)
            append(symbolTable)
            append(lon)
            append(symbol)
            append(comment.take(40))
        }
    }

    fun status(text: String): String = ">${text.take(60)}"

    fun message(addressee: String, text: String, sequence: String = ""): String {
        val to = addressee.uppercase().padEnd(9, ' ').take(9)
        return ":$to:$sequence$text"
    }

    /**
     * 8 characters: `ddmm.mm` + hemisphere for latitude, `dddmm.mm` + hemisphere for longitude.
     */
    fun formatCoordinate(value: Double, northOrEast: Boolean, isLatitude: Boolean): String {
        val degrees = value.toInt()
        val minutes = (value - degrees) * 60.0
        val width = if (isLatitude) 2 else 3
        val degreeText = degrees.toString().padStart(width, '0')
        val minuteText = String.format(Locale.US, "%05.2f", minutes)
        val hemisphere = when {
            isLatitude -> if (northOrEast) 'N' else 'S'
            else -> if (northOrEast) 'E' else 'W'
        }
        return "$degreeText$minuteText$hemisphere"
    }

    fun parsePosition(info: String): Triple<Double, Double, String>? {
        if (info.length < 19 || (info[0] != '!' && info[0] != '=' && info[0] != '/' && info[0] != '@')) {
            return null
        }
        val offset = if (info[0] == '/' || info[0] == '@') 8 else 1
        if (info.length < offset + 19) {
            return null
        }
        val latText = info.substring(offset, offset + 8)
        val lonText = info.substring(offset + 9, offset + 18)
        val lat = parseCoordinate(latText, isLatitude = true) ?: return null
        val lon = parseCoordinate(lonText, isLatitude = false) ?: return null
        val comment = info.substring(offset + 19)
        return Triple(lat, lon, comment)
    }

    private fun parseCoordinate(text: String, isLatitude: Boolean): Double? {
        val width = if (isLatitude) 2 else 3
        if (text.length < width + 6) {
            return null
        }
        return runCatching {
            val degrees = text.substring(0, width).toDouble()
            val minutes = text.substring(width, width + 5).toDouble()
            val hemisphere = text.last()
            val magnitude = degrees + minutes / 60.0
            if (hemisphere == 'S' || hemisphere == 'W') -magnitude else magnitude
        }.getOrNull()
    }

    /** APRS comment suffix used by handhelds to advertise the radio in use. */
    fun withUnitComment(comment: String, unit: String): String {
        val suffix = " $unit"
        return (comment + suffix).take(40)
    }

    fun beaconIntervalSeconds(distanceMetres: Double, speedMps: Double): Int {
        val minutes = when {
            speedMps > 30 -> 0.5
            speedMps > 5 -> 1.5
            distanceMetres > 500 -> 3.0
            else -> 10.0
        }
        return (minutes * 60).roundToInt()
    }
}
