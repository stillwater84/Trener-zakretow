package pl.bagatela.trener

import android.content.Context
import android.os.SystemClock
import android.util.Log
import java.io.File
import java.time.LocalDate

/** Limit na dziś z Intervals. seconds = null, gdy plan nie ma limitu. */
data class DayPlan(val name: String, val seconds: Int?)

/** Ostatnia ocena pokazywana na kafelku. */
data class CornerEvent(val corner: String, val verdict: Verdict, val balance: Double?, val at: Long)

/** Wspólne dane usługi, kafelków i ekranu. Wszystko zostaje w pamięci Karoo. */
object Store {
    private const val FILE = "przejazdy.csv"
    private const val DEFAULT_THRESHOLD = 299.25
    private var loadedCourses: List<Course>? = null
    private var loadedHistory: History? = null
    private var hard: HardTime? = null
    private var hardDay = ""
    private var savedAt = 0.0

    @Volatile
    var connected = false

    @Volatile
    var lastCorner: CornerEvent? = null

    /** Stan połączenia z Intervals do pokazania na ekranie. */
    @Volatile
    var planStatus = ""

    @Synchronized
    fun courses(context: Context): List<Course> = loadedCourses ?: Codec.courses(asset(context, "trasy.csv"))
        .map { it.copy(corners = Codec.corners(asset(context, "${it.file}.csv"), it.index)) }
        .also { loadedCourses = it }

    fun course(context: Context, corner: Int): Course = courses(context).first { it.index == corner / Course.STEP }

    @Synchronized
    fun history(context: Context): History {
        loadedHistory?.let { return it }
        val saved = File(context.filesDir, FILE)
        val passes = if (saved.exists()) Codec.passes(saved.readText()) else emptyList()
        return History(passes.ifEmpty { Codec.passes(asset(context, "start.csv")) }).also { loadedHistory = it }
    }

    /** Ocenia przejazd względem poprzedniego, dopisuje go do historii i zapisuje. */
    @Synchronized
    fun record(context: Context, pass: Pass): Verdict {
        val history = history(context)
        val before = history.of(pass.corner)
        val verdict = Judge.judge(pass, before)
        val balance = before.lastOrNull()?.let { Judge.balance(pass, it) }
        lastCorner = CornerEvent(course(context, pass.corner).title(pass.corner), verdict, balance, SystemClock.elapsedRealtime())
        history.add(pass)
        try {
            val temp = File(context.filesDir, "$FILE.tmp")
            temp.writeText(history.text())
            if (!temp.renameTo(File(context.filesDir, FILE))) Log.w("Trener", "Nie zapisano historii")
        } catch (e: java.io.IOException) {
            Log.w("Trener", "Nie zapisano historii", e)
        }
        return verdict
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
        return DayPlan(p.getString("plan_nazwa", "") ?: "", p.getInt("plan_limit", -1).takeIf { it >= 0 })
    }

    fun savePlan(context: Context, day: String, plan: DayPlan) {
        prefs(context).edit().putString("plan_dzien", day).putString("plan_nazwa", plan.name)
            .putInt("plan_limit", plan.seconds ?: -1).apply()
    }

    /** Klucz do Intervals nigdy nie trafia do dziennika, historii ani na GitHuba. */
    fun key(context: Context): String? = prefs(context).getString("klucz", null)

    fun saveKey(context: Context, key: String?) {
        prefs(context).edit().putString("klucz", key).apply()
    }

    fun asset(context: Context, name: String) = context.assets.open(name).bufferedReader().use { it.readText() }

    private fun prefs(context: Context) = context.getSharedPreferences("trener", Context.MODE_PRIVATE)
}
