package pl.bagatela.trener

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow

/** Co robi trener: ocenia zakręty albo pilnuje mocy. */
enum class Mode(val code: Int, val label: String, val clip: String) {
    CORNERS(0, "Zakręty", "tryb_zakrety"),
    POWER(1, "Moc", "tryb_moc"),
    ;

    companion object {
        fun of(code: Int?) = entries.firstOrNull { it.code == code } ?: CORNERS
    }
}

/** Możliwości kolarza z Intervals: próg mocy (W), tętno progowe i zapas pracy ponad próg, W′ (J). */
data class Rider(val ftp: Double, val lthr: Double, val reserve: Double) {
    companion object {
        val DEFAULT = Rider(285.0, 177.0, 20_000.0)
    }
}

/**
 * Rozkład mocy na trasie. Pod górę wat daje najwięcej czasu, z górki najmniej,
 * więc cel zależy od nachylenia, a całość ma dać zaplanowaną średnią kółka.
 */
object Pacing {
    private fun curve(x: Double, vararg p: Pair<Double, Double>): Double {
        if (x <= p.first().first) return p.first().second
        for (i in 1 until p.size) if (x <= p[i].first) {
            val (a, b) = p[i - 1] to p[i]
            return a.second + (b.second - a.second) * (x - a.first) / (b.first - a.first)
        }
        return p.last().second
    }

    /** Cel względem płaskiego: 1 na równym, więcej pod górę, mniej z górki. */
    fun factor(grade: Double) = curve(grade, -3.0 to 0.55, -2.0 to 0.65, -1.0 to 0.86, 0.0 to 1.0, 2.0 to 1.10, 4.0 to 1.25)

    /** Typowa prędkość (km/h) z wyścigu 15.11, do policzenia, ile czasu zajmuje dany kawałek. */
    fun speed(grade: Double) = curve(grade, -4.0 to 33.0, -2.0 to 31.0, 0.0 to 28.0, 2.0 to 24.5, 5.0 to 16.0)

    /** Średnia moc w zakrętach i na zjazdach względem średniej kółka, z jazd na Bagateli. */
    const val CORNER = 0.97
    const val DESCENT = 0.57
    const val CORNER_KMH = 22.5

    /** Moc odczuwana (NP) jest na takiej trasie o tyle wyższa od średniej. */
    const val VARIABILITY = 1.08

    /** Stosunek celu na płaskim do średniej kółka, gdy trasy nie znam. */
    const val UNKNOWN = 1.05
}

/** Cel mocy w tej chwili. low = null: tylko pułap, trener nigdy nie popędza. HARD: target to średnia całego kółka. */
data class Goal(val kind: Kind, val low: Double?, val high: Double, val target: Double) {
    enum class Kind {
        /** Krok treningu uruchomionego na Karoo. */
        WORKOUT,

        /** Mocna jazda: wyścig, mocne kółko z planu albo jazda bez planu. */
        HARD,

        /** Spokojny dzień w planie. */
        EASY,
    }

    companion object {
        const val RACE = 0.97
        const val EASY_IF = 0.76
        const val EASY_TOP = 0.90

        /** Cel od najdokładniejszego: krok treningu na Karoo, potem plan dnia, na końcu próg. */
        fun pick(step: Step?, plan: DayPlan?, rider: Rider): Goal {
            if (step != null) {
                val push = step.middle >= 0.65 * rider.ftp
                return Goal(Kind.WORKOUT, if (push) step.low * 0.97 else null, step.high * 1.05 + 5, step.middle)
            }
            val easy = plan?.ifMax != null && plan.ifMax <= EASY_IF && plan.hardPercent == null
            if (easy) return Goal(Kind.EASY, null, rider.ftp * EASY_TOP, rider.ftp * EASY_TOP)
            // Procent z planu to wysiłek (NP). Średnia kółka jest niższa, bo po drodze są zjazdy.
            val target = rider.ftp / Pacing.VARIABILITY * when {
                plan?.race == true -> RACE
                plan?.hardPercent != null -> plan.hardPercent / 100
                else -> 1.0
            }
            return Goal(Kind.HARD, target * 0.90, target * 1.20, target)
        }
    }
}

/** Zakres mocy z trwającego kroku treningu, w watach. */
data class Step(val low: Double, val high: Double) {
    val middle: Double get() = (low + high) / 2

    companion object {
        /** Karoo podaje zakres albo samą wartość (wtedy min i max to 0). Stan 1 = trening trwa. */
        fun of(state: Int?, value: Double?, min: Double?, max: Double?): Step? {
            if (state != 1) return null
            if (min != null && max != null && max > 0 && max > min) return Step(maxOf(min, 0.0), max)
            val v = value?.takeIf { it > 0 } ?: return null
            return Step(v * 0.95, v * 1.05)
        }
    }
}

/** Wskazówki dla trenera mocy z opisu treningu w Intervals. */
object Hints {
    private val limit = Regex("IF\\s*≤\\s*(\\d)[,.](\\d{1,2})")
    private val step = Regex("^-\\s*(?:(\\d+)h)?(?:(\\d+)m)?(?:(\\d+)s)?\\s+(\\d+)(?:%?\\s*-\\s*(\\d+))?%")

    fun ifMax(description: String): Double? = limit.find(description)?.let { "${it.groupValues[1]}.${it.groupValues[2]}".toDouble() }

    /** Najdłuższy mocny kawałek treningu (od 5 min, 80–106% progu), środek zakresu w procentach. */
    fun hardPercent(description: String): Double? = description.lines().mapNotNull { line ->
        val g = step.find(line.trim())?.groupValues ?: return@mapNotNull null
        val seconds = (g[1].toIntOrNull() ?: 0) * 3600 + (g[2].toIntOrNull() ?: 0) * 60 + (g[3].toIntOrNull() ?: 0)
        val low = g[4].toDouble()
        val middle = (low + (g[5].toDoubleOrNull() ?: low)) / 2
        if (seconds < 300 || low < 80 || middle > 106) null else seconds to middle
    }.maxByOrNull { it.first }?.second
}

/** Prosta: od wyjazdu z zakrętu do dojazdu do następnego. toEnd w metrach, null poza znaną trasą. */
data class Place(val corner: Int, val forward: Boolean, val toEnd: Double?)

/** Znana trasa jako pętla z zakrętami. Działa w obu kierunkach. */
class Track(val index: Int, map: String, corners: List<Corner>, profile: String? = null) {
    private val lat0: Double
    private val kx: Double
    private val xs: DoubleArray
    private val ys: DoubleArray
    private val cum: DoubleArray
    val length: Double
    private val apexes: List<Pair<Int, Double>>
    private var last: Double? = null
    private var lastAt = -1e9
    private var anchor = 0.0
    private var direction = 0

    /** Czy właśnie minięto linię startu i mety (początek śladu). */
    var crossedLine = false
        private set

    init {
        val points = map.lines().filter { it.startsWith("t,") }.map { row -> row.split(",").let { it[1].toDouble() to it[2].toDouble() } }
        lat0 = points[0].first
        kx = 111320.0 * cos(Math.toRadians(lat0))
        xs = DoubleArray(points.size) { points[it].second * kx }
        ys = DoubleArray(points.size) { points[it].first * KY }
        cum = DoubleArray(points.size + 1)
        for (i in points.indices) {
            val j = (i + 1) % points.size
            cum[i + 1] = cum[i] + hypot(xs[j] - xs[i], ys[j] - ys[i])
        }
        length = cum.last()
        // Linia startu pomiaru leży 45 m przed zakrętem.
        apexes = corners.map { it.id to (project(it.start.lat, it.start.lng, null).first + BEFORE_M) % length }.sortedBy { it.second }
    }

    /** Miejsce na pętli w metrach i odległość od śladu. */
    private fun project(lat: Double, lng: Double, near: Double?): Pair<Double, Double> {
        val x = lng * kx
        val y = lat * KY
        var best = 0.0 to 1e9
        var score = 1e9
        for (i in xs.indices) {
            val j = (i + 1) % xs.size
            val dx = xs[j] - xs[i]
            val dy = ys[j] - ys[i]
            val l2 = dx * dx + dy * dy
            val f = if (l2 == 0.0) 0.0 else (((x - xs[i]) * dx + (y - ys[i]) * dy) / l2).coerceIn(0.0, 1.0)
            val off = hypot(x - xs[i] - f * dx, y - ys[i] - f * dy)
            val at = cum[i] + f * (cum[i + 1] - cum[i])
            // Trasa mija samą siebie, więc liczy się też ciągłość jazdy.
            val s = off + if (near == null) 0.0 else 0.3 * minOf(abs(signed(near, at)), 100.0)
            if (s < score) {
                score = s
                best = at to off
            }
        }
        return best
    }

    /** Droga z a do b po pętli, od −połowy do +połowy długości. */
    private fun signed(a: Double, b: Double): Double {
        val d = ((b - a) % length + length) % length
        return if (d > length / 2) d - length else d
    }

    /** null = poza trasą. */
    fun locate(lat: Double, lng: Double, now: Double): On? {
        crossedLine = false
        val fresh = now - lastAt < 10
        val before = last.takeIf { fresh }
        val (at, off) = project(lat, lng, before)
        if (off > OFF_M) return null
        if (before == null) {
            anchor = at
            direction = 0
        } else {
            val step = signed(anchor, at)
            if (abs(step) >= 12) {
                direction = if (step > 0) 1 else -1
                anchor = at
            }
            crossedLine = abs(signed(before, at)) < 60 && abs(before - at) > length / 2
        }
        last = at
        lastAt = now
        if (direction == 0) return On(null, null, Pacing.UNKNOWN)
        val forward = direction > 0
        return On(straight(at, forward), grade(at, forward), if (forward) ahead else back)
    }

    /** Wynik locate: na trasie; place = null w zakręcie. ratio = cel na płaskim do średniej kółka. */
    class On(val place: Place?, val grade: Double?, val ratio: Double)

    private val heights: List<Double> = profile?.lines()?.mapNotNull { it.trim().toDoubleOrNull() } ?: emptyList()

    /** Nachylenie z profilu trasy w procentach, w kierunku jazdy. */
    fun grade(at: Double, forward: Boolean): Double? {
        val n = heights.size
        if (n < 10) return null
        val cell = length / n
        fun height(m: Double): Double {
            val x = ((m / cell - 0.5) % n + n) % n
            val i = x.toInt()
            return heights[i] + (heights[(i + 1) % n] - heights[i]) * (x - i)
        }
        val g = (height(at + 40) - height(at - 40)) / 80 * 100
        return if (forward) g else -g
    }

    private val ahead by lazy { ratio(true) }
    private val back by lazy { ratio(false) }

    /** Ile musi wynosić cel na płaskim, żeby całe kółko ze zjazdami i zakrętami dało zadaną średnią. */
    fun ratio(forward: Boolean): Double {
        if (heights.isEmpty()) return Pacing.UNKNOWN
        var fixed = 0.0
        var steered = 0.0
        var time = 0.0
        var m = 0.0
        while (m < length) {
            val g = grade(m, forward)!!
            val corner = straight(m, forward) == null
            val dt = 1 / if (corner) Pacing.CORNER_KMH else Pacing.speed(g)
            time += dt
            if (corner) fixed += Pacing.CORNER * dt else if (g < PowerCoach.DOWNHILL) fixed += Pacing.DESCENT * dt else steered += Pacing.factor(g) * dt
            m += 10
        }
        return (time - fixed) / steered
    }

    fun straight(at: Double, forward: Boolean): Place? {
        fun ahead(m: Double) = ((if (forward) m - at else at - m) % length + length) % length
        val next = apexes.minBy { ahead(it.second) }
        val previous = apexes.maxBy { ahead(it.second) }
        val since = length - ahead(previous.second)
        val toEnd = ahead(next.second) - BEFORE_M
        if (since < AFTER_M || toEnd < 0) return null
        if (since - AFTER_M + toEnd < SHORT_M) return null
        return Place(previous.first, forward, toEnd)
    }

    /** Ile prostych wartych pilnowania ma kółko. */
    val straights: Int by lazy {
        apexes.indices.count { i ->
            val gap = ((apexes[(i + 1) % apexes.size].second - apexes[i].second) % length + length) % length
            gap - BEFORE_M - AFTER_M >= SHORT_M
        }
    }

    companion object {
        const val BEFORE_M = 45.0
        const val AFTER_M = 35.0
        const val SHORT_M = 70.0
        const val OFF_M = 25.0
        private const val KY = 110574.0
    }
}

enum class Advice(val label: String, val clip: String) {
    PUSH("MOCNIEJ", "mocniej"),
    HOLD("TRZYMAJ", "trzymaj"),
    EASE("LŻEJ", "lzej"),
    CORNER("ZAKRĘT", ""),
    WAIT("czekam", ""),
}

/** Jedna przejechana prosta: średnia moc i szacowana strata do mocy docelowej. */
data class Straight(val corner: Int, val forward: Boolean, val seconds: Double, val watts: Double, val target: Double) {
    /** W terenie przy ok. 27 km/h prędkość rośnie mniej więcej jak moc do potęgi 0,55. To szacunek. */
    val loss: Double get() = if (watts >= target) 0.0 else seconds * (1 - (maxOf(watts, 1.0) / target).pow(0.55))
}

/** Podsumowanie kółka na znanej trasie z trybu mocy. */
data class LapReport(val epochMs: Long, val straights: List<Straight>) {
    val watts: Double get() = straights.sumOf { it.watts * it.seconds } / straights.sumOf { it.seconds }
    val loss: Double get() = straights.sumOf { it.loss }
    val worst: Straight? get() = straights.maxByOrNull { it.loss }?.takeIf { it.loss >= 1.0 }

    /** Druga połowa wyraźnie słabsza po starcie ponad normę: spalony początek. */
    val burned: Boolean get() {
        val half = straights.sumOf { it.seconds } / 2
        var t = 0.0
        val (a, b) = straights.partition { s -> (t < half).also { t += s.seconds } }
        if (a.isEmpty() || b.isEmpty()) return false
        // Udział celu, nie waty, bo cel zależy od nachylenia.
        fun part(l: List<Straight>) = l.sumOf { it.watts * it.seconds } / l.sumOf { it.target * it.seconds }
        return part(a) > 1.05 && part(b) < 0.88 * part(a)
    }

    /** Nagrania po kółku: jedna rzecz do poprawy. */
    fun clips(): List<String> {
        val w = worst
        return listOf("kolko") + when {
            burned -> listOf("mocny_poczatek")
            w != null && w.corner % Course.STEP <= LapSummary.MAX_NUMBER -> listOf("rezerwa", "n${w.corner % Course.STEP}")
            else -> listOf("rowne_proste")
        }
    }

    fun text(): String = "$epochMs;" + straights.joinToString("|") {
        listOf(it.corner, if (it.forward) 1 else 0, it.seconds.toInt(), it.watts.toInt(), it.target.toInt()).joinToString(",")
    }

    companion object {
        fun parse(line: String): LapReport? = runCatching {
            val (at, rows) = line.trim().split(";")
            LapReport(at.toLong(), rows.split("|").map { r -> r.split(",").let { Straight(it[0].toInt(), it[1] == "1", it[2].toDouble(), it[3].toDouble(), it[4].toDouble()) } })
        }.getOrNull()
    }
}

/** To, co trener mocy pokazuje na kafelku. */
data class PowerView(val advice: Advice, val watts: Int, val goal: Goal, val heart: Int?, val target: Int = goal.target.toInt())

/**
 * Trener mocy. Porównuje moc z ostatnich sekund z celem i mówi „mocniej” albo „lżej”.
 * W zakrętach i na zjazdach nie popędza: tam się odpoczywa. Pilnuje trzech rzeczy naraz:
 * - mocy (średnia z 6 s, żeby nie reagować na każde depnięcie),
 * - tętna (powyżej progowego nie dokłada, bo tętno mówi z opóźnieniem o tym, co już się stało),
 * - paliwa, czyli zapasu pracy ponad próg, który pali się na zrywach i odnawia na odpuszczeniu.
 * Bez treningu na Karoo włącza się sam, gdy zaczyna się mocna jazda, więc na dojeździe jest cicho.
 */
class PowerCoach(private val tracks: List<Track>) {
    var rider = Rider.DEFAULT
        set(value) {
            if (value.reserve != field.reserve) fuel = fuel / field.reserve * value.reserve
            field = value
        }

    var goal = Goal.pick(null, null, Rider.DEFAULT)
        set(value) {
            // Nowy krok treningu: chwila na zmianę biegu i tempa, zanim padnie uwaga.
            if (value != field) {
                enteredAt = maxOf(enteredAt, lastTick)
                spoken = 0
                corrected = false
                candidate = Advice.WAIT
            }
            field = value
        }

    private val power = ArrayDeque<DoubleArray>()
    private var watts = 0.0
    private var powerAt = -1e9
    private var heart = 0.0
    private var heartAt = -1e9
    private var hotSince: Double? = null
    private var grade = 0.0
    private var gradeAt = -1e9
    var fuel = rider.reserve
        private set
    private var tired = false
    private var lastTick = -1e9

    var armed = false
        private set
    var advice = Advice.WAIT
        private set

    /** Średnia moc z ostatnich sekund. */
    var recent = 0.0
        private set

    /** Cel dla miejsca, w którym jesteś: średnia z tych samych 6 s co moc. */
    var aim = goal.target
        private set
    private val aims = ArrayDeque<DoubleArray>()
    private var aimWork = 0.0
    private var spot = goal.target

    private var here: Place? = null
    private var enteredAt = -1e9
    private var work = 0.0
    private var worked = 0.0
    private var candidate = Advice.WAIT
    private var candidateAt = 0.0
    private var spoken = 0
    private var corrected = false
    private var saidAt = -1e9
    private var previous: DoubleArray? = null
    private val headings = ArrayDeque<DoubleArray>()
    private val lap = ArrayList<Straight>()

    /** Ostatnie zamknięte kółko, do zapisania. */
    var finished: LapReport? = null

    val fuelPart: Double get() = fuel / rider.reserve

    fun view(now: Double) = PowerView(
        if (now - lastTick > 5) Advice.WAIT else advice,
        recent.toInt(), goal, if (now - heartAt < 5) heart.toInt() else null, aim.toInt(),
    )

    fun onHeart(bpm: Double?, now: Double) {
        if (bpm == null || bpm < 30) return
        heart = bpm
        heartAt = now
        if (bpm >= rider.lthr) hotSince = hotSince ?: now else if (bpm < rider.lthr - 2) hotSince = null
    }

    fun onGrade(percent: Double?, now: Double) {
        if (percent == null) return
        grade = percent
        gradeAt = now
    }

    private fun downhill(now: Double) = now - gradeAt < 5 && grade < DOWNHILL

    fun onPower(w: Double?, now: Double) {
        if (w == null) return
        val dt = now - powerAt
        if (dt in 0.05..3.0) {
            // Ponad próg paliwo ubywa wprost, poniżej wraca tym wolniej, im pełniejszy bak.
            val over = watts - rider.ftp
            fuel = (fuel - if (over > 0) over * dt else over * dt * (1 - fuel / rider.reserve)).coerceIn(0.0, rider.reserve)
            if (here != null && !downhill(now)) {
                work += watts * dt
                worked += dt
                aimWork += spot * dt
            }
        }
        if (fuelPart < 0.15) tired = true else if (fuelPart > 0.35) tired = false
        watts = w
        powerAt = now
        power.addLast(doubleArrayOf(now, w))
        while (now - power.first()[0] > 60) power.removeFirst()
    }

    private fun mean(seconds: Double, now: Double): Double {
        val list = power.filter { now - it[0] < seconds }
        return if (list.isEmpty()) 0.0 else list.sumOf { it[1] } / list.size
    }

    /** Pauza albo zmiana trybu: rozpoczęta prosta i kółko przepadają, paliwo zostaje. */
    fun reset() {
        armed = false
        advice = Advice.WAIT
        here = null
        previous = null
        headings.clear()
        aims.clear()
        lap.clear()
        power.clear()
        hotSince = null
    }

    /** Zwraca nagrania do odtworzenia albo pustą listę. */
    fun onLocation(lat: Double, lng: Double, speed: Double, now: Double, epochMs: Long): List<String> {
        lastTick = now
        recent = mean(WINDOW_S, now)
        var line = false
        var straights = 0
        var place: Place? = null
        var known = false
        var ratio = Pacing.UNKNOWN
        for (t in tracks) {
            val on = t.locate(lat, lng, now) ?: continue
            known = true
            place = on.place
            line = t.crossedLine
            straights = t.straights
            ratio = on.ratio
            // Znana trasa: nachylenie z profilu, bez opóźnienia czujnika.
            if (on.grade != null) onGrade(on.grade, now)
            break
        }
        spot = if (goal.kind == Goal.Kind.HARD) goal.target * ratio * Pacing.factor(if (now - gradeAt < 5) grade else 0.0) else goal.target
        aims.addLast(doubleArrayOf(now, spot))
        while (now - aims.first()[0] >= WINDOW_S) aims.removeFirst()
        aim = aims.sumOf { it[1] } / aims.size
        val bend = bending(lat, lng, now)
        if (!known) place = if (bend) null else Place(0, true, null)
        if (speed < 1.5) place = null

        move(place, now)
        if (line) {
            val report = if (straights > 0 && lap.size >= straights * 3 / 4) LapReport(epochMs, lap.toList()) else null
            lap.clear()
            if (report != null) {
                finished = report
                saidAt = now
                return report.clips()
            }
        }
        if (arm(now)) return listOf("zaczynamy")
        return listOfNotNull(advise(place, speed, now))
    }

    private fun move(place: Place?, now: Double) {
        val old = here
        if (place != null && old != null && place.corner == old.corner && place.forward == old.forward) {
            here = place
            return
        }
        // Do bilansu kółka liczą się proste przejechane do końca, bez zjazdów i tylko przy mocnej jeździe.
        if (old?.toEnd != null && old.toEnd < 40 && worked >= 5 && armed && goal.low != null) {
            lap += Straight(old.corner, old.forward, worked, work / worked, aimWork / worked)
        }
        here = place
        enteredAt = now
        work = 0.0
        worked = 0.0
        aimWork = 0.0
        spoken = 0
        candidate = Advice.WAIT
    }

    /** Mocna jazda włącza trenera, minuta luzu go wycisza. Przy treningu na Karoo i w spokojny dzień czuwa cały czas. */
    private fun arm(now: Double): Boolean {
        if (goal.kind != Goal.Kind.HARD) {
            armed = true
            return false
        }
        val covered = if (power.isEmpty()) 0.0 else now - power.first()[0]
        if (!armed && covered >= 28 && mean(30.0, now) >= 0.80 * goal.target) {
            armed = true
            saidAt = now
            return true
        }
        if (armed && (power.isEmpty() || now - powerAt > 60 || covered >= 57 && mean(60.0, now) < 0.45 * goal.target)) {
            armed = false
            lap.clear()
        }
        return false
    }

    private fun advise(place: Place?, speed: Double, now: Double): String? {
        if (!armed || now - powerAt > 5) {
            advice = Advice.WAIT
            return null
        }
        if (goal.kind == Goal.Kind.EASY) return calm(now)
        if (place == null) {
            advice = Advice.CORNER
            return null
        }
        // Tuż po wyjeździe rozpędzanie jest w porządku, a tuż przed zakrętem dokładanie nie ma sensu.
        if (now - enteredAt < SETTLE_S) {
            advice = Advice.HOLD
            return null
        }
        // Przy celu powyżej progu wysokie tętno jest wpisane w trening.
        val hot = goal.target <= rider.ftp * 1.02 && now - heartAt < 5 && hotSince.let { it != null && now - it >= 15 }
        val spent = tired && goal.kind == Goal.Kind.HARD
        // Zakres idzie za celem dla miejsca: pod górę wyżej, z górki niżej.
        val scale = if (goal.kind == Goal.Kind.HARD) aim / goal.target else 1.0
        val low = goal.low?.let { it * scale }
        val high = goal.high * scale
        val state = when {
            recent > high || (hot || spent) && recent > goal.target * scale * 1.03 -> Advice.EASE
            low != null && recent < low && !hot && !spent && speed < FAST_MPS && !downhill(now) -> Advice.PUSH
            else -> Advice.HOLD
        }
        if (state != candidate) {
            candidate = state
            candidateAt = now
        }
        val held = now - candidateAt
        if (held < (if (state == Advice.EASE) 4.0 else 3.0)) return null
        if (state == Advice.PUSH && place.toEnd != null && place.toEnd < speed * 5) return null
        advice = state
        val quiet = now - saidAt
        if (state == Advice.HOLD) {
            // Po poprawce szybkie potwierdzenie, przy równej jeździe tylko co jakiś czas.
            val every = if (goal.kind == Goal.Kind.WORKOUT) 240.0 else 75.0
            val inBand = low != null && recent in low..high
            if (!inBand || held < 4 || quiet < (if (corrected) 6.0 else every)) return null
            corrected = false
            saidAt = now
            return state.clip
        }
        val again = if (place.toEnd != null) spoken < 2 else spoken < 2 || quiet >= 30
        if (quiet < REPEAT_S || !again) return null
        spoken++
        corrected = true
        saidAt = now
        return if (state == Advice.PUSH && spoken >= 2) "docisnij" else state.clip
    }

    /** Spokojny dzień: jedyna uwaga to „lżej”, gdy pół minuty jedziesz ponad pułap. */
    private fun calm(now: Double): String? {
        val covered = power.isNotEmpty() && now - power.first()[0] >= 28
        val over = covered && mean(30.0, now) > goal.high
        advice = if (over) Advice.EASE else Advice.HOLD
        if (!over || now - saidAt < 45) return null
        saidAt = now
        return Advice.EASE.clip
    }

    /** Poza znaną trasą: skręt o ponad 30° w ostatnich 5 s to zakręt. */
    private fun bending(lat: Double, lng: Double, now: Double): Boolean {
        val x = lng * 111320.0 * cos(Math.toRadians(lat))
        val y = lat * 110574.0
        val before = previous
        if (before == null || now - before[2] > 10) {
            previous = doubleArrayOf(x, y, now)
            headings.clear()
            return false
        }
        if (hypot(x - before[0], y - before[1]) >= 5) {
            headings.addLast(doubleArrayOf(now, Math.toDegrees(atan2(x - before[0], y - before[1]))))
            previous = doubleArrayOf(x, y, now)
        }
        while (headings.isNotEmpty() && now - headings.first()[0] > 5) headings.removeFirst()
        if (headings.size < 2) return false
        val first = headings.first()[1]
        return headings.any { abs(((it[1] - first + 540) % 360 + 360) % 360 - 180) > 30 }
    }

    companion object {
        const val WINDOW_S = 6.0
        const val SETTLE_S = 6.0
        const val REPEAT_S = 12.0

        /** Spadek w procentach, od którego to zjazd: swobodne toczenie nie jest tam błędem. */
        const val DOWNHILL = -2.0

        /** Szybciej niż 38 km/h to zjazd: dokładanie niewiele daje. */
        const val FAST_MPS = 38 / 3.6
    }
}
