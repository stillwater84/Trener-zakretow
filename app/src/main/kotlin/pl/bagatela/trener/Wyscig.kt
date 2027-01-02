package pl.bagatela.trener

import kotlin.math.pow

/**
 * Licznik kółek od startu jazdy. Kółko liczy się na linii, ale tylko po przejechaniu większości pętli,
 * bo start bywa z bocznej drogi albo tuż przed linią.
 */
class LapCounter(private val length: Double) {
    /** Pełne kółka za Tobą. */
    var done = 0
        private set
    private var ridden = 0.0
    private var last: Double? = null

    fun clear() {
        done = 0
        ridden = 0.0
        last = null
    }

    /** Zawrócenie: metry liczą się teraz w drugą stronę. */
    fun turn() {
        last = null
    }

    /** Czy najbliższe minięcie linii będzie pełnym kółkiem. left: metry do linii. */
    fun fullAt(left: Double) = ridden + left >= PART * length

    /** at: metry od linii w kierunku jazdy. Zwraca true, gdy właśnie minęło pełne kółko. */
    fun move(at: Double): Boolean {
        val before = last
        last = at
        if (before == null) return false
        val step = ((at - before) % length + length) % length
        // Skok ponad pół kilometra to skrót albo zgubiony GPS, a wartość tuż pod całym kółkiem to cofnięcie.
        if (step < JUMP_M) ridden += step
        val crossed = before - at > length / 2
        if (!crossed || ridden < PART * length) return false
        ridden = 0.0
        done++
        return true
    }

    private companion object {
        const val JUMP_M = 500.0
        const val PART = 0.7
    }
}

/** Skąd atakować: za którym zakrętem i ile metrów przed metą. */
data class Attack(val corner: Int, val left: Double)

/** Etap finiszu wyścigu. HOLD: tętno albo bak nie pozwoliły zaatakować, czekamy na ostatnie metry. */
enum class Finale { NONE, HOLD, ATTACK, SPRINT, OVER }

/** Finisz: najdłuższa prosta 1,2–3 km przed metą i moc, na którą starczy zapasu dokładnie do kreski. */
object Finish {
    const val FAR_M = 3000.0
    const val NEAR_M = 1200.0

    /** Ostatnie metry: wszystko, co zostało. */
    const val SPRINT_M = 130.0

    /** Kto nie miał z czego atakować wcześniej, rusza stąd. */
    const val LATE_M = 300.0
    const val SPRINT = 1.93

    /** Zapas, którego nie planuję wydać: model się myli, a głowa lubi mieć z czego przyspieszyć. */
    const val MARGIN = 0.08

    /** Pułapy: zwykły atak i atak przy zapasie w tętnie i baku. Drugi człon to moc na stromym względem progu. */
    const val CAREFUL = 1.16
    const val CAREFUL_CLIMB = 1.40
    const val STRONG = 1.22
    const val STRONG_CLIMB = 1.50

    fun attack(track: Track, finish: Double, forward: Boolean): Attack? {
        val seen = LinkedHashMap<Int, Pair<Double, Double>>()
        var left = FAR_M
        while (left >= NEAR_M) {
            val place = track.straight(track.before(finish, left, forward), forward)
            // Liczy się tylko prosta, której początek widać, a nie końcówka uciętej.
            if (place?.toEnd != null && place.corner !in seen && place.toEnd > place.length!! - 15) seen[place.corner] = left to place.length
            left -= 5
        }
        val best = seen.filter { (_, v) -> track.effort(track.before(finish, v.first, forward), forward, v.second) > 0.75 }.maxByOrNull { it.value.second } ?: return null
        return Attack(best.key, best.value.first)
    }

    /**
     * Ile razy mocniej od zwykłego celu można jechać do mety. Liczy bak kawałek po kawałku:
     * ponad progiem ubywa, w zakrętach i na zjazdach trochę wraca. null = nie starczy nawet na zwykły cel.
     */
    fun strength(track: Track, finish: Double, forward: Boolean, left: Double, flat: Double, rider: Rider, fuel: Double, most: Double, climb: Double): Double? {
        var best: Double? = null
        var k = 1.0
        while (k <= most + 1e-9) {
            if (!lasts(track, finish, forward, left, flat, rider, fuel, k, climb)) break
            best = k
            k += 0.01
        }
        return best
    }

    private fun lasts(track: Track, finish: Double, forward: Boolean, from: Double, flat: Double, rider: Rider, start: Double, k: Double, climb: Double): Boolean {
        var fuel = start
        var left = from
        while (left > 0) {
            val at = track.before(finish, left, forward)
            val g = track.grade(at, forward) ?: 0.0
            val base = flat * Pacing.factor(g)
            val corner = track.straight(at, forward) == null
            val usual = (if (corner) Pacing.CORNER_KMH else Pacing.speed(g) * QUICK) / 3.6
            val watts = when {
                corner -> flat * Pacing.CORNER
                left <= SPRINT_M -> maxOf(base * k, SPRINT * rider.ftp)
                g < PowerCoach.DOWNHILL -> flat * 0.7
                else -> minOf(base * k, climb * rider.ftp)
            }
            val dt = STEP / (usual * (watts / base).coerceIn(0.9, 2.0).pow(0.55))
            val over = watts - rider.ftp
            fuel -= if (over > 0) over * dt else over * dt * (1 - fuel / rider.reserve)
            if (fuel < MARGIN * rider.reserve) return false
            left -= STEP
        }
        return true
    }

    /** W wyścigu jedzie się szybciej niż na treningu przy tej samej mocy z tabeli. */
    private const val QUICK = 1.1
    private const val STEP = 10.0
}
