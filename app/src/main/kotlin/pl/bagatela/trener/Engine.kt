package pl.bagatela.trener

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Linia pomiarowa w poprzek trasy. Kierunek w stopniach: 0 = północ, 90 = wschód. */
data class Gate(val lat: Double, val lng: Double, val heading: Double)

data class Corner(val id: Int, val start: Gate, val end: Gate)

/** Jeden przejazd zakrętu. Prędkości w m/s, praca w dżulach (null = brak pomiaru mocy). */
data class Pass(val corner: Int, val epochMs: Long, val seconds: Double, val vIn: Double, val vOut: Double, val work: Double?)

enum class Verdict(val clip: String, val label: String) {
    IDEAL("idealnie", "idealnie"),
    GOOD("dobrze", "dobrze"),
    SAME("rowno", "bez zmian"),
    WEAK("slabo", "słabo"),
    TOO_HOT("za_ostro", "za ostro"),
    FIRST("zapisany", "zapisany"),
}

/**
 * Koszt zakrętu w sekundach: czas + energia zużyta w zakręcie.
 * Energia = praca na pedałach + energia ruchu na wjeździe - energia ruchu na wyjeździe.
 * Dzięki temu samo mocniejsze depnięcie nie udaje lepszej techniki, a hamowanie kosztuje.
 */
object Judge {
    const val MASS_KG = 90.0
    const val JOULES_PER_SECOND = 400.0
    const val THRESHOLD_S = 1.5
    const val HOT_ENTRY_MPS = 3.0 / 3.6

    fun cost(p: Pass, usePower: Boolean): Double {
        val work = p.work
        if (!usePower || work == null) return p.seconds
        return p.seconds + (work + 0.5 * MASS_KG * (p.vIn * p.vIn - p.vOut * p.vOut)) / JOULES_PER_SECOND
    }

    /** history: wcześniejsze przejazdy tego zakrętu, od najstarszego. */
    fun judge(p: Pass, history: List<Pass>): Verdict {
        val prev = history.lastOrNull() ?: return Verdict.FIRST
        val power = p.work != null && prev.work != null
        val diff = cost(p, power) - cost(prev, power)
        val dt = p.seconds - prev.seconds
        if (diff >= THRESHOLD_S && p.vIn - prev.vIn >= HOT_ENTRY_MPS && dt > -0.7) return Verdict.TOO_HOT
        if (diff >= THRESHOLD_S) return Verdict.WEAK
        if (diff > -THRESHOLD_S) return Verdict.SAME
        val comparable = history.filter { !power || it.work != null }
        val best = comparable.minOf { cost(it, power) }
        return if (comparable.size >= 3 && cost(p, power) < best) Verdict.IDEAL else Verdict.GOOD
    }
}

/** Dostaje pozycję, prędkość i moc na żywo, oddaje gotowe przejazdy zakrętów. */
class CornerTracker(private val corners: List<Corner>) {
    private class Sample(val t: Double, val lat: Double, val lng: Double, val v: Double, val energy: Double)
    private class Open(val t: Double, val v: Double, val energy: Double, val power: Boolean)

    private var last: Sample? = null
    private var prevV = -1.0
    private val open = HashMap<Int, Open>()
    private var speed = 0.0
    private var watts: Double? = null
    private var wattsAt = -1e9
    private var energy = 0.0

    fun onSpeed(mps: Double) {
        speed = mps
    }

    fun onPower(w: Double?, t: Double) {
        watts = w
        if (w != null) wattsAt = t
    }

    /** Pauza albo utrata GPS: rozpoczęte zakręty przepadają. */
    fun reset() {
        last = null
        prevV = -1.0
        open.clear()
    }

    /** t w sekundach, rosnąco. */
    fun onLocation(lat: Double, lng: Double, t: Double, epochMs: Long): List<Pass> {
        val before = last
        val dt = if (before == null) 0.0 else t - before.t
        if (dt < 0.2 && before != null) return emptyList()
        if (dt > MAX_GAP_S) open.clear()
        val hasPower = watts != null && t - wattsAt < 5.0
        if (hasPower && dt <= MAX_GAP_S) energy += watts!! * dt
        val smooth = if (prevV < 0) speed else (prevV + speed) / 2
        prevV = speed
        val now = Sample(t, lat, lng, smooth, energy)
        last = now
        if (before == null || dt > MAX_GAP_S) return emptyList()

        val done = ArrayList<Pass>()
        for (c in corners) {
            open[c.id]?.let { o ->
                if (t - o.t > MAX_CORNER_S) open.remove(c.id)
            }
            crossing(c.start, before, now)?.let { f ->
                open[c.id] = Open(mix(before.t, now.t, f), mix(before.v, now.v, f), mix(before.energy, now.energy, f), hasPower)
            }
            val o = open[c.id] ?: continue
            crossing(c.end, before, now)?.let { f ->
                val te = mix(before.t, now.t, f)
                if (te > o.t + 1) {
                    open.remove(c.id)
                    val work = if (o.power && hasPower) mix(before.energy, now.energy, f) - o.energy else null
                    done += Pass(c.id, epochMs, te - o.t, o.v, mix(before.v, now.v, f), work)
                }
            }
        }
        return done
    }

    private fun mix(a: Double, b: Double, f: Double) = a + (b - a) * f

    /** Ułamek odcinka a-b, na którym przecięto linię we właściwym kierunku, albo null. */
    private fun crossing(g: Gate, a: Sample, b: Sample): Double? {
        val kx = 111320.0 * cos(Math.toRadians(g.lat))
        val ux = sin(Math.toRadians(g.heading))
        val uy = cos(Math.toRadians(g.heading))
        val ax = (a.lng - g.lng) * kx
        val ay = (a.lat - g.lat) * 110574.0
        val bx = (b.lng - g.lng) * kx
        val by = (b.lat - g.lat) * 110574.0
        val da = ax * ux + ay * uy
        val db = bx * ux + by * uy
        if (da >= 0 || db < 0) return null
        val f = -da / (db - da)
        val side = mix(-ax * uy + ay * ux, -bx * uy + by * ux, f)
        return if (abs(side) <= GATE_HALF_WIDTH_M) f else null
    }

    companion object {
        const val MAX_GAP_S = 4.0
        const val MAX_CORNER_S = 35.0
        const val GATE_HALF_WIDTH_M = 15.0
    }
}

/** Zakręty trasy oraz ostatnie przejazdy każdego z nich, w zwykłym tekście. */
object Codec {
    fun corners(text: String): List<Corner> = rows(text).map { f ->
        val d = f.drop(1).map { it.toDouble() }
        Corner(f[0].toInt(), Gate(d[0], d[1], d[2]), Gate(d[3], d[4], d[5]))
    }

    fun passes(text: String): List<Pass> = rows(text).mapNotNull { f ->
        runCatching {
            Pass(f[0].toInt(), f[1].toLong(), f[2].toDouble(), f[3].toDouble(), f[4].toDouble(), f[5].toDoubleOrNull())
        }.getOrNull()
    }

    fun line(p: Pass): String =
        listOf(p.corner, p.epochMs, p.seconds.r(), p.vIn.r(), p.vOut.r(), p.work?.r() ?: "-").joinToString(",")

    private fun Double.r() = Math.round(this * 1000) / 1000.0

    private fun rows(text: String) =
        text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.map { it.split(",") }.toList()
}

/** Pamięta 10 ostatnich przejazdów każdego zakrętu. Stare wypadają same. */
class History(initial: List<Pass>) {
    private val byCorner = HashMap<Int, ArrayDeque<Pass>>()

    init {
        initial.forEach { add(it) }
    }

    fun of(corner: Int): List<Pass> = byCorner[corner]?.toList() ?: emptyList()

    fun add(p: Pass) {
        val q = byCorner.getOrPut(p.corner) { ArrayDeque() }
        q.addLast(p)
        while (q.size > KEEP) q.removeFirst()
    }

    fun text(): String = byCorner.toSortedMap().values.flatten().joinToString("\n") { Codec.line(it) }

    companion object {
        const val KEEP = 10
    }
}

/** Zlicza oceny z jednego kółka i układa z nich podsumowanie po ostatnim zakręcie. */
class LapSummary(private val lastCorner: Int) {
    private val seen = LinkedHashMap<Int, Verdict>()

    /** Nazwy nagrań do odtworzenia po kolei albo null, gdy kółko trwa lub było niepełne. */
    fun add(corner: Int, v: Verdict): List<String>? {
        if (seen.keys.any { it >= corner }) seen.clear()
        seen[corner] = v
        if (corner != lastCorner) return null
        val result = if (seen.values.count { it != Verdict.FIRST } < lastCorner * 3 / 4) null else {
            val good = seen.values.count { it == Verdict.GOOD || it == Verdict.IDEAL }
            val weak = seen.values.count { it == Verdict.WEAK || it == Verdict.TOO_HOT }
            listOf("kolko", "dobrze", "n$good", "slabo", "n$weak")
        }
        seen.clear()
        return result
    }
}
