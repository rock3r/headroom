package dev.sebastiano.headroom.hub.server

import io.nayuki.qrcodegen.QrCode
import kotlinx.html.FlowContent
import kotlinx.html.HTMLTag
import kotlinx.html.svg
import kotlinx.html.visit

/**
 * [text] as a QR code. It is always dark on white, with the empty border that a camera needs, also
 * in a dark dashboard.
 *
 * @param label what it is, for somebody who cannot see it.
 */
internal fun FlowContent.qrCode(text: String, label: String) {
    val code = QrCode.encodeText(text, QrCode.Ecc.LOW)
    val size = code.size + 2 * BORDER
    svg("qr") {
        attributes["viewBox"] = "0 0 $size $size"
        attributes["role"] = "img"
        attributes["aria-label"] = label
        HTMLTag(
                "path",
                consumer,
                mapOf("d" to code.path()),
                inlineTag = false,
                emptyTag = false,
            )
            .visit {}
    }
}

/** One long, flat rectangle for each group of dark squares in a row. */
private fun QrCode.path(): String = buildString {
    for (y in 0 until size) {
        var x = 0
        while (x < size) {
            val start = x
            while (x < size && getModule(x, y)) x++
            if (x > start) append("M${start + BORDER} ${y + BORDER}h${x - start}v1h-${x - start}z")
            x++
        }
    }
}

private const val BORDER = 4
