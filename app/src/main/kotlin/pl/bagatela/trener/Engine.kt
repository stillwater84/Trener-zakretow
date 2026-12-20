package pl.bagatela.trener

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Linia pomiarowa w poprzek trasy. Kierunek w stopniach: 0 = północ, 90 = wschód. */
data class Gate(val lat: Double, val lng: Double, val heading: Double)

data class Corner(val id: Int, val start: Gate, val end: Gate)

/** Trasa nazwana od wyścigu. Zakręty kolejnych tras mają w historii numery 1–99, 101–199 i tak dalej. */
data class Course(val index: Int, val name: String, val place: String, val file: String, val corners: List<Corner> = emptyList()) {
    fun number(corner: Int) = corner - index * STEP

    fun title(corner: Int) = "$name ${number(corner)}"

    companion object {
        const val STEP = 100
    }
}

/** Jeden przejazd zakrętu. Prędkości w m/s, praca w dżulach (null = brak pomiaru mocy), vMin = najwolniejsze miejsce. */
data class Pass(
    val corner: Int,
    val epochMs: Long,
    val seconds: Double,
    val vIn: Double,
    val vOut: Double,
    val work: Double?,
    val vMin: Double? = null,
    val condition: Condition = Condition.DRY,
) {
    val watts: Double? get() = work?.let { it / seconds }
}

/** Warunki na trasie. Każde mają osobne normy i rekordy. */
enum class Condition(val code: Int, val label: String, val note: String, val clip: String) {
    DRY(0, "Sucho", "", "sucho"),
    WET(1, "Mokro", "", "mokro"),
    MUD(2, "Błoto", "", "bloto"),
    ICE(3, "Lód", "i śnieg", "lod"),
    ;

    companion object {
        fun of(code: Int?) = entries.firstOrNull { it.code == code } ?: DRY
    }
}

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
    const val RECENT = 10

    fun cost(p: Pass, usePower: Boolean): Double {
        val work = p.work
        if (!usePower || work == null) return p.seconds
        return p.seconds + (work + 0.5 * MASS_KG * (p.vIn * p.vIn - p.vOut * p.vOut)) / JOULES_PER_SECOND
    }

    /** Bilans w sekundach względem poprzedniego przejazdu, z wliczonym wysiłkiem. Minus = lepiej. */
    fun balance(p: Pass, prev: Pass): Double {
        val power = p.work != null && prev.work != null
        return cost(p, power) - cost(prev, power)
    }

    /** Jedno zdanie o tym, skąd wzięła się ocena. */
    fun reason(p: Pass, prev: Pass, verdict: Verdict): String {
        val out = (p.vOut - prev.vOut) * 3.6
        val mid = if (p.vMin != null && prev.vMin != null) (p.vMin - prev.vMin) * 3.6 else 0.0
        val work = if (p.work != null && prev.work != null) p.work - prev.work else 0.0
        return when (verdict) {
            Verdict.FIRST -> "Pierwszy zapisany przejazd."
            Verdict.SAME -> "Różnica za mała, żeby coś z niej wnioskować."
            Verdict.TOO_HOT -> "Szybszy wjazd nic nie dał. Zwolnij wcześniej i szybciej wyjedź."
            Verdict.WEAK -> when (cue(p, prev, verdict)) {
                "smielej_wjedz" -> "Wolniejszy wjazd, a w środku nie odrobione. Śmielej wjedź."
                "mniej_hamuj" -> "Za mocno zwolnione w środku zakrętu. Mniej hamuj."
                "szybciej_wyjedz" -> "Strata na wyjeździe. Szybciej wyjedź."
                "za_duzo_sily" -> "Więcej siły, a czas z tego nie skorzystał."
                else -> "Wolniej niż ostatnio w całym zakręcie."
            }
            Verdict.GOOD, Verdict.IDEAL -> when {
                out >= 1 -> "Zysk na wyjeździe: szybciej niż ostatnio."
                mid >= 1 -> "Więcej prędkości zachowane w środku zakrętu."
                work <= -400 -> "Podobny czas mniejszym wysiłkiem."
                else -> "Szybciej niż ostatnio w całym zakręcie."
            }
        }
    }

    /** Różnica prędkości, od której rada ma sens (km/h). */
    const val CUE_KMH = 2.0

    /**
     * Krótka rada głosowa po zakręcie: co poprawić. Dla lepszych i równych przejazdów zwykła ocena.
     * Kolejność: wjazd, środek, wyjazd, siła. Gdy przyczyny nie widać, zostaje „Słabo”.
     */
    fun cue(p: Pass, prev: Pass?, verdict: Verdict): String {
        if (prev == null || verdict != Verdict.WEAK) return verdict.clip
        val entry = (p.vIn - prev.vIn) * 3.6
        val mid = if (p.vMin != null && prev.vMin != null) (p.vMin - prev.vMin) * 3.6 else 0.0
        val exit = (p.vOut - prev.vOut) * 3.6
        val work = if (p.work != null && prev.work != null) p.work - prev.work else 0.0
        return when {
            entry <= -CUE_KMH && mid >= entry - 1 -> "smielej_wjedz"
            mid <= -CUE_KMH -> "mniej_hamuj"
            exit <= -CUE_KMH -> "szybciej_wyjedz"
            work >= 400 -> "za_duzo_sily"
            else -> verdict.clip
        }
    }

    /** history: wcześniejsze przejazdy tego zakrętu, od najstarszego. */
    fun judge(p: Pass, history: List<Pass>): Verdict {
        val prev = history.lastOrNull() ?: return Verdict.FIRST
        val power = p.work != null && prev.work != null
        val diff = balance(p, prev)
        val dt = p.seconds - prev.seconds
        if (diff >= THRESHOLD_S && p.vIn - prev.vIn >= HOT_ENTRY_MPS && dt > -0.7) return Verdict.TOO_HOT
        if (diff >= THRESHOLD_S) return Verdict.WEAK
        if (diff > -THRESHOLD_S) return Verdict.SAME
        val comparable = history.takeLast(RECENT).filter { !power || it.work != null }
        val best = comparable.minOf { cost(it, power) }
        return if (comparable.size >= 3 && cost(p, power) < best) Verdict.IDEAL else Verdict.GOOD
    }
}

/** Dostaje pozycję, prędkość i moc na żywo, oddaje gotowe przejazdy zakrętów. */
class CornerTracker(private val corners: List<Corner>) {
    private class Sample(val t: Double, val lat: Double, val lng: Double, val v: Double, val energy: Double)
    private class Open(val t: Double, val v: Double, val energy: Double, val power: Boolean, var vMin: Double)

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
                o.vMin = minOf(o.vMin, smooth)
                if (t - o.t > MAX_CORNER_S) open.remove(c.id)
            }
            crossing(c.start, before, now)?.let { f ->
                open[c.id] = Open(mix(before.t, now.t, f), mix(before.v, now.v, f), mix(before.energy, now.energy, f), hasPower, smooth)
            }
            val o = open[c.id] ?: continue
            crossing(c.end, before, now)?.let { f ->
                val te = mix(before.t, now.t, f)
                if (te > o.t + 1) {
                    open.remove(c.id)
                    // Postój w zakręcie (pieszy, auto, upadek): przejazd nic nie mówi o technice.
                    if (o.vMin >= STOP_MPS) {
                        val work = if (o.power && hasPower) mix(before.energy, now.energy, f) - o.energy else null
                        done += Pass(c.id, epochMs, te - o.t, o.v, mix(before.v, now.v, f), work, o.vMin)
                    }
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
        const val STOP_MPS = 4.0 / 3.6
    }
}

/** Zakręty trasy oraz ostatnie przejazdy każdego z nich, w zwykłym tekście. */
object Codec {
    fun courses(text: String): List<Course> = rows(text).map { Course(it[0].toInt(), it[1], it[2], it[3]) }

    fun corners(text: String, course: Int = 0): List<Corner> = rows(text).map { f ->
        val d = f.drop(1).map { it.toDouble() }
        Corner(f[0].toInt() + course * Course.STEP, Gate(d[0], d[1], d[2]), Gate(d[3], d[4], d[5]))
    }

    fun passes(text: String): List<Pass> = rows(text).mapNotNull { f ->
        runCatching {
            Pass(
                f[0].toInt(), f[1].toLong(), f[2].toDouble(), f[3].toDouble(), f[4].toDouble(), f[5].toDoubleOrNull(), f.getOrNull(6)?.toDoubleOrNull(),
                Condition.of(f.getOrNull(7)?.toIntOrNull()),
            )
        }.getOrNull()
    }

    fun line(p: Pass): String =
        listOf(p.corner, p.epochMs, p.seconds.r(), p.vIn.r(), p.vOut.r(), p.work?.r() ?: "-", p.vMin?.r() ?: "-", p.condition.code).joinToString(",")

    private fun Double.r() = Math.round(this * 1000) / 1000.0

    private fun rows(text: String) =
        text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.map { it.split(",") }.toList()
}

/** Norma, rekord i przejazdy z podziałem na dni. */
class CornerStats(val passes: List<Pass>) {
    val last = passes.last()
    val prev = passes.getOrNull(passes.size - 2)
    val verdicts = passes.indices.map { Judge.judge(passes[it], passes.take(it)) }
    val verdict = verdicts.last()
    val balance = prev?.let { Judge.balance(last, it) }

    /** Najkrótszy czas ze wszystkich zapisanych przejazdów. */
    val record = passes.minBy { it.seconds }

    /** Środkowy czas z ostatnich 10 przejazdów, od trzech w górę. */
    val norm: Double? = passes.takeLast(Judge.RECENT).map { it.seconds }.sorted().let {
        if (it.size < 3) null else (it[it.size / 2] + it[(it.size - 1) / 2]) / 2
    }
}

/** Pamięta 60 ostatnich przejazdów każdego zakrętu w każdych warunkach, a rekord zawsze. */
class History(initial: List<Pass>) {
    private val byCorner = HashMap<Int, ArrayList<Pass>>()

    init {
        initial.forEach { add(it) }
    }

    /** Wszystkie przejazdy zakrętu, od najstarszego. */
    fun of(corner: Int): List<Pass> = byCorner[corner]?.toList() ?: emptyList()

    /** Przejazdy zakrętu w danych warunkach, od najstarszego. */
    fun of(corner: Int, condition: Condition): List<Pass> = of(corner).filter { it.condition == condition }

    fun all(): List<Pass> = byCorner.values.flatten()

    fun add(p: Pass) {
        val list = byCorner.getOrPut(p.corner) { ArrayList() }
        list.add(p)
        list.sortBy { it.epochMs }
        val same = list.filter { it.condition == p.condition }
        if (same.size > KEEP) {
            val record = same.minBy { it.seconds }
            list.remove(if (same[0] === record) same[1] else same[0])
        }
    }

    /** Zamienia przejazd na inny (np. z nowymi warunkami). */
    fun replace(old: Pass, new: Pass) {
        val list = byCorner[old.corner] ?: return
        val i = list.indexOfFirst { it === old }
        if (i >= 0) list[i] = new
    }

    fun text(): String = byCorner.toSortedMap().values.flatten().joinToString("\n") { Codec.line(it) }

    companion object {
        const val KEEP = 60
    }
}

/**
 * Wybór warunków w trakcie dnia. Ostatnie kółko, czyli najnowszy przejazd każdego zakrętu
 * od początku dnia albo od poprzedniego wyboru, dostaje nowe warunki i staje się wzorcem.
 */
object Calibration {
    /** Zmiany do zrobienia: para (było, będzie). */
    fun lastLap(passes: List<Pass>, since: Long, condition: Condition): List<Pair<Pass, Pass>> =
        passes.filter { it.epochMs >= since }.groupBy { it.corner }.values
            .map { list -> list.maxBy { it.epochMs } }
            .filter { it.condition != condition }
            .map { it to it.copy(condition = condition) }

    /** Czy w tych warunkach był już jakiś przejazd przed tą zmianą. */
    fun firstTime(passes: List<Pass>, condition: Condition) = passes.none { it.condition == condition }
}

/** Zlicza oceny z jednego kółka i układa z nich podsumowanie po ostatnim zakręcie. */
class LapSummary(private val lastCorner: Int) {
    private class Seen(val verdict: Verdict, val balance: Double?, val cue: String)

    private val seen = LinkedHashMap<Int, Seen>()

    /** Nazwy nagrań do odtworzenia po kolei albo null, gdy kółko trwa lub było niepełne. */
    fun add(corner: Int, v: Verdict, balance: Double? = null, cue: String = v.clip): List<String>? {
        if (seen.keys.any { it >= corner }) seen.clear()
        seen[corner] = Seen(v, balance, cue)
        if (corner != lastCorner) return null
        val result = if (seen.values.count { it.verdict != Verdict.FIRST } < lastCorner * 3 / 4) null else {
            val good = seen.values.count { it.verdict == Verdict.GOOD || it.verdict == Verdict.IDEAL }
            val weak = seen.values.count { it.verdict == Verdict.WEAK || it.verdict == Verdict.TOO_HOT }
            listOf("kolko", "dobrze", "n$good", "slabo", "n$weak") + task()
        }
        seen.clear()
        return result
    }

    /** Jedno zadanie na następne kółko: zakręt z największą stratą i rada do niego. */
    private fun task(): List<String> {
        val (corner, worst) = seen.entries
            .filter { (n, s) -> (s.verdict == Verdict.WEAK || s.verdict == Verdict.TOO_HOT) && n <= MAX_NUMBER }
            .maxByOrNull { it.value.balance ?: 0.0 }?.toPair() ?: return emptyList()
        return listOf("do_poprawy", "n$corner") + if (worst.cue == Verdict.WEAK.clip) emptyList() else listOf(worst.cue)
    }

    companion object {
        /** Tyle liczb jest nagranych. */
        const val MAX_NUMBER = 22
    }
}

/** Sekundy mocnej jazdy (Z5–Z7), liczone tak jak w Intervals: każda sekunda z mocą powyżej progu. */
class HardTime(var seconds: Double = 0.0) {
    private var lastAt = -1e9
    private var lastWatts = 0.0

    /** Zwraca true, gdy czas urósł. */
    fun onPower(watts: Double?, now: Double, threshold: Double, recording: Boolean): Boolean {
        val dt = minOf(now - lastAt, MAX_HOLD_S)
        val grows = recording && lastWatts > threshold && dt > 0
        if (grows) seconds += dt
        lastAt = now
        lastWatts = if (recording) watts ?: 0.0 else 0.0
        return grows
    }

    companion object {
        const val MAX_HOLD_S = 3.0
    }
}

/** Limit mocnych minut zapisany w planie. */
object Budget {
    /** Limit zero (np. po infekcji) nie ma krzyczeć od jednej mocniejszej sekundy. */
    const val MIN_ALARM_S = 30

    private val inText = Regex("Z5\\s*[–—-]\\s*Z7\\s*≤\\s*(\\d+):(\\d{2})")
    private val inName = Regex("Z5\\+\\s*≤\\s*(\\d+)\\s*min")
    private val old = Regex("(\\d+)\\s*mocnych minut")

    fun seconds(name: String, description: String): Int? {
        inText.find(description)?.let { return it.groupValues[1].toInt() * 60 + it.groupValues[2].toInt() }
        return (inName.find(name) ?: old.find(description))?.let { it.groupValues[1].toInt() * 60 }
    }

    enum class Level { NONE, OK, NEAR, OVER }

    fun level(used: Double, limit: Int?): Level {
        if (limit == null) return Level.NONE
        val alarm = maxOf(limit, MIN_ALARM_S)
        return if (used >= alarm) Level.OVER else if (limit > 0 && used >= 0.8 * limit) Level.NEAR else Level.OK
    }

    /** Nagranie do odtworzenia, gdy właśnie minięto połowę albo cały limit. */
    fun clip(before: Double, after: Double, limit: Int?): String? {
        if (limit == null) return null
        val alarm = maxOf(limit, MIN_ALARM_S).toDouble()
        if (before < alarm && after >= alarm) return "limit"
        return if (limit >= 120 && before < limit / 2.0 && after >= limit / 2.0) "polowa" else null
    }
}
