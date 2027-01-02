package pl.bagatela.trener

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.KeyEvent
import android.view.View
import android.view.View.MeasureSpec
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate

/** Uruchamia ekrany i kafelki bez Karoo i zapisuje ich obrazki do app/build/podglad. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "pl-w256dp-h427dp-port-300dpi")
class PodgladTest {
    private val context = RuntimeEnvironment.getApplication()

    private fun save(view: View, width: Int, height: Int?, name: String) {
        view.measure(
            MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
            if (height == null) MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED) else MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        val bitmap = Bitmap.createBitmap(view.measuredWidth, view.measuredHeight, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        val file = File("build/podglad/$name.png").apply { parentFile!!.mkdirs() }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun page(activity: Activity) =
        ((activity.findViewById<ViewGroup>(android.R.id.content)).getChildAt(0) as ScrollView).getChildAt(0)

    private fun view(a: Advice, w: Int) = PowerView(a, w, Goal.pick(null, DayPlan("Wyścig", null, race = true), Rider.DEFAULT), 171)

    @Test fun tiles() {
        val faces = listOf(
            "czeka" to CornerTile.face(null, 0),
            "dobrze" to CornerTile.face(CornerEvent("Trzech Króli 14", Verdict.GOOD, -2.1, 0), 0),
            "bez_zmian" to CornerTile.face(CornerEvent("Trzech Króli 7", Verdict.SAME, 0.4, 0), 5000),
            "za_ostro" to CornerTile.face(CornerEvent("Trzech Króli 22", Verdict.TOO_HOT, 1.9, 0), 5000),
            "dobrze_lod" to CornerTile.face(CornerEvent("Trzech Króli 14", Verdict.GOOD, -2.1, 0), 0).copy(tag = CornerTile.tag(Condition.ICE, true)),
            "slabo_sucho" to CornerTile.face(CornerEvent("Trzech Króli 9", Verdict.WEAK, 2.4, 0), 0).copy(tag = CornerTile.tag(Condition.DRY, false)),
            "czeka_bloto" to CornerTile.face(null, 0).copy(tag = CornerTile.tag(Condition.MUD, true)),
            "moc_mocniej" to CornerTile.powerFace(view(Advice.PUSH, 214)),
            "moc_lzej" to CornerTile.powerFace(view(Advice.EASE, 295).copy(heart = 180)),
            "moc_trzymaj" to CornerTile.powerFace(view(Advice.HOLD, 266)),
            "moc_stop" to CornerTile.powerFace(view(Advice.STOP, 300).copy(heart = 185, pulse = Pulse.STOP)),
            "moc_zapas" to CornerTile.powerFace(view(Advice.PUSH, 214).copy(heart = 151, pulse = Pulse.RESERVE)),
            "moc_zakret" to CornerTile.powerFace(view(Advice.CORNER, 120)),
            "wlacznik_tak" to SwitchTile.face(true),
            "wlacznik_nie" to SwitchTile.face(false),
            "tryb_moc" to ModeTile.face(Mode.POWER, true),
            "tryb_zakrety" to ModeTile.face(Mode.CORNERS, true),
            "kom_brak" to KomTile.face(null),
            "kom_daleko" to KomTile.face(KomView(KomPhase.FAR, "Młynów – Gutów", 7260.0)),
            "kom_odpoczywaj" to KomTile.face(KomView(KomPhase.REST, "Młynów – Gutów", 4980.0, record = 224.0, watts = 270)),
            "kom_wybor" to KomTile.face(KomView(KomPhase.FAR, "Bagatela? Bagatelka!", 7260.0, picked = true, choosing = true)),
            "kom_wybrany" to KomTile.face(KomView(KomPhase.REST, "Młynów – Gutów", 980.0, record = 224.0, watts = 270, picked = true)),
            "kom_rozpedzaj" to KomTile.face(KomView(KomPhase.GO, "Młynów – Gutów", 97.0)),
            "kom_prowadzisz" to KomTile.face(KomView(KomPhase.ON, "XC → Trąba", -20.0, 640.0, eta = 82.0)),
            "kom_gonisz" to KomTile.face(KomView(KomPhase.ON, "XC → Trąba", 120.0, 1240.0, eta = 158.0)),
            "kom_obok" to KomTile.face(KomView(KomPhase.ON, "XC → Trąba", -20.0, 640.0, eta = 82.0, beside = true)),
            "kom_zdobyty" to KomTile.face(KomView(KomPhase.DONE, "XC → Trąba", -30.0, 0.0, -3.2)),
            "kom_zabraklo" to KomTile.face(KomView(KomPhase.DONE, "XC → Trąba", 30.0, 0.0, 4.1)),
            "minuty_ok" to MinutesTile.face(75.0, 300, false),
            "minuty_malo" to MinutesTile.face(262.0, 300, true),
            "minuty_ponad" to MinutesTile.face(403.0, 180, true),
            "minuty_bez" to MinutesTile.face(62.0, null, false),
            "warunki_lod" to ConditionTile.face(Condition.ICE, true, false),
            "warunki_sucho" to ConditionTile.face(Condition.DRY, false, false),
            "warunki_cofnij" to ConditionTile.face(Condition.MUD, true, true),
        )
        for ((name, face) in faces) {
            for ((w, h) in listOf(480 to 160, 480 to 130, 240 to 160, 240 to 100)) {
                save(Tile.render(context, face, w, h).apply(context, FrameLayout(context)), w, h, "kafelek_${name}_${w}x$h")
            }
        }
    }

    /** Górne przyciski Karoo przewijają zakręty, a na pętli po 23 jest 1. */
    @Test fun buttonsMoveBetweenCorners() {
        val intent = Intent(context, ZakretActivity::class.java).putExtra(ZakretActivity.CORNER, 22)
        val screen = Robolectric.buildActivity(ZakretActivity::class.java, intent).setup().get()
        fun title() = ((page(screen) as ViewGroup).getChildAt(0) as TextView).text.toString()
        fun press(code: Int) {
            screen.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
            screen.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        }
        assertEquals("Trzech Króli 22", title())
        press(KeyEvent.KEYCODE_NAVIGATE_NEXT)
        assertEquals("Trzech Króli 23", title())
        press(KeyEvent.KEYCODE_NAVIGATE_NEXT)
        assertEquals("Trzech Króli 1", title())
        press(KeyEvent.KEYCODE_NAVIGATE_PREVIOUS)
        press(KeyEvent.KEYCODE_NAVIGATE_PREVIOUS)
        assertEquals("Trzech Króli 22", title())
    }

    @Test fun screens() {
        Store.saveKey(context, "x")
        Store.savePlan(context, LocalDate.now().toString(), DayPlan("Grupa Z2 ~2 h", 180))
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        save(page(main), 480, null, "ekran_glowny")
        Store.setMode(context, Mode.POWER)
        Store.saveLap(context, LapReport(System.currentTimeMillis(), listOf(Straight(3, false, 78.0, 213.0, 260.0), Straight(4, false, 60.0, 270.0, 260.0))))
        assertEquals(1, Store.laps(context).size)
        save(page(Robolectric.buildActivity(MainActivity::class.java).setup().get()), 480, null, "ekran_moc")
        Store.savePlan(context, LocalDate.now().toString(), DayPlan("Wyścig Trzech Króli", null, race = true, laps = 4, finish = 600.0))
        assertEquals(DayPlan("Wyścig Trzech Króli", null, race = true, laps = 4, finish = 600.0), Store.plan(context))
        assertEquals(NextRace("2027-01-10", 0, 4, 0.0, 1), Store.nextRace(context))
        assertFalse(Store.saveRace(context, "# wersja 1\n2027-01-10,0,4,0,2"))
        assertFalse(Store.saveRace(context, "# wersja 99\n404: Not Found"))
        assertFalse(Store.saveRace(context, "# wersja 99\n2027-01-10,7,4,0,2"))
        save(page(Robolectric.buildActivity(MainActivity::class.java).setup().get()), 480, null, "ekran_wyscig")
        assertEquals(listOf("trener_wylaczony"), Store.setEnabled(context, false))
        assertTrue(Store.setMode(context, Mode.CORNERS).isEmpty())
        Store.setEnabled(context, true)
        for (id in listOf(5, 14, 23)) {
            val intent = Intent(context, ZakretActivity::class.java).putExtra(ZakretActivity.CORNER, id)
            save(page(Robolectric.buildActivity(ZakretActivity::class.java, intent).setup().get()), 480, null, "ekran_zakret_$id")
        }
    }

    /** Strona do wklejenia klucza działa tylko przy otwartym ekranie i odrzuca śmieci. */
    @Test fun keyPage() {
        val screen = Robolectric.buildActivity(PolaczActivity::class.java).create().start()
        save(page(screen.get()), 480, null, "ekran_polacz")
        val address = "http://localhost:8080/"
        val form = URL(address).readText()
        File("build/podglad/strona.html").writeText(form)
        assertTrue(form.contains("Developer Settings"))
        val reply = (URL(address).openConnection() as HttpURLConnection).run {
            requestMethod = "POST"
            doOutput = true
            outputStream.use { it.write("klucz=a%20b".toByteArray()) }
            inputStream.bufferedReader().readText()
        }
        assertTrue(reply.contains("nie wygląda na klucz"))
        assertNull(Store.key(context))
        screen.stop()
        assertThrows(IOException::class.java) { URL(address).readText() }
    }

    /** Kafelek warunków: wybór robi z ostatniego kółka wzorzec, drugie dotknięcie cofa, inny poprawia pomyłkę. */
    @Test fun choosingConditions() {
        settings().putBoolean(Store.DRY_DAY, true).commit()
        val today = System.currentTimeMillis()
        Store.forget()
        val saved = File(context.filesDir, "przejazdy.csv")
        saved.writeText(
            listOf(Pass(5, today - 60_000, 14.0, 6.0, 5.0, null), Pass(5, today - 1000, 15.0, 6.0, 5.0, null))
                .joinToString("\n") { Codec.line(it) },
        )
        assertEquals(listOf("lod", "wzorzec"), Store.choose(context, Condition.ICE, 0))
        assertEquals(Condition.ICE, Store.condition(context))
        assertEquals(listOf(15.0), Store.history(context).of(5, Condition.ICE).map { it.seconds })
        val tile = ConditionTile(BuildConfig.APPLICATION_ID, Condition.ICE)
        assertTrue(tile.face(context, 5_000).blink)
        assertEquals(listOf("cofnieto"), Store.choose(context, Condition.ICE, 5_000))
        assertEquals(Condition.DRY, Store.condition(context))
        assertTrue(Store.history(context).of(5, Condition.ICE).isEmpty())
        assertEquals(listOf("mokro", "wzorzec"), Store.choose(context, Condition.WET, 20_000))
        assertEquals(listOf("bloto", "wzorzec"), Store.choose(context, Condition.MUD, 25_000))
        assertTrue(Store.history(context).of(5, Condition.WET).isEmpty())
        assertEquals(1, Store.history(context).of(5, Condition.MUD).size)
        // Po 10 s ten sam kafelek nie cofa, tylko kalibruje od nowa (nic nowego od wyboru).
        assertEquals(listOf("bloto"), Store.choose(context, Condition.MUD, 60_000))
        assertEquals(1, Store.history(context).of(5, Condition.MUD).size)
        Store.choose(context, Condition.DRY, 120_000)
        saved.delete()
        Store.forget()
    }

    /** Wybór na ekranie dodatku przestawia cały dzień, a wczorajszych przejazdów nie rusza. */
    @Test fun wholeDayCondition() {
        settings().putBoolean(Store.DRY_DAY, true).commit()
        val now = System.currentTimeMillis()
        Store.forget()
        val saved = File(context.filesDir, "przejazdy.csv")
        val passes = listOf(now - 86_400_000L, now - 3, now - 2, now - 1).map { Pass(5, it, 14.0, 6.0, 5.0, null, condition = Condition.MUD) }
        saved.writeText(passes.joinToString("\n") { Codec.line(it) })
        assertEquals(listOf("sucho"), Store.choose(context, Condition.DRY, 0, wholeDay = true))
        assertEquals(3, Store.history(context).of(5, Condition.DRY).size)
        assertEquals(1, Store.history(context).of(5, Condition.MUD).size)
        assertEquals(listOf("cofnieto"), Store.choose(context, Condition.DRY, 5_000, wholeDay = true))
        assertEquals(4, Store.history(context).of(5, Condition.MUD).size)
        saved.delete()
        Store.forget()
    }

    private fun settings() = context.getSharedPreferences("trener", Context.MODE_PRIVATE).edit()

    /** 26.12.2026 zapisał się jako błoto, choć było sucho. Poprawka działa raz i nie rusza innych dni. */
    @Test fun dryDayIsFixedOnce() {
        val noon = LocalDate.of(2026, 12, 26).atTime(12, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val saved = File(context.filesDir, "przejazdy.csv")
        fun write() = saved.writeText(listOf(noon - 86_400_000L, noon, noon + 900_000, noon + 1_800_000).joinToString("\n") { Codec.line(Pass(5, it, 14.0, 6.0, 5.0, null, condition = Condition.MUD)) })
        settings().remove(Store.DRY_DAY).commit()
        Store.forget()
        write()
        assertEquals(3, Store.history(context).of(5, Condition.DRY).size)
        assertEquals(1, Store.history(context).of(5, Condition.MUD).size)
        // Zapisane na stałe, a drugi raz już nic nie zmienia.
        Store.forget()
        assertEquals(3, Store.history(context).of(5, Condition.DRY).size)
        write()
        Store.forget()
        assertEquals(4, Store.history(context).of(5, Condition.MUD).size)
        saved.delete()
        Store.forget()
    }

    /** Każde słowo trenera mocy musi mieć nagranie, inaczej w słuchawkach byłaby cisza. */
    @Test fun everyVoiceIsRecorded() {
        val missing = (Voice.all + KomDoping.CLIPS).filter { context.resources.getIdentifier(it, "raw", context.packageName) == 0 }
        assertTrue("Brak nagrań: $missing", missing.isEmpty())
    }

    @Test fun planFromIntervals() {
        val ride = JSONObject().put("category", "WORKOUT").put("type", "Ride").put("name", "Grupa Z2 ~2 h · Z5+ ≤3 min")
            .put("description", "BUDŻET: Z5–Z7 ≤ 3:00 · IF ≤ 0,70 · TSS ~100")
        val note = JSONObject().put("category", "NOTE").put("name", "Siłownia")
        assertEquals(DayPlan("Grupa Z2 ~2 h", 180, ifMax = 0.70), Intervals.plan(JSONArray().put(note).put(ride)))
        assertNull(Intervals.plan(JSONArray().put(ride).put(JSONObject().put("category", "RACE_B").put("name", "Wyścig"))).seconds)
        assertEquals(DayPlan("", null), Intervals.plan(JSONArray()))
        val hard = JSONObject().put("category", "WORKOUT").put("type", "Ride").put("name", "Kółka")
            .put("description", "- 10m 50-60% Dojazd\n- 1m 90-95% Mocniej\n- 15m 88-95% Kółko 1\nIF ≤ 0,80")
        assertEquals(91.5, Intervals.plan(JSONArray().put(hard)).hardPercent!!, 1e-6)
        assertTrue(Intervals.plan(JSONArray().put(JSONObject().put("category", "RACE_B").put("name", "Wyścig"))).race)
        val trial = JSONObject().put("category", "WORKOUT").put("type", "VirtualRide").put("name", "Próba · Z5+ ≤13 min")
            .put("description", "Main Set 2x\n- 15m 95-99%\n\nBUDŻET: Z5–Z7 ≤ 13:00 · IF ≤ 0,82 · TSS ~95\n\nPRÓBA WYŚCIGU: 2 kółka, meta na linii segmentu.")
        assertEquals(DayPlan("Próba", 780, race = true, laps = 2, trial = true), Intervals.plan(JSONArray().put(trial)))
        assertEquals(Rider(285.0, 177.0, 20_000.0), Intervals.rider(JSONObject("""{"ftp":285,"lthr":177,"w_prime":null}""")))
        assertEquals(299.25, Intervals.zone5(JSONObject("""{"ftp":285,"power_zones":[55,75,90,105,120,150,999]}"""))!!, 1e-6)
    }
}
