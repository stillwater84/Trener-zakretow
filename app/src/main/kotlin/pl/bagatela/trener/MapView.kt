package pl.bagatela.trener

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.view.View
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Mapa trasy z numerami zakrętów w kolorze ostatniej oceny. Północ u góry. */
class MapView(context: Context, text: String, private val color: (Int) -> Int) : View(context) {
    private val track = ArrayList<DoubleArray>()
    private val corners = ArrayList<Pair<Int, DoubleArray>>()
    private val density = resources.displayMetrics.density
    private val squash: Double

    init {
        for (f in text.lines().filter { it.isNotBlank() && !it.startsWith("#") }.map { it.split(",") }) {
            val at = doubleArrayOf(f[f.size - 1].toDouble(), f[f.size - 2].toDouble())
            if (f[0] == "t") track += at else corners += f[1].toInt() to at
        }
        squash = cos(Math.toRadians(track[0][1]))
    }

    private val west = track.minOf { it[0] }
    private val east = track.maxOf { it[0] }
    private val south = track.minOf { it[1] }
    private val north = track.maxOf { it[1] }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val w = MeasureSpec.getSize(widthSpec)
        val inner = w - 2 * margin()
        val ratio = (north - south) / ((east - west) * squash)
        setMeasuredDimension(w, (inner * ratio + 2 * margin()).toInt())
    }

    private fun margin() = 30 * density

    override fun onDraw(canvas: Canvas) {
        val scale = (width - 2 * margin()) / ((east - west) * squash)
        fun x(p: DoubleArray) = (margin() + (p[0] - west) * squash * scale).toFloat()
        fun y(p: DoubleArray) = (margin() + (north - p[1]) * scale).toFloat()

        val line = Path()
        track.forEachIndexed { i, p -> if (i == 0) line.moveTo(x(p), y(p)) else line.lineTo(x(p), y(p)) }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3 * density
            strokeJoin = Paint.Join.ROUND
            this.color = Color.rgb(150, 150, 150)
        }
        canvas.drawPath(line, paint)

        // Każdy numer staje tam, gdzie najmniej zasłania trasę i inne numery.
        val r = 9 * density
        val dots = track.map { floatArrayOf(x(it), y(it)) }
        val placed = ArrayList<FloatArray>()
        val marks = corners.map { (id, p) ->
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
            textSize = 11 * density
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
        }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        for ((id, at, mark) in marks) {
            fill.color = color(id)
            fill.strokeWidth = density
            canvas.drawLine(at[0], at[1], mark[0], mark[1], fill)
            canvas.drawCircle(at[0], at[1], 3 * density, fill)
        }
        for ((id, _, mark) in marks) {
            fill.color = color(id)
            canvas.drawCircle(mark[0], mark[1], r, fill)
            canvas.drawText("$id", mark[0], mark[1] + 4 * density, font)
        }
    }
}
