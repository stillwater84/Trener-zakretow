package pl.bagatela.trener

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Base64
import android.util.Log
import io.hammerhead.karooext.KarooSystemService
import io.hammerhead.karooext.models.HttpResponseState
import io.hammerhead.karooext.models.OnHttpResponse
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.LocalTime
import java.util.zip.GZIPInputStream
import kotlin.concurrent.thread

/** Przepustka do Hammerheada i stan tras. Tak jak klucz do Intervals zostają tylko w pamięci Karoo. */
object RouteStore {
    @Volatile
    var status = ""

    fun token(context: Context): String? = prefs(context).getString("trasy_przepustka", null)

    fun save(context: Context, token: String?) {
        prefs(context).edit().putString("trasy_przepustka", token).commit()
    }

    fun syncedAt(context: Context) = prefs(context).getLong("trasy_kiedy", 0)

    fun synced(context: Context) {
        prefs(context).edit().putLong("trasy_kiedy", System.currentTimeMillis()).apply()
    }

    private fun prefs(context: Context) = context.getSharedPreferences("trener", Context.MODE_PRIVATE)
}

/** Odpowiedź serwera. Kod 0 oznacza, że nie doszła. */
data class Reply(val code: Int, val body: String)

/** Wysyła jedno zapytanie. Osobno, żeby testy nie potrzebowały Karoo ani internetu. */
typealias Send = (path: String, token: String?, form: String?, done: (Reply) -> Unit) -> Unit

/**
 * Naciska „Sync” w dashboardzie Hammerheada, żeby trasy ze Stravy same trafiły na Karoo.
 * Pierwsza próba często kończy się błędem, dlatego ponawia. To nieoficjalne wejście, więc może się kiedyś zmienić.
 */
class Trasy(private val context: Context, private val later: (Long, () -> Unit) -> Unit, private val send: Send) {
    private var busyUntil = 0L
    private val waiting = ArrayList<(Boolean) -> Unit>()

    /** Odświeża przepustkę i synchronizuje. Drugie wywołanie w trakcie pierwszego czeka na ten sam wynik. */
    @Synchronized
    fun sync(done: (ok: Boolean) -> Unit) {
        val token = RouteStore.token(context) ?: return
        val now = SystemClock.elapsedRealtime()
        waiting += done
        if (now < busyUntil) return
        busyUntil = now + 600_000
        RouteStore.status = "łączę się z Hammerheadem…"
        val finish = { ok: Boolean, status: String ->
            busyUntil = 0
            RouteStore.status = status
            if (ok) RouteStore.synced(context)
            Log.i("Trener", "Trasy: $status")
            val all = waiting.toList()
            waiting.clear()
            all.forEach { it(ok) }
        }
        renew(token, 0, finish)
    }

    private fun renew(token: String, attempt: Int, finish: (Boolean, String) -> Unit) {
        send(TOKEN, null, encode("grant_type" to "refresh_token", "refresh_token" to token)) { reply ->
            val access = pass(reply)
            val user = access?.let { owner(it) }
            when {
                user != null -> press(access, user, 0, finish)
                reply.code in listOf(400, 401, 403) -> finish(false, EXPIRED)
                attempt < WAITS.size -> later(WAITS[attempt]) { renew(RouteStore.token(context) ?: token, attempt + 1, finish) }
                else -> finish(false, problem(reply))
            }
        }
    }

    private fun press(access: String, user: String, attempt: Int, finish: (Boolean, String) -> Unit) {
        RouteStore.status = "pobieram trasy ze Stravy, próba ${attempt + 1} z ${WAITS.size + 1}…"
        send("/v1/users/$user/routes/sync", access, null) { reply ->
            when {
                reply.code in 200..299 -> finish(true, "zsynchronizowane o ${LocalTime.now().toString().take(5)}")
                attempt < WAITS.size -> later(WAITS[attempt]) { press(access, user, attempt + 1, finish) }
                else -> finish(false, problem(reply))
            }
        }
    }

    private fun pass(reply: Reply) = if (reply.code in 200..299) keep(context, reply.body) else null

    private fun problem(reply: Reply) = if (reply.code == 0) "brak odpowiedzi" else "błąd Hammerheada ${reply.code}"

    companion object {
        const val EXPIRED = "zaloguj się ponownie"
        private const val HOST = "https://dashboard.hammerhead.io"
        private const val TOKEN = "/v1/auth/token"
        private val WAITS = listOf(3_000L, 8_000L, 20_000L)

        /** Usługa podpina tu synchronizację dla przycisku na ekranie. */
        @Volatile
        var now: ((done: (Boolean) -> Unit) -> Unit)? = null

        /** Zapisuje nową przepustkę od razu, bo stara może przestać działać. Zwraca klucz do zapytań. */
        fun keep(context: Context, body: String): String? {
            val json = runCatching { JSONObject(body) }.getOrNull() ?: return null
            val access = json.optString("access_token")
            val refresh = json.optString("refresh_token")
            if (refresh.isEmpty() || owner(access) == null) return null
            RouteStore.save(context, refresh)
            return access
        }

        fun onKaroo(context: Context, karoo: KarooSystemService): Trasy {
            val handler = Handler(Looper.getMainLooper())
            return Trasy(context.applicationContext, { ms, work -> handler.postDelayed(work, ms) }) { path, token, form, done ->
                thread {
                    val reply = direct(HOST + path, token, form)
                    handler.post { if (reply != null) done(reply) else request(handler, karoo, path, token, form, done) }
                }
            }
        }

        /** Najpierw prosto przez Wi-Fi. Zwraca null, gdy Karoo nie ma własnego internetu. */
        internal fun direct(url: String, token: String?, form: String?): Reply? {
            var asked = false
            return try {
                (URL(url).openConnection() as HttpURLConnection).run {
                    connectTimeout = 10_000
                    readTimeout = 90_000
                    requestMethod = "POST"
                    doOutput = true
                    headers(token, form).forEach { (name, value) -> setRequestProperty(name, value) }
                    outputStream.use { it.write(body(form)) }
                    asked = true
                    val code = responseCode
                    val stream = if (code < 400) inputStream else errorStream
                    Reply(code, stream?.bufferedReader()?.use { it.readText() }.orEmpty()).also { disconnect() }
                }
            } catch (e: IOException) {
                Log.w("Trener", "Trasy przez Wi-Fi: $e")
                if (asked) Reply(0, "") else null
            }
        }

        private fun headers(token: String?, form: String?) = buildMap {
            put("Accept", "application/json")
            put("Content-Type", if (form != null) "application/x-www-form-urlencoded" else "application/json")
            if (token != null) put("Authorization", "Bearer $token")
        }

        /** Zapytanie POST zawsze ma treść, bo bez niej Karoo może go nie wysłać i nic nie odpowiedzieć. */
        private fun body(form: String?) = (form ?: "{}").toByteArray()

        /** Bez Wi-Fi: przez Karoo i telefon. Bez odpowiedzi w minutę uznaje próbę za nieudaną. */
        private fun request(handler: Handler, karoo: KarooSystemService, path: String, token: String?, form: String?, done: (Reply) -> Unit) {
            var answered = false
            var queued = false
            fun once(reply: Reply) {
                if (!answered) {
                    answered = true
                    done(reply)
                }
            }
            fun limit() = handler.postDelayed({ if (!queued) once(Reply(0, "")) }, 60_000)
            limit()
            karoo.addConsumer(
                OnHttpResponse.MakeHttpRequest("POST", HOST + path, headers(token, form), body(form)),
                onError = { message ->
                    Log.w("Trener", "Trasy: $message")
                    handler.post { once(Reply(0, "")) }
                },
                onComplete = {},
            ) { event: OnHttpResponse ->
                val state = event.state
                handler.post {
                    if (state is HttpResponseState.Complete) once(Reply(state.statusCode, text(state.body)))
                    if (state is HttpResponseState.Queued && !answered) RouteStore.status = "czekam na internet"
                    if (queued && state !is HttpResponseState.Queued) limit()
                    queued = state is HttpResponseState.Queued
                }
            }
        }

        private fun text(body: ByteArray?): String {
            if (body == null) return ""
            val zipped = body.size > 2 && body[0] == 0x1f.toByte() && body[1] == 0x8b.toByte()
            val input: InputStream = if (zipped) GZIPInputStream(body.inputStream()) else body.inputStream()
            return runCatching { input.bufferedReader().use { it.readText() } }.getOrDefault("")
        }

        fun encode(vararg fields: Pair<String, String>) = fields.joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, "UTF-8")}" }

        /** Numer użytkownika jest w środku klucza (JWT, pole sub). */
        fun owner(access: String): String? = runCatching {
            JSONObject(String(Base64.decode(access.split(".")[1], Base64.URL_SAFE))).optString("sub")
        }.getOrNull()?.takeIf { it.matches(Regex("[A-Za-z0-9_-]+")) }
    }
}
