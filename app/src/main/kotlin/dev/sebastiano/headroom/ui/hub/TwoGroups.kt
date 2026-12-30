package dev.sebastiano.headroom.ui.hub

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import dev.sebastiano.headroom.hub.protocol.PAIRING_DIGITS

/** The number as the dashboard shows it, in two groups. */
internal object TwoGroups : VisualTransformation {
    private const val HALF = PAIRING_DIGITS / 2

    override fun filter(text: AnnotatedString): TransformedText {
        if (text.length <= HALF) return TransformedText(text, OffsetMapping.Identity)
        val shown = "${text.take(HALF)} ${text.drop(HALF)}"
        return TransformedText(AnnotatedString(shown), PastTheGap)
    }

    private object PastTheGap : OffsetMapping {
        override fun originalToTransformed(offset: Int): Int =
            if (offset <= HALF) offset else offset + 1

        override fun transformedToOriginal(offset: Int): Int =
            if (offset <= HALF) offset else offset - 1
    }
}
