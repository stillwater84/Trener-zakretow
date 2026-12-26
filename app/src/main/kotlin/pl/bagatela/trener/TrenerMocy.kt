package pl.bagatela.trener

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot

/** Teksty trenera mocy, po kilka na każdą okazję, żeby ucho się nie przyzwyczaiło. */
object Voice {
    const val HEART_MIN = 140
    const val HEART_MAX = 195
    const val SECONDS_MAX = 40

    /** Moc trochę spadła. */
    val PUSH = listOf("mocniej", "docisnij", "jeszcze_troche")

    /** Moc siadła: zamyślenie albo lenistwo. */
    val WAKE = listOf("halo", "nie_spij", "cisnij", "noga_na_pedal")
    val EASE = listOf("lzej", "spokojnie")
    val GOOD = listOf("o_to_chodzi", "dobrze_tak", "trzymaj")
    val HYPE = listOf("noga_podaje", "rywal", "nie_odpuszczaj", "pieknie", "walcz", "mocny")
    val STRAIGHT = listOf("dluga_prosta", "ogien")
    private val OTHER = listOf(
        "przystopuj", "granica", "zlap_oddech", "zapas_cisnij", "podnosimy", "obnizamy", "zapas_tetna", "tetno_ok", "tetno_gora",
        "podjazd", "ostatni_km", "start_za_nami", "zaczynamy", "rekord", "szybciej_o", "wolniej_o", "rowno_z_rekordem",
        "kolko", "mocny_poczatek", "rezerwa", "rowne_proste",
    )

    /** Wszystko, co trener mocy może powiedzieć. Test sprawdza, czy każde ma nagranie. */
    val all: List<String> = PUSH + WAKE + EASE + GOOD + HYPE + STRAIGHT + OTHER +
        (HEART_MIN..HEART_MAX).map { "t$it" } + (1..SECONDS_MAX).map { "s$it" }

    fun heart(bpm: Int): String? = if (bpm in HEART_MIN..HEART_MAX) "t$bpm" else null

    /** Przybliżona długość wypowiedzi w sekundach. */
    fun length(clips: List<String>) = clips.sumOf { if (it.length == 4 && it[0] == 't') 2.0 else 1.3 }
}

/** Ocena tętna względem tego, jakie powinno być przy tym wysiłku. */
enum class Pulse(val label: String, val clip: String?) {
    NONE("", null),
    RESERVE("ZAPAS", "zapas_tetna"),
    RIGHT("OK", "tetno_ok"),
    LIMIT("GRANICA", "tetno_gora"),
    STOP("STOP", "przystopuj"),
}

/** To, co trener mocy pokazuje na kafelku. */
data class PowerView(
    val advice: Advice,
    val watts: Int,
    val goal: Goal,
    val heart: Int?,
    val target: Int = goal.target.toInt(),
    val pulse: Pulse = Pulse.NONE,
)

/**
 * Trener mocy. Co sekundę patrzy na średnią moc z 3 s i porównuje ją z celem dla tego miejsca.
 *
 * Jak myśli:
 * - **Im większy spadek, tym szybciej reaguje.** Poniżej 70% celu odzywa się po dwóch sekundach, przy zerze po jednej, przy lekkim spadku po czterech.
 * - **Milczy tylko w samym zakręcie**, w metrach, w których naprawdę odpuszczasz, a trzy sekundy za nim już sprawdza, czy ciśniesz.
 * - **Odróżnia lenistwo od rozsądku.** Nie popędza na zjeździe, przy hamowaniu, na czyimś kole i tuż przed zakrętem.
 * - **Tętno rządzi mocą.** Zapas podnosi cel, granica wstrzymuje popędzanie, a skok ponad próg o 6 uderzeń zatrzymuje.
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
    private var ghostSide: Boolean? = null

    // Decyzje
    var armed = false
        private set
    private var armedAt = -1e9
    var advice = Advice.WAIT
        private set
    var pulse = Pulse.NONE
        private set
    private var redline = false
    private var overSince: Double? = null
    private var limitSince: Double? = null
    private var brakingUntil = -1e9
    private var movedAt = -1e9

    /** Poprawka celu od tętna: 1,02 znaczy cel wyższy o 2%. */
    var bias = 1.0
        private set
    private var biasAt = -1e9
    private var deepSince: Double? = null
    private var lowSince: Double? = null
    private var highSince: Double? = null
    private var pushes = 0
    private var pushedAt = -1e9
    private var easedAt = -1e9
    private var mutedUntil = -1e9
    private var corrected = false
    private var praisedAt = -1e9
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
        recent.toInt(), goal, heartNow(now)?.toInt(), aim.toInt(), pulse,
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

    private fun clearLapse() {
        deepSince = null
        lowSince = null
        highSince = null
        pushes = 0
    }

    /** Pauza albo zmiana trybu: rozpoczęta prosta i kółko przepadają, paliwo zostaje. */
    fun reset() {
        armed = false
        advice = Advice.WAIT
        pulse = Pulse.NONE
        redline = false
        here = null
        previous = null
        cue = null
        corrected = false
        overSince = null
        limitSince = null
        clearLapse()
        listOf(headings, aims, power, hearts, speeds).forEach { it.clear() }
        lap.clear()
        ghosts.values.forEach { it.abort() }
    }

    /** Zwraca nagrania do odtworzenia albo pustą listę. */
    fun onLocation(lat: Double, lng: Double, speed: Double, now: Double, epochMs: Long): List<String> {
        lastTick = now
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
        // Znana trasa: nachylenie z profilu, bez opóźnienia czujnika.
        on?.grade?.let { onGrade(it, now) }
        spot = if (goal.kind == Goal.Kind.HARD) goal.target * bias * (on?.ratio ?: Pacing.UNKNOWN) * Pacing.factor(slope(now)) else goal.target
        aims.addLast(doubleArrayOf(now, spot))
        while (now - aims.first()[0] >= WINDOW_S) aims.removeFirst()
        aim = aims.sumOf { it[1] } / aims.size

        val bend = bending(lat, lng, now)
        var place = if (on != null) on.place else if (bend) null else Place(0, true, null)
        if (speed < 1.5) place = null else movedAt = now
        move(place, now)
        pulse = pulse(now)
        val done = if (track != null && on != null) loop(track, on, speed, now, epochMs) else null
        if (track == null) ghosts.values.forEach { it.abort() }
        if (done != null) return say(done, now)
        if (arm(now)) return say(listOf("zaczynamy"), now)
        return decide(place, on, speed, now)
    }

    /** Kółko: duch, podsumowanie na mecie, zapowiedzi podjazdu i ostatniego kilometra. */
    private fun loop(track: Track, on: Track.On, speed: Double, now: Double, epochMs: Long): List<String>? {
        val forward = on.forward ?: return null
        val ghost = ghosts.getValue(track.index)
        val key = Ghost.key(track.index, forward)
        if (forward != ghostSide) ghost.abort()
        ghostSide = forward
        if (track.crossedLine) {
            val times = ghost.finish(on.progress, now)
            val best = bests[key]
            val report = if (lap.size >= track.straights(forward) * 3 / 4) LapReport(epochMs, lap.toList()) else null
            lap.clear()
            lastKmSaid = false
            ghost.begin(now - on.progress / maxOf(speed, 2.0))
            if (times != null && (best == null || times.last() < best.last())) {
                newBest = key to times
                bests = bests + (key to times)
            }
            if (report != null) finished = report
            if (report == null || !armed) return null
            val race = if (times == null || best == null) emptyList() else if (times.last() < best.last()) listOf("rekord") else Ghost.clips(times.last() - best.last())
            return listOf("kolko") + race + report.clips().drop(1)
        }
        if (!ghost.running && on.progress < 60 && speed >= 1.5) ghost.begin(now - on.progress / speed)
        val km = ghost.pass(on.progress, now)
        if (!armed || goal.low == null) return null
        if (km != null) {
            val best = bests[key]?.getOrNull(km * 10 - 1)
            val mine = ghost.time(km)
            if (best != null && mine != null) Ghost.clips(mine - best).takeIf { it.isNotEmpty() }?.let { cue = Cue(it, now + 12) }
        }
        if (!lastKmSaid && track.length - on.progress in 900.0..1000.0) {
            lastKmSaid = true
            cue = Cue(cue?.clips.orEmpty() + "ostatni_km", now + 12)
        }
        if (on.toClimb != null && on.toClimb < 40 && now - climbAt > 30) {
            climbAt = now
            if (cue == null) cue = Cue(listOf("podjazd"), now + 6)
        }
        return null
    }

    private fun move(place: Place?, now: Double) {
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
        if (place?.length != null && place.length >= LONG_M && cue == null && armed && sharp) cue = Cue(listOf(next(Voice.STRAIGHT)), now + 3)
    }

    /** Mocna jazda włącza trenera, dwie minuty luzu albo postój go wyciszają. Przy treningu na Karoo i w spokojny dzień czuwa cały czas. */
    private fun arm(now: Double): Boolean {
        if (goal.kind != Goal.Kind.HARD) {
            if (!armed) armedAt = now
            armed = true
            return false
        }
        val covered = if (power.isEmpty()) 0.0 else now - power.first()[0]
        if (!armed && covered >= 18 && mean(20.0, now) >= 0.85 * goal.target) {
            armed = true
            armedAt = now
            statusAt = now
            bias = 1.0
            startOver = false
            return true
        }
        if (armed && (power.isEmpty() || now - powerAt > 60 || covered >= 117 && mean(120.0, now) < 0.66 * goal.target || now - movedAt > 20)) {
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
        val bpm = heartNow(now) ?: return Pulse.NONE.also { redline = false }
        val stop = rider.lthr + if (aboveThreshold) 11 else 6
        overSince = if (bpm >= stop) overSince ?: now else null
        if (overSince.let { it != null && now - it >= 4 }) redline = true
        if (bpm < rider.lthr - 1) redline = false
        if (redline) return Pulse.STOP
        limitSince = if (bpm >= rider.lthr) limitSince ?: now else if (bpm < rider.lthr - 2) null else limitSince
        if (!aboveThreshold && limitSince.let { it != null && now - it >= 15 }) return Pulse.LIMIT
        val half = mean(hearts, 30.0, now) ?: return Pulse.NONE
        if (aboveThreshold || goal.low == null) return Pulse.NONE
        // Tętno goni moc z opóźnieniem, więc na początku niskie nic nie znaczy.
        return if (half < goal.heartLow * rider.lthr) (if (now - armedAt > 120) Pulse.RESERVE else Pulse.NONE) else Pulse.RIGHT
    }

    /** Raz na minutę: czy tętno zgadza się z mocą. Zapas podnosi cel tylko temu, kto już go trzyma. */
    private fun tune(now: Double): String? {
        if (goal.kind != Goal.Kind.HARD || now - armedAt < 180 || now - biasAt < 90) return null
        val heart = mean(hearts, 60.0, now) ?: return null
        val steady = mean(180.0, now) >= 0.95 * goal.target * bias
        val before = bias
        if (heart < goal.heartLow * rider.lthr && steady && fuelPart > 0.4) bias = minOf(bias + 0.02, goal.raise)
        if (heart > goal.heartTop * rider.lthr) bias = maxOf(bias - 0.02, LOWEST)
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
            if (now - stoppedAt >= 20 && now >= busyUntil) {
                stoppedAt = now
                corrected = false
                return say(listOfNotNull("przystopuj", heartNow(now)?.let { Voice.heart(it.toInt()) }), now)
            }
            return emptyList()
        }
        if (goal.kind == Goal.Kind.EASY) return calm(now)
        if (place == null) {
            advice = Advice.CORNER
            return emptyList()
        }
        val since = now - enteredAt
        val free = now - busyUntil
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
        val good = goal.low.let { it != null && recent >= it * scale } && since >= SETTLE_S
        if (corrected && good && free >= 2.5) {
            corrected = false
            if (now - praisedAt < 25) return emptyList()
            praisedAt = now
            return say(listOf(next(Voice.GOOD)), now)
        }
        val every = if (sharp) 70.0 else 240.0
        val clip = pulse.clip
        if (now - statusAt >= every && free >= 4 && clip != null && (place.toEnd ?: 100.0) > speed * 4) {
            statusAt = now
            heartNow(now)?.let { Voice.heart(it.toInt()) }?.let { return say(listOf(it, clip), now) }
        }
        if (sharp && good && pulse != Pulse.LIMIT && free >= 15) return say(listOf(next(Voice.HYPE)), now)
        return emptyList()
    }

    /** Za mocno: dłuższe okno, bo krótkie depnięcie nie jest błędem. */
    private fun ease(place: Place, since: Double, scale: Double, free: Double, now: Double): List<String>? {
        val start = if (goal.race && now - armedAt < START_S) 1.15 else 1.0
        // Poniżej progu nic się nie pali, więc na lekkim spadku nie ma czego hamować.
        val high = (goal.high * scale * start).let { if (goal.kind == Goal.Kind.HARD) maxOf(it, 1.05 * rider.ftp) else it }
        val p = mean(if (sharp) 8.0 else SOFT_S, now)
        val limit = pulse == Pulse.LIMIT
        val spent = tired && goal.kind == Goal.Kind.HARD
        val over = since >= 8 && (p > high || (limit || spent) && p > 1.03 * scale * goal.target)
        if (!over) {
            highSince = null
            return null
        }
        highSince = highSince ?: now
        if (now - highSince!! < 2) return null
        advice = Advice.EASE
        if (free < 1 || now - easedAt < if (sharp) 10 else 30) return emptyList()
        easedAt = now
        corrected = true
        return say(listOf(if (limit) "granica" else if (spent) "zlap_oddech" else next(Voice.EASE)), now)
    }

    /** Za słabo. Zwraca null, gdy wszystko gra. */
    private fun push(place: Place, on: Track.On?, speed: Double, p: Double, scale: Double, free: Double, now: Double): List<String>? {
        val low = goal.low?.let { it * scale }
        val towed = speed * 3.6 > 1.2 * Pacing.speed(slope(now)) && p >= 0.5 * aim
        val excused = low == null || downhill(now) || now < brakingUntil || speed > FAST_MPS || goal.kind == Goal.Kind.HARD && towed ||
            pulse == Pulse.LIMIT || tired && goal.kind == Goal.Kind.HARD
        val weak = !excused && p < low!!
        // Ostatni odczyt już w celu: noga wróciła sama, nie ma o czym mówić.
        val back = watts >= 0.95 * aim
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
        val mild = now - lowSince!! >= if (sharp) 4 else 5
        advice = if (deep || mild) Advice.PUSH else Advice.HOLD
        if (!deep && !mild || back || now < mutedUntil) return null
        // Tuż przed zakrętem dokładanie nie ma sensu.
        if (place.toEnd != null && place.toEnd < speed * 2.5) return null
        val gap = if (!sharp) 30.0 else if (pushes < 3) 6.0 else 12.0
        if (free < 1 || now - pushedAt < gap) return null
        pushedAt = now
        pushes++
        corrected = true
        cue = null
        val heart = mean(hearts, 30.0, now)
        if (sharp && pushes >= 4 && heart != null && heart >= (goal.heartLow + goal.heartTop) / 2 * rider.lthr) {
            // Trzy uwagi bez skutku przy wysokim tętnie: to nie lenistwo, tylko zmęczenie.
            mutedUntil = now + 20
            bias = maxOf(bias - 0.02, LOWEST)
            biasAt = now
            return say(listOf("zlap_oddech"), now)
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
        const val SOFT_S = 10.0
        const val SETTLE_S = 3.0

        /** Poniżej tej części celu to już nie wahanie, tylko odpuszczenie. */
        const val DEEP = 0.70
        const val STOPPED = 0.45
        const val LOWEST = 0.94
        const val START_S = 150.0
        const val LONG_M = 250.0
        const val BRAKING_MPS = 1.5

        /** Spadek w procentach, od którego to zjazd: swobodne toczenie nie jest tam błędem. */
        const val DOWNHILL = -2.0

        /** Szybciej niż 38 km/h to zjazd: dokładanie niewiele daje. */
        const val FAST_MPS = 38 / 3.6
    }
}
