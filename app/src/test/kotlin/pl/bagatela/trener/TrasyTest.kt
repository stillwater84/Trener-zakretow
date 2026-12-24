package pl.bagatela.trener

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.net.HttpURLConnection
import java.net.URL

/** Trasy ze Stravy bez Karoo i internetu: odpowiedzi serwera są podstawione. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TrasyTest {
    private val context = RuntimeEnvironment.getApplication()

    private fun jwt(user: String) = "x." + java.util.Base64.getUrlEncoder().withoutPadding().encodeToString("{\"sub\":\"$user\"}".toByteArray()) + ".y"

    /** Pierwszy „Sync” kończy się błędem, drugi działa. Nowa przepustka zostaje zapisana. */
    @Test fun routesRetryAfterError() {
        RouteStore.save(context, "stara")
        val asked = ArrayList<String>()
        val waits = ArrayList<Long>()
        val answers = ArrayDeque(listOf(Reply(200, "{\"access_token\":\"${jwt("123")}\",\"refresh_token\":\"nowa\"}"), Reply(500, ""), Reply(204, "")))
        val trasy = Trasy(context, { ms, work -> waits += ms; work() }) { path, token, form, done ->
            asked += "$path ${token != null} ${form.orEmpty()}"
            done(answers.removeFirst())
        }
        var result: Boolean? = null
        trasy.sync { result = it }
        assertEquals(true, result)
        assertEquals(listOf(3_000L), waits)
        assertEquals("/v1/auth/token false grant_type=refresh_token&refresh_token=stara", asked[0])
        assertEquals(listOf("/v1/users/123/routes/sync true ", "/v1/users/123/routes/sync true "), asked.drop(1))
        assertEquals("nowa", RouteStore.token(context))
        assertTrue(RouteStore.syncedAt(context) > 0)
        // Wygasła przepustka: bez ponawiania, prośba o logowanie. Potem można spróbować znowu.
        answers += Reply(401, "")
        trasy.sync { result = it }
        assertEquals(false, result)
        assertEquals(Trasy.EXPIRED, RouteStore.status)
        // Brak odpowiedzi: cztery próby i koniec.
        repeat(4) { answers += Reply(0, "") }
        trasy.sync { result = it }
        assertTrue(answers.isEmpty())
        assertEquals("brak odpowiedzi", RouteStore.status)
        RouteStore.save(context, null)
        RouteStore.status = ""
    }

    @Test fun routesLogin() {
        var sent = ""
        var reply = Reply(401, "")
        val trasy = Trasy(context, { _, work -> work() }) { _, _, form, done -> sent = form.orEmpty(); done(reply) }
        var ok = true
        trasy.login("Jan@x.pl ", "a&b ą") { good, _ -> ok = good }
        assertEquals(false, ok)
        assertNull(RouteStore.token(context))
        assertEquals("a&b ą", Strona.fields(sent)["password"])
        assertEquals("jan@x.pl", Strona.fields(sent)["username"])
        reply = Reply(200, "{\"access_token\":\"${jwt("1")}\",\"refresh_token\":\"r\"}")
        trasy.login("jan@x.pl", "h") { good, _ -> ok = good }
        assertTrue(ok)
        assertEquals("r", RouteStore.token(context))
        RouteStore.save(context, null)
    }

    /** Strona logowania działa tylko przy otwartym ekranie i odrzuca puste hasło. */
    @Test fun loginPage() {
        val screen = Robolectric.buildActivity(TrasyActivity::class.java).create().start()
        val address = "http://localhost:8080/"
        assertTrue(URL(address).readText().contains("Trasy ze Stravy"))
        val reply = (URL(address).openConnection() as HttpURLConnection).run {
            requestMethod = "POST"
            doOutput = true
            outputStream.use { it.write("email=a%40b.pl&haslo=".toByteArray()) }
            inputStream.bufferedReader().readText()
        }
        assertTrue(reply.contains("Wpisz e-mail i hasło"))
        screen.stop()
    }
}
