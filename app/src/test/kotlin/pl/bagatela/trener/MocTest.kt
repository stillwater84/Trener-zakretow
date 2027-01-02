package pl.bagatela.trener

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MocTest {
    /** Jazda prosto poza znaną trasą. Zwraca wszystkie nagrania po kolei. */
    private fun ride(goal: Goal, seconds: Int = 120, bpm: Double? = 150.0, grade: Double = 0.0, watts: (Int) -> Double): List<String> {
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

    /** Moc i tętno w celu: trener milczy, na treningu i w wyścigu. */
    @Test fun silentWhenAllIsWell() {
        assertEquals(listOf("zaczynamy"), ride(hard, 300, bpm = 168.0) { 275.0 })
        assertEquals(setOf("zaczynamy", "start_za_nami"), ride(racing, 600, bpm = 172.0) { 268.0 }.toSet())
    }

    /** 1.01.2027: ćwierć kółka na szaro przy tętnie 167, a trener milczał. W wyścigu też ma popędzać, gdy serce ma zapas. */
    @Test fun raceSpeaksWhenTileIsGrey() {
        val said = ride(racing, 300, bpm = 167.0) { if (it < 180) 268.0 else 215.0 }
        assertTrue(said.toString(), said.count { it in calls } >= 4)
        // Moc skacze, szare miga po 2 s, a średnia leży 15% poniżej celu.
        val jumpy = ride(racing, 300, bpm = 167.0) { if (it < 180) 268.0 else if (it % 5 < 2) 265.0 else 205.0 }
        assertTrue(jumpy.toString(), jumpy.any { it in calls })
        assertTrue(ride(racing, 300, bpm = 178.0) { if (it < 180) 268.0 else 215.0 }.none { it in calls })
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

    private val planned = Goal.pick(null, DayPlan("Kółka", 600, ifMax = 0.8, hardPercent = 91.5), Rider.DEFAULT)
    private val racing = Goal.pick(null, DayPlan("Wyścig", null, race = true), Rider.DEFAULT)
    private val calls = urge + "mozesz_mocniej"

    /** „Mocniej” tylko wtedy, gdy tętno na to pozwala, a bez odczytu tętna wcale. */
    @Test fun pushesOnlyWithHeartReserve() {
        fun lazy(bpm: Double?) = ride(planned, bpm = bpm) { if (it < 40) 260.0 else 200.0 }
        assertTrue(lazy(158.0).toString(), lazy(158.0).let { "mozesz_mocniej" in it && "t158" in it })
        assertTrue(lazy(172.0).none { it in calls })
        val blind = lazy(null)
        assertTrue(blind.toString(), "brak_tetna" in blind && blind.none { it in calls })
    }

    /** Długo wysokie tętno zatrzymuje także przy mocy w celu. W wyścigu równa jazda może trwać do 180. */
    @Test fun longHighHeartRateStops() {
        assertTrue("przystopuj" in ride(planned, 180, bpm = 178.0) { 250.0 })
        assertTrue("przystopuj" !in ride(racing, 600, bpm = 179.0) { 265.0 })
        assertTrue("przystopuj" in ride(racing, 600, bpm = 182.0) { 265.0 })
    }

    @Test fun surgeLowersHeartCeiling() {
        val c = PowerCoach(emptyList())
        c.goal = planned
        val said = (0..120).flatMap { i ->
            val t = i.toDouble()
            c.onHeart(if (i < 70) 165.0 else 176.0, t)
            c.onPower(if (i in 60..70) 420.0 else 255.0, t)
            c.onLocation(51.0 + 7.5 * i / 110574.0, 17.0, 7.5, t, 0)
        }
        assertTrue(said.toString(), said.any { it in Voice.EVEN } && "po_zrywie" in said)
        assertEquals(1, c.surges)
    }

    /** Próba wyścigu z planu: ten sam cel i te same granice tętna co w wyścigu. */
    @Test fun raceTempoLapsUseRaceHeart() {
        val trial = Goal.pick(null, DayPlan("Kółka", 780, ifMax = 0.85, hardPercent = 97.0), Rider.DEFAULT)
        assertEquals(racing.target, trial.target, 0.01)
        assertTrue("przystopuj" !in ride(trial, 600, bpm = 178.0) { 265.0 })
        assertTrue("przystopuj" in ride(trial, 600, bpm = 182.0) { 265.0 })
        // Zryw przy tętnie 176 to jeszcze nie powód, żeby odpuszczać, przy 180 już tak.
        fun yank(bpm: Double) = ride(trial, 150, bpm = bpm) { if (it in 60..70) 420.0 else 265.0 }
        assertTrue("po_zrywie" !in yank(176.0))
        assertTrue("po_zrywie" in yank(180.0))
    }

    /** Kolory kafelka: szary, zielony, żółty, czerwony, osobno dla mocy i tętna. */
    @Test fun tileLights() {
        fun view(watts: Int, bpm: Int?, goal: Goal = racing, target: Int = 270) = PowerView(Advice.HOLD, watts, goal, bpm, target)
        assertEquals(listOf(Light.LOW, Light.GOOD, Light.GOOD, Light.HIGH, Light.TOO_HIGH), listOf(200, 250, 290, 310, 340).map { view(it, 170).powerLight })
        assertEquals(listOf(Light.LOW, Light.GOOD, Light.GOOD, Light.HIGH, Light.TOO_HIGH), listOf(155, 170, 177, 180, 184).map { view(270, it).heartLight })
        assertEquals(listOf(Light.GOOD, Light.HIGH, Light.TOO_HIGH), listOf(165, 173, 178).map { view(270, it, planned).heartLight })
        assertEquals(Light.OFF, view(270, null).heartLight)
        assertEquals(Light.OFF, view(90, 170).copy(advice = Advice.CORNER).powerLight)
        assertEquals(Light.TOO_HIGH, view(270, 176).copy(pulse = Pulse.STOP).heartLight)
        // Na finiszu 182 to jeszcze nie alarm.
        assertEquals(Light.HIGH, view(270, 184).copy(finishing = true).heartLight)
        val easy = Goal.pick(null, DayPlan("Grupa", 300, ifMax = 0.72), Rider.DEFAULT)
        assertEquals(Light.GOOD, view(120, 125, easy, 256).powerLight)
        assertEquals(Light.GOOD, view(120, 125, easy, 256).heartLight)
    }

    @Test fun lapLineIsStravaSegment() {
        assertEquals(5939.5, track.line, 3.0)
        assertEquals(22, track.lineNote().first)
        assertEquals(Attack(11, 2365.0).corner, Finish.attack(track, 0.0, true)!!.corner)
        assertEquals(11, Finish.attack(track, 600.0, true)!!.corner)
    }

    @Test fun countsOnlyFullLaps() {
        val c = LapCounter(6000.0)
        fun go(from: Int, to: Int) = (from..to step 7).count { c.move((it % 6000).toDouble()) }
        // Start 50 m przed linią: ta linia to jeszcze nie kółko.
        assertEquals(0, go(5950, 6100))
        assertEquals(1, go(6100, 12_100))
        // Skrót z 3600 m na początek pętli nie daje kółka.
        go(100, 3600)
        assertEquals(0, go(80, 200))
        // Start z bocznej drogi 80 m za linią liczy pierwsze kółko.
        c.clear()
        assertEquals(4, go(80, 24_100))
    }

    @Test fun raceFromDescription() {
        val text = "3mk Interkol Zimowe GP, wyścig 4/6. Traktujemy go jako start treningowy."
        assertNull(Hints.laps(text))
        assertNull(Hints.finish(text))
        assertEquals(3, Hints.laps("$text 3 kółka."))
        assertEquals(600.0, Hints.finish("4 okrążenia, meta 600 m za linią")!!, 0.0)
        assertEquals(-100.0, Hints.finish("Meta: 100 m przed linią")!!, 0.0)
        assertEquals(4, racing.laps)
    }

    /** Cały wyścig: kółka po kolei, atak za jedenastym, na końcu meta. */
    @Test fun raceFinish() {
        val points = asset("trzech_kroli_mapa.csv").lines().filter { it.startsWith("t,") }.map { r -> r.split(",").let { it[1].toDouble() to it[2].toDouble() } }
        val c = PowerCoach(listOf(track))
        c.goal = racing
        c.startRide()
        val said = ArrayList<String>()
        var t = 0.0
        for (lap in 0..4) for (i in points.indices) {
            val (a, b) = points[i] to points[(i + 1) % points.size]
            val meters = Math.hypot((b.first - a.first) * 110574, (b.second - a.second) * 69000)
            val n = maxOf(1, (meters / 7).toInt())
            for (k in 0 until n) {
                t += 1
                c.onHeart(173.0, t)
                c.onPower(minOf(c.aim, 420.0), t)
                said += c.onLocation(a.first + (b.first - a.first) * k / n, a.second + (b.second - a.second) * k / n, 7.0, t, 0)
            }
        }
        val story = listOf("k2z4", "k3z4", "ostatnie_kolko", "atak_za", "n11", "zaraz_atak", "atak", "wszystko", "dawaj", "meta")
        assertEquals(story, said.filter { it in story })
        assertEquals("meta", said.last())
        assertTrue(said.toString(), said.none { it == "przystopuj" })
    }

    private val next = NextRace.parse(asset("wyscig.csv"))!!

    /** Do dnia wyścigu trasa sama włącza próbę, w dniu wyścigu jest wyścig, potem zostaje plan dnia. */
    @Test fun trackTurnsRaceOn() {
        val easy = DayPlan("Grupa", 300, ifMax = 0.72)
        val soon = NextRace("2027-01-10", 0, 4, 0.0, 2)
        assertTrue(Goal.plan(easy, soon, "2027-01-01", 0)!!.let { it.trial && it.race && it.laps == 2 })
        assertTrue(Goal.plan(null, soon, "2027-01-01", 0)!!.trial)
        assertEquals(easy, Goal.plan(easy, soon, "2027-01-01", null))
        assertTrue(Goal.plan(null, soon, "2027-01-10", null)!!.let { it.race && !it.trial && it.laps == 4 })
        assertEquals(easy, Goal.plan(easy, soon, "2027-01-11", 0))
        assertNull(NextRace.parse("# nic"))
    }

    /** Luźne kółko, mocny odcinek i przerwa na rozgrzewkę, a potem próba w tym samym zapisie: liczą się dwa ostatnie kółka. */
    @Test fun trialIgnoresWarmUp() {
        val points = asset("trzech_kroli_mapa.csv").lines().filter { it.startsWith("t,") }.map { r -> r.split(",").let { it[1].toDouble() to it[2].toDouble() } }
        val c = PowerCoach(listOf(track))
        c.startRide()
        val said = ArrayList<String>()
        var t = 0.0
        var meters = 0.0
        for (lap in 0..3) for (i in points.indices) {
            val (a, b) = points[i] to points[(i + 1) % points.size]
            val step = Math.hypot((b.first - a.first) * 110574, (b.second - a.second) * 69000)
            val n = maxOf(1, (step / 7).toInt())
            for (k in 0 until n) {
                t += 1
                meters += step / n
                val warm = meters < 5900
                c.goal = Goal.pick(null, Goal.plan(null, next.copy(trialLaps = 2), "2027-01-01", c.near(t)), Rider.DEFAULT)
                c.onHeart(if (warm) 130.0 else 173.0, t)
                c.onPower(if (warm) (if (meters in 2000.0..3000.0) 255.0 else 120.0) else minOf(c.aim, 420.0), t)
                said += c.onLocation(a.first + (b.first - a.first) * k / n, a.second + (b.second - a.second) * k / n, 7.0, t, 0)
            }
        }
        val story = listOf("zaczynamy", "k1z2", "ostatnie_kolko", "atak_za", "atak", "wszystko", "meta")
        // Pierwsze „zaczynamy” to mocny odcinek rozgrzewki, drugie to już próba.
        assertEquals(story.take(2) + story, said.filter { it in story })
        assertEquals("meta", said.last())
    }

    /** Próba na jedno kółko: piach na KOM-a, powrót pod linię i start z rozpędu. Dojazd do linii to jeszcze nie finisz. */
    @Test fun trialOfOneLap() {
        assertEquals(1, next.trialLaps)
        val points = asset("trzech_kroli_mapa.csv").lines().filter { it.startsWith("t,") }.map { r -> r.split(",").let { it[1].toDouble() to it[2].toDouble() } }
        val top = 25
        // Zawrócenie na górze piachu, zjazd 300 m przed linię albo prosto na nią, potem pełne kółko i kawałek za metę.
        for (before in listOf(1, 12, 25, 40)) for (rest in listOf(120.0, 200.0)) {
            val c = PowerCoach(listOf(track))
            c.startRide()
            val said = ArrayList<String>()
            var t = 0.0
            fun ride(path: List<Pair<Double, Double>>, speed: Double, watts: () -> Double) {
                for ((a, b) in path.zipWithNext()) {
                    val step = Math.hypot((b.first - a.first) * 110574, (b.second - a.second) * 69000)
                    val n = maxOf(1, (step / speed).toInt())
                    for (k in 0 until n) {
                        t += 1
                        c.goal = Goal.pick(null, Goal.plan(null, next, "2027-01-02", c.near(t)), Rider.DEFAULT)
                        c.onHeart(170.0, t)
                        c.onPower(watts(), t)
                        said += c.onLocation(a.first + (b.first - a.first) * k / n, a.second + (b.second - a.second) * k / n, speed, t, 0)
                    }
                }
            }
            for (i in 0 until 70) { t += 1; c.onPower(430.0, t) }
            val back = (points.takeLast(before) + points.take(top))
            ride(back.reversed(), 4.0) { rest }
            ride(points.takeLast(before) + points + points.take(30), 7.0) { minOf(c.aim, 420.0) }
            val story = listOf("ostatnie_kolko", "atak", "wszystko", "meta")
            val heard = said.filter { it in story }
            assertEquals("$before $rest $said", listOf("atak", "wszystko", "meta"), heard.filter { it != "ostatnie_kolko" })
            assertEquals("meta", said.last())
        }
    }

    /** Postoje na trasie, z pauzą Karoo i bez niej, nie zerują ani próby, ani wyścigu: jedno „zaczynamy”, wszystkie kółka i finisz. */
    @Test fun stopsDoNotRestartRace() {
        val points = asset("trzech_kroli_mapa.csv").lines().filter { it.startsWith("t,") }.map { r -> r.split(",").let { it[1].toDouble() to it[2].toDouble() } }
        for (day in listOf("2027-01-02", "2027-01-10")) for (stop in listOf(5, 60, 150)) for (auto in listOf(true, false)) for (lost in listOf(false, true)) {
            val laps = if (day == "2027-01-10") 4 else 1
            val c = PowerCoach(listOf(track))
            c.startRide()
            val said = ArrayList<String>()
            var t = 0.0
            fun second(lat: Double, lng: Double, speed: Double, watts: Double?) {
                t += 1
                c.goal = Goal.pick(null, Goal.plan(null, next, day, c.near(t)), Rider.DEFAULT)
                c.onHeart(170.0, t)
                c.onPower(watts, t)
                said += c.onLocation(lat, lng, speed, t, 0)
            }
            val path = points.takeLast(3) + (1..laps).flatMap { points } + points.take(40)
            path.zipWithNext().forEachIndexed { i, (a, b) ->
                val n = maxOf(1, (Math.hypot((b.first - a.first) * 110574, (b.second - a.second) * 69000) / 7).toInt())
                for (k in 0 until n) second(a.first + (b.first - a.first) * k / n, a.second + (b.second - a.second) * k / n, 7.0, if (lost && i % 200 in 100..115) null else minOf(c.aim, 420.0))
                // Dwa razy na kółku: raz w środku, raz na ostatnim kilometrze.
                if (i % 411 == 200 || i % 411 == 345) {
                    if (auto) {
                        c.pause(t)
                        repeat(stop) { t += 1; c.onPower(0.0, t) }
                    } else repeat(stop) { second(b.first, b.second, 0.0, 0.0) }
                }
            }
            val name = "$day $stop s, pauza $auto, zgubione waty $lost: $said"
            assertEquals(name, 1, said.count { it == "zaczynamy" })
            assertEquals(name, listOf("wszystko", "meta"), said.filter { it == "wszystko" || it == "meta" })
            assertEquals(name, 1, said.count { it == "ostatnie_kolko" })
            if (laps == 4) assertEquals(name, listOf("k2z4", "k3z4", "ostatnie_kolko"), said.filter { it in listOf("k2z4", "k3z4", "ostatnie_kolko") })
        }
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
        // Kółka zapisane przez starsze wersje nie mają liczby szarpnięć.
        assertEquals(0, LapReport.parse(lap.text().substringBeforeLast(";"))!!.surges)
        assertEquals(listOf("kolko", "szarpniecia", "n6"), lap.copy(surges = 6).clips())
        val burned = LapReport(5, listOf(Straight(3, true, 60.0, 330.0, 265.0), Straight(4, true, 60.0, 230.0, 265.0)))
        assertTrue(burned.burned)
    }
}
