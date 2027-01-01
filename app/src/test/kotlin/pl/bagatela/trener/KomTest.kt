package pl.bagatela.trener

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Tryb KOM na prawdziwej liście segmentów: dojazd 6 km prostą, segment ze stałą prędkością i odjazd. */
class KomTest {
    private val text = File("../komy/komy.csv").readText()
    private val koms = Kom.parse(text)

    private class Ride(val cues: List<Pair<KomCue, KomView>>, val views: List<KomView>)

    private fun ride(kom: Kom, seconds: Double, coach: KomCoach, route: Boolean): Ride {
        val s = kom.line.start
        val e = kom.line.end
        val spots = listOf(Spot(s.lat - 0.054, s.lng)) + (0..200).map { kom.line.spotAt(kom.line.length * it / 200) } + Spot(e.lat + 0.02, e.lng)
        val line = Line(spots)
        if (route) coach.navigate(encode(spots)) else coach.roam = true
        coach.startRide()
        val cues = ArrayList<Pair<KomCue, KomView>>()
        val views = ArrayList<KomView>()
        val into = line.length - kom.line.length - Line.meters(e, spots.last())
        var at = 0.0
        var t = 0.0
        while (at < line.length) {
            val p = line.spotAt(at)
            val v = if (at < into) 8.0 else kom.line.length / seconds
            coach.onLocation(p.lat, p.lng, v, t).forEach { cues += it to coach.view }
            views += coach.view
            // Ostatni krok przed startem kończy się dokładnie na nim, żeby czas segmentu był znany.
            val step = if (at < into && at + v > into) into - at else v
            at += step
            t += step / v
        }
        return Ride(cues, views)
    }

    private fun encode(spots: List<Spot>): String {
        val out = StringBuilder()
        fun add(v: Int) {
            var x = if (v < 0) (v shl 1).inv() else v shl 1
            while (x >= 32) { out.append(((32 or (x and 31)) + 63).toChar()); x = x shr 5 }
            out.append((x + 63).toChar())
        }
        var lat = 0
        var lng = 0
        for (p in spots) {
            val a = Math.round(p.lat * 1e5).toInt()
            val b = Math.round(p.lng * 1e5).toInt()
            add(a - lat); add(b - lng)
            lat = a; lng = b
        }
        return out.toString()
    }

    @Test fun list() {
        assertTrue(koms.isNotEmpty())
        assertTrue(Kom.version(text) > 0)

        assertTrue(koms.all { it.watts in 150..450 })
        assertEquals(null, Kom.parse("bez watów;100;ktoś;51.0,17.0 51.01,17.0").single().watts)
        assertTrue(Kom.parse("# wersja 9\nzepsuty;wiersz\n").isEmpty())
    }

    @Test fun winsAndWarnsInTime() {
        for (kom in koms) {
            val r = ride(kom, kom.seconds - 6, KomCoach(koms), true)
            assertEquals(kom.name, listOf(KomCue.REST, KomCue.GO, KomCue.START, KomCue.WON), r.cues.map { it.first })
            assertEquals(5000.0, r.cues[0].second.meters, 30.0)
            assertEquals(kom.watts, r.cues[0].second.watts)
            assertEquals(kom.seconds, r.cues[0].second.record, 0.0)
            assertEquals(105.0, r.cues[1].second.meters, 10.0)
            assertEquals(-6.0, r.cues[3].second.seconds, 1.5)
            assertTrue(r.views.filter { it.phase == KomPhase.ON }.takeLast(50).all { it.meters < 0 })
        }
    }

    @Test fun losesAndShowsMissingMeters() {
        val kom = koms.last()
        val r = ride(kom, kom.seconds + 8, KomCoach(listOf(kom)), false)
        assertEquals(KomCue.LOST, r.cues.last().first)
        assertEquals(8.0, r.cues.last().second.seconds, 1.5)
        assertTrue(r.views.last { it.phase == KomPhase.ON }.meters in 30.0..90.0)
    }

    /** Sekundy do mety: przy równej jeździe szacunek myli się najwyżej o kilka sekund i na mecie schodzi do zera. */
    @Test fun estimatesSecondsLeft() {
        for (kom in koms) for (change in listOf(-10.0, 0.0, 40.0)) {
            val seconds = kom.seconds + change
            val on = ride(kom, seconds, KomCoach(listOf(kom)), true).views.filter { it.phase == KomPhase.ON }
            val speed = kom.line.length / seconds
            on.drop(45).forEach { assertEquals("${kom.name} $change", it.left / speed, it.eta, 3.0 + it.left / speed * 0.1) }
            assertTrue(on.last().eta < 4)
        }
    }

    /** Pod prąd i bez trasy w zwykłym trybie kafelek nie rusza pomiaru. */
    @Test fun ignoresOppositeDirection() {
        val kom = koms.last()
        val coach = KomCoach(koms).also { it.roam = true; it.startRide() }
        var at = kom.line.length
        var t = 0.0
        val cues = ArrayList<KomCue>()
        while (at > 0) {
            val p = kom.line.spotAt(at)
            cues += coach.onLocation(p.lat, p.lng, 7.0, t)
            at -= 7; t += 1
        }
        assertTrue(KomCue.START !in cues)
        val quiet = KomCoach(koms).also { it.startRide() }
        assertTrue(quiet.onLocation(kom.line.start.lat, kom.line.start.lng, 7.0, 0.0).isEmpty())
        assertEquals(KomPhase.NONE, quiet.view.phase)
    }

    /** Jazda z 1.01.2027: droga biegnie ok. 30 m od singla, po którym idzie segment, i Strava przejazdu nie zaliczyła. */
    @Test fun noticesRoadBesideSegment() {
        val rows = File("src/test/resources/obok.csv").readLines()
        val kom = Kom.parse(rows[0]).single()
        val road = rows[1].split(" ").map { p -> p.split(",").let { Spot(it[0].toDouble(), it[1].toDouble()) } }
        val coach = KomCoach(listOf(kom)).also { it.navigate(encode(listOf(Spot(51.6568, 18.03)) + road)); it.startRide() }
        val cues = ArrayList<Pair<KomCue, Double>>()
        cues += coach.onLocation(51.6568, 17.99, 8.0, 5000.0).map { it to 5000.0 }
        assertEquals(listOf(KomCue.REST_BESIDE), cues.map { it.first })
        for (row in rows.drop(2)) {
            val (t, lat, lng) = row.split(",").map { it.toDouble() }
            cues += coach.onLocation(lat, lng, 8.0, t).map { it to t }
        }
        val started = cues.single { it.first == KomCue.START }.second
        assertTrue("$cues", cues.single { it.first == KomCue.BESIDE }.second - started in 1.0..20.0)
        assertEquals(KomCue.MISSED, cues.last().first)
        assertTrue(cues.none { it.first == KomCue.BACK })
    }

    /** Trasa po śladzie, ale z przesunięciem typowym dla mapy (8 m), nie budzi alarmu. */
    @Test fun toleratesMapError() {
        for (kom in koms) {
            val spots = (0..200).map { kom.line.spotAt(kom.line.length * it / 200) }.map { Spot(it.lat + 0.00005, it.lng + 0.00008) }
            val s = spots.first()
            val coach = KomCoach(listOf(kom)).also { it.navigate(encode(listOf(Spot(s.lat - 0.04, s.lng)) + spots)); it.startRide() }
            assertEquals(listOf(KomCue.REST), coach.onLocation(s.lat - 0.03, s.lng, 8.0, 0.0))
        }
    }

    /** Leśna przeprawa 1.01.2027: falstart, powrót i drugi start. Liczy się drugi przejazd, tak jak na Stravie. */
    @Test fun restartsAfterTurningBack() {
        for (kom in koms) for (route in listOf(true, false)) {
            val spots = (0..200).map { kom.line.spotAt(kom.line.length * it / 200) }
            val s = spots.first()
            val before = Spot(s.lat - (spots[20].lat - s.lat), s.lng - (spots[20].lng - s.lng))
            val coach = KomCoach(listOf(kom)).also { if (route) it.navigate(encode(listOf(before) + spots)) else it.roam = true; it.startRide() }
            val lane = Line(listOf(before) + spots)
            val start = lane.length - kom.line.length
            val cues = ArrayList<Pair<KomCue, KomView>>()
            var t = 0.0
            fun go(from: Double, to: Double, v: Double) {
                var at = from
                while (if (to > from) at < to else at > to) {
                    val p = lane.spotAt(at)
                    coach.onLocation(p.lat, p.lng, v, t).forEach { cues += it to coach.view }
                    at += if (to > from) v else -v
                    t += 1
                }
            }
            go(0.0, start + 220, 7.0)
            go(start + 220, start - 60, 4.0)
            go(start - 60, lane.length + 1, kom.line.length / (kom.seconds - 6))
            val p = lane.end
            coach.onLocation(p.lat + (p.lat - spots[190].lat) / 5, p.lng + (p.lng - spots[190].lng) / 5, 7.0, t + 1).forEach { cues += it to coach.view }
            assertEquals("${kom.name} $route $cues", 2, cues.count { it.first == KomCue.START })
            assertEquals("${kom.name} $route ${cues.map { it.first to it.second.seconds }}", KomCue.WON, cues.last().first)
            assertEquals(-6.0, cues.last().second.seconds, 2.5)
        }
    }
}
