package pl.bagatela.trener

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.view.View
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Mapa trasy z numerami zakrętów w kolorze ostatniej oceny. Północ u góry.
 * Z focus to minimapa: odcinek od poprzedniego do następnego zakrętu, tylko te trzy numery,
 * wybrany zakręt większy i w obwódce, a strzałka pokazuje kierunek jazdy.
 */
class MapView(context: Context, text: String, private val focus: Int? = null, private val color: (Int) -> Int) : View(context) {
    private val track = ArrayList<DoubleArray>()
    private val corners = ArrayList<Pair<Int, DoubleArray>>()
    private var line: DoubleArray? = null
    private val density = resources.displayMetrics.density
    private val squash: Double

    init {
        for (f in text.lines().filter { it.isNotBlank() && !it.startsWith("#") }.map { it.split(",") }) {
            val at = doubleArrayOf(f[f.size - 1].toDouble(), f[f.size - 2].toDouble())
            when (f[0]) {
                "t" -> track += at
                "z" -> corners += f[1].toInt() to at
                "l" -> line = at
            }
        }
        squash = cos(Math.toRadians(track[0][1]))
    }

    /** Numery widoczne na mapie: wszystkie albo poprzedni, wybrany i następny. */
    private val shown: List<Pair<Int, DoubleArray>> = focus?.let { f ->
        val i = corners.indexOfFirst { it.first == f }
        if (i < 0) corners.toList() else listOf(-1, 0, 1).map { corners[(i + it + corners.size) % corners.size] }.distinctBy { it.first }
    } ?: corners.toList()

    /** Indeksy punktów trasy od poprzedniego do następnego zakrętu, w kierunku jazdy (trasa jest pętlą). */
    private val segment: List<Int> = if (focus == null || shown.size < 3) track.indices.toList() else {
        val a = nearest(shown[0].second)
        val b = nearest(shown[2].second)
        val n = if (b >= a) b - a else b + track.size - a
        (0..n).map { (a + it) % track.size }
    }

    private fun nearest(p: DoubleArray) = track.indices.minBy { hypot((track[it][0] - p[0]) * squash, track[it][1] - p[1]) }

    /** Obszar mapy: zachód, wschód, południe, północ. Minimapa obejmuje co najmniej 150 m. */
    private val box: DoubleArray = run {
        val points = segment.map { track[it] } + shown.map { it.second }
        var w = points.minOf { it[0] }
        var e = points.maxOf { it[0] }
        var s = points.minOf { it[1] }
        var n = points.maxOf { it[1] }
        if (focus != null) {
            val min = 150 / 111_000.0
            if (n - s < min) (min - (n - s)).let { s -= it / 2; n += it / 2 }
            if ((e - w) * squash < min) (min / squash - (e - w)).let { w -= it / 2; e += it / 2 }
        }
        doubleArrayOf(w, e, s, n)
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val w = MeasureSpec.getSize(widthSpec)
        val inner = w - 2 * margin()
        val ratio = (box[3] - box[2]) / ((box[1] - box[0]) * squash)
        val h = if (focus == null) inner * ratio else inner * ratio.coerceIn(0.55, 0.85)
        setMeasuredDimension(w, (h + 2 * margin()).toInt())
    }

    private fun margin() = (if (focus == null) 30 else 24) * density

    override fun onDraw(canvas: Canvas) {
        val spanX = (box[1] - box[0]) * squash
        val spanY = box[3] - box[2]
        val scale = minOf((width - 2 * margin()) / spanX, (height - 2 * margin()) / spanY)
        val left = (width - spanX * scale) / 2
        val top = (height - spanY * scale) / 2
        fun x(p: DoubleArray) = (left + (p[0] - box[0]) * squash * scale).toFloat()
        fun y(p: DoubleArray) = (top + (box[3] - p[1]) * scale).toFloat()

        if (focus != null) canvas.clipRect(0, 0, width, height)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3 * density
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
            this.color = if (focus == null) Color.rgb(150, 150, 150) else Color.rgb(205, 205, 205)
        }
        fun path(indices: List<Int>) = Path().apply {
            indices.forEachIndexed { k, i -> if (k == 0) moveTo(x(track[i]), y(track[i])) else lineTo(x(track[i]), y(track[i])) }
        }
        canvas.drawPath(path(track.indices.toList()), paint)
        if (focus != null) {
            paint.color = Color.rgb(70, 70, 70)
            paint.strokeWidth = 5 * density
            canvas.drawPath(path(segment), paint)
            arrows(canvas, { x(it) }, { y(it) })
        }

        // Linia kółka: czarna kreska w poprzek trasy.
        line?.let { l ->
            val i = nearest(l)
            val a = track[(i + track.size - 1) % track.size]
            val b = track[(i + 1) % track.size]
            val angle = atan2((y(b) - y(a)).toDouble(), (x(b) - x(a)).toDouble()) + Math.PI / 2
            val dx = (8 * density * cos(angle)).toFloat()
            val dy = (8 * density * sin(angle)).toFloat()
            paint.color = Color.BLACK
            paint.strokeWidth = 3 * density
            canvas.drawLine(x(l) - dx, y(l) - dy, x(l) + dx, y(l) + dy, paint)
        }

        // Każdy numer staje tam, gdzie najmniej zasłania trasę i inne numery.
        val dots = track.map { floatArrayOf(x(it), y(it)) }
        val placed = ArrayList<FloatArray>()
        val marks = shown.map { (id, p) ->
            val r = radius(id)
            val cx = x(p)
            val cy = y(p)
            val best = listOf(15f, 22f, 30f).flatMap { d ->
                (0 until 16).map { k ->
                    val a = k * Math.PI / 8
                    floatArrayOf(cx + (d * density * cos(a)).toFloat(), cy + (d * density * sin(a)).toFloat(), d)
                }
            }.minBy { s ->
                val near = placed.sumOf { maxOf(0.0, 2.2 * r - hypot((it[0] - s[0]).toDouble(), (it[1] - s[1]).toDouble())) * 50 }
                val over = dots.count { hypot((it[0] - s[0]).toDouble(), (it[1] - s[1]).toDouble()) < r * 1.2 }
                val out = if (s[0] < r || s[1] < r || s[0] > width - r || s[1] > height - r) 1e6 else 0.0
                near + over * 6 + s[2] + out
            }
            placed += best
            Triple(id, floatArrayOf(cx, cy), best)
        }
        val font = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = Color.WHITE
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
        }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        for ((id, at, mark) in marks) {
            fill.color = color(id)
            fill.strokeWidth = (if (id == focus) 2 else 1) * density
            canvas.drawLine(at[0], at[1], mark[0], mark[1], fill)
            canvas.drawCircle(at[0], at[1], (if (id == focus) 5 else 3) * density, fill)
        }
        for ((id, _, mark) in marks) {
            val r = radius(id)
            if (id == focus) {
                fill.color = Color.BLACK
                canvas.drawCircle(mark[0], mark[1], r + 3 * density, fill)
            }
            fill.color = color(id)
            canvas.drawCircle(mark[0], mark[1], r, fill)
            font.textSize = (if (id == focus) 15 else 11) * density
            canvas.drawText("$id", mark[0], mark[1] + font.textSize * 0.36f, font)
        }
    }

    private fun radius(id: Int) = (if (id == focus) 13 else 9) * density

    /** Dwie strzałki kierunku jazdy: przed wybranym zakrętem i za nim. */
    private fun arrows(canvas: Canvas, x: (DoubleArray) -> Float, y: (DoubleArray) -> Float) {
        val here = segment.indexOf(nearest(shown[1].second)).takeIf { it >= 0 } ?: return
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = Color.rgb(70, 70, 70) }
        for (k in listOf(here / 2, here + (segment.size - here) / 2)) {
            if (k < 1 || k >= segment.size - 1) continue
            val a = track[segment[k - 1]]
            val b = track[segment[k + 1]]
            val angle = atan2((y(b) - y(a)).toDouble(), (x(b) - x(a)).toDouble())
            val cx = x(track[segment[k]])
            val cy = y(track[segment[k]])
            val len = 9 * density
            val arrow = Path().apply {
                moveTo(cx + (len * cos(angle)).toFloat(), cy + (len * sin(angle)).toFloat())
                lineTo(cx + (len * cos(angle + 2.5)).toFloat(), cy + (len * sin(angle + 2.5)).toFloat())
                lineTo(cx + (len * cos(angle - 2.5)).toFloat(), cy + (len * sin(angle - 2.5)).toFloat())
                close()
            }
            canvas.drawPath(arrow, paint)
        }
    }
}
