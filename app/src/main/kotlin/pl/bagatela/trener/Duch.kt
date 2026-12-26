package pl.bagatela.trener

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Duch: Twoje najlepsze kółko na tej trasie i w tym kierunku, czas co 100 m.
 * Trener mówi co kilometr, ile zyskujesz albo tracisz.
 */
class Ghost(private val length: Double) {
    private val times = ArrayList<Double>()
    private var start: Double? = null
    private var at = 0.0
    private var then = 0.0

    val running: Boolean get() = start != null

    fun begin(startedAt: Double) {
        times.clear()
        start = startedAt
        at = 0.0
        then = startedAt
    }

    fun abort() {
        start = null
        times.clear()
    }

    /** Zwraca numer kilometra, gdy właśnie minął. */
    fun pass(progress: Double, now: Double): Int? {
        val from = start ?: return null
        val step = progress - at
        // Skrót, zawrócenie albo zgubiony GPS: takie kółko się nie liczy.
        if (step > 90 || step < -40) {
            abort()
            return null
        }
        if (step <= 0) return null
        var km: Int? = null
        while ((times.size + 1) * CELL <= progress) {
            val mark = (times.size + 1) * CELL
            times += then + (mark - at) / step * (now - then) - from
            if (times.size % 10 == 0) km = times.size / 10
        }
        at = progress
        then = now
        return km
    }

    /** Czas odcinka do kilometra km. */
    fun time(km: Int): Double? = times.getOrNull(km * 10 - 1)

    /** Linia mety: czasy co 100 m, na końcu całe kółko. Null, gdy kółko było niepełne. */
    fun finish(over: Double, now: Double): DoubleArray? {
        val from = start ?: return null
        val left = length - at
        if (left > 90 || times.size < (length / CELL).toInt() - 1) return null
        val end = then + left / maxOf(left + over, 1.0) * (now - then)
        while ((times.size + 1) * CELL <= length) times += end - from
        return (times + (end - from)).toDoubleArray()
    }

    companion object {
        const val CELL = 100.0

        fun key(course: Int, forward: Boolean) = course * 2 + if (forward) 1 else 0

        /** Wiersz: trasa, kierunek (1 = w przód), kiedy (ms), sekundy co 100 m i całe kółko. */
        fun parse(text: String): Map<Int, DoubleArray> = text.lines().filter { it.isNotBlank() && !it.startsWith("#") }.mapNotNull { row ->
            runCatching {
                val f = row.trim().split(",")
                key(f[0].toInt(), f[1] == "1") to f.drop(3).map { it.toDouble() }.toDoubleArray()
            }.getOrNull()
        }.toMap()

        fun text(bests: Map<Int, DoubleArray>, epochMs: Long): String = bests.entries.joinToString("\n") { (k, t) ->
            (listOf(k / 2, k % 2, epochMs) + t.map { (it * 10).roundToInt() / 10.0 }).joinToString(",")
        }

        /** „Szybciej o trzy sekundy”. Różnicy ponad 40 s nie ma co ogłaszać. */
        fun clips(diff: Double): List<String> {
            val s = abs(diff).roundToInt()
            return when {
                s == 0 -> listOf("rowno_z_rekordem")
                s > Voice.SECONDS_MAX -> emptyList()
                else -> listOf(if (diff < 0) "szybciej_o" else "wolniej_o", "s$s")
            }
        }
    }
}
