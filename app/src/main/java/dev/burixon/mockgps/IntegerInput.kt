package dev.burixon.mockgps

import android.icu.text.DecimalFormatSymbols
import android.text.InputType
import android.text.method.DigitsKeyListener
import android.widget.EditText

/** Show ungrouped whole numbers and accept digits from either the app locale or an ASCII keyboard. */
internal fun EditText.setIntegerValue(value: Long) {
    val locale = resources.configuration.locales[0]
    val asciiDigits = "0123456789"
    val localDigits = DecimalFormatSymbols.getInstance(locale).digits.concatToString()
    keyListener = DigitsKeyListener.getInstance(if (localDigits == asciiDigits) asciiDigits else asciiDigits + localDigits)
    setRawInputType(InputType.TYPE_CLASS_NUMBER)
    setText(String.format(locale, "%d", value))
}
