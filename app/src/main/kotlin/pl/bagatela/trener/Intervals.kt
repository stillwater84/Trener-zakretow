package pl.bagatela.trener

import android.content.Context
import android.util.Base64
import android.util.Log
import io.hammerhead.karooext.KarooSystemService
import io.hammerhead.karooext.models.HttpResponseState
import io.hammerhead.karooext.models.OnHttpResponse
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.util.zip.GZIPInputStream

/** Pobiera z Intervals dzisiejszy limit mocnych minut i próg strefy Z5. Tylko odczyt. */
class Intervals(private val context: Context, private val karoo: KarooSystemService) {

    /** done dostaje krótki stan do pokazania na ekranie. */
    fun refresh(key: String, done: (ok: Boolean, status: String) -> Unit) {
        val day = LocalDate.now().toString()
        get("events?oldest=$day&newest=$day", key) { code, body ->
            if (code == 200) {
                val plan = runCatching { plan(JSONArray(body)) }.getOrNull()
                if (plan == null) {
                    done(false, "nie rozumiem planu")
                } else {
                    Store.savePlan(context, day, plan)
                    get("sport-settings/Ride", key) { c, b ->
                        if (c == 200) {
                            runCatching { zone5(JSONObject(b)) }.getOrNull()?.let { Store.saveThreshold(context, it, true) }
                            runCatching { rider(JSONObject(b)) }.getOrNull()?.let { Store.saveRider(context, it) }
                        }
                        done(true, "połączone")
                    }
                }
            } else {
                done(false, if (code == 401 || code == 403) "klucz nie pasuje" else "brak połączenia")
            }
        }
    }

    private fun get(path: String, key: String, done: (Int, String) -> Unit) {
        val login = Base64.encodeToString("API_KEY:$key".toByteArray(), Base64.NO_WRAP)
        karoo.addConsumer(
            OnHttpResponse.MakeHttpRequest(
                method = "GET",
                url = "https://intervals.icu/api/v1/athlete/0/$path",
                headers = mapOf("Authorization" to "Basic $login", "Accept" to "application/json"),
            ),
            onError = { message ->
                Log.w("Trener", "Intervals: $message")
                done(0, "")
            },
            onComplete = {},
        ) { event: OnHttpResponse ->
            val state = event.state
            if (state is HttpResponseState.Complete) done(state.statusCode, text(state.body))
        }
    }

    companion object {
        fun text(body: ByteArray?): String {
            if (body == null) return ""
            val zipped = body.size > 2 && body[0] == 0x1f.toByte() && body[1] == 0x8b.toByte()
            return if (zipped) GZIPInputStream(body.inputStream()).bufferedReader().use { it.readText() } else String(body)
        }

        /** Kilka jazd jednego dnia to jeden trening w częściach, więc limity się sumują. Wyścig nie ma limitu. */
        fun plan(events: JSONArray): DayPlan {
            val all = (0 until events.length()).map { events.getJSONObject(it) }
            all.firstOrNull { it.optString("category").startsWith("RACE") }?.let {
                val about = it.optString("description")
                return DayPlan(it.optString("name"), null, race = true, laps = Hints.laps(about), finish = Hints.finish(about))
            }
            val rides = all.filter { it.optString("category") == "WORKOUT" && it.optString("type").contains("Ride") }
            val limits = rides.mapNotNull { Budget.seconds(it.optString("name"), it.optString("description")) }
            val name = rides.joinToString(" + ") { it.optString("name").substringBefore(" · Z5+") }
            val text = rides.map { it.optString("description") }
            // Próba wyścigu prowadzi jak wyścig, ale limit mocnych minut z planu zostaje.
            text.firstOrNull { Hints.trial(it) }?.let {
                return DayPlan(name, if (limits.isEmpty()) null else limits.sum(), race = true, laps = Hints.laps(it), finish = Hints.finish(it), trial = true)
            }
            return DayPlan(
                name, if (limits.isEmpty()) null else limits.sum(),
                ifMax = text.mapNotNull { Hints.ifMax(it) }.maxOrNull(),
                hardPercent = text.firstNotNullOfOrNull { Hints.hardPercent(it) },
            )
        }

        /** Próg mocy, tętno progowe i zapas W′. Brakujące wartości zastępują domyślne. */
        fun rider(settings: JSONObject): Rider? {
            val d = Rider.DEFAULT
            val ftp = settings.optDouble("ftp", 0.0).takeIf { it > 50 } ?: return null
            return Rider(ftp, settings.optDouble("lthr", 0.0).takeIf { it > 100 } ?: d.lthr, settings.optDouble("w_prime", 0.0).takeIf { it > 5000 } ?: d.reserve)
        }

        /** power_zones to górne granice stref w procentach FTP, więc Z5 zaczyna się nad czwartą. */
        fun zone5(settings: JSONObject): Double? {
            val ftp = settings.optDouble("ftp", 0.0)
            val top = settings.optJSONArray("power_zones")?.optDouble(3, 0.0) ?: 0.0
            return if (ftp > 50 && top > 50) ftp * top / 100 else null
        }
    }
}
