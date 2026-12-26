package pl.bagatela.trener

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MocTest {
    /** Jazda prosto poza znaną trasą. Zwraca wszystkie nagrania po kolei. */
    private fun ride(goal: Goal, seconds: Int = 120, bpm: Double = 150.0, grade: Double = 0.0, watts: (Int) -> Double): List<String> {
        val c = PowerCoach(emptyList())
        c.goal = goal
        return (0..seconds).flatMap { i ->
            val t = i.toDouble()
            c.onGrade(grade, t)
            c.onHeart(bpm, t)
            c.onPower(watts(i), t)
            c.onLocation(51.0 + 7.5 * i / 110574.0, 17.0, 7.5, t, 0)
        }
    }

    private val hard = Goal.pick(null, null, Rider.DEFAULT)
    private val urge = Voice.PUSH + Voice.WAKE + "zapas_cisnij"

    private fun asset(name: String) = File("src/main/assets/$name").readText()

    private val track = Track(0, asset("trzech_kroli_mapa.csv"), Codec.corners(asset("trzech_kroli.csv")), asset("trzech_kroli_profil.csv"), asset("trzech_kroli_luz.csv"))

    /** Noga staje: uwaga pada w ciągu 3 sekund, nie po dziesięciu. */
    @Test fun wakesUpWithinThreeSeconds() {
        val c = PowerCoach(emptyList())
        c.goal = hard
        val said = (0..80).flatMap { i ->
            val t = i.toDouble()
            c.onHeart(150.0, t)
            c.onPower(if (i < 60) 280.0 else 0.0, t)
            c.onLocation(51.0 + 6.5 * i / 110574.0, 17.0, 6.5, t, 0).map { i to it }
        }
        assertTrue(said.toString(), said.first { it.second in urge }.first in 61..63)
    }

    @Test fun stopsAtVeryHighHeartRate() {
        val said = ride(hard, bpm = 188.0) { 280.0 }
        assertTrue("przystopuj" in said && "t188" in said)
        assertTrue(said.none { it in urge || it in Voice.HYPE })
    }

    /** Zapas w tętnie podnosi cel, ale w planie najwyżej do górnej granicy zakresu. */
    @Test fun heartReserveRaisesTarget() {
        val c = PowerCoach(emptyList())
        c.goal = Goal.pick(null, DayPlan("Kółka", 600, ifMax = 0.8, hardPercent = 91.5), Rider.DEFAULT)
        for (i in 0..1500) {
            val t = i.toDouble()
            c.onHeart(148.0, t)
            c.onPower(255.0, t)
            c.onLocation(51.0 + 6.5 * i / 110574.0, 17.0, 6.5, t, 0)
        }
        assertEquals(1.04, c.bias, 1e-9)
    }

    /** Milczenie w zakręcie trwa kilkanaście metrów, a nie osiemdziesiąt. */
    @Test fun cornersAreShort() {
        for (forward in listOf(true, false)) {
            val quiet = (0 until 6000).count { track.straight(it.toDouble(), forward) == null }
            assertTrue("$quiet m", quiet in 300..900)
        }
        assertTrue(track.straights(true) >= 15)
        assertTrue(track.ratio(true) in 1.0..1.15)
    }

    @Test fun ghostComparesLaps() {
        fun lap(speed: Double): DoubleArray {
            val g = Ghost(6000.0)
            g.begin(0.0)
            var t = 0.0
            var m = 0.0
            while (m + speed < 6000) {
                t += 1
                m += speed
                g.pass(m, t)
            }
            return g.finish(m + speed - 6000, t + 1)!!
        }
        val slow = lap(6.0)
        assertEquals(1000.0, slow.last(), 0.5)
        assertEquals(60, slow.size - 1)
        assertEquals(listOf("szybciej_o", "s12"), Ghost.clips(-12.2))
        assertEquals(listOf("rowno_z_rekordem"), Ghost.clips(0.3))
        assertTrue(Ghost.clips(55.0).isEmpty())
        val key = Ghost.key(0, true)
        assertEquals(slow.last(), Ghost.parse(Ghost.text(mapOf(key to slow), 1))[key]!!.last(), 0.06)
        assertEquals(61, Ghost.parse(asset("duch.csv"))[key]!!.size)
        // Skrót przez las nie robi rekordu.
        val g = Ghost(6000.0)
        g.begin(0.0)
        g.pass(500.0, 60.0)
        assertNull(g.finish(5.0, 900.0))
    }

    @Test fun quietUntilHardRiding() {
        assertTrue(ride(hard) { 150.0 }.isEmpty())
        assertEquals("zaczynamy", ride(hard) { 280.0 }.first())
    }

    @Test fun pushesAndEases() {
        assertTrue("mocniej" in ride(hard) { if (it < 40) 280.0 else 220.0 })
        assertTrue("lzej" in ride(hard) { if (it < 40) 280.0 else 380.0 })
        assertTrue("mocniej" !in ride(hard) { if (it < 40) 280.0 else 280.0 })
    }

    @Test fun neverPushesDownhillOrAtThresholdHeartRate() {
        assertTrue(ride(hard, grade = -4.0) { if (it < 40) 280.0 else 200.0 }.none { it in urge })
        assertTrue(ride(hard, bpm = 180.0) { if (it < 40) 280.0 else 200.0 }.none { it in urge })
    }

    @Test fun easyDayOnlyEases() {
        val easy = Goal.pick(null, DayPlan("Grupa", 300, ifMax = 0.72), Rider.DEFAULT)
        assertTrue(ride(easy) { 120.0 }.isEmpty())
        assertEquals(setOf("lzej"), ride(easy) { 300.0 }.toSet())
    }

    @Test fun followsWorkoutStep() {
        assertNull(Step.of(2, 200.0, 190.0, 210.0))
        assertEquals(Step(190.0, 210.0), Step.of(1, 200.0, 190.0, 210.0))
        assertEquals(200.0, Step.of(1, 200.0, 0.0, 0.0)!!.middle, 1e-9)
        val step = Goal.pick(Step(200.0, 215.0), DayPlan("Grupa", 300, ifMax = 0.72), Rider.DEFAULT)
        assertTrue("mocniej" in ride(step) { 170.0 })
        assertTrue("lzej" in ride(step) { 260.0 })
        // Na odpoczynku nikt nie popędza.
        assertTrue(ride(Goal.pick(Step(140.0, 160.0), null, Rider.DEFAULT)) { 90.0 }.isEmpty())
    }

    @Test fun raceTargetIsLapAverage() = assertEquals(255.97, Goal.pick(null, DayPlan("Wyścig", null, race = true), Rider.DEFAULT).target, 0.01)

    @Test fun targetFollowsGrade() {
        fun aim(grade: Double): Double {
            val c = PowerCoach(emptyList())
            c.goal = hard
            for (i in 0..20) {
                c.onGrade(grade, i.toDouble())
                c.onPower(260.0, i.toDouble())
                c.onLocation(51.0 + 7.5 * i / 110574.0, 17.0, 7.5, i.toDouble(), 0)
            }
            return c.aim
        }
        assertTrue(aim(4.0) > aim(0.0) && aim(0.0) > aim(-1.5))
        assertEquals(1.30, aim(4.0) / aim(0.0), 1e-9)
    }

    @Test fun lapReport() {
        val lap = LapReport(5, listOf(Straight(3, true, 60.0, 200.0, 265.0), Straight(4, true, 60.0, 270.0, 265.0)))
        assertEquals(listOf("kolko", "rezerwa", "n3"), lap.clips())
        assertEquals(lap, LapReport.parse(lap.text()))
        val burned = LapReport(5, listOf(Straight(3, true, 60.0, 330.0, 265.0), Straight(4, true, 60.0, 230.0, 265.0)))
        assertTrue(burned.burned)
    }
}
