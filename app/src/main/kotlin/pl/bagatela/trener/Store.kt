package pl.bagatela.trener

import android.content.Context
import android.os.SystemClock
import android.util.Log
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/** Limit na dziś z Intervals. seconds = null, gdy plan nie ma limitu. */
data class DayPlan(
    val name: String,
    val seconds: Int?,
    val race: Boolean = false,
    /** Limit IF z opisu, np. 0.72. */
    val ifMax: Double? = null,
    /** Moc głównej części treningu w procentach progu. */
    val hardPercent: Double? = null,
    /** Wyścig: liczba kółek i miejsce mety z opisu. finish: metry za linią kółka, minus to przed nią. */
    val laps: Int? = null,
    val finish: Double? = null,
    /** Próba wyścigu, a nie sam wyścig. */
    val trial: Boolean = false,
)

/** Ocena przejazdu: werdykt, nagranie do odtworzenia i bilans względem poprzedniego. */
data class Judged(val verdict: Verdict, val clip: String, val balance: Double?)

/** Ostatnia ocena pokazywana na kafelku. */
data class CornerEvent(val corner: String, val verdict: Verdict, val balance: Double?, val at: Long, val id: Int = 0)

/** Wspólne dane usługi, kafelków i ekranu. Wszystko zostaje w pamięci Karoo. */
object Store {
    private const val FILE = "przejazdy.csv"
    private const val LAPS = "kolka.csv"
    private const val KOMS = "komy.csv"
    private const val RACE = "wyscig.csv"

    /** Czasy liczone od linii oficjalnego segmentu. Wersja 4.0 liczyła od innego miejsca, więc jej plik „duch.csv” pomijam. */
    private const val GHOST = "duch_segment.csv"
    private const val DEFAULT_THRESHOLD = 299.25
    const val UNDO_MS = 10_000L
    private var loadedCourses: List<Course>? = null
    private var loadedHistory: History? = null
    private var hard: HardTime? = null
    private var hardDay = ""
    private var savedAt = 0.0

    @Volatile
    var connected = false

    @Volatile
    var lastCorner: CornerEvent? = null

    /** Usługa podpina tu głos, żeby kafelki mogły potwierdzać dotknięcie. */
    @Volatile
    var say: ((List<String>) -> Unit)? = null

    /** Stan trenera mocy dla kafelka. Podpina go usługa. */
    @Volatile
    var power: (() -> PowerView)? = null

    /** Stan trybu KOM dla kafelka. Podpina go usługa. */
    @Volatile
    var kom: (() -> KomView)? = null

    /** Dotknięcie kafelka KOM: poprzedni KOM. Podpina usługa. */
    @Volatile
    var komBack: (() -> Unit)? = null

    /** Segmenty do zdobycia: pobrane z internetu albo z dodatku, zależnie od tego, które są nowsze. */
    fun koms(context: Context): List<Kom> {
        val ready = asset(context, KOMS)
        val file = File(context.filesDir, KOMS)
        val mine = if (file.exists()) runCatching { file.readText() }.getOrDefault("") else ""
        return Kom.parse(if (Kom.version(mine) > Kom.version(ready)) mine else ready)
    }

    /** Zapisuje pobraną listę. false: lista jest pusta, uszkodzona albo nie jest nowsza. */
    fun saveKoms(context: Context, text: String): Boolean {
        val file = File(context.filesDir, KOMS)
        val known = maxOf(Kom.version(asset(context, KOMS)), if (file.exists()) Kom.version(file.readText()) else 0)
        if (Kom.version(text) <= known || Kom.parse(text).isEmpty()) return false
        return runCatching { file.writeText(text) }.isSuccess
    }

    /** Włącznik całego trenera. Wyłączony milczy, ale zakręty i minuty zapisuje dalej. */
    fun enabled(context: Context) = prefs(context).getBoolean("wlaczony", true)

    /** Zwraca nagranie z potwierdzeniem. */
    fun setEnabled(context: Context, on: Boolean): List<String> {
        prefs(context).edit().putBoolean("wlaczony", on).apply()
        return listOf(if (on) "trener_wlaczony" else "trener_wylaczony") + if (on) listOf(mode(context).clip) else emptyList()
    }

    fun mode(context: Context) = Mode.of(prefs(context).getInt("tryb", 0))

    fun setMode(context: Context, mode: Mode): List<String> {
        prefs(context).edit().putInt("tryb", mode.code).apply()
        return if (enabled(context)) listOf(mode.clip) else emptyList()
    }

    /** Próg, tętno progowe i zapas z Intervals, a bez połączenia próg z ustawień Karoo. */
    fun rider(context: Context): Rider {
        val p = prefs(context)
        val d = Rider.DEFAULT
        fun number(name: String) = p.getFloat(name, 0f).toDouble().takeIf { it > 0 }
        return Rider(number("ftp_intervals") ?: number("ftp_karoo") ?: d.ftp, number("lthr") ?: d.lthr, number("zapas") ?: d.reserve)
    }

    fun saveKarooFtp(context: Context, ftp: Double) = prefs(context).edit().putFloat("ftp_karoo", ftp.toFloat()).apply()

    fun saveRider(context: Context, r: Rider) = prefs(context).edit()
        .putFloat("ftp_intervals", r.ftp.toFloat()).putFloat("lthr", r.lthr.toFloat()).putFloat("zapas", r.reserve.toFloat()).apply()

    /** Kółka z trybu mocy, od najstarszego. */
    fun laps(context: Context): List<LapReport> {
        val file = File(context.filesDir, LAPS)
        return if (file.exists()) file.readLines().mapNotNull { LapReport.parse(it) } else emptyList()
    }

    fun saveLap(context: Context, lap: LapReport) {
        try {
            File(context.filesDir, LAPS).writeText((laps(context) + lap).takeLast(30).joinToString("\n") { it.text() })
        } catch (e: java.io.IOException) {
            Log.w("Trener", "Nie zapisano kółka", e)
        }
    }

    /** Ostatni wybór warunków, do cofnięcia przez 10 s. */
    private class Choice(val condition: Condition, val at: Long, val before: Condition, val calibratedBefore: Long, val changes: List<Pair<Pass, Pass>>)

    private var choice: Choice? = null

    /** Stan połączenia z Intervals do pokazania na ekranie. */
    @Volatile
    var planStatus = ""

    @Synchronized
    fun courses(context: Context): List<Course> = loadedCourses ?: Codec.courses(asset(context, "trasy.csv"))
        .map { it.copy(corners = Codec.corners(asset(context, "${it.file}.csv"), it.index)) }
        .also { loadedCourses = it }

    /** Trasy ze śladem i profilem wysokości dla trenera mocy. */
    fun tracks(context: Context): List<Track> = courses(context).map {
        val profile = runCatching { asset(context, "${it.file}_profil.csv") }.getOrNull()
        val slack = runCatching { asset(context, "${it.file}_luz.csv") }.getOrNull()
        Track(it.index, asset(context, "${it.file}_mapa.csv"), it.corners, profile, slack)
    }

    /** Wyścig, na który trener jest teraz ustawiony: z internetu albo z dodatku, zależnie od tego, co nowsze. */
    fun nextRace(context: Context): NextRace? = runCatching {
        val ready = asset(context, RACE)
        val file = File(context.filesDir, RACE)
        val mine = if (file.exists()) runCatching { file.readText() }.getOrDefault("") else ""
        (if (Kom.version(mine) > Kom.version(ready)) NextRace.parse(mine) else null) ?: NextRace.parse(ready)
    }.getOrNull()

    /** Zapisuje pobrane ustawienia wyścigu. false: są uszkodzone, z nieznaną trasą albo nie są nowsze. */
    fun saveRace(context: Context, text: String): Boolean {
        val file = File(context.filesDir, RACE)
        val known = maxOf(Kom.version(asset(context, RACE)), if (file.exists()) Kom.version(file.readText()) else 0)
        val race = NextRace.parse(text) ?: return false
        if (Kom.version(text) <= known || race.laps < 1 || race.trialLaps < 1 || courses(context).none { it.index == race.track }) return false
        return runCatching { file.writeText(text) }.isSuccess
    }

    /** Najlepsze kółka dla ducha: zapisane na Karoo, a dopóki ich nie ma, te z dodatku. */
    fun bests(context: Context): Map<Int, DoubleArray> {
        val file = File(context.filesDir, GHOST)
        val ready = Ghost.parse(asset(context, "duch.csv"))
        val mine = if (file.exists()) Ghost.parse(file.readText()) else emptyMap()
        // Z dwóch rekordów liczy się szybszy: ten z dodatku bywa nowszy niż zapisany na Karoo.
        return (ready.keys + mine.keys).associateWith { k -> listOfNotNull(ready[k], mine[k]).minBy { it.last() } }
    }

    fun saveBest(context: Context, best: Pair<Int, DoubleArray>) {
        try {
            File(context.filesDir, GHOST).writeText(Ghost.text(bests(context) + best, System.currentTimeMillis()))
        } catch (e: java.io.IOException) {
            Log.w("Trener", "Nie zapisano najlepszego kółka", e)
        }
    }

    fun course(context: Context, corner: Int): Course = courses(context).first { it.index == corner / Course.STEP }

    @Synchronized
    fun history(context: Context): History {
        loadedHistory?.let { return it }
        val saved = File(context.filesDir, FILE)
        val passes = if (saved.exists()) Codec.passes(saved.readText()) else emptyList()
        // Zakręt dodany w nowej wersji dostaje przejazdy odtworzone z wcześniejszych jazd.
        val seed = Codec.passes(asset(context, "start.csv"))
        val known = passes.map { it.corner }.toSet()
        val fixed = dryDay(context, passes)
        return History((fixed ?: passes) + seed.filter { it.corner !in known }).also {
            loadedHistory = it
            if (fixed != null) saveHistory(context, it)
        }
    }

    /**
     * 26.12.2026 trasa była sucha, a jazda zapisała się jako błoto. Raz, przy pierwszym uruchomieniu tej wersji,
     * wszystkie przejazdy z tego dnia przechodzą na „Sucho”. null = nie ma czego poprawiać.
     */
    private fun dryDay(context: Context, passes: List<Pass>): List<Pass>? {
        val p = prefs(context)
        if (p.getBoolean(DRY_DAY, false)) return null
        val zone = ZoneId.systemDefault()
        val day = LocalDate.of(2026, 12, 26)
        val hours = day.atStartOfDay(zone).toInstant().toEpochMilli() until day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val edit = p.edit().putBoolean(DRY_DAY, true)
        if (p.getString("warunki_dzien", "") == day.toString()) edit.putInt("warunki", Condition.DRY.code)
        edit.apply()
        return if (passes.none { it.epochMs in hours && it.condition != Condition.DRY }) null
        else passes.map { if (it.epochMs in hours) it.copy(condition = Condition.DRY) else it }
    }

    internal const val DRY_DAY = "sucho_2026_12_26"

    /** Ocenia przejazd względem poprzedniego, dopisuje go do historii i zapisuje. */
    @Synchronized
    fun record(context: Context, pass: Pass): Judged {
        val history = history(context)
        val condition = condition(context)
        val tagged = pass.copy(condition = condition)
        val before = history.of(pass.corner, condition)
        val verdict = Judge.judge(pass, before)
        val prev = before.lastOrNull()
        val balance = prev?.let { Judge.balance(tagged, it) }
        lastCorner = CornerEvent(course(context, pass.corner).title(pass.corner), verdict, balance, SystemClock.elapsedRealtime(), pass.corner)
        history.add(tagged)
        saveHistory(context, history)
        return Judged(verdict, Judge.cue(tagged, prev, verdict), balance)
    }

    /** Warunki ustawione na dziś. Bez wyboru: sucho. */
    fun condition(context: Context): Condition {
        val p = prefs(context)
        return if (p.getString("warunki_dzien", "") == LocalDate.now().toString()) Condition.of(p.getInt("warunki", 0)) else Condition.DRY
    }

    /** Czy dziś ktoś już wybrał warunki. */
    fun conditionChosen(context: Context) = prefs(context).getString("warunki_dzien", "") == LocalDate.now().toString()

    /** Czas, w którym można jeszcze cofnąć ten wybór (ms od uruchomienia Karoo), albo 0. */
    @Synchronized
    fun undoUntil(condition: Condition): Long = choice?.takeIf { it.condition == condition }?.let { it.at + UNDO_MS } ?: 0

    /**
     * Dotknięcie kafelka warunków. Zwraca nagrania do odtworzenia.
     * Ten sam kafelek w ciągu 10 s cofa wybór, inny w tym czasie poprawia pomyłkę.
     * wholeDay: wybór na ekranie dodatku poprawia wszystkie dzisiejsze przejazdy, nie tylko ostatnie kółko.
     */
    @Synchronized
    fun choose(context: Context, condition: Condition, now: Long = SystemClock.elapsedRealtime(), wholeDay: Boolean = false): List<String> {
        val recent = choice?.takeIf { now - it.at < UNDO_MS }
        if (recent != null) {
            undo(context, recent)
            if (recent.condition == condition) return listOf("cofnieto")
        }
        val history = history(context)
        val today = LocalDate.now()
        val dayStart = today.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val p = prefs(context)
        val before = condition(context)
        val calibratedBefore = if (conditionChosen(context)) p.getLong("warunki_od", dayStart) else dayStart
        val all = history.all()
        val first = Calibration.firstTime(all, condition)
        val changes = if (wholeDay) {
            all.filter { it.epochMs >= dayStart && it.condition != condition }.map { it to it.copy(condition = condition) }
        } else {
            Calibration.lastLap(all, maxOf(dayStart, calibratedBefore), condition)
        }
        changes.forEach { (old, new) -> history.replace(old, new) }
        saveHistory(context, history)
        p.edit().putString("warunki_dzien", today.toString()).putInt("warunki", condition.code)
            .putLong("warunki_od", System.currentTimeMillis()).apply()
        choice = Choice(condition, now, before, calibratedBefore, changes)
        return if (!wholeDay && first && changes.isNotEmpty()) listOf(condition.clip, "wzorzec") else listOf(condition.clip)
    }

    private fun undo(context: Context, c: Choice) {
        val history = history(context)
        c.changes.forEach { (old, new) -> history.replace(new, old) }
        saveHistory(context, history)
        prefs(context).edit().putInt("warunki", c.before.code).putLong("warunki_od", c.calibratedBefore).apply()
        choice = null
    }

    private fun saveHistory(context: Context, history: History) {
        try {
            val temp = File(context.filesDir, "$FILE.tmp")
            temp.writeText(history.text())
            if (!temp.renameTo(File(context.filesDir, FILE))) Log.w("Trener", "Nie zapisano historii")
        } catch (e: java.io.IOException) {
            Log.w("Trener", "Nie zapisano historii", e)
        }
    }

    /** Sekundy w Z5–Z7 od początku dnia, razem ze wszystkich jazd. */
    @Synchronized
    fun hardSeconds(context: Context): Double = hardToday(context).seconds

    /** Dolicza moc. Zwraca nagranie, gdy właśnie minięto połowę albo cały limit. */
    @Synchronized
    fun onPower(context: Context, watts: Double?, now: Double, recording: Boolean): String? {
        val h = hardToday(context)
        val before = h.seconds
        if (!h.onPower(watts, now, threshold(context), recording)) return null
        if (now - savedAt > 10) saveHard(context, now)
        return Budget.clip(before, h.seconds, plan(context)?.seconds)
    }

    @Synchronized
    fun saveHard(context: Context, now: Double) {
        savedAt = now
        hard?.let { prefs(context).edit().putString("dzien", hardDay).putFloat("sekundy", it.seconds.toFloat()).apply() }
    }

    private fun hardToday(context: Context): HardTime {
        val today = LocalDate.now().toString()
        val current = hard
        if (current != null && hardDay == today) return current
        val p = prefs(context)
        val start = if (p.getString("dzien", "") == today) p.getFloat("sekundy", 0f).toDouble() else 0.0
        hardDay = today
        return HardTime(start).also { hard = it }
    }

    /** Początek strefy Z5 w watach: z Intervals, a bez połączenia z ustawień Karoo. */
    fun threshold(context: Context): Double {
        val p = prefs(context)
        val own = p.getFloat("prog_intervals", 0f)
        val karoo = p.getFloat("prog_karoo", 0f)
        return if (own > 0) own.toDouble() else if (karoo > 0) karoo.toDouble() else DEFAULT_THRESHOLD
    }

    fun saveThreshold(context: Context, watts: Double, fromIntervals: Boolean) {
        val name = if (fromIntervals) "prog_intervals" else "prog_karoo"
        prefs(context).edit().putFloat(name, watts.toFloat()).apply()
    }

    fun plan(context: Context): DayPlan? {
        val p = prefs(context)
        if (p.getString("plan_dzien", "") != LocalDate.now().toString()) return null
        return DayPlan(p.getString("plan_nazwa", "") ?: "", p.getInt("plan_limit", -1).takeIf { it >= 0 },
            p.getBoolean("plan_wyscig", false),
            p.getFloat("plan_if", 0f).takeIf { it > 0 }?.toDouble(), p.getFloat("plan_moc", 0f).takeIf { it > 0 }?.toDouble(),
            p.getInt("plan_kolka", 0).takeIf { it > 0 }, p.getFloat("plan_meta", Float.NaN).takeIf { !it.isNaN() }?.toDouble(),
            p.getBoolean("plan_proba", false))
    }

    fun savePlan(context: Context, day: String, plan: DayPlan) {
        prefs(context).edit().putString("plan_dzien", day).putString("plan_nazwa", plan.name)
            .putInt("plan_limit", plan.seconds ?: -1).putBoolean("plan_wyscig", plan.race)
            .putFloat("plan_if", plan.ifMax?.toFloat() ?: 0f).putFloat("plan_moc", plan.hardPercent?.toFloat() ?: 0f)
            .putInt("plan_kolka", plan.laps ?: 0).putFloat("plan_meta", plan.finish?.toFloat() ?: Float.NaN)
            .putBoolean("plan_proba", plan.trial).apply()
    }

    /** Klucz do Intervals nigdy nie trafia do dziennika, historii ani na GitHuba. */
    fun key(context: Context): String? = prefs(context).getString("klucz", null)

    fun saveKey(context: Context, key: String?) {
        prefs(context).edit().putString("klucz", key).apply()
    }

    /** Do testów: zapomina wczytaną historię i ostatni wybór. */
    @Synchronized
    internal fun forget() {
        loadedHistory = null
        choice = null
    }

    fun asset(context: Context, name: String) = context.assets.open(name).bufferedReader().use { it.readText() }

    private fun prefs(context: Context) = context.getSharedPreferences("trener", Context.MODE_PRIVATE)
}
