package pl.bagatela.trener

import android.app.Activity
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Wszystko o jednym zakręcie: rekord, norma, wykres i przejazdy dzień po dniu. */
class ZakretActivity : Activity() {
    private val ui by lazy { Ui(this) }
    private var current = 1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        show(intent.getIntExtra(CORNER, 1))
    }

    /** Górny prawy przycisk Karoo: następny zakręt, górny lewy: poprzedni. Dolny lewy zostaje „wstecz”. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val step = when (event.keyCode) {
            KeyEvent.KEYCODE_NAVIGATE_NEXT -> 1
            KeyEvent.KEYCODE_NAVIGATE_PREVIOUS -> -1
            else -> return super.dispatchKeyEvent(event)
        }
        if (event.action == KeyEvent.ACTION_UP) show(neighbour(current, step))
        return true
    }

    /** Sąsiedni zakręt na pętli: po ostatnim jest pierwszy. */
    private fun neighbour(id: Int, step: Int): Int {
        val all = Store.course(this, id).corners.map { it.id }
        val here = all.indexOf(id)
        return if (here < 0) id else all[(here + step + all.size) % all.size]
    }

    private fun show(id: Int) {
        current = id
        val page = ui.page()
        setContentView(ScrollView(this).apply { setBackgroundColor(Color.WHITE); addView(page) })
        val course = Store.course(this, id)
        val history = Store.history(this)
        page.addView(ui.text(course.title(id), 23f, true))
        val condition = Store.condition(this)
        page.addView(ui.text("Warunki: ${condition.label.lowercase()}", 15f, true, ConditionTile.color(condition)))
        // Minimapa: poprzedni, ten i następny zakręt, żeby od razu było wiadomo, który to.
        val colors = course.corners.associate { c ->
            course.number(c.id) to history.of(c.id, condition).let { if (it.isEmpty()) Paints.GREY else ui.color(CornerStats(it).verdict) }
        }
        page.addView(
            MapView(this, Store.asset(this, "${course.file}_mapa.csv"), course.number(id)) { colors[it] ?: Paints.GREY },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = ui.dp(6) },
        )
        val passes = history.of(id, condition)
        if (passes.isEmpty()) {
            page.addView(ui.text("W tych warunkach jeszcze bez przejazdu.", 17f, false))
        } else {
            stats(page, CornerStats(passes))
        }
        others(page, id, condition, passes.minOfOrNull { it.seconds })
        val steps = LinearLayout(this).apply { setPadding(0, ui.dp(16), 0, 0) }
        listOf(-1, 1).forEach { step ->
            val to = neighbour(id, step)
            steps.addView(
                Button(this).apply {
                    text = if (step < 0) "‹ ${course.number(to)}" else "${course.number(to)} ›"
                    textSize = 20f
                    isFocusable = false
                    setOnClickListener { show(to) }
                },
                LinearLayout.LayoutParams(0, ui.dp(52), 1f),
            )
        }
        page.addView(steps)
        page.addView(ui.text("Górne przyciski Karoo: lewy – poprzedni zakręt, prawy – następny.", 13f, false, Color.DKGRAY))
    }

    private fun stats(page: LinearLayout, s: CornerStats) {
        page.addView(ui.text(s.verdict.label + (s.balance?.let { ", bilans ${signed(it)} s" } ?: ""), 18f, true, ui.color(s.verdict)))
        s.prev?.let { page.addView(ui.text(Judge.reason(s.last, it, s.verdict), 16f, false)) }

        val top = LinearLayout(this).apply { setPadding(0, ui.dp(12), 0, ui.dp(4)) }
        tile(top, "Rekord", ui.num(s.record.seconds), date(s.record))
        tile(top, "Norma", s.norm?.let { ui.num(it) } ?: "–", if (s.norm == null) "od 3 przejazdów" else "ostatnie 10")
        tile(top, "Ostatnio", ui.num(s.last.seconds), s.norm?.let { "${signed(s.last.seconds - it)} do normy" } ?: "")
        page.addView(top)
        page.addView(Chart(this, s), LinearLayout.LayoutParams(MATCH_PARENT, ui.dp(120)))

        s.passes.indices.groupBy { day(s.passes[it]) }.toSortedMap(reverseOrder()).forEach { (day, list) ->
            val name = if (day == LocalDate.now()) "Dzisiaj" else date(s.passes[list[0]])
            page.addView(ui.text(name, 19f, true).apply { setPadding(0, ui.dp(16), 0, 0) })
            list.forEachIndexed { n, i -> pass(page, n + 1, s.passes[i], s.verdicts[i], s.passes[i] === s.record) }
        }
    }

    /** Rekordy w pozostałych warunkach i różnica do obecnych. */
    private fun others(page: LinearLayout, id: Int, now: Condition, record: Double?) {
        val lines = Condition.entries.filter { it != now }.mapNotNull { c ->
            val best = Store.history(this).of(id, c).minOfOrNull { it.seconds } ?: return@mapNotNull null
            val gap = record?.let { " · ${now.label.lowercase()} ${signed(it - best)} s" } ?: ""
            "${c.label}: rekord ${ui.num(best)} s$gap"
        }
        if (lines.isEmpty()) return
        page.addView(ui.text("Inne warunki", 17f, true).apply { setPadding(0, ui.dp(16), 0, 0) })
        page.addView(ui.text(lines.joinToString("\n"), 16f, false))
    }

    private fun tile(row: LinearLayout, name: String, value: String, note: String) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(ui.text(name, 14f, false, Color.DKGRAY))
        box.addView(ui.text(value, 25f, true))
        box.addView(ui.text(note, 12f, false, Color.DKGRAY))
        row.addView(box, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
    }

    private fun pass(page: LinearLayout, number: Int, p: Pass, verdict: Verdict, record: Boolean) {
        val line = LinearLayout(this).apply { setPadding(0, ui.dp(8), 0, 0) }
        line.addView(ui.text("$number.", 18f, false), LinearLayout.LayoutParams(ui.dp(30), WRAP_CONTENT))
        line.addView(ui.text("${ui.num(p.seconds)} s", 18f, true), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        line.addView(ui.text(if (record) "rekord" else verdict.label, 18f, true, if (record) Paints.GREEN else ui.color(verdict)))
        page.addView(line)
        val middle = p.vMin?.let { " → ${kmh(it)}" } ?: ""
        val power = p.watts?.let { " · ${Math.round(it)} W" } ?: ""
        page.addView(
            ui.text("${kmh(p.vIn)}$middle → ${kmh(p.vOut)} km/h$power", 15f, false, Color.DKGRAY)
                .apply { setPadding(ui.dp(30), 0, 0, 0) },
        )
    }

    private fun kmh(mps: Double) = Math.round(mps * 3.6)

    private fun day(p: Pass): LocalDate = Instant.ofEpochMilli(p.epochMs).atZone(ZoneId.systemDefault()).toLocalDate()

    private fun date(p: Pass) = day(p).let { "${it.dayOfMonth}.${"%02d".format(it.monthValue)}" }

    /** Czasy ostatnich przejazdów od lewej do prawej. Niżej = szybciej, linia przerywana = norma. */
    private class Chart(context: android.content.Context, private val s: CornerStats) : View(context) {
        private val ui = Ui(context)

        override fun onDraw(canvas: Canvas) {
            val shown = s.passes.indices.toList().takeLast(20)
            val times = shown.map { s.passes[it].seconds }
            val low = times.min() - 0.5
            val high = times.max() + 0.5
            val pad = ui.dp(14).toFloat()
            fun y(v: Double) = (pad + (high - v) / (high - low) * (height - 2 * pad)).toFloat()
            fun x(i: Int) = if (shown.size == 1) width / 2f else pad + i * (width - 2 * pad) / (shown.size - 1)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = ui.dp(2).toFloat() }
            s.norm?.let {
                paint.color = Color.DKGRAY
                paint.style = Paint.Style.STROKE
                paint.pathEffect = DashPathEffect(floatArrayOf(ui.dp(6).toFloat(), ui.dp(5).toFloat()), 0f)
                canvas.drawLine(0f, y(it), width.toFloat(), y(it), paint)
                paint.pathEffect = null
            }
            paint.color = Color.LTGRAY
            for (i in 1 until shown.size) canvas.drawLine(x(i - 1), y(times[i - 1]), x(i), y(times[i]), paint)
            paint.style = Paint.Style.FILL
            shown.forEachIndexed { i, k ->
                paint.color = ui.color(s.verdicts[k])
                canvas.drawCircle(x(i), y(times[i]), ui.dp(if (s.passes[k] === s.record) 8 else 5).toFloat(), paint)
            }
        }
    }

    companion object {
        const val CORNER = "zakret"
    }
}
