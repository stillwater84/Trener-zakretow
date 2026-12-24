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

    private fun list(vararg names: String) = Reply(200, names.joinToString(",", "{\"data\":[", "]}") { "{\"id\":\"$it\",\"name\":\"Trasa $it\"}" })

    /** Serwer raz się myli, potem nie zdąża odpowiedzieć (504), a nowa trasa pojawia się na liście po chwili. */
    @Test fun routesArriveAfterTimeout() {
        RouteStore.save(context, "stara")
        val asked = ArrayList<String>()
        val waits = ArrayList<Long>()
        val start = listOf(Reply(200, "{\"access_token\":\"${jwt("123")}\",\"refresh_token\":\"nowa\"}"), Reply(200, "{}", "s=1"))
        val answers = ArrayDeque(start + listOf(list("1", "2"), Reply(500, ""), Reply(504, "x"), list("1", "2"), list("3", "1")))
        val trasy = Trasy(context, { ms, work -> waits += ms; work() }) { path, cookies, body, done ->
            asked += "$path $cookies $body"
            done(answers.removeFirst())
        }
        var result: Boolean? = null
        trasy.sync { result = it }
        assertEquals(true, result)
        assertTrue(RouteStore.status, RouteStore.status.endsWith("nowe: Trasa 3"))
        assertEquals(listOf(3_000L, 10_000L, 10_000L), waits)
        assertEquals("/v1/auth/token null grant_type=refresh_token&refresh_token=stara", asked[0])
        assertTrue(asked[1], asked[1].startsWith("/api/auth/login null {") && asked[1].contains("nowa"))
        assertEquals(List(2) { "/v1/users/123/routes/sync s=1 null" }, asked.subList(3, 5))
        assertEquals("nowa", RouteStore.token(context))
        assertTrue(RouteStore.syncedAt(context) > 0)
        // Nic nowego: to nie błąd.
        answers += start + listOf(list("1"), Reply(504, "")) + List(6) { list("1") }
        trasy.sync { result = it }
        assertEquals(true, result)
        assertTrue(RouteStore.status.endsWith("bez nowych tras") && answers.isEmpty())
        // Lista nieczytelna: „Sync” i tak się liczy.
        answers += start + listOf(Reply(404, ""), Reply(204, ""), Reply(200, "[]"))
        trasy.sync { result = it }
        assertEquals(true, result)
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
