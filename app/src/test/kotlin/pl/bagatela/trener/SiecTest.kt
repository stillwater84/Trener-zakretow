package pl.bagatela.trener

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.net.ServerSocket
import kotlin.concurrent.thread

/** Połączenie przez Wi-Fi z podstawionym serwerem. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SiecTest {
    private fun serve(answer: String, work: (String) -> Unit): String {
        var asked = ""
        ServerSocket(0).use { server ->
            val t = thread {
                server.accept().use { client ->
                    client.soTimeout = 1000
                    val bytes = ByteArray(5000)
                    val input = client.getInputStream()
                    while (!asked.contains("\r\n\r\n") || !(asked.endsWith("null") || asked.endsWith("=b") || asked.startsWith("GET"))) {
                        val n = input.read(bytes)
                        if (n < 0) break
                        asked += String(bytes, 0, n)
                    }
                    client.getOutputStream().write(answer.toByteArray())
                }
            }
            work("http://localhost:${server.localPort}/x")
            t.join(3000)
        }
        return asked
    }

    @Test fun syncHasBody() {
        val asked = serve("HTTP/1.1 500 Zle\r\nContent-Length: 2\r\nConnection: close\r\n\r\nno") {
            assertEquals(Reply(500, "no"), Trasy.direct(it, "s=1", "null"))
        }
        assertTrue(asked, asked.startsWith("POST /x") && asked.contains("Cookie: s=1") && asked.contains("application/json") && asked.endsWith("null"))
        serve("HTTP/1.1 204 OK\r\nSet-Cookie: a=1; Path=/; HttpOnly\r\nSet-Cookie: b=2; Path=/\r\nConnection: close\r\n\r\n") {
            assertEquals(setOf("a=1", "b=2"), Trasy.direct(it, null, "a=b")!!.cookies.split("; ").toSet())
        }
        val read = serve("HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\n{}") { assertEquals(Reply(200, "{}"), Trasy.direct(it, "s=1", "")) }
        assertTrue(read, read.startsWith("GET /x") && read.contains("Cookie: s=1"))
        assertNull(Trasy.direct("http://localhost:1/", null, "null"))
    }

    /** Kliknięcie w trakcie pobierania czeka na wynik, a nie wisi. */
    @Test fun secondTapGetsResult() {
        val context = RuntimeEnvironment.getApplication()
        RouteStore.save(context, "x")
        var answer: ((Reply) -> Unit)? = null
        val trasy = Trasy(context, { _, work -> work() }) { _, _, _, done -> answer = done }
        val results = ArrayList<Boolean>()
        trasy.sync { results += it }
        trasy.sync { results += it }
        answer!!(Reply(401, ""))
        assertEquals(listOf(false, false), results)
        RouteStore.save(context, null)
        RouteStore.status = ""
    }
}
