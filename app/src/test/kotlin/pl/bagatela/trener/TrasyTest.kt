package pl.bagatela.trener

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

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
        val answers = ArrayDeque(listOf(Reply(200, "{\"access_token\":\"${jwt("123")}\",\"refresh_token\":\"nowa\"}"), Reply(200, "{}", "s=1"), Reply(500, ""), Reply(204, "")))
        val trasy = Trasy(context, { ms, work -> waits += ms; work() }) { path, cookies, body, done ->
            asked += "$path $cookies $body"
            done(answers.removeFirst())
        }
        var result: Boolean? = null
        trasy.sync { result = it }
        assertEquals(true, result)
        assertEquals(listOf(3_000L), waits)
        assertEquals("/v1/auth/token null grant_type=refresh_token&refresh_token=stara", asked[0])
        assertTrue(asked[1], asked[1].startsWith("/api/auth/login null {") && asked[1].contains("nowa"))
        assertEquals(List(2) { "/v1/users/123/routes/sync s=1 null" }, asked.drop(2))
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

    /** Logowanie: przepustkę bierze tylko z odpowiedzi, która ją ma, i zamyka ekran. */
    @Test fun loginCatchesPass() {
        val screen = Robolectric.buildActivity(TrasyActivity::class.java).setup().get()
        for (other in listOf("", "null", "<html>", "{\"ok\":true}", "{\"access_token\":\"zly\",\"refresh_token\":\"r\"}")) screen.onReply(other)
        assertNull(RouteStore.token(context))
        assertFalse(screen.isFinishing)
        screen.onReply("{\"access_token\":\"${jwt("1")}\",\"refresh_token\":\"r\"}")
        assertEquals("r", RouteStore.token(context))
        assertTrue(screen.isFinishing)
        RouteStore.save(context, null)
        RouteStore.status = ""
    }
}
