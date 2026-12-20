package pl.bagatela.trener

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineTest {
    private val corner = Corner(1, Gate(51.0, 17.0, 0.0), Gate(51.0 + 80 / 110574.0, 17.0, 0.0))

    /** Jazda prosto na północ ze stałą prędkością i mocą. */
    private fun ride(speed: Double, watts: Double?, north: Boolean = true, side: Double = 0.0): List<Pass> {
        val t = CornerTracker(listOf(corner))
        return (0..60).flatMap { i ->
            val d = -50 + speed * i
            t.onSpeed(speed)
            t.onPower(watts, i.toDouble())
            t.onLocation(51.0 + (if (north) d else 130 - d) / 110574.0, 17.0 + side / 70000, i.toDouble(), 0L)
        }
    }

    private fun pass(s: Double, vIn: Double = 6.0, vOut: Double = 6.0, work: Double? = 1500.0) = Pass(1, 0, s, vIn, vOut, work)

    @Test fun measuresTimeAndWork() {
        val p = ride(6.3, 200.0).single()
        assertEquals(80 / 6.3, p.seconds, 0.05)
        assertEquals(200 * 80 / 6.3, p.work!!, 15.0)
    }

    @Test fun ignoresOtherDirectionAndOtherPath() {
        assertTrue(ride(6.0, 200.0, north = false).isEmpty())
        assertTrue(ride(6.0, 200.0, side = 40.0).isEmpty())
    }

    @Test fun worksWithoutPowerMeter() = assertNull(ride(6.0, null).single().work)

    @Test fun verdicts() {
        val h = List(3) { pass(14.0) }
        assertEquals(Verdict.FIRST, Judge.judge(pass(14.0), emptyList()))
        assertEquals(Verdict.SAME, Judge.judge(pass(13.8), h))
        assertEquals(Verdict.IDEAL, Judge.judge(pass(12.0), h))
        assertEquals(Verdict.WEAK, Judge.judge(pass(16.0), h))
        assertEquals(Verdict.TOO_HOT, Judge.judge(pass(14.0, vIn = 9.0), h))
        // Szybciej tylko dzięki dużo większej pracy to nie lepsza technika.
        assertEquals(Verdict.SAME, Judge.judge(pass(12.0, work = 2300.0), h))
    }

    @Test fun historySurvivesSaving() {
        val h = History(List(14) { pass(it.toDouble()) })
        assertEquals(10, h.of(1).size)
        assertEquals(h.of(1), Codec.passes(h.text()))
    }

    @Test fun summaryAfterFullLapOnly() {
        val s = LapSummary(4)
        (1..3).forEach { assertNull(s.add(it, Verdict.GOOD)) }
        assertEquals(listOf("kolko", "dobrze", "n3", "slabo", "n1"), s.add(4, Verdict.WEAK))
        assertNull(s.add(4, Verdict.GOOD))
    }
}
