package pl.bagatela.trener

import android.content.Context
import android.util.Log
import java.io.File

/** Wspólne dane usługi i ekranu: zakręty oraz historia zapisana w pamięci Karoo. */
object Store {
    private const val FILE = "przejazdy.csv"
    private var loadedCorners: List<Corner>? = null
    private var loadedHistory: History? = null

    @Volatile
    var connected = false

    @Synchronized
    fun corners(context: Context): List<Corner> =
        loadedCorners ?: Codec.corners(asset(context, "bagatela.csv")).also { loadedCorners = it }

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
        val verdict = Judge.judge(pass, history.of(pass.corner))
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

    @Synchronized
    fun lastVerdicts(context: Context): List<Triple<Int, Pass, Verdict>> = corners(context).mapNotNull { c ->
        val all = history(context).of(c.id)
        all.lastOrNull()?.let { Triple(c.id, it, Judge.judge(it, all.dropLast(1))) }
    }

    private fun asset(context: Context, name: String) = context.assets.open(name).bufferedReader().use { it.readText() }
}
