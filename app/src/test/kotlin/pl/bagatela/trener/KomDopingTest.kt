package pl.bagatela.trener

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

/** Doping na segmencie 2 km z rekordem 280 s. Prędkość zależy od mocy tak jak na twardym szutrze. */
class KomDopingTest {
    private val record = 280.0
    private val length = 2000.0

    private fun ride(need: Double, heart: Double?, watts: (Double) -> Double): List<Pair<Double, String>> {
        val d = KomDoping().also { it.startRide(); it.start(0.0) }
        val out = ArrayList<Pair<Double, String>>()
        var t = 0.0
        var at = 0.0
        while (at < length) {
            val w = watts(t)
            val v = length / record * (w / need).pow(0.55)
            d.onPower(w, t)
            d.onHeart(heart, t)
            d.onSecond(KomView(KomPhase.ON, "x", t / record * length - at, length - at, eta = (length - at) / v, record = record, elapsed = t), t)
                .forEach { clip -> out += t to clip; assertTrue("$clip bez nagrania", clip in KomDoping.CLIPS) }
            at += v
            t += 1
        }
        return out
    }

    private fun List<Pair<Double, String>>.clips() = map { it.second }

    @Test fun saysLeadInMeters() {
        val said = ride(270.0, 170.0) { 310.0 }.clips()
        assertTrue(said.toString(), said.any { it.startsWith("kp") } && said.none { it.startsWith("ks") })
        assertTrue("kom_odpusc" !in said && "kom_dowiez" in said)
    }

    /** Daje maksa, a strata rośnie: raz każe odpuścić i potem milczy. */
    @Test fun tellsToGiveUpOnce() {
        val said = ride(440.0, 182.0) { 355.0 }
        assertEquals(1, said.count { it.second == "kom_odpusc" })
        assertEquals("kom_odpusc", said.last().second)
        assertTrue(said.last().first in 45.0..140.0)
    }

    /** Traci, ale z lenistwa: popędza, nie odpuszcza. */
    @Test fun pushesWhenThereIsReserve() {
        val said = ride(300.0, 150.0) { 265.0 }
        // Tuż przed metą straty nie da się już odrobić, więc wtedy wolno powiedzieć, że to koniec.
        assertTrue(said.toString(), said.none { it.second == "kom_odpusc" && it.first < 230 } && said.count { it.second == "kom_zapas_gon" } >= 3)
    }

    /** Bez tętna trener nie wie, czy to nie maks, więc nie popędza. */
    @Test fun neverPushesWithoutHeart() {
        val said = ride(300.0, null) { 265.0 }.clips()
        assertTrue(said.toString(), said.none { it in KomDoping.PUSH || it == "kom_zapas_gon" || it == "kom_zapas" })
    }

    /** Mocny początek i duża przewaga przy wysokim tętnie: hamuje, ale nie przed samą metą. */
    @Test fun calmsDownWhenSafe() {
        val said = ride(300.0, 186.0) { if (it < 40) 480.0 else 340.0 }
        assertTrue("mocny_poczatek" in said.clips() && "kom_przystopuj" in said.clips())
        assertTrue(said.filter { it.first > 245 }.none { it.second == "kom_przystopuj" || it.second == "kom_nie_spal" })
    }

    @Test fun warnsWhenLeadMelts() {
        val said = ride(310.0, 176.0) { if (it < 60) 400.0 else 270.0 }.clips()
        assertTrue(said.toString(), said.any { it.startsWith("kom_topnieje") })
    }

    /** Uwagi nie nachodzą na siebie. */
    @Test fun keepsDistanceBetweenCues() {
        val times = ride(300.0, 170.0) { 305.0 }.map { it.first }.distinct()
        assertTrue(times.zipWithNext().all { (a, b) -> b - a >= 5 })
    }

    @Test fun roundsMeters() {
        assertEquals("kp20", KomDoping.distance(-21.0))
        assertEquals("ks5", KomDoping.distance(4.0))
        assertEquals("ks130", KomDoping.distance(126.0))
        assertEquals("kp_daleko", KomDoping.distance(-400.0))
        assertEquals("kom_rowno", KomDoping.distance(1.0))
    }
}
