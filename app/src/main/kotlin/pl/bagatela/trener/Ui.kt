package pl.bagatela.trener

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale

/** Drobne klocki wspólne dla ekranów. */
class Ui(private val context: Context) {
    fun dp(v: Int) = (v * context.resources.displayMetrics.density).toInt()

    fun page() = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(12), dp(12), dp(12), dp(48))
        setBackgroundColor(Color.WHITE)
    }

    fun num(v: Double): String = String.format(Locale.forLanguageTag("pl"), "%.1f", v)

    fun color(v: Verdict) = when (v) {
        Verdict.IDEAL, Verdict.GOOD -> Paints.GREEN
        Verdict.WEAK, Verdict.TOO_HOT -> Paints.RED
        else -> Paints.GREY
    }

    fun text(value: String, size: Float, bold: Boolean, ink: Int = Color.BLACK) = TextView(context).apply {
        text = value
        textSize = size
        setTextColor(ink)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }
}
