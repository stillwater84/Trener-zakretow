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
    KOM(2, "KOM", "tryb_kom"),
    ;

    /** Kolejny tryb po dotknięciu kafelka. */
    fun next() = entries[(ordinal + 1) % entries.size]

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
    fun factor(grade: Double) = curve(grade, -3.0 to 0.55, -2.0 to 0.65, -1.0 to 0.86, 0.0 to 1.0, 2.0 to 1.10, 4.0 to 1.30)

    /** Typowa prędkość (km/h) z kółek na Bagateli, do policzenia, ile czasu zajmuje dany kawałek. */
    fun speed(grade: Double) = curve(grade, -4.0 to 30.0, -1.5 to 27.0, 0.0 to 25.5, 2.0 to 22.0, 5.0 to 17.0)

    /** Średnia moc w samych zakrętach i na zjazdach względem średniej kółka, z mocnych kółek na Bagateli. */
    const val CORNER = 0.55
    const val DESCENT = 0.75
    const val CORNER_KMH = 22.5

    /** Moc odczuwana (NP) jest na takiej trasie o tyle wyższa od średniej. */
    const val VARIABILITY = 1.08

    /** Stosunek celu na płaskim do średniej kółka, gdy trasy nie znam. */
    const val UNKNOWN = 1.05
}

/**
 * Najbliższy wyścig, na który trener jest ustawiony (plik wyscig.csv). Do dnia wyścigu każda mocna jazda po jego trasie
 * jest próbą, bez względu na plan dnia. Po wyścigu wpis sam przestaje działać.
 */
data class NextRace(val day: String, val track: Int, val laps: Int, val finish: Double, val trialLaps: Int) {
    /** today: rrrr-mm-dd. near: trasa, po której właśnie jadę w kierunku wyścigu. */
    fun plan(today: String, near: Int?): DayPlan? = when {
        today == day -> DayPlan("Wyścig", null, race = true, laps = laps, finish = finish)
        today < day && near == track -> DayPlan("Próba wyścigu", null, race = true, laps = trialLaps, finish = finish, trial = true)
        else -> null
    }

    companion object {
        fun parse(text: String): NextRace? = runCatching {
            val f = text.lines().first { it.isNotBlank() && !it.startsWith("#") }.trim().split(",")
            NextRace(f[0], f[1].toInt(), f[2].toInt(), f[3].toDouble(), f[4].toInt())
        }.getOrNull()
    }
}

/** Cel mocy w tej chwili. low = null: tylko pułap, trener nigdy nie popędza. HARD: target to średnia całego kółka. */
data class Goal(
    val kind: Kind,
    val low: Double?,
    val high: Double,
    val target: Double,
    /** Właściwe tętno jako część progowego. Poniżej jest zapas, powyżej granica. */
    val heartLow: Double = 0.88,
    val heartTop: Double = 0.96,
    /** O ile najwyżej wolno podnieść cel, gdy tętno ma zapas. */
    val raise: Double = 1.0,
    val race: Boolean = false,
    /** Wyścig: ile kółek i ile metrów za linią kółka (minus: przed nią) jest meta. */
    val laps: Int? = null,
    val finish: Double = 0.0,
    /** Próba wyścigu: kółka liczą się od chwili, gdy zaczyna się mocna jazda, więc rozgrzewka nie przeszkadza. */
    val trial: Boolean = false,
) {
    enum class Kind {
        /** Krok treningu uruchomionego na Karoo. */
        WORKOUT,

        /** Mocna jazda: wyścig, mocne kółko z planu albo jazda bez planu. */
        HARD,

        /** Spokojny dzień w planie. */
        EASY,
    }

    companion object {
        /** 15.11.2026 cztery kółka wyszły średnio po 254 W przy tętnie 170, a 31.12 jedno 252 W przy 172. To daje 256 W. */
        const val RACE = 0.97

        /** Od tylu procent progu (NP) mocne kółko z planu to próba wyścigu i ma wyścigowe granice tętna. */
        const val RACE_TEMPO = 93.0

        /** Wyścigi na Bagateli mają cztery kółka. Inna liczba w opisie wyścigu ma pierwszeństwo. */
        const val LAPS = 4
        const val EASY_IF = 0.76
        const val EASY_TOP = 0.90

        /** Co obowiązuje teraz: wyścig z kalendarza, potem ustawiony wyścig albo jego próba na tej trasie, na końcu plan dnia. */
        fun plan(day: DayPlan?, next: NextRace?, today: String, near: Int?): DayPlan? =
            if (day?.race == true && !day.trial) day else next?.plan(today, near) ?: day

        /** Cel od najdokładniejszego: krok treningu na Karoo, potem plan dnia, na końcu próg. */
        fun pick(step: Step?, plan: DayPlan?, rider: Rider): Goal {
            if (step != null) {
                val push = step.middle >= 0.65 * rider.ftp
                val part = step.middle / rider.ftp
                val heart = (0.80 + (part - 0.80) * 0.70).coerceIn(0.60, 0.94)
                return Goal(Kind.WORKOUT, if (push) step.low * 0.97 else null, step.high * 1.05 + 5, step.middle, heart, heart + 0.08)
            }
            val easy = plan?.ifMax != null && plan.ifMax <= EASY_IF && plan.hardPercent == null
            if (easy) return Goal(Kind.EASY, null, rider.ftp * EASY_TOP, rider.ftp * EASY_TOP)
            // Procent z planu to wysiłek (NP). Średnia kółka jest niższa, bo po drodze są zjazdy.
            val target = rider.ftp / Pacing.VARIABILITY * when {
                plan?.race == true -> RACE
                plan?.hardPercent != null -> plan.hardPercent / 100
                else -> 1.0
            }
            return when {
                plan?.race == true -> Goal(Kind.HARD, target * 0.88, target * 1.20, target, 0.94, 1.0, 1.04, true, plan.laps ?: LAPS, plan.finish ?: 0.0, plan.trial)
                // Próba wyścigu: granice tętna jak w wyścigu, ale cel prawie nie rośnie.
                plan?.hardPercent != null && plan.hardPercent >= RACE_TEMPO -> Goal(Kind.HARD, target * 0.88, target * 1.20, target, 0.94, 1.0, 1.02)
                // Plan jest planem: tętno może podnieść cel tylko do górnej granicy zakresu.
                plan?.hardPercent != null -> Goal(Kind.HARD, target * 0.88, target * 1.20, target, 0.88, 0.96, 1.04)
                else -> Goal(Kind.HARD, target * 0.88, target * 1.20, target, 0.92, 0.99, 1.04)
            }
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

    /** Trening, który ma działać jak wyścig: licznik kółek, atak i finisz. */
    fun trial(description: String) = description.contains("próba wyścigu", ignoreCase = true)

    private val laps = Regex("(\\d{1,2})\\s*(?:x\\s*)?(?:kół|okrąż|rund|pętl)", RegexOption.IGNORE_CASE)
    private val finish = Regex("met[aęy]\\D{0,12}(\\d{1,4})\\s*m\\s+(za|przed)", RegexOption.IGNORE_CASE)

    /** Liczba kółek z opisu wyścigu, np. „4 kółka”. */
    fun laps(description: String): Int? = laps.find(description)?.groupValues?.get(1)?.toInt()?.takeIf { it in 2..Voice.LAPS_MAX }

    /** Miejsce mety z opisu wyścigu, np. „meta 600 m za linią”. */
    fun finish(description: String): Double? = finish.find(description)?.groupValues?.let { it[1].toDouble() * if (it[2].lowercase() == "za") 1 else -1 }
}

/** Odcinek między zakrętami. toEnd i length w metrach, null poza znaną trasą. */
data class Place(val corner: Int, val forward: Boolean, val toEnd: Double?, val length: Double? = null)

/** Metry od szczytu zakrętu, w których się odpuszcza. Każdy zakręt ma swoje, osobno w obu kierunkach. */
data class Slack(val from: Double, val to: Double, val backFrom: Double, val backTo: Double) {
    companion object {
        val DEFAULT = Slack(-20.0, 7.0, -20.0, 7.0)

        fun parse(text: String): Map<Int, Slack> = text.lines().filter { it.isNotBlank() && !it.startsWith("#") }.associate { row ->
            val f = row.trim().split(",").map { it.toDouble() }
            f[0].toInt() to Slack(f[1], f[2], f[3], f[4])
        }
    }
}

/** Znana trasa jako pętla z zakrętami. Działa w obu kierunkach. */
class Track(val index: Int, map: String, corners: List<Corner>, profile: String? = null, slack: String? = null) {
    private val lat0: Double
    private val kx: Double
    private val xs: DoubleArray
    private val ys: DoubleArray
    private val cum: DoubleArray
    val length: Double
    private val apexes: List<Pair<Int, Double>>
    private val slacks: Map<Int, Slack> = slack?.let { Slack.parse(it) } ?: emptyMap()
    private var last: Double? = null
    private var lastAt = -1e9
    private var anchor = 0.0
    private var direction = 0

    /** Gdzie na śladzie leży linia kółka. Na Bagateli to linia oficjalnego segmentu Stravy, wiersz „l” w pliku mapy. */
    val line: Double

    /** Czy właśnie minięto linię kółka. */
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
        line = map.lines().firstOrNull { it.startsWith("l,") }?.split(",")?.let { project(it[1].toDouble(), it[2].toDouble(), null).first } ?: 0.0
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
            crossedLine = abs(signed(before, at)) < 60 && abs(sinceLine(before, true) - sinceLine(at, true)) > length / 2
        }
        last = at
        lastAt = now
        if (direction == 0) return On(null, null, Pacing.UNKNOWN)
        val forward = direction > 0
        return On(straight(at, forward), grade(at, forward), if (forward) ahead else back, forward, sinceLine(at, forward), toClimb(at, forward), at)
    }

    /** Wynik locate: na trasie; place = null w zakręcie. ratio = cel na płaskim do średniej kółka. */
    class On(
        val place: Place?,
        val grade: Double?,
        val ratio: Double,
        /** null, gdy kierunek nie jest jeszcze znany. */
        val forward: Boolean? = null,
        /** Metry od linii kółka w kierunku jazdy. */
        val progress: Double = 0.0,
        /** Metry do początku najbliższego podjazdu. */
        val toClimb: Double? = null,
        /** Metry od początku śladu. */
        val at: Double = 0.0,
    )

    private fun loop(m: Double) = (m % length + length) % length

    private fun sinceLine(at: Double, forward: Boolean) = loop(if (forward) at - line else line - at)

    /** Metry od mety w kierunku jazdy. finish: ile metrów za linią kółka jest meta. */
    fun sinceFinish(progress: Double, finish: Double) = loop(progress - finish)

    /** Miejsce na śladzie, z którego do mety zostaje left metrów. */
    fun before(finish: Double, left: Double, forward: Boolean) = loop(line + (finish - left) * if (forward) 1 else -1)

    /** Średni mnożnik celu na najbliższych metrach: ile mocy warte jest to, co przed Tobą. */
    fun effort(at: Double, forward: Boolean, meters: Double): Double {
        if (heights.isEmpty()) return 1.0
        val n = maxOf(1, (meters / 10).toInt())
        return (0 until n).sumOf { Pacing.factor(grade(loop(at + (it * 10.0) * if (forward) 1 else -1), forward)!!) } / n
    }

    /** Opis linii na ekran: ile metrów za którym zakrętem leży. */
    fun lineNote(): Pair<Int, Int> = straight(line, true)?.let { p -> p.corner to loop(line - apexes.first { it.first == p.corner }.second).toInt() } ?: (0 to 0)

    /** Początki podjazdów: co najmniej 100 m ponad 3%. Metry śladu, osobno dla obu kierunków. */
    private fun climbs(forward: Boolean): List<Double> {
        if (heights.isEmpty()) return emptyList()
        val n = (length / 10).toInt()
        fun steep(i: Int) = grade((if (forward) i * 10.0 else length - i * 10.0) % length, forward)!! >= 3.0
        return (0 until n).filter { i -> steep(i) && !steep(i + n - 1) && (1..10).all { steep((i + it) % n) } }
            .map { (if (forward) it * 10.0 else length - it * 10.0) % length }
    }

    private val climbsAhead by lazy { climbs(true) }
    private val climbsBack by lazy { climbs(false) }

    private fun toClimb(at: Double, forward: Boolean): Double? =
        (if (forward) climbsAhead else climbsBack).minOfOrNull { ((if (forward) it - at else at - it) % length + length) % length }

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

    private fun slack(corner: Int) = slacks[corner % Course.STEP] ?: Slack.DEFAULT

    /** null = w samym zakręcie. */
    fun straight(at: Double, forward: Boolean): Place? {
        fun from(c: Int) = slack(c).let { if (forward) it.from else it.backFrom }
        fun to(c: Int) = slack(c).let { if (forward) it.to else it.backTo }
        // Droga od miejsca, w którym jestem, do szczytu zakrętu w kierunku jazdy (minus = już za mną).
        fun ahead(m: Double) = if (forward) signed(at, m) else signed(m, at)
        if (apexes.any { (c, m) -> -ahead(m) in from(c)..to(c) }) return null
        val next = apexes.minBy { loop(ahead(it.second)) }
        val previous = apexes.minBy { loop(-ahead(it.second)) }
        val toEnd = loop(ahead(next.second)) + from(next.first)
        val since = loop(-ahead(previous.second)) - to(previous.first)
        return Place(previous.first, forward, toEnd, since + toEnd)
    }

    /** Ile prostych wartych pilnowania ma kółko w tym kierunku. */
    fun straights(forward: Boolean): Int = if (forward) longAhead else longBack
    private val longAhead by lazy { count(true) }
    private val longBack by lazy { count(false) }

    private fun count(forward: Boolean): Int {
        val seen = HashSet<Int>()
        var m = 0.0
        while (m < length) {
            straight(m, forward)?.let { if (it.length!! >= SHORT_M) seen += it.corner }
            m += 10
        }
        return seen.size
    }

    companion object {
        const val BEFORE_M = 45.0

        /** Krótsze kawałki nie trafiają do podsumowania kółka, ale trener i tak ich pilnuje. */
        const val SHORT_M = 70.0
        const val OFF_M = 25.0
        private const val KY = 110574.0
    }
}

enum class Advice(val label: String) {
    PUSH("MOCNIEJ"),
    HOLD("TRZYMAJ"),
    EASE("LŻEJ"),
    STOP("PRZYSTOPUJ"),
    CORNER("ZAKRĘT"),
    WAIT("czekam"),
}

/** Jedna przejechana prosta: średnia moc i szacowana strata do mocy docelowej. */
data class Straight(val corner: Int, val forward: Boolean, val seconds: Double, val watts: Double, val target: Double) {
    /** W terenie przy ok. 27 km/h prędkość rośnie mniej więcej jak moc do potęgi 0,55. To szacunek. */
    val loss: Double get() = if (watts >= target) 0.0 else seconds * (1 - (maxOf(watts, 1.0) / target).pow(0.55))
}

/** Podsumowanie kółka na znanej trasie z trybu mocy. */
data class LapReport(val epochMs: Long, val straights: List<Straight>, val surges: Int = 0) {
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

    /** Nagrania po kółku: jedna rzecz do poprawy. Szarpanie jest ważniejsze niż rezerwa na jednej prostej. */
    fun clips(): List<String> {
        val w = worst
        return listOf("kolko") + when {
            burned -> listOf("mocny_poczatek")
            surges >= MANY_SURGES -> listOf("szarpniecia", "n${minOf(surges, LapSummary.MAX_NUMBER)}")
            w != null && w.corner % Course.STEP <= LapSummary.MAX_NUMBER -> listOf("rezerwa", "n${w.corner % Course.STEP}")
            else -> listOf("rowne_proste")
        }
    }

    fun text(): String = "$epochMs;" + straights.joinToString("|") {
        listOf(it.corner, if (it.forward) 1 else 0, it.seconds.toInt(), it.watts.toInt(), it.target.toInt()).joinToString(",")
    } + ";$surges"

    companion object {
        const val MANY_SURGES = 4

        fun parse(line: String): LapReport? = runCatching {
            val parts = line.trim().split(";")
            val (at, rows) = parts
            LapReport(at.toLong(), rows.split("|").map { r -> r.split(",").let { Straight(it[0].toInt(), it[1] == "1", it[2].toDouble(), it[3].toDouble(), it[4].toDouble()) } }, parts.getOrNull(2)?.toInt() ?: 0)
        }.getOrNull()
    }
}
