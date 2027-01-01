package pl.bagatela.trener

import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Trener na KOM-ie. Zasada: gdy jest dobrze, milczy. Odzywa się, gdy jest coś do zrobienia: za słabo mimo zapasu sił
 * i tętna, za mocno, zmiana prowadzenia, topniejąca przewaga albo brak szans. Prowadzącemu podaje same metry.
 */
class KomDoping {
    private val power = ArrayDeque<DoubleArray>()
    private val gaps = ArrayDeque<DoubleArray>()
    private var heart = 0.0
    private var heartAt = -1e9
    private var lastPower: Double? = null

    /** Ile pracy ponad próg (J) zostało. Liczone przez całą jazdę, więc pamięta poprzedni KOM. */
    var tank: Double? = null
        private set
    var rider = Rider.DEFAULT

    /** Uznane, że na tym segmencie nie ma szans. */
    var given = false
        private set
    private var hopelessSince: Double? = null
    private var hopeSince: Double? = null
    private var spokeAt = -1e9
    private var fault: Fault? = null
    private var faultSince = -1e9
    private var told = false
    private var ahead: Boolean? = null
    private var fast = false
    private var sprint = false

    fun startRide() {
        tank = null
        lastPower = null
        power.clear()
        start(-1e9)
    }

    /** Początek segmentu. */
    fun start(now: Double) {
        given = false
        hopelessSince = null
        hopeSince = null
        gaps.clear()
        spokeAt = now
        fault = null
        told = false
        ahead = null
        fast = false
        sprint = false
    }

    fun onHeart(bpm: Double?, now: Double) {
        if (bpm == null || bpm < 40) return
        heart = bpm
        heartAt = now
    }

    fun onPower(watts: Double?, now: Double) {
        if (watts == null) return
        val dt = lastPower?.let { now - it } ?: 0.0
        lastPower = now
        power.addLast(doubleArrayOf(now, watts))
        while (power.first()[0] < now - 40) power.removeFirst()
        val full = rider.reserve
        val left = tank ?: full
        // Ponad progiem zapas ubywa, poniżej wraca, tym wolniej, im jest pełniejszy.
        val change = if (watts > rider.ftp) rider.ftp - watts else (rider.ftp - watts) * (full - left) / full
        tank = (left + change * dt.coerceIn(0.0, 5.0)).coerceIn(0.0, full)
    }

    private fun mean(seconds: Double, now: Double): Double? =
        power.filter { it[0] > now - seconds }.takeIf { it.size >= seconds / 3 }?.let { l -> l.sumOf { it[1] } / l.size }

    /** Moc, którą da się utrzymać przez tyle sekund przy tym, co zostało w nogach. */
    fun sustainable(seconds: Double): Double = rider.ftp + (tank ?: rider.reserve) / maxOf(seconds, 20.0)

    /** Nagrania na tę sekundę. Pusto: cisza. v w fazie ON. */
    fun onSecond(v: KomView, now: Double): List<String> {
        if (v.phase != KomPhase.ON) return emptyList()
        gaps.addLast(doubleArrayOf(now, v.meters))
        while (gaps.first()[0] < now - 20) gaps.removeFirst()
        val limit = sustainable(v.eta)
        val watts = mean(10.0, now)
        val effort = mean(30.0, now)
        val bpm = heart.takeIf { now - heartAt < 8 }
        // Kto już zwolnił do progu, temu nie trzeba tego powtarzać, choć tętno spada z opóźnieniem.
        val hot = bpm != null && bpm >= rider.lthr * HOT && (watts == null || watts > rider.ftp)
        val over = watts != null && watts > limit * 1.08
        // Bez odczytu mocy i tętna nie popędzam, bo nie wiem, czy to nie jest już maks.
        val spare = watts != null && bpm != null && watts < limit * 0.92 && bpm < rider.lthr
        val margin = v.record - v.elapsed - v.eta

        judge(v, effort, limit, hot, now)?.let { return say(it, now) }
        if (given) return emptyList()

        // Finisz: tylko wtedy, gdy wynik jest jeszcze otwarty.
        if (v.eta <= 20) {
            if (sprint || margin > SAFE_S) return emptyList()
            sprint = true
            return say(listOf("wszystko"), now)
        }
        // Tuż przed finiszem cisza, żeby nie zagłuszyć „do kreski”.
        if (v.elapsed < 10 || v.eta < 26) return emptyList()

        // Najczęstszy błąd na krótkim segmencie: pierwsze pół minuty ponad stan.
        if (!fast && v.elapsed in 12.0..30.0 && watts != null && watts > sustainable(v.record) * 1.30) {
            fast = true
            fault = Fault.HARD
            return say(listOf("mocny_poczatek", "rowniej"), now)
        }
        // Zmiana prowadzenia.
        val lead = when {
            v.meters < -3 -> true
            v.meters > 3 -> false
            else -> ahead
        }
        val turned = ahead != null && lead != ahead
        if (turned && now - spokeAt < 5) return emptyList()
        if (lead != null) ahead = lead
        val found = fault(v, hot, over, spare, margin)
        if (turned) {
            fault = found
            faultSince = now
            return say(listOf(if (lead == true) "kom_wychodzisz" else "kom_wyprzedza") + listOfNotNull(clip(found, lead == true)), now)
        }

        // Coś jest do zrobienia: od razu, a potem dopiero, gdy uwaga nic nie dała.
        if (found != fault) {
            fault = found
            faultSince = now
            told = false
        }
        if (found != null) {
            val wait = if (told) AGAIN_S else 5.0
            if (now - faultSince < 3 || now - spokeAt < wait) return emptyList()
            told = true
            return say(listOf(distance(v.meters), clip(found, v.meters <= 0)!!), now)
        }

        // Nic do poprawy, więc cisza. Sama przewaga: często, gdy jest krucha, rzadko, gdy jest bezpieczna.
        if (v.meters <= -3) return if (now - spokeAt >= if (margin > SAFE_S) CALM_GAP_S else GAP_S) say(listOf(distance(v.meters)), now) else emptyList()
        // Strata rośnie mimo dobrej mocy: sama liczba, bo nie ma czego poprawić.
        val losing = now - gaps.first()[0] > 15 && v.meters > gaps.first()[1] + 4
        return if (v.meters > 3 && losing && now - spokeAt >= AGAIN_S) say(listOf(distance(v.meters)), now) else emptyList()
    }

    /** Co jest do poprawy. */
    private enum class Fault { WEAK, HARD, MELTING }

    /** null: wszystko gra albo nie ma czego poprawiać. */
    private fun fault(v: KomView, hot: Boolean, over: Boolean, spare: Boolean, margin: Double): Fault? {
        val now = gaps.last()[0]
        val melting = v.meters < 0 && now - gaps.first()[0] > 15 && v.meters > gaps.first()[1] + 4
        return when {
            // Przed samą metą nie ma już czego oszczędzać.
            v.eta > CALM_S && (over || hot && margin > SAFE_S) -> Fault.HARD
            // Bezpieczna przewaga może topnieć, byle starczyła do mety.
            melting && margin < SAFE_S -> if (spare) Fault.WEAK else Fault.MELTING
            v.meters > 3 && spare -> Fault.WEAK
            else -> null
        }
    }

    private fun clip(fault: Fault?, lead: Boolean): String? = when (fault) {
        null -> null
        Fault.HARD -> if (lead) "kom_przystopuj" else "kom_rowno_odrobisz"
        Fault.WEAK -> if (lead) "kom_topnieje_dodaj" else "kom_zapas_gon"
        Fault.MELTING -> "kom_topnieje"
    }

    /** Czy jest jeszcze o co walczyć. Zwraca nagrania, gdy zdanie się zmienia. */
    private fun judge(v: KomView, effort: Double?, limit: Double, hot: Boolean, now: Double): List<String>? {
        val time = v.record - v.elapsed
        val hopeless = when {
            v.meters <= 0 || v.eta < 15 -> false
            time <= 1 -> true
            effort == null || v.elapsed < 45 || v.elapsed < v.record * 0.25 -> false
            else -> {
                // Ile mocy trzeba od teraz do mety. Na twardym szutrze moc rośnie mniej więcej z prędkością do potęgi 1,8.
                val need = effort * maxOf(v.eta / time, 0.5).pow(1 / 0.55)
                val falling = v.meters > gaps.first()[1] + 1 && now - gaps.first()[0] > 15
                val flatOut = effort > limit * 0.90 || hot
                need > limit * 1.12 && falling && flatOut || need > limit * 1.6
            }
        }
        if (!given) {
            val since = if (hopeless) hopelessSince ?: now else null
            hopelessSince = since
            if (since != null && (now - since >= 10 || time <= 1)) {
                given = true
                hopeSince = null
                return listOf("kom_odpusc")
            }
        } else {
            // Pomyłka jest możliwa: lider mógł zwolnić na końcówce. Gdy znów prowadzisz, trener wraca.
            val since = if (v.meters <= 0) hopeSince ?: now else null
            hopeSince = since
            if (since != null && now - since >= 3) {
                given = false
                hopelessSince = null
                ahead = true
                return listOf("kom_wracasz")
            }
        }
        return null
    }

    private fun say(clips: List<String>, now: Double): List<String> {
        spokeAt = now
        return clips
    }

    companion object {
        /** Co tyle sekund same metry, gdy przewaga jest krucha i gdy jest bezpieczna. */
        const val GAP_S = 11.0
        const val CALM_GAP_S = 30.0

        /** Ta sama uwaga drugi raz dopiero po takim czasie: najpierw trzeba dać szansę nogom. */
        const val AGAIN_S = 18.0

        /** Od tylu sekund przewagi na mecie wygrana jest bezpieczna. */
        const val SAFE_S = 5.0

        /** Od tylu sekund do mety trener już nie hamuje. */
        const val CALM_S = 45.0

        /** Tętno, przy którym na segmencie nie ma już czego dokładać: 184 przy progowym 177. */
        const val HOT = 1.04
        private const val FAR_M = 200
        /** Metry co 5, a od 100 co 10. meters jak na segmencie: minus to przewaga. */
        fun distance(meters: Double): String {
            val m = kotlin.math.abs(meters)
            if (m < 3) return "kom_rowno"
            val n = if (m < 100) maxOf((m / 5).roundToInt() * 5, 5) else (m / 10).roundToInt() * 10
            val side = if (meters < 0) "kp" else "ks"
            return if (n > FAR_M) "${side}_daleko" else "$side$n"
        }

        /** Wszystko, co może paść: do sprawdzenia, czy jest nagrane. */
        val CLIPS = (listOf(
            "wszystko", "mocny_poczatek", "rowniej", "kom_wychodzisz", "kom_wyprzedza", "kom_odpusc", "kom_wracasz",
            "kom_przystopuj", "kom_rowno_odrobisz", "kom_zapas_gon", "kom_topnieje", "kom_topnieje_dodaj", "kom_rowno", "kp_daleko", "ks_daleko",
        ) + listOf("kp", "ks").flatMap { s -> ((5..100 step 5) + (110..FAR_M step 10)).map { "$s$it" } }).toSet()
    }
}
