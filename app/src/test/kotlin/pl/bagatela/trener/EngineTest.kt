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
        assertEquals(Verdict.SAME, Judge.judge(pass(13.7), h))
        assertEquals(Verdict.SAME, Judge.judge(pass(14.4), h))
        assertEquals(Verdict.IDEAL, Judge.judge(pass(13.5), h))
        assertEquals(Verdict.WEAK, Judge.judge(pass(14.5), h))
        assertEquals(Verdict.TOO_HOT, Judge.judge(pass(14.6, vIn = 9.0), h))
        // Szybciej przy większej mocy to nadal szybciej: zakręty trenuje się na mocy bliskiej maksymalnej.
        assertEquals(Verdict.IDEAL, Judge.judge(pass(12.5, work = 2300.0), h))
        // Lepiej niż poprzednio, ale nie najlepiej z ostatnich: „dobrze”.
        assertEquals(Verdict.GOOD, Judge.judge(pass(14.0), h + pass(15.0)))
        assertEquals(-1.5, Judge.balance(pass(12.5, work = 2300.0), pass(14.0)), 1e-9)
    }

    @Test fun historySurvivesSaving() {
        val h = History(List(80) { pass(if (it == 3) 5.0 else 20.0 + it) })
        assertEquals(60, h.of(1).size)
        assertEquals("rekord zostaje", 5.0, h.of(1).minOf { it.seconds }, 0.0)
        assertEquals(99.0, h.of(1).last().seconds, 0.0)
        assertEquals(h.of(1), Codec.passes(h.text()))
        // Zapis z wersji 1.x, bez najniższej prędkości.
        assertNull(Codec.passes("1,0,16.79,5.11,5.22,2940").single().vMin)
    }

    /** Ćwiczenie jednego zakrętu: w tę stronę liczy każdy przejazd, powrót pomija. */
    @Test fun practisingOneCornerBackAndForth() {
        val t = CornerTracker(listOf(corner))
        var i = 0
        val passes = ArrayList<Pass>()
        repeat(5) {
            for (d in (-60..140 step 5).toList() + (140 downTo -60 step 5).toList()) {
                t.onSpeed(5.0)
                passes += t.onLocation(51.0 + d / 110574.0, 17.0, (i++).toDouble(), 0L)
            }
        }
        assertEquals(5, passes.size)
        passes.forEach { assertEquals(16.0, it.seconds, 0.1) }
    }

    @Test fun normAndRecord() {
        val s = CornerStats(listOf(15.0, 12.0, 14.0, 13.0).map { pass(it) })
        assertEquals(13.5, s.norm!!, 1e-9)
        assertEquals(12.0, s.record.seconds, 0.0)
        assertNull(CornerStats(List(2) { pass(9.0) }).norm)
    }

    @Test fun hardTimeCountsSecondsAboveThreshold() {
        val h = HardTime()
        for (t in 0..120) h.onPower(if (t % 2 == 0) 400.0 else 200.0, t.toDouble(), 299.25, recording = true)
        assertEquals(60.0, h.seconds, 0.01)
        h.onPower(400.0, 121.0, 299.25, recording = false)
        h.onPower(400.0, 122.0, 299.25, recording = false)
        assertEquals("pauza nie liczy", 61.0, h.seconds, 0.01 + 1.0)
    }

    @Test fun budgetFromPlan() {
        assertEquals(180, Budget.seconds("Grupa Z2 ~2 h · Z5+ ≤3 min", "BUDŻET: Z5–Z7 ≤ 3:00 · IF ≤ 0,70 · TSS ~100"))
        assertEquals(0, Budget.seconds("Test opon", "BUDŻET: Z5–Z7 ≤ 0:00 · IF ≤ 0,65"))
        assertEquals(300, Budget.seconds("Grupa · Z5+ ≤5 min", ""))
        assertNull(Budget.seconds("Wyścig", "Rozgrzewka"))
        assertEquals("polowa", Budget.clip(89.0, 90.0, 180))
        assertEquals("limit", Budget.clip(179.0, 180.0, 180))
        assertNull(Budget.clip(100.0, 101.0, 180))
        assertNull(Budget.clip(5.0, 6.0, 0))
    }

    @Test fun summaryAfterFullLapOnly() {
        val s = LapSummary(4)
        (1..3).forEach { assertNull(s.add(it, Verdict.GOOD)) }
        assertEquals(listOf("kolko", "dobrze", "n3", "slabo", "n1", "do_poprawy", "n4", "mniej_hamuj"), s.add(4, Verdict.WEAK, 2.0, "mniej_hamuj"))
        assertNull(s.add(4, Verdict.GOOD))
    }

    /** Lód ma własne normy i rekordy, a stare zapisy liczą się jako sucho. */
    @Test fun conditionsKeepSeparateHistory() {
        val ice = Pass(1, 5, 30.0, 4.0, 4.0, null, condition = Condition.ICE)
        val h = History(List(70) { Pass(1, 10L + it, 20.0 + it, 6.0, 6.0, null) } + ice)
        assertEquals("lód nie wypada przez suche przejazdy", listOf(ice), h.of(1, Condition.ICE))
        assertEquals(60, h.of(1, Condition.DRY).size)
        assertEquals(Condition.DRY, Codec.passes("1,0,16.79,5.11,5.22,2940,4.2").single().condition)
        assertEquals(ice, Codec.passes(Codec.line(ice)).single())
    }

    /** Wybór warunków zmienia tylko najnowszy przejazd każdego zakrętu od początku dnia. */
    @Test fun calibrationTakesLastLap() {
        val day = 1_000L
        val passes = listOf(
            Pass(1, 500, 10.0, 6.0, 6.0, null),
            Pass(1, 1100, 11.0, 6.0, 6.0, null),
            Pass(1, 1200, 12.0, 6.0, 6.0, null),
            Pass(2, 1150, 13.0, 6.0, 6.0, null),
        )
        val changes = Calibration.lastLap(passes, day, Condition.ICE)
        assertEquals(listOf(1200L, 1150L), changes.map { it.first.epochMs })
        assertTrue(changes.all { it.second.condition == Condition.ICE })
        assertTrue(Calibration.firstTime(passes, Condition.ICE))
        assertTrue(Calibration.lastLap(passes, 2_000, Condition.ICE).isEmpty())
    }

    /** Słaby zakręt dostaje radę z tego, gdzie zginęła prędkość. */
    @Test fun cues() {
        val prev = Pass(1, 0, 14.0, 8.0, 8.0, 1500.0, 5.0)
        fun cue(vIn: Double = 8.0, vMin: Double = 5.0, vOut: Double = 8.0, work: Double = 1500.0) =
            Judge.cue(Pass(1, 1, 16.0, vIn, vOut, work, vMin), prev, Verdict.WEAK)
        assertEquals("smielej_wjedz", cue(vIn = 7.0, vMin = 4.8))
        assertEquals("mniej_hamuj", cue(vMin = 4.0))
        assertEquals("mniej_hamuj", cue(vIn = 7.0, vMin = 3.5))
        assertEquals("szybciej_wyjedz", cue(vOut = 7.0))
        assertEquals("za_duzo_sily", cue(work = 2000.0))
        assertEquals("slabo", cue())
        assertEquals("dobrze", Judge.cue(prev, prev, Verdict.GOOD))
        assertEquals("za_ostro", Judge.cue(prev, prev, Verdict.TOO_HOT))
    }

    /** Postój w zakręcie nie jest przejazdem. */
    @Test fun stopInCornerIsIgnored() {
        val t = CornerTracker(listOf(corner))
        var d = -50.0
        val passes = ArrayList<Pass>()
        for (i in 0..80) {
            val v = if (i in 15..25) 0.0 else 6.0
            d += v
            t.onSpeed(v)
            passes += t.onLocation(51.0 + d / 110574.0, 17.0, i.toDouble(), 0L)
        }
        assertTrue(passes.isEmpty())
    }
}
