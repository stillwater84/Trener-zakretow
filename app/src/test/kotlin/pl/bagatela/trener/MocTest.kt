package pl.bagatela.trener

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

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
        assertTrue(ride(hard, grade = -4.0) { if (it < 40) 280.0 else 200.0 }.none { it == "mocniej" || it == "docisnij" })
        assertTrue(ride(hard, bpm = 180.0) { if (it < 40) 280.0 else 200.0 }.none { it == "mocniej" || it == "docisnij" })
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
        assertEquals(1.25, aim(4.0) / aim(0.0), 1e-9)
    }

    @Test fun lapReport() {
        val lap = LapReport(5, listOf(Straight(3, true, 60.0, 200.0, 265.0), Straight(4, true, 60.0, 270.0, 265.0)))
        assertEquals(listOf("kolko", "rezerwa", "n3"), lap.clips())
        assertEquals(lap, LapReport.parse(lap.text()))
        val burned = LapReport(5, listOf(Straight(3, true, 60.0, 330.0, 265.0), Straight(4, true, 60.0, 230.0, 265.0)))
        assertTrue(burned.burned)
    }
}
