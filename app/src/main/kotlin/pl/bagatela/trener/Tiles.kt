package pl.bagatela.trener

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.SpannableString
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import io.hammerhead.karooext.extension.DataTypeImpl
import io.hammerhead.karooext.internal.Emitter
import io.hammerhead.karooext.internal.ViewEmitter
import io.hammerhead.karooext.models.DataPoint
import io.hammerhead.karooext.models.DataType
import io.hammerhead.karooext.models.StreamState
import io.hammerhead.karooext.models.UpdateGraphicConfig
import io.hammerhead.karooext.models.ViewConfig
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** Połówka kafelka z jedną wielką liczbą. */
data class Half(val label: String, val number: String, val background: Int, val ink: Int = Color.WHITE, val unit: String = "")

/** To, co widać na kafelku w danej chwili. */
data class Face(
    val main: String,
    val sub: String,
    val background: Int,
    val ink: Int = Color.WHITE,
    val blink: Boolean = false,
    /** Mały napis w lewym górnym rogu, np. warunki dnia. */
    val tag: String = "",
    /** Kafelek podzielony na pół zamiast napisu: lewa i prawa strona z własnym kolorem. */
    val halves: Pair<Half, Half>? = null,
    /** Trzecia liczba, gdy kafelek jest dość szeroki. */
    val third: Half? = null,
)

object Paints {
    val GREEN = Color.rgb(0, 130, 60)
    val GREY = Color.rgb(105, 105, 105)
    val RED = Color.rgb(200, 15, 25)
    val AMBER = Color.rgb(255, 190, 0)
    val ORANGE = Color.rgb(255, 140, 0)
    val IDLE = Color.rgb(30, 30, 30)
}

/** Wspólna część kafelków: co sekundę sprawdza, czy obraz się zmienił, i wysyła go do Karoo. */
abstract class Tile(extension: String, typeId: String) : DataTypeImpl(extension, typeId) {
    abstract fun face(context: Context, now: Long): Face
    abstract fun sample(): Face
    abstract fun value(): Double

    /** Co ma się stać po dotknięciu kafelka, albo null. */
    open fun tap(context: Context): PendingIntent? = null

    override fun startStream(emitter: Emitter<StreamState>) {
        val handler = Handler(Looper.getMainLooper())
        val tick = object : Runnable {
            override fun run() {
                emitter.onNext(StreamState.Streaming(DataPoint(dataTypeId, mapOf(DataType.Field.SINGLE to value()))))
                handler.postDelayed(this, 1000)
            }
        }
        handler.post(tick)
        emitter.setCancellable { handler.removeCallbacks(tick) }
    }

    override fun startView(context: Context, config: ViewConfig, emitter: ViewEmitter) {
        emitter.onNext(UpdateGraphicConfig(showHeader = false))
        val handler = Handler(Looper.getMainLooper())
        val tick = object : Runnable {
            var shown: Face? = null
            var sentAt = 0L

            override fun run() {
                val now = SystemClock.elapsedRealtime()
                val face = if (config.preview) sample() else face(context, now)
                // Karoo przyjmuje najwyżej jeden obraz na sekundę.
                if (face != shown && now - sentAt >= 1000) {
                    val views = render(context, face, config.viewSize.first, config.viewSize.second)
                    if (!config.preview) tap(context)?.let { views.setOnClickPendingIntent(R.id.tlo, it) }
                    emitter.updateView(views)
                    shown = face
                    sentAt = now
                }
                handler.postDelayed(this, 200)
            }
        }
        handler.post(tick)
        emitter.setCancellable { handler.removeCallbacks(tick) }
    }

    companion object {
        const val BLINK_MS = 4000L
        private const val UNIT = 0.5f

        fun render(context: Context, face: Face, width: Int, height: Int): RemoteViews {
            face.halves?.let { h ->
                if (face.third != null && width >= height * 2.4) return three(context, listOf(h.first, h.second, face.third), width, height)
                return split(context, h, width, height)
            }
            val views = RemoteViews(context.packageName, if (face.blink) R.layout.kafelek_miga else R.layout.kafelek)
            views.setInt(R.id.tlo, "setBackgroundColor", face.background)
            val scale = if (face.tag.isEmpty()) 1f else 0.9f
            line(views, R.id.glowny, face.main, face.ink, height * (if (face.sub.isEmpty()) 0.86f else 0.56f) * scale, width * 0.94f, Typeface.DEFAULT_BOLD)
            line(views, R.id.opis, face.sub, face.ink, height * 0.28f * scale, width * 0.94f, Typeface.DEFAULT_BOLD)
            views.setViewVisibility(R.id.opis, if (face.sub.isEmpty()) View.GONE else View.VISIBLE)
            // Na niskim kafelku długi znak wchodziłby na polecenie.
            val tag = if (height < 130 && face.tag.length > 7) "" else face.tag
            line(views, R.id.znak, tag, face.ink, maxOf(height * 0.13f, 17f), width * 0.5f, Typeface.DEFAULT_BOLD)
            return views
        }

        private fun split(context: Context, halves: Pair<Half, Half>, width: Int, height: Int): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.kafelek_dwa)
            fun fill(half: Half, back: Int, label: Int, number: Int) {
                views.setInt(back, "setBackgroundColor", half.background)
                line(views, label, half.label, half.ink, maxOf(height * 0.17f, 17f), width * 0.44f, Typeface.DEFAULT_BOLD)
                line(views, number, half.number, half.ink, height * if (half.label.isEmpty()) 0.84f else 0.76f, width * 0.47f, Typeface.DEFAULT_BOLD, half.unit)
            }
            fill(halves.first, R.id.lewa, R.id.lewa_opis, R.id.lewa_liczba)
            fill(halves.second, R.id.prawa, R.id.prawa_opis, R.id.prawa_liczba)
            return views
        }

        /** Trzy liczby obok siebie, każda tak wielka, jak pozwala jej szerokość. */
        private fun three(context: Context, parts: List<Half>, width: Int, height: Int): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.kafelek_trzy)
            views.setInt(R.id.tlo, "setBackgroundColor", parts[0].background)
            val labels = listOf(R.id.pierwsza_opis, R.id.druga_opis, R.id.trzecia_opis)
            val numbers = listOf(R.id.pierwsza_liczba, R.id.druga_liczba, R.id.trzecia_liczba)
            for ((i, p) in parts.withIndex()) {
                line(views, labels[i], p.label, p.ink, maxOf(height * 0.17f, 17f), width * 0.31f, Typeface.DEFAULT_BOLD)
                line(views, numbers[i], p.number, p.ink, height * 0.76f, width * 0.315f, Typeface.DEFAULT_BOLD)
            }
            return views
        }

        /** Jednostka jest o połowę mniejsza, żeby miejsce szło na cyfry. */
        private fun line(views: RemoteViews, id: Int, number: String, ink: Int, tall: Float, wide: Float, font: Typeface, unit: String = "") {
            val paint = Paint().apply { typeface = font; textSize = 100f }
            val at100 = paint.measureText(number) + paint.measureText(unit) * UNIT
            val size = if (at100 > 0) minOf(tall, wide / at100 * 100) else tall
            val text: CharSequence = if (unit.isEmpty()) number else SpannableString(number + unit).apply {
                setSpan(RelativeSizeSpan(UNIT), number.length, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            views.setTextViewText(id, text)
            views.setTextColor(id, ink)
            views.setTextViewTextSize(id, TypedValue.COMPLEX_UNIT_PX, size)
        }
    }
}

/** Ocena ostatniego zakrętu: miga 4 s, trzyma kolor przez minutę, potem gaśnie. */
class CornerTile(extension: String) : Tile(extension, "zakret") {
    override fun face(context: Context, now: Long): Face = when {
        !Store.enabled(context) -> Face("cisza", "trener wyłączony", Paints.IDLE, Color.rgb(170, 170, 170))
        Store.mode(context) == Mode.POWER -> powerFace(Store.power?.invoke())
        Store.mode(context) == Mode.KOM -> KomTile.face(Store.kom?.invoke())
        else -> cornerFace(context, now)
    }

    private fun cornerFace(context: Context, now: Long) =
        face(Store.lastCorner, now).copy(tag = tag(Store.condition(context), Store.conditionChosen(context)))

    override fun sample() = face(CornerEvent("Trzech Króli 7", Verdict.GOOD, -1.8, 0), BLINK_MS).copy(tag = tag(Condition.ICE, true))

    override fun value() = Store.lastCorner?.balance ?: 0.0

    /** Dotknięcie otwiera ekran ostatniego zakrętu, a przed pierwszym zakrętem listę tras. */
    override fun tap(context: Context): PendingIntent {
        if (Store.enabled(context) && Store.mode(context) == Mode.KOM) return broadcast(context, 202, TapReceiver.KOM)
        val id = Store.lastCorner?.id ?: 0
        val intent = (if (id > 0) Intent(context, ZakretActivity::class.java).putExtra(ZakretActivity.CORNER, id) else Intent(context, MainActivity::class.java))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(context, 1, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    companion object {
        private const val KEEP_MS = 60_000L

        /** Tryb mocy: po lewej moc docelowa, po prawej tętno. Polecenia mówi głos, a kolor pokazuje, czy jest dobrze. */
        fun powerFace(v: PowerView?): Face {
            if (v == null) return Face("–", "trener mocy", Paints.IDLE, tag = "MOC")
            val power = half(if (v.goal.low == null) "MOC DO" else "CEL W", "${v.target}", v.powerLight)
            val heart = half("TĘTNO", v.heart?.toString() ?: "–", v.heartLight)
            return Face("", "", Paints.IDLE, halves = power to heart)
        }

        private fun half(label: String, number: String, light: Light) = when (light) {
            Light.OFF -> Half(label, number, Paints.IDLE)
            Light.LOW -> Half(label, number, Paints.GREY)
            Light.GOOD -> Half(label, number, Paints.GREEN)
            Light.HIGH -> Half(label, number, Paints.AMBER, Color.BLACK)
            Light.TOO_HIGH -> Half(label, number, Paints.RED)
        }

        /** Warunki, z którymi porównuje trener. Znak zapytania: nikt dziś nie wybrał. */
        fun tag(c: Condition, chosen: Boolean) = c.label.uppercase() + if (chosen) "" else "?"

        fun face(e: CornerEvent?, now: Long): Face {
            if (e == null) return Face("–", "ocena zakrętu", Paints.IDLE)
            val age = now - e.at
            val ink = when (e.verdict) {
                Verdict.IDEAL, Verdict.GOOD -> Paints.GREEN
                Verdict.SAME, Verdict.FIRST -> Paints.GREY
                Verdict.WEAK, Verdict.TOO_HOT -> Paints.RED
            }
            val sub = e.corner + (e.balance?.let { " · ${signed(it)} s" } ?: "")
            return Face(e.verdict.label, sub, if (age < KEEP_MS) ink else Paints.IDLE, blink = age < BLINK_MS)
        }
    }
}

/** Mocne minuty: wykorzystane i limit. Miga, gdy zostaje mało albo limit minął. */
class MinutesTile(extension: String) : Tile(extension, "minuty") {
    private var level: Budget.Level? = null
    private var changedAt = -BLINK_MS

    override fun face(context: Context, now: Long): Face {
        val used = Store.hardSeconds(context)
        val limit = Store.plan(context)?.seconds
        val current = Budget.level(used, limit)
        if (level != null && current > level!! && current >= Budget.Level.NEAR) changedAt = now
        level = current
        return face(used, limit, now - changedAt < BLINK_MS)
    }

    override fun sample() = face(135.0, 300, false)

    override fun value() = level?.ordinal?.toDouble() ?: 0.0

    companion object {
        fun face(used: Double, limit: Int?, blink: Boolean): Face {
            val done = clock(used.toInt())
            if (limit == null) return Face(done, "mocne minuty", Paints.IDLE)
            val main = "$done / ${clock(limit)}"
            val left = limit - used.toInt()
            return when (Budget.level(used, limit)) {
                Budget.Level.OVER -> Face(main, "${clock(-left)} ponad limit", Paints.RED, blink = blink)
                Budget.Level.NEAR -> Face(main, "zostało ${clock(left)}", Paints.AMBER, Color.BLACK, blink)
                else -> Face(main, if (limit == 0) "dziś spokojnie" else "zostało ${clock(left)}", Paints.GREEN)
            }
        }
    }
}

/** Jeden z czterech kafelków warunków. Dotknięcie wybiera warunki na dziś, drugie w ciągu 10 s cofa. */
class ConditionTile(extension: String, private val condition: Condition) : Tile(extension, "warunki_${condition.clip}") {
    override fun face(context: Context, now: Long) =
        face(condition, Store.conditionChosen(context) && Store.condition(context) == condition, now < Store.undoUntil(condition))

    override fun sample() = face(condition, true, false)

    override fun value() = condition.code.toDouble()

    override fun tap(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context,
        100 + condition.code,
        Intent(context, TapReceiver::class.java).putExtra(TapReceiver.CONDITION, condition.code),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    companion object {
        fun color(c: Condition) = when (c) {
            Condition.DRY -> Color.rgb(196, 132, 0)
            Condition.WET -> Color.rgb(20, 95, 200)
            Condition.MUD -> Color.rgb(110, 68, 30)
            Condition.ICE -> Color.rgb(0, 140, 175)
        }

        fun face(c: Condition, active: Boolean, undo: Boolean): Face = when {
            undo -> Face(c.label, "dotknij: cofnij", color(c), blink = true)
            active -> Face(c.label, if (c.note.isEmpty()) "dziś" else "${c.note} · dziś", color(c))
            else -> Face(c.label, if (c.note.isEmpty()) "dotknij" else c.note, Paints.IDLE, Color.rgb(170, 170, 170))
        }
    }
}

/** Włącznik całego trenera. */
class SwitchTile(extension: String) : Tile(extension, "wlacznik") {
    override fun face(context: Context, now: Long) = face(Store.enabled(context))
    override fun sample() = face(true)
    override fun value() = 0.0
    override fun tap(context: Context) = broadcast(context, 200, TapReceiver.SWITCH)

    companion object {
        fun face(on: Boolean) =
            if (on) Face("Trener: tak", "dotknij: wyłącz", Paints.GREEN) else Face("Trener: nie", "dotknij: włącz", Paints.IDLE, Color.rgb(170, 170, 170))
    }
}

/** Przełącznik: zakręty albo moc. */
class ModeTile(extension: String) : Tile(extension, "tryb") {
    override fun face(context: Context, now: Long) = face(Store.mode(context), Store.enabled(context))
    override fun sample() = face(Mode.POWER, true)
    override fun value() = 0.0
    override fun tap(context: Context) = broadcast(context, 201, TapReceiver.MODE)

    companion object {
        fun color(m: Mode) = when (m) {
            Mode.CORNERS -> Color.rgb(20, 95, 200)
            Mode.POWER -> Color.rgb(125, 45, 160)
            Mode.KOM -> Color.rgb(190, 80, 0)
        }

        fun face(m: Mode, on: Boolean) = Face(m.label, "dotknij: ${if (m.next() == Mode.KOM) "KOM" else m.next().label.lowercase()}", if (on) color(m) else Paints.IDLE)
    }
}

/** KOM: odległość do startu, a na segmencie metry do lidera. Działa w każdym trybie. */
class KomTile(extension: String) : Tile(extension, "kom") {
    override fun face(context: Context, now: Long) = face(Store.kom?.invoke())
    override fun sample() = face(KomView(KomPhase.ON, "XC → Trąba", -20.0, 640.0, eta = 82.0))

    /** Każde dotknięcie cofa o jeden KOM. */
    override fun tap(context: Context) = broadcast(context, 202, TapReceiver.KOM)

    /** Na segmencie tak jak na kafelku: plus to przewaga, minus to strata. */
    override fun value() = Store.kom?.invoke()?.let { if (it.phase == KomPhase.ON) -it.meters else it.meters } ?: 0.0

    companion object {
        fun face(v: KomView?): Face = if (v?.choosing == true && v.phase != KomPhase.GO) Face(v.name, if (v.picked) "wybrany · dotknij: inny" else "automat · dotknij: inny", Color.rgb(190, 80, 0)) else when (v?.phase) {
            null, KomPhase.NONE -> Face("–", "brak KOM-u przed Tobą", Paints.IDLE, tag = "KOM")
            KomPhase.FAR -> before(v, Paints.IDLE)
            KomPhase.REST -> before(v, if (v.beside) Paints.RED else Paints.GREEN)
            // Czerwony kafelek i sygnał mówią „rozpędzaj”, więc całe miejsce dostają metry.
            KomPhase.GO -> Face("${v.meters.roundToInt()} m", "", Paints.RED)
            KomPhase.ON -> if (v.beside) Face("OBOK", "nie liczy się", Paints.RED) else {
                val lead = -v.meters.roundToInt()
                val gap = if (lead >= 0) Half("", "$lead", Paints.GREEN, unit = " m") else Half("", "−${-lead}", Paints.RED, unit = " m")
                Face("", "", Paints.IDLE, halves = gap to Half("meta", "${v.eta.roundToInt()}", Paints.IDLE, unit = " s"))
            }
            KomPhase.DONE ->
                if (v.beside) Face("OBOK", "Strava nie zaliczy", Paints.GREY)
                else if (v.seconds < 0) Face("", "", Paints.GREEN, halves = Half("", "KOM!", Paints.GREEN) to Half("", signed(v.seconds), Paints.GREEN, unit = " s"))
                else Face("${signed(v.seconds)} s", "", Paints.GREY)
        }

        /** Przed startem: ile zostało, ile watów trzeba i przez jaki czas. Na wąskim kafelku bez czasu. */
        private fun before(v: KomView, back: Int): Face {
            val far = v.meters >= 1000
            val way = Half((if (v.picked) "WYBRANY " else "KOM ZA ") + if (far) "KM" else "M", distance(v.meters).substringBefore(' '), back)
            val time = Half("REKORD", if (v.record > 0) clock(v.record.roundToInt()) else "–", back)
            if (v.watts == null) return Face("", "", back, halves = way to time)
            return Face("", "", back, halves = way to Half("WATY", "${v.watts}", back), third = time)
        }

        /** Z daleka w kilometrach, a od kilometra w metrach. */
        fun distance(m: Double): String =
            if (m >= 1000) String.format(Locale.forLanguageTag("pl"), "%.1f km", m / 1000) else "${m.roundToInt()} m"
    }
}

private fun broadcast(context: Context, code: Int, extra: String): PendingIntent = PendingIntent.getBroadcast(
    context, code, Intent(context, TapReceiver::class.java).putExtra(extra, true),
    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
)

fun clock(seconds: Int): String = "${seconds / 60}:${String.format(Locale.ROOT, "%02d", seconds % 60)}"

/** Liczba z polskim przecinkiem i zawsze ze znakiem. */
fun signed(v: Double): String {
    val text = String.format(Locale.forLanguageTag("pl"), "%.1f", abs(v))
    return if (text == "0,0") text else if (v < 0) "−$text" else "+$text"
}
