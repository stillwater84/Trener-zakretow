package pl.bagatela.trener

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.Locale

/** Jeden ekran: stan, próba głosu i ostatnia ocena każdego zakrętu. */
class MainActivity : Activity() {
    private lateinit var speaker: Speaker
    private lateinit var status: TextView
    private lateinit var table: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        speaker = Speaker(this)
        val pad = dp(12)
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad * 3)
            setBackgroundColor(Color.WHITE)
        }
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(text("Trener zakrętów", 22f, true), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        header.addView(text("v${BuildConfig.VERSION_NAME}", 14f, false))
        page.addView(header)
        status = text("", 16f, false)
        page.addView(status)
        page.addView(
            Button(this).apply {
                text = "Próba głosu"
                textSize = 18f
                setOnClickListener { speaker.say(listOf("idealnie", "dobrze", "rowno", "slabo", "za_ostro")) }
            },
            LinearLayout.LayoutParams(MATCH_PARENT, dp(56)),
        )
        table = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        page.addView(table)
        setContentView(ScrollView(this).apply { setBackgroundColor(Color.WHITE); addView(page) })
    }

    override fun onResume() {
        super.onResume()
        val phones = if (Speaker.headphones(this)) "połączone" else "brak, połącz w ustawieniach Karoo"
        status.text = "Słuchawki: $phones\nUsługa: ${if (Store.connected) "działa" else "czeka na Karoo"}"
        table.removeAllViews()
        table.addView(text("Ostatni przejazd", 18f, true))
        for ((corner, pass, verdict) in Store.lastVerdicts(this)) {
            val row = LinearLayout(this).apply { setPadding(0, dp(6), 0, dp(6)) }
            row.addView(text("$corner", 18f, true), LinearLayout.LayoutParams(dp(44), WRAP_CONTENT))
            row.addView(text(verdict.label, 18f, true, color(verdict)), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            row.addView(text(String.format(Locale.forLanguageTag("pl"), "%.1f s", pass.seconds), 18f, false))
            table.addView(row as View)
        }
    }

    override fun onDestroy() {
        speaker.release()
        super.onDestroy()
    }

    private fun color(v: Verdict) = when (v) {
        Verdict.IDEAL, Verdict.GOOD -> Color.rgb(0, 110, 50)
        Verdict.WEAK, Verdict.TOO_HOT -> Color.rgb(190, 15, 25)
        else -> Color.DKGRAY
    }

    private fun text(value: String, size: Float, bold: Boolean, ink: Int = Color.BLACK) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(ink)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
