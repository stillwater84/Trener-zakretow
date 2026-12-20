package pl.bagatela.trener

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.hammerhead.karooext.KarooSystemService
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import kotlin.concurrent.thread

/** Jednorazowe połączenie z Intervals. Klucz wkleja się na telefonie, na stronie podanej przez Karoo. */
class PolaczActivity : Activity() {
    private lateinit var info: TextView
    private val karoo by lazy { KarooSystemService(this) }
    private var server: ServerSocket? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val ui = Ui(this)
        val page = ui.page()
        page.addView(ui.text("Połącz z Intervals", 21f, true))
        info = ui.text("", 17f, false)
        page.addView(info)
        val field = EditText(this).apply {
            hint = "albo wpisz klucz tutaj"
            setTextColor(Color.BLACK)
            setHintTextColor(Color.DKGRAY)
            isSingleLine = true
        }
        page.addView(field)
        page.addView(
            Button(this).apply {
                text = "Zapisz klucz"
                textSize = 18f
                setOnClickListener { accept(field.text.toString()) }
            },
            LinearLayout.LayoutParams(MATCH_PARENT, ui.dp(52)),
        )
        setContentView(ScrollView(this).apply { setBackgroundColor(Color.WHITE); addView(page) })
    }

    override fun onStart() {
        super.onStart()
        karoo.connect()
        val ip = address()
        info.text = if (ip == null) {
            "Najpierw połącz Karoo z domowym Wi-Fi i otwórz ten ekran ponownie."
        } else {
            "Na iPhonie w tym samym Wi-Fi otwórz w Safari:\n\nhttp://$ip:$PORT\n\nTam wkleisz klucz. Ten ekran zostaw otwarty."
        }
        if (ip != null) serve()
    }

    /** Strona działa tylko wtedy, gdy ten ekran jest otwarty. */
    override fun onStop() {
        server?.close()
        server = null
        karoo.disconnect()
        super.onStop()
    }

    private fun accept(raw: String): Boolean {
        val key = raw.trim()
        if (!KEY.matches(key)) {
            runOnUiThread { info.text = "To nie wygląda na klucz. Spróbuj jeszcze raz." }
            return false
        }
        runOnUiThread {
            info.text = "Sprawdzam klucz w Intervals…"
            Intervals(applicationContext, karoo).refresh(key) { ok, status ->
                runOnUiThread {
                    Store.planStatus = status
                    if (ok) {
                        Store.saveKey(this, key)
                        finish()
                    } else {
                        info.text = "Nie udało się: $status. Spróbuj jeszcze raz."
                    }
                }
            }
        }
        return true
    }

    private fun serve() {
        val socket = runCatching { ServerSocket(PORT) }.getOrNull() ?: return
        server = socket
        thread(isDaemon = true) {
            while (!socket.isClosed) runCatching { socket.accept().use { answer(it) } }
        }
    }

    private fun answer(client: Socket) {
        client.soTimeout = 3000
        val input = client.getInputStream().bufferedReader(Charsets.ISO_8859_1)
        val request = input.readLine() ?: return
        var length = 0
        while (true) {
            val line = input.readLine() ?: break
            if (line.isEmpty()) break
            if (line.startsWith("content-length:", true)) length = line.substringAfter(":").trim().toIntOrNull() ?: 0
        }
        val body = if (request.startsWith("POST")) {
            val buffer = CharArray(length.coerceIn(0, 1000))
            var read = 0
            while (read < buffer.size) {
                val n = input.read(buffer, read, buffer.size - read)
                if (n < 0) break
                read += n
            }
            val key = URLDecoder.decode(String(buffer, 0, read).substringAfter("klucz=", ""), "UTF-8")
            if (accept(key)) "<h1>Wysłane</h1><p>Spójrz na Karoo.</p>" else "<h1>To nie wygląda na klucz</h1>$FORM"
        } else {
            FORM
        }
        val bytes = "$HEAD$body".toByteArray()
        client.getOutputStream().apply {
            write(
                "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                    .toByteArray(),
            )
            write(bytes)
            flush()
        }
    }

    private fun address(): String? = runCatching {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }.firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress
    }.getOrNull()

    companion object {
        private const val PORT = 8080
        private val KEY = Regex("[A-Za-z0-9_-]{10,80}")
        private const val HEAD = "<!doctype html><html lang=pl><meta charset=utf-8><meta name=viewport content='width=device-width'>" +
            "<title>Osobisty trener</title><style>body{font:18px -apple-system,sans-serif;margin:24px;color:#111}" +
            "input,button{font-size:18px;width:100%;box-sizing:border-box;padding:14px;margin:8px 0;border-radius:8px;" +
            "border:1px solid #777}button{background:#b54600;color:#fff;border:0}</style>"
        private const val FORM = "<h1>Osobisty trener</h1><p>1. Otwórz <a href='https://intervals.icu/settings' target=_blank>" +
            "ustawienia Intervals</a> i na samym dole, w Developer Settings, skopiuj API Key.</p><p>2. Wróć tu i wklej klucz.</p>" +
            "<form method=post><input name=klucz type=password autocomplete=off placeholder='API Key'><button>Wyślij do Karoo</button></form>"
    }
}
