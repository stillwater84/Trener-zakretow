package pl.bagatela.trener

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Teksty trenera mocy, po kilka na każdą okazję, żeby ucho się nie przyzwyczaiło. */
object Voice {
    const val HEART_MIN = 120
    const val HEART_MAX = 195
    const val SECONDS_MAX = 40

    /** Waty mówię zaokrąglone do dziesiątek. */
    const val WATTS_MIN = 150
    const val WATTS_MAX = 450
    const val LAPS_MAX = 8
    private const val COUNT_MAX = 12

    /** Moc trochę spadła. */
    val PUSH = listOf("mocniej", "docisnij", "jeszcze_troche")

    /** Moc siadła: zamyślenie albo lenistwo. */
    val WAKE = listOf("halo", "nie_spij", "cisnij", "noga_na_pedal")
    val EASE = listOf("lzej", "spokojnie")
    val GOOD = listOf("o_to_chodzi", "dobrze_tak", "trzymaj")
    val HYPE = listOf("noga_podaje", "rywal", "nie_odpuszczaj", "pieknie", "walcz", "mocny")
    val STRAIGHT = listOf("dluga_prosta", "ogien")
    val EVEN = listOf("nie_szarp", "rowniej")

    /** Wyjścia z zakrętów na finiszu. */
    val FIRE = listOf("ogien", "walcz", "nie_odpuszczaj", "dawaj")
    private val OTHER = listOf(
        "przystopuj", "granica", "zlap_oddech", "zapas_cisnij", "podnosimy", "obnizamy", "zapas_tetna", "tetno_ok", "tetno_gora",
        "podjazd", "ostatni_km", "start_za_nami", "zaczynamy", "rekord", "szybciej_o", "wolniej_o", "rowno_z_rekordem",
        "kolko", "mocny_poczatek", "rezerwa", "rowne_proste",
        "mozesz_mocniej", "po_zrywie", "wracaj", "brak_tetna", "prosta_rowno", "podjazd_rowno", "linia", "szarpniecia", "rowna_jazda",
        "ostatnie_kolko", "atak_za", "zaraz_atak", "atak", "jeszcze_nie", "utrzymaj", "wszystko", "meta",
    )

    /** Wszystko, co trener mocy może powiedzieć. Test sprawdza, czy każde ma nagranie. */
    val all: List<String> = PUSH + WAKE + EASE + GOOD + HYPE + STRAIGHT + EVEN + FIRE + OTHER +
        (HEART_MIN..HEART_MAX).map { "t$it" } + (1..SECONDS_MAX).map { "s$it" } + (WATTS_MIN..WATTS_MAX step 10).map { "w$it" } +
        (1..COUNT_MAX).map { "k$it" } + (2..LAPS_MAX).flatMap { all -> (1 until all).map { "k${it}z$all" } }

    fun heart(bpm: Int): String? = if (bpm in HEART_MIN..HEART_MAX) "t$bpm" else null

    fun watts(w: Double): String = "w${((w / 10).roundToInt() * 10).coerceIn(WATTS_MIN, WATTS_MAX)}"

    /** „Kółko drugie z czterech”, „Ostatnie kółko”, a bez znanej liczby kółek „Kółko drugie”. */
    fun lap(n: Int, all: Int? = null): String? = when {
        all != null && n == all -> "ostatnie_kolko"
        all != null && n in 1 until all && all <= LAPS_MAX -> "k${n}z$all"
        n in 1..COUNT_MAX -> "k$n"
        else -> null
    }

    /** Przybliżona długość wypowiedzi w sekundach. */
    fun length(clips: List<String>) = clips.sumOf { if (it.length == 4 && it[0] == 't') 2.0 else if (it.length == 4 && it[0] == 'k') 1.8 else 1.3 }
}

/** Ocena tętna względem tego, jakie powinno być przy tym wysiłku. */
enum class Pulse(val label: String, val clip: String?) {
    NONE("", null),
    RESERVE("ZAPAS", "zapas_tetna"),
    RIGHT("OK", "tetno_ok"),
    LIMIT("GRANICA", "tetno_gora"),
    STOP("STOP", "przystopuj"),
}

/** Kolor połówki kafelka: szary za mało, zielony dobrze, żółty trochę za mocno, czerwony dużo za mocno. */
enum class Light { OFF, LOW, GOOD, HIGH, TOO_HIGH }

/** To, co trener mocy pokazuje na kafelku. */
data class PowerView(
    val advice: Advice,
    val watts: Int,
    val goal: Goal,
    val heart: Int?,
    val target: Int = goal.target.toInt(),
    val pulse: Pulse = Pulse.NONE,
    val lthr: Double = Rider.DEFAULT.lthr,
    /** Atak i finisz wyścigu: tętno ma prawo być wyższe. */
    val finishing: Boolean = false,
) {
    /** Moc z 3 s względem celu w tym miejscu. W zakręcie i przed startem trenera nie ma czego oceniać. */
    val powerLight: Light get() = when {
        advice == Advice.WAIT || advice == Advice.CORNER -> Light.OFF
        // Spokojny dzień: liczba to pułap, więc mniej znaczy dobrze.
        goal.low == null -> if (watts <= target) Light.GOOD else if (watts <= 1.1 * target) Light.HIGH else Light.TOO_HIGH
        watts < 0.88 * target -> Light.LOW
        watts <= 1.10 * target -> Light.GOOD
        watts <= 1.20 * target -> Light.HIGH
        else -> Light.TOO_HIGH
    }

    /** Tętno względem granic, których pilnuje trener. */
    val heartLight: Light get() {
        val bpm = heart ?: return Light.OFF
        val above = goal.kind == Goal.Kind.WORKOUT && goal.low != null && goal.heartTop > 1.0
        val low = if (goal.low == null) 0.0 else goal.heartLow * lthr
        val top = when {
            finishing -> lthr + 3
            goal.low == null -> 0.88 * lthr
            above -> lthr + 5
            else -> goal.heartTop * lthr
        }
        val red = when {
            finishing -> lthr + PowerCoach.MAXED
            goal.low == null -> 0.96 * lthr
            above -> lthr + 11
            // W wyścigu i w jego próbie do 182 jest żółto, w zwykłym treningu próg to już za dużo.
            goal.heartTop > 0.97 -> lthr + 6
            else -> lthr
        }
        return if (pulse == Pulse.STOP || bpm >= red) Light.TOO_HIGH else if (bpm > top) Light.HIGH else if (bpm < low) Light.LOW else Light.GOOD
    }
}

/**
 * Trener mocy. Co sekundę patrzy na średnią moc z 3 s i porównuje ją z celem dla tego miejsca.
 *
 * Jak myśli:
 * - **Im większy spadek, tym szybciej reaguje.** Poniżej 70% celu odzywa się po dwóch sekundach, przy zerze po jednej, przy lekkim spadku po czterech.
 * - **Milczy tylko w samym zakręcie**, w metrach, w których naprawdę odpuszczasz, a trzy sekundy za nim już sprawdza, czy ciśniesz.
 * - **Popędza tylko tego, kto może.** Najpierw patrzy na tętno. Bez odczytu tętna nie popędza wcale.
 * - **Pilnuje równej jazdy.** Zryw ponad 340 W (pod górę 400) dłuższy niż 5 s to szarpnięcie, a sufit tętna po nim jest niższy.
 * - **Zna wyścig.** Liczy kółka, wybiera miejsce ataku i moc, na którą starczy baku do samej kreski.
 * - **Odróżnia lenistwo od rozsądku.** Nie popędza na zjeździe, przy hamowaniu, na czyimś kole i tuż przed zakrętem.
 * - **Tętno rządzi mocą.** Zapas podnosi cel, granica wstrzymuje popędzanie, a skok ponad próg o 6 uderzeń albo zbyt długie wysokie tętno zatrzymuje.
 * - **Nie męczy zmęczonego.** Gdy trzy uwagi nic nie dały, a tętno jest wysokie, obniża cel zamiast krzyczeć.
 * - **Zagrzewa z powodu**: podjazd, długa prosta, ostatni kilometr, wyścig z własnym najlepszym kółkiem.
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
                clearLapse()
                bias = 1.0
            }
            field = value
        }

    /** Znana trasa, po której jadę w jej kierunku. Chwilowe zgubienie śladu niczego nie zmienia. */
    fun near(now: Double): Int? = nearTrack.takeIf { (pausedAt ?: now) - nearAt < 60 }
    private var nearTrack: Int? = null
    private var nearAt = -1e9

    /** Najlepsze kółka: klucz z Ghost.key, czasy co 100 m. */
    var bests: Map<Int, DoubleArray> = emptyMap()

    /** Nowe najlepsze kółko, do zapisania. */
    var newBest: Pair<Int, DoubleArray>? = null

    /** Ostatnie zamknięte kółko, do zapisania. */
    var finished: LapReport? = null

    // Pomiary
    private val power = ArrayDeque<DoubleArray>()
    private val hearts = ArrayDeque<DoubleArray>()
    private val speeds = ArrayDeque<DoubleArray>()
    private val aims = ArrayDeque<DoubleArray>()
    private var watts = 0.0
    private var powerAt = -1e9
    private var grade = 0.0
    private var gradeAt = -1e9
    private var lastTick = -1e9
    var fuel = rider.reserve
        private set
    private var tired = false

    // Miejsce i bilans prostej
    private var here: Place? = null
    private var enteredAt = -1e9
    private var work = 0.0
    private var worked = 0.0
    private var aimWork = 0.0
    private var spot = goal.target
    private val lap = ArrayList<Straight>()
    private var previous: DoubleArray? = null
    private val headings = ArrayDeque<DoubleArray>()
    private val ghosts = tracks.associate { it.index to Ghost(it.length) }
    private val counters = tracks.associate { it.index to LapCounter(it.length) }
    private var side: Boolean? = null

    // Wyścig
    var finale = Finale.NONE
        private set
    private var attack: Attack? = null
    private var warned = false
    private var boost = 1.0
    private var climbTop = Finish.CAREFUL_CLIMB
    private var climbing = false
    private var toFinish = 1e9
    private var hotSince: Double? = null
    private var held = false

    // Zrywy
    private var surgeSince: Double? = null
    private var surgedAt = -1e9
    private var surgeCounted = false
    private var yankAt = -1e9

    /** Zrywy w tym kółku. */
    var surges = 0
        private set

    // Decyzje
    var armed = false
        private set
    private var armedAt = -1e9

    /** Moc z ostatnich trzech minut samej jazdy, bez postojów. */
    private val riding = ArrayDeque<Double>()
    var advice = Advice.WAIT
        private set
    var pulse = Pulse.NONE
        private set
    private var redline = false
    private var redlineAt = -1e9

    /** Tętno, poniżej którego wolno wracać do celu. */
    private var release = 0.0
    private var afterSurge = false
    private var warmSince: Double? = null
    private var longSince: Double? = null
    private var toldAt = -1e9
    private var blindSaid = false
    private var overSince: Double? = null
    private var limitSince: Double? = null
    private var brakingUntil = -1e9
    private var movedAt = -1e9

    /** Poprawka celu od tętna: 1,02 znaczy cel wyższy o 2%. */
    var bias = 1.0
        private set
    private var biasAt = -1e9
    private var deepSince: Double? = null

    /** Ostatnie sekundy, w których było gdzie cisnąć: czas, moc, cel. Bez zakrętów, zjazdów i hamowania. */
    private val duty = ArrayDeque<DoubleArray>()
    private var lowSince: Double? = null
    private var highSince: Double? = null
    private var pushes = 0
    private var pushedAt = -1e9
    private var easedAt = -1e9
    private var mutedUntil = -1e9
    private var startOver = false

    // Mowa
    private class Cue(val clips: List<String>, val until: Double)

    private var busyUntil = -1e9
    private var cue: Cue? = null
    private var statusAt = -1e9
    private var stoppedAt = -1e9
    private var climbAt = -1e9
    private var lastKmSaid = false
    private val turns = HashMap<List<String>, Int>()

    /** Średnia moc z ostatnich 3 s. */
    var recent = 0.0
        private set

    /** Cel dla miejsca, w którym jesteś. */
    var aim = goal.target
        private set

    val fuelPart: Double get() = fuel / rider.reserve

    fun view(now: Double) = PowerView(
        if (now - lastTick > 5) Advice.WAIT else advice,
        recent.toInt(), goal, heartNow(now)?.toInt(), aim.toInt(), pulse, rider.lthr, finale != Finale.NONE && finale != Finale.OVER,
    )

    private fun heartNow(now: Double): Double? = hearts.lastOrNull()?.takeIf { now - it[0] < 5 }?.get(1)

    fun onHeart(bpm: Double?, now: Double) {
        if (bpm == null || bpm < 30) return
        hearts.addLast(doubleArrayOf(now, bpm))
        while (now - hearts.first()[0] > 60) hearts.removeFirst()
    }

    fun onGrade(percent: Double?, now: Double) {
        if (percent == null) return
        grade = percent
        gradeAt = now
    }

    private fun slope(now: Double) = if (now - gradeAt < 5) grade else 0.0

    private fun downhill(now: Double) = slope(now) < DOWNHILL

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
        while (now - power.first()[0] > 180) power.removeFirst()
    }

    private fun mean(list: Collection<DoubleArray>, seconds: Double, now: Double): Double? {
        var sum = 0.0
        var n = 0
        for (p in list) if (now - p[0] < seconds) {
            sum += p[1]
            n++
        }
        return if (n == 0) null else sum / n
    }

    private fun mean(seconds: Double, now: Double) = mean(power, seconds, now) ?: 0.0

    /** Moc z ostatnich kilkunastu sekund wyraźnie poniżej celu, choć pojedyncze odczyty skaczą. Łapie szare migające po 2-3 s. */
    private fun lagging(now: Double): Boolean {
        while (duty.isNotEmpty() && now - duty.first()[0] > DUTY_S) duty.removeFirst()
        return duty.size >= 8 && duty.sumOf { it[1] } < LAGGING * duty.sumOf { it[2] }
    }

    private fun clearLapse() {
        deepSince = null
        lowSince = null
        highSince = null
        pushes = 0
    }

    /** Nowa jazda: kółka, finisz i bak liczą się od zera. Pauza ich nie rusza. */
    fun startRide() {
        reset()
        counters.values.forEach { it.clear() }
        finale = Finale.NONE
        attack = null
        warned = false
        boost = 1.0
        held = false
        toFinish = 1e9
        surges = 0
        surgedAt = -1e9
        startOver = false
        blindSaid = false
        fuel = rider.reserve
        tired = false
    }

    /** Od kiedy trwa pauza. */
    private var pausedAt: Double? = null

    /**
     * Pauza, także automatyczna po każdym zatrzymaniu, albo zmiana trybu. W wyścigu i w jego próbie zegar idzie dalej,
     * więc trener tylko milknie i po ruszeniu prowadzi od tego samego miejsca: to samo kółko, ten sam finisz.
     */
    fun pause(now: Double) {
        if (!armed || !goal.race) return reset()
        pausedAt = pausedAt ?: now
        advice = Advice.WAIT
        cue = null
        here = null
        overSince = null
        limitSince = null
        warmSince = null
        longSince = null
        surgeSince = null
        hotSince = null
        clearLapse()
        listOf(headings, aims, speeds, duty).forEach { it.clear() }
    }

    /** Koniec jazdy: rozpoczęta prosta i kółko przepadają, paliwo i licznik kółek zostają. */
    fun reset() {
        pausedAt = null
        armed = false
        advice = Advice.WAIT
        pulse = Pulse.NONE
        redline = false
        here = null
        previous = null
        cue = null
        overSince = null
        limitSince = null
        warmSince = null
        longSince = null
        surgeSince = null
        clearLapse()
        listOf(headings, aims, power, hearts, speeds, duty).forEach { it.clear() }
        lap.clear()
        ghosts.values.forEach { it.abort() }
    }

    /** Zwraca nagrania do odtworzenia albo pustą listę. */
    fun onLocation(lat: Double, lng: Double, speed: Double, now: Double, epochMs: Long): List<String> {
        lastTick = now
        pausedAt?.let { since ->
            nearAt += now - since
            // Zera z postoju to nie jazda na luzie.
            pausedAt = null
            while (power.size > 1) power.removeFirst()
            enteredAt = now
        }
        recent = mean(WINDOW_S, now)
        speeds.addLast(doubleArrayOf(now, speed))
        while (now - speeds.first()[0] > 2.5) speeds.removeFirst()
        // Ostre zwolnienie to hamowanie przed przeszkodą, nie lenistwo.
        if (speeds.first()[1] - speed > BRAKING_MPS) brakingUntil = now + 2

        var on: Track.On? = null
        var track: Track? = null
        for (t in tracks) {
            on = t.locate(lat, lng, now) ?: continue
            track = t
            break
        }
        if (track != null && on?.forward != null) {
            nearTrack = track.index
            nearAt = if (on.forward) now else -1e9
        } else if (on != null && speed < 1.5 && now - nearAt < 60) nearAt = now // Stojąc na trasie, dalej na niej jestem.
        // Znana trasa: nachylenie z profilu, bez opóźnienia czujnika.
        on?.grade?.let { onGrade(it, now) }
        spot = target(on, Pacing.factor(slope(now)))
        aims.addLast(doubleArrayOf(now, spot))
        while (now - aims.first()[0] >= WINDOW_S) aims.removeFirst()
        aim = aims.sumOf { it[1] } / aims.size

        val bend = bending(lat, lng, now)
        var place = if (on != null) on.place else if (bend) null else Place(0, true, null)
        if (speed < 1.5) place = null else {
            movedAt = now
            if (now - powerAt <= BLIND_S) riding.addLast(watts)
            if (riding.size > RIDING_S) riding.removeFirst()
        }
        surge(now)
        pulse = pulse(now)
        move(place, track, on, now)
        val done = if (track != null && on != null) loop(track, on, speed, now, epochMs) else null
        if (track == null) ghosts.values.forEach { it.abort() }
        if (done != null) return say(done, now)
        if (arm(now)) return say(listOfNotNull("zaczynamy", if (goal.trial) Voice.lap(1, goal.laps) else null), now)
        if (armed && now - powerAt > BLIND_S) {
            advice = Advice.WAIT
            clearLapse()
            return emptyList()
        }
        return decide(place, on, speed, now)
    }

    /** Cel w watach dla kawałka trasy o danym mnożniku. Na finiszu rządzi plan ataku, nie poprawka od tętna. */
    private fun target(on: Track.On?, factor: Double): Double {
        if (goal.kind != Goal.Kind.HARD) return goal.target
        val flat = goal.target * (on?.ratio ?: Pacing.UNKNOWN)
        return when (finale) {
            Finale.SPRINT -> Finish.SPRINT * rider.ftp
            Finale.ATTACK -> minOf(flat * factor * boost, climbTop * rider.ftp)
            Finale.HOLD -> flat * factor
            else -> flat * factor * bias
        }
    }

    /** Tętno, do którego wolno popędzać. Bez odczytu tętna nie wolno wcale. */
    private fun canPush(now: Double): Boolean {
        if (heartNow(now) == null || pulse == Pulse.STOP) return false
        val top = rider.lthr * when {
            finale == Finale.ATTACK || aboveThreshold -> 1.06
            goal.race -> 0.997
            // Spokojny krok treningu: przy tętnie tlenowym poniżej mocy z planu nic nie grozi.
            else -> maxOf(goal.heartTop, 0.90)
        }
        return mean(hearts, 8.0, now)!! < top
    }

    /** Pętla: licznik kółek, duch, podsumowanie, zapowiedzi podjazdu i finisz wyścigu. */
    private fun loop(track: Track, on: Track.On, speed: Double, now: Double, epochMs: Long): List<String>? {
        val forward = on.forward ?: return null
        val ghost = ghosts.getValue(track.index)
        val counter = counters.getValue(track.index)
        if (forward != side) {
            ghost.abort()
            counter.turn()
        }
        side = forward
        if (finale == Finale.OVER) return null
        val since = track.sinceFinish(on.progress, goal.finish)
        val full = counter.move(since)
        val over = line(track, on, forward, ghost, full, speed, now, epochMs)
        // Kto w próbie odpuścił, ten nie usłyszy ataku. Następna mocna jazda zaczyna próbę od nowa.
        if (goal.trial && !armed) return null
        if (goal.race) return race(track, on, forward, track.length - since, full, over, now)
        if (over != null) return if (goal.kind == Goal.Kind.EASY) null else over + listOfNotNull(if (counter.done == 0) "linia" else Voice.lap(counter.done + 1))
        if (!armed || goal.low == null) return null
        if (!lastKmSaid && track.length - on.progress in 900.0..1000.0) {
            lastKmSaid = true
            cue = Cue(cue?.clips.orEmpty() + "ostatni_km", now + 12)
        }
        climb(track, on, forward, now)?.let { if (cue == null) cue = Cue(it, now + 6) }
        return null
    }

    /** Linia kółka: czasy, rekord i podsumowanie prostych. Null, gdy linia nie została właśnie minięta. */
    private fun line(track: Track, on: Track.On, forward: Boolean, ghost: Ghost, full: Boolean, speed: Double, now: Double, epochMs: Long): List<String>? {
        val key = Ghost.key(track.index, forward)
        if (!track.crossedLine) {
            if (!ghost.running && on.progress < 60 && speed >= 1.5) ghost.begin(now - on.progress / speed)
            val km = ghost.pass(on.progress, now)
            val best = km?.let { bests[key]?.getOrNull(it * 10 - 1) }
            val mine = km?.let { ghost.time(it) }
            if (best != null && mine != null && armed && goal.low != null && finale == Finale.NONE) {
                // Przed najlepszym kółkiem cisza, mówi tylko strata.
                if (mine - best >= BEHIND_S) Ghost.clips(mine - best).takeIf { it.isNotEmpty() }?.let { cue = Cue(it, now + 12) }
            }
            return null
        }
        val times = ghost.finish(on.progress, now)
        val best = bests[key]
        val record = times != null && (best == null || times.last() < best.last())
        val report = if (lap.size >= track.straights(forward) * 3 / 4) LapReport(epochMs, lap.toList(), surges) else null
        lap.clear()
        lastKmSaid = false
        ghost.begin(now - on.progress / maxOf(speed, 2.0))
        if (times != null && record) {
            newBest = key to times
            bests = bests + (key to times)
        }
        if (report != null) finished = report
        if (goal.race) return if (record) listOf("rekord") else emptyList()
        surges = 0
        if (report == null || !armed) return emptyList()
        val diff = if (record) listOf("rekord") else if (times == null || best == null) emptyList() else Ghost.clips(times.last() - best.last())
        return (if (full) listOf("kolko") else emptyList()) + diff + report.clips().drop(1).filter { it != "rowne_proste" }
    }

    /** Podjazd tuż przed Tobą: zapowiedź z mocą do trzymania. */
    private fun climb(track: Track, on: Track.On, forward: Boolean, now: Double): List<String>? {
        if (on.toClimb == null || on.toClimb >= 40 || now - climbAt <= 30 || pulse == Pulse.STOP) return null
        climbAt = now
        val foot = on.at + on.toClimb * if (forward) 1 else -1
        val push = finale == Finale.ATTACK || !goal.race && canPush(now)
        return listOf(if (push) "podjazd" else "podjazd_rowno", Voice.watts(target(on, track.effort(foot, forward, 150.0))))
    }

    /** Wyścig: kółka liczone na mecie i finisz na ostatnim. left: metry do mety. */
    private fun race(track: Track, on: Track.On, forward: Boolean, left: Double, full: Boolean, over: List<String>?, now: Double): List<String>? {
        val laps = goal.laps ?: return null
        val done = counters.getValue(track.index).done
        if (full) {
            val yanks = surges
            surges = 0
            if (done >= laps) {
                finale = Finale.OVER
                armed = false
                return listOf("meta")
            }
            val sum = if (yanks >= LapReport.MANY_SURGES) listOf("szarpniecia", "n${minOf(yanks, LapSummary.MAX_NUMBER)}") else emptyList()
            if (done == laps - 1) attack = Finish.attack(track, goal.finish, forward)
            val plan = if (done == laps - 1) attack?.let { listOf("atak_za", "n${it.corner % Course.STEP}") }.orEmpty() else emptyList()
            return listOfNotNull(Voice.lap(done + 1, laps)) + over.orEmpty() + sum + plan
        }
        // Próba na jedno kółko: dojazd do linii startu to jeszcze nie finisz.
        if (done == laps - 1 && counters.getValue(track.index).fullAt(left)) {
            toFinish = left
            finish(track, on, forward, left, now)?.let { return it }
            if (!lastKmSaid && left in 900.0..1000.0) {
                lastKmSaid = true
                cue = Cue(listOf("ostatni_km"), now + 12)
            }
        }
        if (finale == Finale.NONE && armed) climb(track, on, forward, now)?.let { if (cue == null) cue = Cue(it, now + 6) }
        return null
    }

    /** Ostatnie kółko: zapowiedź, atak, kontrola przed podjazdem i za nim, na końcu wszystko do kreski. */
    private fun finish(track: Track, on: Track.On, forward: Boolean, left: Double, now: Double): List<String>? {
        val plan = attack ?: Finish.attack(track, goal.finish, forward)?.also { attack = it } ?: return null
        val rising = (on.grade ?: 0.0) >= 3.0
        when {
            finale == Finale.SPRINT -> {
                if (held || left > 60) return null
                held = true
                return listOf("dawaj")
            }
            left <= Finish.SPRINT_M -> {
                finale = Finale.SPRINT
                held = false
                cue = null
                return listOf("wszystko")
            }
            finale == Finale.NONE && left > plan.left -> {
                if (!warned && left <= plan.left + WARN_M) {
                    warned = true
                    cue = Cue(listOf("zaraz_atak"), now + 12)
                }
                return null
            }
            finale == Finale.NONE -> {
                cue = null
                check(track, on, forward, left, HOT, now)
                return if (finale == Finale.ATTACK) listOf("atak", Voice.watts(target(on, track.effort(on.at, forward, 200.0)))) else listOf("jeszcze_nie", Voice.watts(target(on, 1.0)))
            }
            left <= Finish.LATE_M -> {
                if (finale != Finale.HOLD) return null
                check(track, on, forward, left, MAXED, now)
                finale = Finale.ATTACK
                return listOf("atak", Voice.watts(target(on, 1.0)))
            }
        }
        // Przed podjazdem i za nim: czy tętno i bak dalej pozwalają.
        if (on.toClimb != null && on.toClimb < 40 && now - climbAt > 30) {
            check(track, on, forward, left, HOT, now)
            return climb(track, on, forward, now)
        }
        if (climbing && !rising && left > Finish.LATE_M + 200) {
            climbing = false
            val before = finale
            check(track, on, forward, left, MAXED, now)
            if (before == Finale.ATTACK && finale == Finale.HOLD) return listOf("jeszcze_nie", Voice.watts(target(on, 1.0)))
        }
        if (rising) climbing = true
        val bpm = heartNow(now)
        hotSince = if (bpm != null && bpm >= rider.lthr + MAXED) hotSince ?: now else null
        if (finale == Finale.ATTACK && !held && hotSince.let { it != null && now - it >= 4 }) {
            held = true
            boost = maxOf(1.0, boost - 0.08)
            return listOf("utrzymaj")
        }
        return null
    }

    /** Ile mocy starczy do mety. Za wysokie tętno albo pusty bak: czekamy. */
    private fun check(track: Track, on: Track.On, forward: Boolean, left: Double, hot: Int, now: Double) {
        val bpm = if (heartNow(now) == null) null else mean(hearts, 10.0, now)
        val strong = bpm != null && bpm <= rider.lthr + 3 && fuelPart >= 0.5
        climbTop = if (strong) Finish.STRONG_CLIMB else Finish.CAREFUL_CLIMB
        val most = if (strong) Finish.STRONG else Finish.CAREFUL
        val k = if (bpm != null && bpm >= rider.lthr + hot || finale == Finale.NONE && fuelPart < 0.25) null
        else Finish.strength(track, goal.finish, forward, left, goal.target * on.ratio, rider, fuel, most, climbTop)
        // Na finiszu nie obowiązują już zwykłe sufity tętna.
        redline = false
        // Zysk poniżej 4% to nie atak.
        finale = if (k == null || k < 1.04) Finale.HOLD else Finale.ATTACK
        boost = if (finale == Finale.ATTACK) k!! else 1.0
    }

    /** Zryw: moc daleko ponad progiem przez co najmniej 5 s. Start wyścigu i finisz rządzą się swoimi prawami. */
    private fun surge(now: Double) {
        val top = rider.ftp * (1.2 + 0.05 * slope(now).coerceIn(0.0, 4.0))
        val limit = if (goal.kind == Goal.Kind.WORKOUT) maxOf(top, goal.high * 1.1) else top
        if (recent <= limit || starting(now) || finale != Finale.NONE) {
            surgeSince = null
            surgeCounted = false
            return
        }
        val since = surgeSince ?: now.also { surgeSince = it }
        if (now - since < SURGE_S) return
        surgedAt = now
        if (!surgeCounted) surges++
        surgeCounted = true
    }

    private fun starting(now: Double) = goal.race && !startOver && (!armed || now - armedAt < START_S)

    private fun move(place: Place?, track: Track?, on: Track.On?, now: Double) {
        val old = here
        if (place != null && old != null && place.corner == old.corner && place.forward == old.forward) {
            here = place
            return
        }
        // Do bilansu kółka liczą się proste przejechane do końca, bez zjazdów i tylko przy mocnej jeździe.
        if (old?.toEnd != null && old.toEnd < 40 && (old.length ?: 0.0) >= Track.SHORT_M && worked >= 5 && armed && goal.low != null) {
            lap += Straight(old.corner, old.forward, worked, work / worked, aimWork / worked)
        }
        here = place
        enteredAt = now
        work = 0.0
        worked = 0.0
        aimWork = 0.0
        clearLapse()
    }

    /** Próba wyścigu zaczyna się od nowa z każdą mocną jazdą: rozgrzewka i luźne kółka się nie liczą. */
    private fun restart() {
        counters.values.forEach { it.clear() }
        finale = Finale.NONE
        attack = null
        warned = false
        boost = 1.0
        held = false
        toFinish = 1e9
        surges = 0
        startOver = false
        lastKmSaid = false
    }

    /** Mocna jazda włącza trenera, dwie minuty luzu albo postój go wyciszają. W wyścigu nie wycisza go nic aż do mety. Przy treningu na Karoo i w spokojny dzień czuwa cały czas. */
    private fun arm(now: Double): Boolean {
        if (finale == Finale.OVER) return false
        if (goal.kind != Goal.Kind.HARD) {
            if (!armed) armedAt = now
            armed = true
            return false
        }
        val covered = if (power.isEmpty()) 0.0 else now - power.first()[0]
        // W próbie jeden podjazd na rozgrzewce to jeszcze nie start: liczy się minuta mocnej jazdy.
        val window = if (goal.trial) 60.0 else 20.0
        if (!armed && covered >= window - 2 && mean(window, now) >= 0.85 * goal.target) {
            armed = true
            armedAt = now - (window - 20)
            statusAt = now
            bias = 1.0
            riding.clear()
            if (goal.trial) restart()
            return true
        }
        val quit = when {
            // Wyścig trwa do mety, cokolwiek się stanie: upadek, zator, korek na wąwozie.
            goal.race && !goal.trial -> false
            // Próbę kończy dopiero prawdziwe odpuszczenie, a nie chwila na podjeździe czy zjazd.
            goal.trial -> now - movedAt > TRIAL_STOP_S || riding.size >= RIDING_S && riding.average() < 0.6 * goal.target
            else -> power.isEmpty() || now - powerAt > 60 || covered >= 117 && mean(120.0, now) < 0.66 * goal.target || now - movedAt > 20
        }
        if (armed && quit) {
            armed = false
            lap.clear()
            power.clear()
        }
        return false
    }

    /** Mocna praca: szybka reakcja i zagrzewanie. Spokojne kroki treningu dostają cierpliwszego trenera. */
    private val sharp: Boolean get() = goal.kind == Goal.Kind.HARD || goal.kind == Goal.Kind.WORKOUT && goal.target >= 0.80 * rider.ftp

    /** Interwały ponad próg mają prawo do wysokiego tętna. */
    private val aboveThreshold: Boolean get() = goal.kind == Goal.Kind.WORKOUT && goal.target > rider.ftp * 1.02

    private fun pulse(now: Double): Pulse {
        val bpm = heartNow(now)
        if (bpm == null) {
            redline = false
            overSince = null
            warmSince = null
            longSince = null
            return Pulse.NONE
        }
        val lthr = rider.lthr
        val finishing = finale != Finale.NONE
        val stop = lthr + if (finishing) 20 else if (aboveThreshold) 11 else 6
        overSince = if (bpm >= stop) overSince ?: now else null
        // Równa jazda w wyścigu może trwać do trzech uderzeń ponad próg. W treningu minuta na progu to już za długo.
        val free = goal.heartTop > 0.97
        // Tempo wyścigu trzyma tętno do 178 także po zrywach, więc „po zrywie” zaczyna się dopiero wyżej.
        val warm = lthr + if (free) 2 else -2
        warmSince = if (bpm >= warm) warmSince ?: now else null
        longSince = if (bpm >= lthr + if (free) 4 else 0) longSince ?: now else null
        val surged = now - surgedAt < AFTER_SURGE_S && !(goal.race && now - armedAt < 300)
        if (!redline && overSince.let { it != null && now - it >= 4 }) red(now, lthr - 1, false)
        if (!redline && !finishing && !aboveThreshold) {
            if (surged && warmSince.let { it != null && now - it >= 5 }) red(now, warm - 1, true)
            else if (longSince.let { it != null && now - it >= if (free) 20 else 60 }) red(now, lthr - if (free) 1 else 4, false)
        }
        if (redline && (bpm < release || afterSurge && !surged && bpm < stop - 2)) {
            redline = false
            if (now - redlineAt >= 10 && recent < 0.85 * aim && !downhill(now)) cue = Cue(listOf("wracaj"), now + 8)
        }
        if (redline) return Pulse.STOP
        if (finishing) return Pulse.RIGHT
        limitSince = if (bpm >= lthr) limitSince ?: now else if (bpm < lthr - 2) null else limitSince
        if (!aboveThreshold && limitSince.let { it != null && now - it >= 15 }) return Pulse.LIMIT
        val half = mean(hearts, 30.0, now) ?: return Pulse.NONE
        if (aboveThreshold || goal.low == null) return Pulse.NONE
        // Tętno goni moc z opóźnieniem, więc na początku niskie nic nie znaczy.
        return if (half < goal.heartLow * rider.lthr) (if (now - armedAt > 120) Pulse.RESERVE else Pulse.NONE) else Pulse.RIGHT
    }

    private fun red(now: Double, below: Double, surge: Boolean) {
        redline = true
        redlineAt = now
        release = below
        afterSurge = surge
        stoppedAt = -1e9
    }

    /** Raz na minutę: czy tętno zgadza się z mocą. Zapas podnosi cel tylko temu, kto już go trzyma. */
    private fun tune(now: Double): String? {
        if (goal.kind != Goal.Kind.HARD || finale != Finale.NONE || now - armedAt < 180 || now - biasAt < 90) return null
        val heart = mean(hearts, 60.0, now) ?: return null
        val steady = mean(180.0, now) >= 0.95 * goal.target * bias
        val before = bias
        if (heart < goal.heartLow * rider.lthr && steady && fuelPart > 0.4) bias = minOf(bias + 0.02, goal.raise)
        if (heart > if (goal.race) rider.lthr + 3 else goal.heartTop * rider.lthr) bias = maxOf(bias - 0.02, LOWEST)
        if (bias == before) return null
        biasAt = now
        return if (bias > before) "podnosimy" else if (before >= 1.0) "obnizamy" else null
    }

    private fun decide(place: Place?, on: Track.On?, speed: Double, now: Double): List<String> {
        if (!armed || now - powerAt > 5) {
            advice = Advice.WAIT
            return emptyList()
        }
        // Najpierw bezpieczeństwo: to mówi także w zakręcie.
        if (pulse == Pulse.STOP) {
            advice = Advice.STOP
            // Kto już odpuścił, temu nie trzeba powtarzać.
            val first = stoppedAt < redlineAt
            if ((first || now - stoppedAt >= (if (afterSurge) 40 else 20) && recent > (if (afterSurge) 1.0 else 0.8) * aim) && now >= busyUntil) {
                stoppedAt = now
                toldAt = now
                return say(listOfNotNull(if (afterSurge) "po_zrywie" else "przystopuj", heartNow(now)?.let { Voice.heart(it.toInt()) }), now)
            }
            return emptyList()
        }
        if (goal.kind == Goal.Kind.EASY) return calm(now)
        if (place == null) {
            advice = Advice.CORNER
            return emptyList()
        }
        if (finale == Finale.SPRINT) {
            advice = Advice.PUSH
            return emptyList()
        }
        val since = now - enteredAt
        val free = now - busyUntil
        if (sharp && !blindSaid && now - armedAt > 30 && now - (hearts.lastOrNull()?.get(0) ?: -1e9) > 20 && free >= 1) {
            blindSaid = true
            return say(listOf("brak_tetna"), now)
        }
        if (sharp && surgeSince.let { it != null && now - it >= SURGE_S + 1 } && now - yankAt >= 30) {
            advice = Advice.EASE
            if (free >= 0.7) {
                yankAt = now
                easedAt = now
                return say(listOf(next(Voice.EVEN)), now)
            }
        }
        val window = if (sharp) minOf(WINDOW_S, since - 1) else SOFT_S
        val scale = if (goal.kind == Goal.Kind.HARD) aim / goal.target else 1.0
        val tuned = tune(now)
        if (tuned != null) cue = Cue(listOf(tuned), now + 15)

        if (since >= SETTLE_S) {
            ease(place, since, scale, free, now)?.let { return it }
            push(place, on, speed, mean(window, now), scale, free, now)?.let { return it }
        } else {
            advice = Advice.HOLD
        }

        cue?.let {
            if (now > it.until) cue = null else if (free >= 0.7) {
                cue = null
                return say(it.clips, now)
            }
        }
        if (advice != Advice.HOLD) return emptyList()
        // Koniec startu wyścigu: tu zwykle ucieka reszta kółek.
        if (goal.race && !startOver && now - armedAt >= START_S) {
            startOver = true
            return say(listOf("start_za_nami"), now)
        }
        // Gdy jest dobrze, trener milczy. Tętno podaje tylko wtedy, gdy dochodzi do granicy.
        val every = if (sharp) 70.0 else 240.0
        val clip = pulse.clip
        if (finale == Finale.NONE && now - statusAt >= every && free >= 4 && clip != null && pulse == Pulse.LIMIT && (place.toEnd ?: 100.0) > speed * 4) {
            statusAt = now
            toldAt = now
            heartNow(now)?.let { Voice.heart(it.toInt()) }?.let { return say(listOf(it, clip), now) }
        }
        return emptyList()
    }

    /** Za mocno: dłuższe okno, bo krótkie depnięcie nie jest błędem. */
    private fun ease(place: Place, since: Double, scale: Double, free: Double, now: Double): List<String>? {
        // Pierwsza minuta wyścigu to walka o miejsce, nie o równą moc.
        if (goal.race && !startOver && now - armedAt < 60) return null
        val start = if (goal.race && now - armedAt < START_S) 1.15 else 1.0
        // Poniżej progu nic się nie pali, więc na lekkim spadku nie ma czego hamować.
        val high = (goal.high * scale * start).let { if (goal.kind == Goal.Kind.HARD) maxOf(it, 1.05 * rider.ftp) else it }
        val p = mean(if (sharp) 8.0 else SOFT_S, now)
        val limit = pulse == Pulse.LIMIT
        // Na finiszu bak ma się opróżnić, więc niski nie jest powodem do hamowania.
        val spent = tired && goal.kind == Goal.Kind.HARD && finale == Finale.NONE
        val over = since >= 8 && !(finale != Finale.NONE && toFinish < 400) && (p > high || (limit || spent) && p > 1.03 * scale * goal.target)
        if (!over) {
            highSince = null
            return null
        }
        highSince = highSince ?: now
        if (now - highSince!! < 2) return null
        advice = Advice.EASE
        if (free < 1 || now - easedAt < if (sharp) 15 else 30) return emptyList()
        easedAt = now
        return say(listOf(if (limit) "granica" else if (spent) "zlap_oddech" else next(Voice.EASE)), now)
    }

    /** Za słabo. Zwraca null, gdy wszystko gra. */
    private fun push(place: Place, on: Track.On?, speed: Double, p: Double, scale: Double, free: Double, now: Double): List<String>? {
        val low = goal.low?.let { it * scale }
        val towed = speed * 3.6 > 1.2 * Pacing.speed(slope(now)) && p >= 0.5 * aim
        val excused = low == null || downhill(now) || now < brakingUntil || speed > FAST_MPS || goal.kind == Goal.Kind.HARD && towed ||
            pulse == Pulse.LIMIT || !canPush(now) || tired && goal.kind == Goal.Kind.HARD
        if (!excused) duty.addLast(doubleArrayOf(now, watts, spot))
        val lagging = sharp && !excused && lagging(now)
        val weak = !excused && (p < low!! || lagging)
        // Ostatni odczyt już w celu: noga wróciła sama, nie ma o czym mówić.
        val back = watts >= 0.95 * aim || p >= 0.92 * aim
        if (!weak) {
            lowSince = null
            deepSince = null
            if (!excused) pushes = 0
            advice = Advice.HOLD
            return null
        }
        lowSince = lowSince ?: now
        deepSince = if (p < DEEP * aim) deepSince ?: now else null
        // Noga stanęła: sekunda. Wyraźny spadek: dwie.
        val deep = sharp && deepSince.let { it != null && now - it >= if (p < STOPPED * aim) 1 else 2 }
        val mild = lagging || now - lowSince!! >= if (sharp) 3 else 5
        advice = if (deep || mild) Advice.PUSH else Advice.HOLD
        if (!deep && !mild || back || now < mutedUntil) return null
        // Tuż przed zakrętem dokładanie nie ma sensu.
        if (place.toEnd != null && place.toEnd < speed * 2.5) return null
        // 1.01.2027: w wyścigu drobne spadki zostawały bez uwagi i jedno kółko kosztowało przez to pół minuty.
        val gap = if (!sharp) 30.0 else if (pushes >= 4) 20.0 else if (deep) 10.0 else 15.0
        if (free < 1 || now - pushedAt < gap) return null
        pushedAt = now
        pushes++
        duty.clear()
        cue = null
        if (finale != Finale.NONE && pushes >= 4) {
            // Na finiszu nie dokłada, bo nie ma z czego: ciszej i cel odrobinę niżej.
            mutedUntil = now + 20
            boost = maxOf(1.0, boost - 0.04)
            return null
        }
        val heart = mean(hearts, 30.0, now)
        if (sharp && pushes >= 4 && heart != null && heart >= (goal.heartLow + goal.heartTop) / 2 * rider.lthr) {
            // Trzy uwagi bez skutku przy wysokim tętnie: to nie lenistwo, tylko zmęczenie.
            mutedUntil = now + 20
            bias = maxOf(bias - 0.02, LOWEST)
            biasAt = now
            return say(listOf("zlap_oddech"), now)
        }
        val beat = heartNow(now)?.let { Voice.heart(it.toInt()) }
        if (!deep && finale == Finale.NONE && beat != null && now - toldAt > 40) {
            toldAt = now
            return say(listOf("mozesz_mocniej", beat), now)
        }
        val clip = when {
            !sharp -> "mocniej"
            pushes == 2 && pulse == Pulse.RESERVE -> "zapas_cisnij"
            deep -> next(Voice.WAKE)
            else -> next(Voice.PUSH)
        }
        return say(listOf(clip), now)
    }

    /** Spokojny dzień: jedyna uwaga to „lżej”, gdy pół minuty jedziesz ponad pułap. */
    private fun calm(now: Double): List<String> {
        val covered = power.isNotEmpty() && now - power.first()[0] >= 28
        val over = covered && mean(30.0, now) > goal.high
        advice = if (over) Advice.EASE else Advice.HOLD
        if (!over || now - easedAt < 45) return emptyList()
        easedAt = now
        return say(listOf("lzej"), now)
    }

    private fun say(clips: List<String>, now: Double): List<String> {
        busyUntil = now + Voice.length(clips)
        return clips
    }

    /** Kolejny tekst z puli, żeby dwa razy z rzędu nie padło to samo. */
    private fun next(pool: List<String>): String {
        val i = turns[pool] ?: 0
        turns[pool] = i + 1
        return pool[i % pool.size]
    }

    /** Poza znaną trasą: skręt o ponad 30° w ostatnich 3 s to zakręt. */
    private fun bending(lat: Double, lng: Double, now: Double): Boolean {
        val x = lng * 111320.0 * cos(Math.toRadians(lat))
        val y = lat * 110574.0
        val before = previous
        if (before == null || now - before[2] > 10) {
            previous = doubleArrayOf(x, y, now)
            headings.clear()
            return false
        }
        if (hypot(x - before[0], y - before[1]) >= 4) {
            headings.addLast(doubleArrayOf(now, Math.toDegrees(atan2(x - before[0], y - before[1]))))
            previous = doubleArrayOf(x, y, now)
        }
        while (headings.isNotEmpty() && now - headings.first()[0] > 3) headings.removeFirst()
        if (headings.size < 2) return false
        val first = headings.first()[1]
        return headings.any { abs(((it[1] - first + 540) % 360 + 360) % 360 - 180) > 30 }
    }

    companion object {
        const val WINDOW_S = 3.0

        /** Tak długi postój kończy próbę wyścigu. Samego wyścigu nie kończy nic. */
        const val TRIAL_STOP_S = 180.0
        const val RIDING_S = 180

        /** Bez odczytu mocy przez tyle sekund nie oceniam, tylko liczę kółka. */
        const val BLIND_S = 2.5
        const val SOFT_S = 10.0
        const val SETTLE_S = 3.0

        /** Poniżej tej części celu to już nie wahanie, tylko odpuszczenie. */
        const val DEEP = 0.70
        const val STOPPED = 0.45

        /** Poniżej tej części celu średnio przez DUTY_S to strata czasu, a nie wahanie. */
        const val LAGGING = 0.91
        const val DUTY_S = 15.0
        const val LOWEST = 0.94
        const val START_S = 150.0

        /** Od tylu sekund straty do najlepszego kółka warto o niej mówić. */
        const val BEHIND_S = 2.0
        const val SURGE_S = 4.0

        /** Tętno goni moc, więc po zrywie rośnie jeszcze przez minutę. */
        const val AFTER_SURGE_S = 60.0

        /** Zapowiedź ataku, metry wcześniej. */
        const val WARN_M = 200.0

        /** Tętno ponad progowe, przy którym nie ma ataku: przed podjazdem i za nim. */
        const val HOT = 8
        const val MAXED = 12
        const val BRAKING_MPS = 1.5

        /** Spadek w procentach, od którego to zjazd: swobodne toczenie nie jest tam błędem. */
        const val DOWNHILL = -2.0

        /** Szybciej niż 38 km/h to zjazd: dokładanie niewiele daje. */
        const val FAST_MPS = 38 / 3.6
    }
}
