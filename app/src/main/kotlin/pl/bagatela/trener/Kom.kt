package pl.bagatela.trener

import kotlin.math.cos
import kotlin.math.hypot

/** Punkt mapy w stopniach. */
data class Spot(val lat: Double, val lng: Double)

/** Linia na mapie liczona w metrach: segment albo cała trasa. */
class Line(spots: List<Spot>) {
    private val lat0 = spots.first().lat
    private val lng0 = spots.first().lng
    private val kx = 111320.0 * cos(Math.toRadians(lat0))
    private val xs = DoubleArray(spots.size) { (spots[it].lng - lng0) * kx }
    private val ys = DoubleArray(spots.size) { (spots[it].lat - lat0) * KY }
    private val sums = DoubleArray(spots.size).also { for (i in 1 until it.size) it[i] = it[i - 1] + hypot(xs[i] - xs[i - 1], ys[i] - ys[i - 1]) }
    val length = sums.last()
    val start = spots.first()
    val end = spots.last()

    /** at: metry od początku, off: metry w bok od linii. */
    data class Place(val at: Double, val off: Double)

    /** Najbliższe miejsce między from a to. Przed początkiem at jest ujemne, za końcem większe od długości. */
    fun place(p: Spot, from: Double = -1e9, to: Double = 1e9): Place? {
        val px = (p.lng - lng0) * kx
        val py = (p.lat - lat0) * KY
        var best: Place? = null
        for (i in 1 until xs.size) {
            if (sums[i] < from || sums[i - 1] > to) continue
            val dx = xs[i] - xs[i - 1]
            val dy = ys[i] - ys[i - 1]
            val len = sums[i] - sums[i - 1]
            if (len <= 0) continue
            var t = ((px - xs[i - 1]) * dx + (py - ys[i - 1]) * dy) / (len * len)
            if (i > 1) t = maxOf(t, 0.0)
            if (i < xs.size - 1) t = minOf(t, 1.0)
            val off = hypot(px - xs[i - 1] - t * dx, py - ys[i - 1] - t * dy)
            if (best == null || off < best.off) best = Place(sums[i - 1] + t * len, off)
        }
        return best
    }

    /** Czy ruch z a do b idzie przeciwnie do początku linii. */
    fun against(a: Spot, b: Spot): Boolean {
        val far = spotAt(minOf(30.0, length))
        val dx = (far.lng - lng0) * kx
        val dy = (far.lat - lat0) * KY
        val mx = (b.lng - a.lng) * kx
        val my = (b.lat - a.lat) * KY
        return dx * mx + dy * my < -0.3 * hypot(dx, dy) * hypot(mx, my)
    }

    fun spotAt(at: Double): Spot {
        var i = 1
        while (i < sums.size - 1 && sums[i] < at) i++
        val len = sums[i] - sums[i - 1]
        val t = if (len > 0) ((at - sums[i - 1]) / len).coerceIn(0.0, 1.0) else 0.0
        return Spot(lat0 + (ys[i - 1] + (ys[i] - ys[i - 1]) * t) / KY, lng0 + (xs[i - 1] + (xs[i] - xs[i - 1]) * t) / kx)
    }

    /** Wszystkie miejsca, w których linia przechodzi obok punktu. */
    fun visits(p: Spot, near: Double): List<Double> {
        val found = ArrayList<Double>()
        var best: Place? = null
        var at = 0.0
        while (at <= length) {
            val here = place(p, at, at + STEP)
            if (here != null && here.off <= near) {
                if (best == null || here.off < best.off) best = here
            } else if (best != null) {
                found += best.at
                best = null
            }
            at += STEP
        }
        best?.let { found += it.at }
        return found
    }

    companion object {
        private const val KY = 111200.0
        private const val STEP = 25.0

        /** Zapis Google, dokładność 5 miejsc. Tak trasę podaje Karoo. */
        fun decode(text: String): List<Spot> {
            val out = ArrayList<Spot>()
            var i = 0
            var lat = 0
            var lng = 0
            fun next(): Int {
                var shift = 0
                var value = 0
                while (i < text.length) {
                    val b = text[i++].code - 63
                    value = value or ((b and 31) shl shift)
                    shift += 5
                    if (b < 32) break
                }
                return if (value and 1 != 0) (value shr 1).inv() else value shr 1
            }
            while (i < text.length) {
                lat += next()
                lng += next()
                out += Spot(lat / 1e5, lng / 1e5)
            }
            return out
        }

        fun meters(a: Spot, b: Spot) = hypot((a.lat - b.lat) * KY, (a.lng - b.lng) * 111320.0 * cos(Math.toRadians(a.lat)))
    }
}

/** Segment do zdobycia: rekord w sekundach, droga od startu do mety i moc potrzebna na rekord (szacunek) albo null. */
class Kom(val name: String, val seconds: Double, val leader: String, spots: List<Spot>, val watts: Int? = null) {
    val line = Line(spots)

    companion object {
        /** Wiersze: nazwa;sekundy rekordu;lider;punkty „szer,dł szer,dł”;waty (można pominąć). Pierwszy wiersz: „# wersja N”. */
        fun parse(text: String): List<Kom> = text.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.mapNotNull { row ->
            val f = row.split(";")
            runCatching {
                val spots = f[3].trim().split(" ").map { p -> p.split(",").let { Spot(it[0].toDouble(), it[1].toDouble()) } }
                Kom(f[0].trim(), f[1].toDouble(), f[2].trim(), spots, f.getOrNull(4)?.trim()?.toIntOrNull()).takeIf { spots.size > 1 && it.seconds > 0 && it.line.length > 50 }
            }.getOrNull()
        }

        fun version(text: String): Int = Regex("# wersja (\\d+)").find(text)?.groupValues?.get(1)?.toIntOrNull() ?: 0
    }
}

/** Etap jazdy względem KOM-u. */
enum class KomPhase { NONE, FAR, REST, GO, ON, DONE }

/**
 * To, co widać na kafelku. meters: przed segmentem odległość do startu, na segmencie strata do lidera
 * (minus: prowadzisz). seconds: wynik na mecie, minus to KOM. eta: szacowane sekundy do mety.
 * record i watts: czas rekordu i moc, której wymaga.
 */
data class KomView(
    val phase: KomPhase,
    val name: String = "",
    val meters: Double = 0.0,
    val left: Double = 0.0,
    val seconds: Double = 0.0,
    val eta: Double = 0.0,
    val record: Double = 0.0,
    val watts: Int? = null,
    val elapsed: Double = 0.0,
    /** Jedziesz obok śladu segmentu, więc Strava go nie zaliczy. Przed startem: trasa prowadzi obok. */
    val beside: Boolean = false,
    /** KOM wybrany ręcznie, a nie pierwszy z kolei. */
    val picked: Boolean = false,
    /** Tuż po dotknięciu kafelka: widać nazwę wybranego KOM-u. */
    val choosing: Boolean = false,
)

/** Zdarzenie warte dźwięku. */
enum class KomCue { REST, REST_BESIDE, GO, START, BESIDE, BACK, WON, LOST, MISSED }

/** Prowadzi przez KOM-y: odległość do startu, rozpęd, wirtualny lider i wynik. */
class KomCoach(private val koms: List<Kom>) {
    private class Stop(val kom: Kom, val at: Double, val beside: Boolean = false) {
        var rested = false
        var warned = false
        var gone = false

        /** Zawrócił na start, żeby spróbować jeszcze raz. */
        var retry = false
    }

    /** Najbliższe minięcie startu: jego chwila to początek pomiaru, tak jak na Stravie. */
    private class Gate(var meters: Double = 1e9, var at: Double = 0.0)

    private class Run(val kom: Kom, val stop: Stop?, val gate: Gate, var at: Double, val chosen: Boolean) {
        var lostSince: Double? = null
        var last = 0.0

        /** Odległość od śladu, wygładzona, żeby pojedynczy błąd GPS nie robił alarmu. */
        var off = 0.0
        var beside = false
        var besideFor = 0.0

        /** Najdalsze miejsce na segmencie: cofnięcie się od niego to zawrócenie. */
        var peak = at

        /** Prędkość z ostatnich kilkunastu sekund. Zaczyna od tempa lidera. */
        var pace = kom.line.length / kom.seconds

        /** Najbliższe minięcie mety: ratuje pomiar, gdy zawracasz dokładnie na niej. */
        val finish = Gate()
    }

    private var routeText: String? = null
    private var route: Line? = null
    private var position: Double? = null
    private var stops = emptyList<Stop>()
    private var free = koms.map { Stop(it, 0.0) }
    private val gates = koms.associateWith { Gate() }
    private var before: Pair<Spot, Double>? = null
    private var run: Run? = null
    private var doneAt = -1e9

    /** KOM wybrany dotknięciem kafelka. Null: kolejność z trasy. */
    private var pick: Stop? = null
    private var pickedAt = -1e9
    private var speedNow = 0.0
    private var toward = false

    /** Kolejny KOM wstecz od tego, na który teraz prowadzę. Za pierwszym jest ostatni, a powrót na automatyczny wyłącza wybór. */
    fun back(now: Double) {
        // Na segmencie przypadkowe dotknięcie niczego nie psuje. Po zatrzymaniu można wybierać.
        if (run != null && speedNow > STOPPED_MS) return
        val here = before?.first
        val all = candidates().let { c -> if (route != null) c else c.sortedBy { s -> here?.let { Line.meters(it, s.kom.line.start) } ?: 0.0 } }
        if (all.isEmpty()) return
        val at = position
        val auto = all.firstOrNull { !it.gone && it !== run?.stop && !(route != null && at != null && at > it.at + 150) }
        val from = pick ?: run?.stop ?: auto
        val i = all.indexOf(from)
        // Po ostatnim KOM-ie pierwsze dotknięcie wraca do ostatniego, a na segmencie wybiera ten, na którym stoję.
        val next = if (pick == null && run != null) all[maxOf(i, 0)] else all[if (i <= 0) all.size - 1 else i - 1]
        run?.let { it.gate.meters = 1e9 }
        run = null
        doneAt = -1e9
        pickedAt = now
        toward = false
        pick = next.takeIf { it !== auto }?.also { it.rested = false; it.warned = false }
        view = KomView(
            KomPhase.FAR, next.kom.name, here?.let { Line.meters(it, next.kom.line.start) } ?: 0.0,
            record = next.kom.seconds, watts = next.kom.watts, beside = next.beside, picked = pick != null, choosing = true,
        )
    }

    /** Bez wczytanej trasy szuka segmentów w pobliżu tylko w trybie KOM. */
    var roam = false

    @Volatile
    var view = KomView(KomPhase.NONE)
        private set

    /** Rozpęd i segment: wtedy reszta trenera milczy. */
    val busy get() = view.phase == KomPhase.GO || view.phase == KomPhase.ON
    val resting get() = view.phase == KomPhase.REST

    fun startRide() {
        reset()
        pick = null
        position = null
        (stops + free).forEach { it.rested = false; it.warned = false; it.gone = false }
        view = KomView(KomPhase.NONE)
    }

    /** Pauza albo koniec zapisu: pomiar przerwany. */
    fun reset() {
        run = null
        before = null
        gates.values.forEach { it.meters = 1e9 }
        doneAt = -1e9
    }

    /** Trasa z nawigacji Karoo albo null. Ta sama trasa podana drugi raz niczego nie zeruje. */
    fun navigate(polyline: String?, reversed: Boolean = false) {
        val key = polyline?.let { "$reversed$it" }
        if (key == routeText) return
        routeText = key
        pick = null
        position = null
        val spots = polyline?.let { Line.decode(it) }.orEmpty().let { if (reversed) it.reversed() else it }
        route = if (spots.size > 1) Line(spots) else null
        stops = route?.let { line -> koms.flatMap { on(line, it) }.sortedBy { it.at } }.orEmpty()
    }

    /** KOM-y na trasie w kolejności jazdy: nazwa i metry od początku. */
    fun plan(): List<Pair<String, Double>> = stops.map { it.kom.name to it.at }

    /** Trasa prowadzi segmentem, gdy mija jego start, środek i metę we właściwej kolejności. */
    private fun on(line: Line, kom: Kom): List<Stop> = line.visits(kom.line.start, NEAR_M).filter { at ->
        val len = kom.line.length
        val end = line.place(kom.line.end, at + len * 0.8, at + len * 1.2 + 60)
        val middle = line.place(kom.line.spotAt(len / 2), at, at + len + 60)
        end != null && end.off < NEAR_M && end.at > at + len * 0.7 && middle != null && middle.off < NEAR_M
    }.map { Stop(kom, it, apart(line, kom, it)) }

    /** Trasa idzie obok segmentu: na co najmniej BESIDE_LEN_M metrach z rzędu jest od jego śladu za daleko. */
    private fun apart(line: Line, kom: Kom, from: Double): Boolean {
        var run = 0.0
        var at = 30.0
        while (at < kom.line.length - 30) {
            val off = line.place(kom.line.spotAt(at), from - 60, from + kom.line.length * 1.2 + 60)?.off ?: 1e9
            run = if (off > BESIDE_M) run + 10 else 0.0
            if (run >= BESIDE_LEN_M) return true
            at += 10
        }
        return false
    }

    fun onLocation(lat: Double, lng: Double, speed: Double, now: Double): List<KomCue> {
        val here = Spot(lat, lng)
        speedNow = speed
        val cues = ArrayList<KomCue>()
        passGates(here, now)
        follow(here)
        val active = run
        if (active != null) ride(active, here, now, cues) else if (!start(here, now, cues)) approach(here, speed, now, cues)
        before = here to now
        return cues
    }

    /** Pilnuje, kiedy dokładnie minąłeś start każdego segmentu, z dokładnością lepszą niż odczyt co sekundę. */
    private fun passGates(here: Spot, now: Double) {
        val (from, then) = before ?: return
        for ((kom, gate) in gates) {
            // Stare minięcie startu (falstart, postój) nie może zasłonić nowego.
            if (run?.kom !== kom && now - gate.at > 30) gate.meters = 1e9
            // Przejazd przez start pod prąd, na przykład powrót po falstarcie, niczego nie zaczyna.
            if (Line.meters(here, kom.line.start) < 300) { if (!kom.line.against(from, here)) pass(gate, kom.line.start, from, then, here, now) }
            else if (run?.kom !== kom) gate.meters = 1e9
        }
        run?.let { if (it.at > it.kom.line.length - 80) pass(it.finish, it.kom.line.end, from, then, here, now) }
    }

    private fun pass(gate: Gate, post: Spot, from: Spot, then: Double, here: Spot, now: Double) {
        if (Line.meters(from, here) < 0.5) return
        val leg = Line(listOf(from, here))
        val at = (leg.place(post)?.at ?: return).coerceIn(0.0, leg.length)
        val meters = Line.meters(leg.spotAt(at), post)
        if (meters > gate.meters) return
        gate.meters = meters
        gate.at = then + (now - then) * at / leg.length
    }

    private fun follow(here: Spot) {
        val line = route ?: return
        val last = position
        val close = last?.let { line.place(here, it - 60, it + 400) }?.takeIf { it.off < OFF_M }
        // Po zjechaniu z trasy szukam najpierw dalszego ciągu, a dopiero potem czegokolwiek.
        val found = close ?: line.place(here, last ?: -1e9)?.takeIf { it.off < OFF_M } ?: line.place(here)?.takeIf { it.off < OFF_M }
        position = found?.at?.coerceIn(0.0, line.length) ?: last
        away = found == null
    }

    private var away = false

    private fun candidates() = if (route != null) stops else if (roam) free else emptyList()

    private fun start(here: Spot, now: Double, cues: MutableList<KomCue>): Boolean {
        for (stop in pick?.let { listOf(it) } ?: candidates()) {
            val chosen = stop === pick
            if (stop.gone && route == null && !chosen) continue
            val gate = gates.getValue(stop.kom)
            val gateM = if (stop.beside) NEAR_M else GATE_M
            if (gate.meters > gateM || now - gate.at > 40) continue
            // Ten sam segment może być na trasie kilka razy: liczy się tylko najbliższe miejsce.
            if (route != null && !chosen && (stop.gone || position?.let { kotlin.math.abs(it - stop.at) > 250 } == true)) continue
            val place = stop.kom.line.place(here, -1.0, 150.0) ?: continue
            if (place.off > gateM || place.at !in 8.0..150.0) continue
            // Dopóki do startu się zbliżam, to jadę pod prąd.
            if (Line.meters(here, stop.kom.line.start) < gate.meters + 5) continue
            stop.gone = true
            stop.retry = false
            pick = null
            run = Run(stop.kom, stop, gate, place.at, chosen).also { it.last = now }
            cues += KomCue.START
            show(run!!, now)
            return true
        }
        return false
    }

    private fun ride(r: Run, here: Spot, now: Double, cues: MutableList<KomCue>) {
        val len = r.kom.line.length
        val place = r.kom.line.place(here, r.at - 60, r.at + 200)
        if (place == null || place.off > OFF_M) {
            val since = r.lostSince ?: now.also { r.lostSince = it }
            if (now - since > 15) {
                run = null
                r.gate.meters = 1e9
                view = KomView(KomPhase.NONE)
            } else {
                if (now - since > 5) beside(r, true, cues)
                view = view.copy(meters = gap(r, now), elapsed = now - r.gate.at, beside = r.beside)
            }
            return
        }
        r.lostSince = null
        r.peak = maxOf(r.peak, place.at)
        if (place.at < r.peak - BACK_M) {
            run = null
            r.gate.meters = 1e9
            r.stop?.let { it.gone = false; it.retry = true; if (r.chosen) { pick = it; it.warned = false } }
            view = KomView(KomPhase.NONE)
            return
        }
        val passed = r.finish.meters < 25 && Line.meters(here, r.kom.line.end) > r.finish.meters + 12
        if (place.at >= len || passed) {
            val crossed = if (r.finish.meters < 40) r.finish.at else now
            val seconds = crossed - r.gate.at - r.kom.seconds
            val missed = r.besideFor > maxOf(BESIDE_MAX_S, r.kom.seconds * 0.15)
            view = KomView(KomPhase.DONE, r.kom.name, seconds / r.kom.seconds * len, 0.0, seconds, beside = missed)
            cues += if (missed) KomCue.MISSED else if (seconds < 0) KomCue.WON else KomCue.LOST
            r.gate.meters = 1e9
            run = null
            doneAt = now
            return
        }
        val dt = now - r.last
        if (dt > 0) {
            r.pace += ((place.at - r.at) / dt - r.pace) * minOf(dt / PACE_S, 1.0)
            r.off += (place.off - r.off) * minOf(dt / OFF_S, 1.0)
            if (r.off > BESIDE_M) beside(r, true, cues) else if (r.off < BESIDE_M * 0.6) beside(r, false, cues)
            if (r.beside) r.besideFor += dt
        }
        r.at = place.at
        r.last = now
        show(r, now)
    }

    private fun beside(r: Run, now: Boolean, cues: MutableList<KomCue>) {
        if (r.beside == now) return
        r.beside = now
        cues += if (now) KomCue.BESIDE else KomCue.BACK
    }

    /** Ile metrów przede mną jest lider. Jedzie równo, bo Strava podaje tylko jego czas na mecie. */
    private fun gap(r: Run, now: Double) = (now - r.gate.at) / r.kom.seconds * r.kom.line.length - r.at

    private fun show(r: Run, now: Double) {
        val left = r.kom.line.length - r.at
        view = KomView(KomPhase.ON, r.kom.name, gap(r, now), left, eta = left / speed(r, now), record = r.kom.seconds, elapsed = now - r.gate.at, beside = r.beside)
    }

    /** Tempo na resztę segmentu: pół na pół średnia od startu i ostatnie sekundy. Na początku liczy się głównie tempo lidera. */
    private fun speed(r: Run, now: Double): Double {
        val leader = r.kom.line.length / r.kom.seconds
        val average = (r.at + leader * PACE_S) / (now - r.gate.at + PACE_S)
        return maxOf((average + r.pace) / 2, 1.0)
    }

    private fun approach(here: Spot, speed: Double, now: Double, cues: MutableList<KomCue>) {
        val next = if (route != null) {
            val at = position
            // Start minięty bez wjazdu na segment czeka tylko wtedy, gdy wrócę przed niego. Pozycja na trasie, która
            // przechodzi tędy kilka razy, potrafi przeskoczyć do przodu, więc niczego nie skreślam na stałe.
            stops.firstOrNull { !it.gone && !(at != null && at > it.at + if (it.retry) it.kom.line.length else 150.0) }?.let { it to if (at == null || away) Line.meters(here, it.kom.line.start) else maxOf(it.at - at, 0.0) }
        } else {
            candidates().filter { !it.gone }.map { it to Line.meters(here, it.kom.line.start) }.minByOrNull { it.second }
        }
        val target = pick?.let { it to Line.meters(here, it.kom.line.start) } ?: next
        val (stop, meters) = target ?: run {
            if (now - doneAt > SHOW_S) view = KomView(KomPhase.NONE)
            return
        }
        val chosen = stop === pick
        if (chosen) before?.first?.let { from ->
            // Do wybranego KOM-u wraca się często pod prąd: rozpęd dopiero po nawrocie, przed linią startu.
            if (Line.meters(from, here) > 0.5) toward = !stop.kom.line.against(from, here) && (stop.kom.line.place(here)?.at ?: 0.0) < 5
        }
        val phase = when {
            chosen && !toward -> if (meters <= REST_M) KomPhase.REST else KomPhase.FAR
            meters <= GO_M + speed.coerceIn(0.0, 15.0) -> KomPhase.GO
            meters <= REST_M -> KomPhase.REST
            else -> KomPhase.FAR
        }
        if (phase == KomPhase.GO && !stop.warned) {
            stop.warned = true
            stop.rested = true
            cues += KomCue.GO
        }
        // Wynik poprzedniego segmentu zostaje na chwilę, chyba że trzeba się już rozpędzać.
        if (now - doneAt < SHOW_S && phase != KomPhase.GO) return
        if (phase == KomPhase.REST && !stop.rested) {
            stop.rested = true
            cues += if (stop.beside) KomCue.REST_BESIDE else KomCue.REST
        }
        view = KomView(phase, stop.kom.name, meters, record = stop.kom.seconds, watts = stop.kom.watts, beside = stop.beside, picked = chosen, choosing = now - pickedAt < NAME_S)
    }

    companion object {
        const val REST_M = 5000.0
        const val GO_M = 100.0
        const val SHOW_S = 25.0
        private const val NAME_S = 5.0
        private const val STOPPED_MS = 2.0
        private const val PACE_S = 15.0
        /** Szerzej niż bramka startu: trasę biegnącą równolegle do segmentu też trzeba zauważyć i przed nią ostrzec. */
        private const val NEAR_M = 80.0
        private const val OFF_M = 60.0
        private const val GATE_M = 40.0

        /**
         * Od tylu metrów od śladu segmentu Strava może nie zaliczyć przejazdu. Próg z jazdy 1.01.2027:
         * na zaliczonym segmencie średnia z 20 s wynosiła do 6 m, na niezaliczonym (droga obok singla) od 23 do 46 m.
         */
        const val BESIDE_M = 15.0
        private const val BESIDE_LEN_M = 80.0
        private const val BESIDE_MAX_S = 15.0
        private const val OFF_S = 8.0
        private const val BACK_M = 60.0
    }
}
