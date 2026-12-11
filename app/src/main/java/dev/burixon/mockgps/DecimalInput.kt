package dev.burixon.mockgps

import android.text.InputType
import android.widget.EditText
import java.text.DecimalFormatSymbols
import java.text.NumberFormat

private val plainDecimal = Regex("""[+-]?(?:[0-9]+(?:\.[0-9]*)?|\.[0-9]+)""")

/** Request a numeric keyboard while preserving pasted text for whole-field validation. */
internal fun EditText.setDecimalValue(value: Double?, signed: Boolean) {
    setSingleLine()
    val signFlag = if (signed) InputType.TYPE_NUMBER_FLAG_SIGNED else 0
    setRawInputType(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or signFlag)
    value?.let {
        val format = NumberFormat.getNumberInstance(resources.configuration.locales[0]).apply {
            isGroupingUsed = false
            // Opening and saving a selected point must preserve even very small coordinates.
            maximumFractionDigits = 340
        }
        setText(format.format(it))
    }
}

/** Accept keyboard-local digits and decimal signs as well as coordinates pasted in ASCII. */
internal fun EditText.decimalValueOrNull(): Double? {
    val symbols = DecimalFormatSymbols.getInstance(resources.configuration.locales[0])
    // Some RTL number formatters prefix a negative sign with a directional mark.
    val input = text.trim().trimStart('\u061c', '\u200e', '\u200f')
    val normalized = buildString(input.length) {
        for (char in input) append(when (char) {
            symbols.decimalSeparator -> '.'
            symbols.minusSign, '−' -> '-'
            else -> char.digitToIntOrNull()?.digitToChar() ?: char
        })
    }
    if (!plainDecimal.matches(normalized)) return null
    return normalized.toDoubleOrNull()?.takeIf { it.isFinite() }
}
