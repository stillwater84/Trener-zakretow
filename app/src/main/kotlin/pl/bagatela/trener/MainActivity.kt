package pl.bagatela.trener

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import java.time.LocalDate

/** Główny ekran: mocne minuty, mapa trasy i lista zakrętów. */
class MainActivity : Activity() {
    private lateinit var speaker: Speaker
    private lateinit var page: LinearLayout
    private val ui by lazy { Ui(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        speaker = Speaker(this)
        page = ui.page()
        setContentView(ScrollView(this).apply { setBackgroundColor(Color.WHITE); addView(page) })
    }

    override fun onResume() {
        super.onResume()
        page.removeAllViews()
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(ui.text("Osobisty trener", 21f, true), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        header.addView(ui.text("v${BuildConfig.VERSION_NAME}", 14f, false))
        page.addView(header)
        val phones = if (Speaker.headphones(this)) "połączone" else "brak, połącz w ustawieniach Karoo"
        page.addView(ui.text("Słuchawki: $phones\nUsługa: ${if (Store.connected) "działa" else "czeka na Karoo"}", 15f, false))
        button("Próba głosu") { speaker.say(listOf("gotowy", "dobrze", "rowno", "mniej_hamuj", "szybciej_wyjedz", "smielej_wjedz", "za_ostro", "za_duzo_sily", "halo", "docisnij", "dluga_prosta", "t165", "zapas_tetna", "szybciej_o", "s3", "noga_podaje", "przystopuj")) }
        switches()
        if (Store.mode(this) == Mode.POWER) laps()
        routes()
        conditions()
        minutes()
        courses()
    }

    override fun onDestroy() {
        speaker.release()
        super.onDestroy()
    }

    /** Włącznik i tryb: te same, co na kafelkach w profilu jazdy. */
    private fun switches() {
        val on = Store.enabled(this)
        val mode = Store.mode(this)
        title("Trener")
        choice(listOf("Włączony" to on, "Wyłączony" to !on), Paints.GREEN) { i -> Store.setEnabled(this, i == 0) }
        choice(Mode.entries.map { it.label to (it == mode) }, ModeTile.color(mode)) { i -> Store.setMode(this, Mode.entries[i]) }
        val about = if (mode == Mode.CORNERS) "Ocenia czas każdego zakrętu." else if (mode == Mode.KOM) {
            "5 km przed KOM-em dźwięk i zielony: odpoczywaj. 100 m przed czerwony: rozpędzaj. Na segmencie metry do lidera: minus i zielony, gdy prowadzisz, pomarańczowy, gdy gonisz. " +
                "Lider jedzie równo, bo Strava podaje tylko jego czas. Z wczytaną trasą kafelek „Trener: KOM” działa w każdym trybie. Dotknij kafelka, żeby cofnąć się do poprzedniego KOM-u, i dotykaj dalej, aż zobaczysz ten, który chcesz.\n\n" +
                Store.koms(this).joinToString("\n") { "${it.name}: ${clock(it.seconds.toInt())}, ${it.leader}" }
        } else {
            val next = Store.nextRace(this)
            val goal = Goal.pick(null, Goal.plan(Store.plan(this), next, LocalDate.now().toString(), next?.track), Store.rider(this))
            when {
                goal.kind == Goal.Kind.EASY -> "Dziś w planie spokojna jazda. Odezwie się tylko, gdy przez pół minuty będzie ponad ${goal.high.toInt()} W."
                else -> {
                    val flat = goal.target * Store.tracks(this).first().ratio(true)
                    fun watts(grade: Double) = (flat * Pacing.factor(grade)).toInt()
                    "Cel na Bagateli: średnio ${goal.target.toInt()} W z całego kółka. " +
                        "Płasko ${watts(0.0)}, lekko pod górę ${watts(2.0)}, stromo ${watts(4.0)}, lekko w dół ${watts(-1.0)} W. Zjazd: odpoczynek."
                }
            } + (if (goal.race) " " + raceNote(goal) else "") + " Trening uruchomiony na Karoo ma pierwszeństwo."
        }
        page.addView(ui.text(about, 15f, false))
    }

    /** Wyścig: co trener wie o kółkach i mecie i skąd każe atakować. */
    private fun raceNote(goal: Goal): String {
        val meters = goal.finish.toInt()
        val finish = if (meters == 0) "na linii kółka" else "${abs(meters)} m ${if (meters > 0) "za linią kółka" else "przed linią kółka"}"
        val attack = Finish.attack(Store.tracks(this).first(), goal.finish, true)
        return (if (goal.trial) "Mocna jazda po tej trasie to próba wyścigu, w każdy dzień: " else "Wyścig: ") + "${goal.laps} ${if (goal.laps == 1) "kółko" else if ((goal.laps ?: 0) in 2..4) "kółka" else "kółek"}, meta $finish." + (attack?.let { " Atak za zakrętem ${it.corner}, ${ui.num(it.left / 1000)} km przed metą." } ?: "")
    }

    private fun choice(options: List<Pair<String, Boolean>>, active: Int, pick: (Int) -> List<String>) {
        val row = LinearLayout(this).apply { setPadding(0, ui.dp(3), 0, ui.dp(3)) }
        options.forEachIndexed { i, (label, chosen) ->
            row.addView(
                Button(this).apply {
                    text = label
                    textSize = 17f
                    isAllCaps = false
                    setPadding(0, 0, 0, 0)
                    setTextColor(if (chosen) Color.WHITE else Color.BLACK)
                    setBackgroundColor(if (chosen) active else Color.rgb(225, 225, 225))
                    setOnClickListener {
                        speaker.say(pick(i))
                        onResume()
                    }
                },
                LinearLayout.LayoutParams(0, ui.dp(52), 1f).apply { setMargins(ui.dp(3), 0, ui.dp(3), 0) },
            )
        }
        page.addView(row)
    }

    /** Ostatnie kółko: proste, na których zostało najwięcej czasu. */
    private fun laps() {
        val best = Store.bests(this)
        if (best.isNotEmpty()) {
            title("Najlepsze kółka")
            page.addView(
                ui.text(
                    Store.courses(this).flatMap { c ->
                        listOf(true to "", false to " w drugą stronę").mapNotNull { (forward, note) ->
                            best[Ghost.key(c.index, forward)]?.let { "${c.name}$note: ${clock(it.last().toInt())}" }
                        }
                    }.joinToString("\n"),
                    16f, false,
                ),
            )
            page.addView(ui.text("Co kilometr usłyszysz, ile zyskujesz albo tracisz. Kółko liczy się od linii, tak jak segment na Stravie.", 14f, false, Color.DKGRAY))
        }
        val lap = Store.laps(this).lastOrNull() ?: return
        title("Rezerwy na prostych")
        val day = SimpleDateFormat("d.MM, HH:mm", Locale.forLanguageTag("pl")).format(Date(lap.epochMs))
        page.addView(ui.text("Kółko $day: średnio ${lap.watts.toInt()} W, do odzyskania ok. ${ui.num(lap.loss)} s. Szarpnięcia: ${lap.surges}", 16f, false))
        val worst = lap.straights.filter { it.loss >= 0.5 }.sortedByDescending { it.loss }.take(5)
        if (worst.isNotEmpty()) {
            page.addView(ui.text(worst.joinToString("\n") { "Za zakrętem ${it.corner % Course.STEP}: ${it.watts.toInt()} W zamiast ${it.target.toInt()}, ok. ${ui.num(it.loss)} s" }, 16f, false))
        }
        page.addView(ui.text("Sekundy to szacunek z mocy. Zjazdy się nie liczą.", 14f, false, Color.DKGRAY))
    }

    /** Warunki dnia: te same, co na kafelkach w profilu jazdy. */
    private fun conditions() {
        val now = Store.condition(this)
        title("Warunki dziś: ${now.label.lowercase()}")
        if (!Store.conditionChosen(this)) page.addView(ui.text("Nie wybrano, liczę jako sucho.", 14f, false, Color.DKGRAY))
        for (pair in Condition.entries.chunked(2)) {
            val row = LinearLayout(this).apply { setPadding(0, ui.dp(3), 0, ui.dp(3)) }
            for (c in pair) {
                row.addView(
                    Button(this).apply {
                        text = if (c.note.isEmpty()) c.label else "${c.label} ${c.note}"
                        textSize = 17f
                        isAllCaps = false
                        setPadding(0, 0, 0, 0)
                        setTextColor(if (c == now) Color.WHITE else Color.BLACK)
                        setBackgroundColor(if (c == now) ConditionTile.color(c) else Color.rgb(225, 225, 225))
                        setOnClickListener {
                            speaker.say(Store.choose(this@MainActivity, c, wholeDay = true))
                            onResume()
                        }
                    },
                    LinearLayout.LayoutParams(0, ui.dp(52), 1f).apply { setMargins(ui.dp(3), 0, ui.dp(3), 0) },
                )
            }
            page.addView(row)
        }
        page.addView(
            ui.text(
                "Wybór tutaj zmienia wszystkie dzisiejsze przejazdy. Ten sam przycisk w ciągu 10 s cofa. " +
                    "Kafelki „Warunki” w profilu jazdy zmieniają tylko ostatnie kółko.",
                14f, false, Color.DKGRAY,
            ),
        )
    }

    /** Trasy ze Stravy pobierają się same przy starcie Karoo. Przycisk jest na trasę dodaną przed chwilą. */
    private fun routes() {
        title("Trasy ze Stravy")
        if (RouteStore.token(this) == null) {
            button("Połącz z Hammerhead") { startActivity(Intent(this, TrasyActivity::class.java)) }
            return
        }
        val at = RouteStore.syncedAt(this)
        val last = if (at == 0L) "jeszcze nie pobrane" else "ostatnio ${SimpleDateFormat("d.MM, HH:mm", Locale.forLanguageTag("pl")).format(Date(at))}"
        val status = ui.text("", 15f, false)
        // Stan na żywo, żeby było widać, na którym etapie jest pobieranie.
        status.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            val tick = object : Runnable {
                override fun run() {
                    status.text = listOf(last, RouteStore.status).filter { it.isNotEmpty() }.joinToString("\n")
                    status.postDelayed(this, 500)
                }
            }

            override fun onViewAttachedToWindow(v: View) = tick.run()
            override fun onViewDetachedFromWindow(v: View) { status.removeCallbacks(tick) }
        })
        page.addView(status)
        if (RouteStore.status == Trasy.EXPIRED) {
            button("Połącz z Hammerhead") { startActivity(Intent(this, TrasyActivity::class.java)) }
        } else {
            button("Pobierz teraz") {
                val sync = Trasy.now
                if (sync == null) RouteStore.status = "usługa czeka na Karoo"
                sync?.invoke { runOnUiThread { if (!isDestroyed) onResume() } }
            }
        }
    }

    private fun minutes() {
        title("Mocne minuty dziś")
        val plan = Store.plan(this)
        val face = MinutesTile.face(Store.hardSeconds(this), plan?.seconds, false)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(face.background)
            setPadding(ui.dp(12), ui.dp(8), ui.dp(12), ui.dp(8))
        }
        box.addView(ui.text(face.main, 28f, true, face.ink))
        box.addView(ui.text(if (plan != null && plan.seconds == null) "bez limitu w planie" else face.sub, 16f, false, face.ink))
        page.addView(box)
        val noKey = Store.key(this) == null
        val about = when {
            noKey -> "Bez połączenia z Intervals liczę minuty, ale nie znam limitu."
            plan == null -> "Nie mam jeszcze dzisiejszego planu. Pobiorę go, gdy będzie internet."
            plan.name.isEmpty() -> "W planie na dziś nie ma jazdy."
            else -> "Plan: ${plan.name}"
        }
        page.addView(ui.text("$about\nLiczę moc powyżej ${Store.threshold(this).toInt()} W (Z5–Z7).", 15f, false))
        if (noKey || Store.planStatus == "klucz nie pasuje") {
            button("Połącz z Intervals") { startActivity(Intent(this, PolaczActivity::class.java)) }
        }
    }

    private fun courses() {
        val history = Store.history(this)
        val condition = Store.condition(this)
        val ridden = Store.courses(this).mapNotNull { course ->
            val stats = course.corners.mapNotNull { c -> history.of(c.id, condition).takeIf { it.isNotEmpty() }?.let { c.id to CornerStats(it) } }
            if (stats.isEmpty()) null else course to stats
        }
        if (ridden.isEmpty()) {
            page.addView(ui.text("W warunkach „${condition.label.lowercase()}” nie ma jeszcze przejazdów. Pierwsze kółko będzie wzorcem.", 16f, false))
        }
        // Na górze trasa, na której byłeś ostatnio.
        ridden.sortedByDescending { (_, stats) -> stats.maxOf { it.second.last.epochMs } }.forEach { (c, s) -> course(c, s) }
    }

    private fun course(course: Course, stats: List<Pair<Int, CornerStats>>) {
        title("${course.name} (${course.place})")
        val good = stats.count { (_, s) -> s.verdict == Verdict.GOOD || s.verdict == Verdict.IDEAL }
        val weak = stats.count { (_, s) -> s.verdict == Verdict.WEAK || s.verdict == Verdict.TOO_HOT }
        page.addView(ui.text("Ostatnio: $good lepiej · ${stats.size - good - weak} bez zmian · $weak gorzej", 16f, false))
        val colors = stats.associate { (id, s) -> course.number(id) to ui.color(s.verdict) }
        page.addView(MapView(this, Store.asset(this, "${course.file}_mapa.csv")) { colors[it] ?: Paints.GREY })
        Store.tracks(this).firstOrNull { it.index == course.index }?.lineNote()?.let { (corner, meters) ->
            page.addView(ui.text("Czarna kreska to linia kółka: $meters m za zakrętem $corner. Zacznij przed nią, a Strava zaliczy segment.", 14f, false, Color.DKGRAY))
        }
        val reserve = stats.map { (id, s) -> id to s.last.seconds - s.record.seconds }.filter { it.second >= 1 }
            .sortedByDescending { it.second }.take(3)
        if (reserve.isNotEmpty()) {
            page.addView(ui.text("Najdalej od rekordu", 16f, true))
            page.addView(ui.text(reserve.joinToString("\n") { (id, gap) -> "${course.title(id)}: ${signed(gap)} s" }, 16f, false))
        }
        page.addView(ui.text("Dotknij zakrętu, żeby zobaczyć rekord, normę i wszystkie przejazdy.", 14f, false, Color.DKGRAY))
        // Wszystkie zakręty po kolei, także te jeszcze bez przejazdu w tych warunkach.
        val byId = stats.toMap()
        course.corners.forEach { c ->
            val s = byId[c.id]
            page.addView(if (s != null) row(course.title(c.id), c.id, s) else empty(course.title(c.id), c.id))
        }
    }

    private fun row(name: String, id: Int, s: CornerStats): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, ui.dp(9), 0, ui.dp(9))
        }
        val top = LinearLayout(this)
        top.addView(ui.text(name, 18f, true), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        top.addView(ui.text("${ui.num(s.last.seconds)} s", 18f, true))
        box.addView(top)
        val below = LinearLayout(this)
        val verdict = s.verdict.label + (s.balance?.let { " ${signed(it)} s" } ?: "")
        below.addView(ui.text(verdict, 16f, true, ui.color(s.verdict)), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        below.addView(ui.text("rekord ${ui.num(s.record.seconds)}", 16f, false))
        box.addView(below)
        box.setOnClickListener { startActivity(Intent(this, ZakretActivity::class.java).putExtra(ZakretActivity.CORNER, id)) }
        return box
    }

    private fun empty(name: String, id: Int): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, ui.dp(9), 0, ui.dp(9))
        }
        box.addView(ui.text(name, 18f, true))
        box.addView(ui.text("jeszcze bez przejazdu w tych warunkach", 16f, false, Color.DKGRAY))
        box.setOnClickListener { startActivity(Intent(this, ZakretActivity::class.java).putExtra(ZakretActivity.CORNER, id)) }
        return box
    }

    private fun title(text: String) = page.addView(ui.text(text, 19f, true).apply { setPadding(0, ui.dp(18), 0, ui.dp(4)) })

    private fun button(label: String, action: () -> Unit) = page.addView(
        Button(this).apply {
            text = label
            textSize = 18f
            setOnClickListener { action() }
        },
        LinearLayout.LayoutParams(MATCH_PARENT, ui.dp(52)),
    )
}
