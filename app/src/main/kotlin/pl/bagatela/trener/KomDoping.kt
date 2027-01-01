package pl.bagatela.trener

import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Doping na KOM-ie. Co kilka sekund mówi, ile metrów prowadzisz albo tracisz, i co z tym zrobić. Popędza tylko wtedy,
 * gdy bilans sił i tętno pokazują zapas, hamuje, gdy jedziesz ponad stan, a gdy nie ma szans, każe odpuścić.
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
    private var turn = 0
    private var ahead: Boolean? = null
    private var fast = false
    private var sprint = 0
    private val used = HashMap<List<String>, Int>()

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
        turn = 0
        ahead = null
        fast = false
        sprint = 0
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
        val hot = bpm != null && bpm >= rider.lthr * HOT
        val over = watts != null && watts > limit * 1.08
        // Bez odczytu mocy i tętna nie popędzam, bo nie wiem, czy to nie jest już maks.
        val spare = watts != null && bpm != null && watts < limit * 0.92 && bpm < rider.lthr
        val margin = v.record - v.elapsed - v.eta
        val melting = v.meters < 0 && now - gaps.first()[0] > 15 && v.meters > gaps.first()[1] + 4

        judge(v, effort, limit, hot, now)?.let { return say(it, now) }
        if (given) return emptyList()

        // Finisz: jedna zapowiedź i jeden doping. Przy pewnej wygranej nie każę się zabijać.
        if (v.eta <= 20 && sprint == 0) {
            sprint = 1
            return say(listOf(if (margin > SAFE_S) "kom_dowiez" else "wszystko"), now)
        }
        if (v.eta <= 9 && sprint == 1 && now - spokeAt >= 5) {
            sprint = 2
            return say(listOf("dawaj"), now)
        }
        if (sprint > 0 || v.elapsed < 10) return emptyList()

        // Najczęstszy błąd na krótkim segmencie: pierwsze pół minuty ponad stan.
        if (!fast && v.elapsed in 12.0..30.0 && watts != null && watts > sustainable(v.record) * 1.30) {
            fast = true
            return say(listOf("mocny_poczatek", "rowniej"), now)
        }
        // Zmiana prowadzenia jest ważniejsza niż kolejka uwag.
        val lead = when {
            v.meters < -3 -> true
            v.meters > 3 -> false
            else -> ahead
        }
        val turned = ahead != null && lead != ahead
        if (lead != null) ahead = lead
        if (turned && now - spokeAt >= 5) {
            turn = 1
            return say(listOf(if (lead == true) "kom_wychodzisz" else "kom_wyprzedza") + advice(v, lead == true, hot, over, spare, margin, false), now)
        }
        if (now - spokeAt < if (turn == 0) 4.0 else GAP_S) return emptyList()
        turn++
        // Na zmianę: metry z radą i sam doping.
        if (turn % 2 == 1) return say(listOf(distance(v.meters)) + advice(v, v.meters <= 0, hot, over, spare, margin, melting), now)
        return say(listOf(cheer(v.meters <= 0, melting, (hot || over) && v.eta > CALM_S, spare)), now)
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

    private fun advice(v: KomView, lead: Boolean, hot: Boolean, over: Boolean, spare: Boolean, margin: Double, melting: Boolean): List<String> = listOf(
        when {
            lead && melting -> if (spare) "kom_topnieje_dodaj" else "kom_topnieje"
            // Przed samą metą nie ma już czego oszczędzać.
            lead && (hot || over) && v.eta > CALM_S && margin > SAFE_S -> "kom_przystopuj"
            lead && over && v.eta > CALM_S -> "kom_nie_spal"
            lead && spare -> if (margin > SAFE_S) "kom_zapas_spokoj" else "kom_zapas"
            lead -> "trzymaj"
            over && v.eta > CALM_S -> "kom_rowno_odrobisz"
            spare -> "kom_zapas_gon"
            hot -> "walcz"
            v.eta < 45 -> "nie_odpuszczaj"
            else -> "kom_do_odrobienia"
        },
    )

    private fun cheer(lead: Boolean, melting: Boolean, strained: Boolean, spare: Boolean): String = next(
        when {
            spare && (!lead || melting) -> PUSH
            melting -> DEFEND
            strained && lead -> CALM
            lead -> PRAISE
            else -> FIGHT
        },
    )

    /** Kolejny tekst z puli, żeby się nie powtarzały. */
    private fun next(pool: List<String>): String {
        val i = used[pool] ?: 0
        used[pool] = i + 1
        return pool[i % pool.size]
    }

    private fun say(clips: List<String>, now: Double): List<String> {
        spokeAt = now
        return clips
    }

    companion object {
        /** Odstęp między uwagami, od początku do początku. */
        const val GAP_S = 11.0

        /** Od tylu sekund przewagi na mecie wygrana jest bezpieczna. */
        const val SAFE_S = 5.0

        /** Od tylu sekund do mety trener już nie hamuje. */
        const val CALM_S = 45.0

        /** Tętno, przy którym na segmencie nie ma już czego dokładać: 184 przy progowym 177. */
        const val HOT = 1.04
        private const val FAR_M = 200
        val PUSH = listOf("docisnij", "cisnij", "ogien", "zapas_cisnij")
        val PRAISE = listOf("noga_podaje", "pieknie", "o_to_chodzi", "mocny")
        val FIGHT = listOf("walcz", "nie_odpuszczaj", "kom_gon", "mocny")
        val DEFEND = listOf("nie_odpuszczaj", "walcz", "mocny")
        val CALM = listOf("rowniej", "kom_oddychaj")

        /** Metry co 5, a od 100 co 10. meters jak na segmencie: minus to przewaga. */
        fun distance(meters: Double): String {
            val m = kotlin.math.abs(meters)
            if (m < 3) return "kom_rowno"
            val n = if (m < 100) maxOf((m / 5).roundToInt() * 5, 5) else (m / 10).roundToInt() * 10
            val side = if (meters < 0) "kp" else "ks"
            return if (n > FAR_M) "${side}_daleko" else "$side$n"
        }

        /** Wszystko, co może paść: do sprawdzenia, czy jest nagrane. */
        val CLIPS = (PUSH + PRAISE + FIGHT + CALM + listOf(
            "kom_dowiez", "wszystko", "dawaj", "mocny_poczatek", "rowniej", "kom_wychodzisz", "kom_wyprzedza", "kom_odpusc", "kom_wracasz", "kom_topnieje", "kom_topnieje_dodaj",
            "kom_przystopuj", "kom_nie_spal", "kom_zapas_spokoj", "kom_zapas", "trzymaj", "kom_rowno_odrobisz", "kom_zapas_gon",
            "walcz", "nie_odpuszczaj", "kom_do_odrobienia", "kom_rowno", "kp_daleko", "ks_daleko",
        ) + listOf("kp", "ks").flatMap { s -> ((5..100 step 5) + (110..FAR_M step 10)).map { "$s$it" } }).toSet()
    }
}
