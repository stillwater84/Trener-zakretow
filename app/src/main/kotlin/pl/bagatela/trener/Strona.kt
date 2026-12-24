package pl.bagatela.trener

import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import kotlin.concurrent.thread

/** Mała strona, którą telefon otwiera z Karoo w domowym Wi-Fi, żeby nie wpisywać nic na liczniku. */
class Strona(private val form: String, private val refused: String, private val accept: (Map<String, String>) -> Boolean) {
    private var server: ServerSocket? = null

    fun start() {
        val socket = runCatching { ServerSocket(PORT) }.getOrNull() ?: return
        server = socket
        thread(isDaemon = true) {
            while (!socket.isClosed) runCatching { socket.accept().use { answer(it) } }
        }
    }

    fun stop() {
        server?.close()
        server = null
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
            if (accept(fields(String(buffer, 0, read)))) "<h1>Wysłane</h1><p>Spójrz na Karoo.</p>" else "<h1>$refused</h1>$form"
        } else {
            form
        }
        val bytes = "$HEAD$body".toByteArray()
        client.getOutputStream().apply {
            write(
                "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nCache-Control: no-store\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                    .toByteArray(),
            )
            write(bytes)
            flush()
        }
    }

    companion object {
        const val PORT = 8080
        private const val HEAD = "<!doctype html><html lang=pl><meta charset=utf-8><meta name=viewport content='width=device-width'>" +
            "<title>Osobisty trener</title><style>body{font:18px -apple-system,sans-serif;margin:24px;color:#111}" +
            "input,button{font-size:18px;width:100%;box-sizing:border-box;padding:14px;margin:8px 0;border-radius:8px;" +
            "border:1px solid #777}button{background:#b54600;color:#fff;border:0}</style>"

        fun fields(body: String): Map<String, String> = body.split("&").filter { "=" in it }.associate {
            it.substringBefore("=") to URLDecoder.decode(it.substringAfter("="), "UTF-8")
        }

        fun address(): String? = runCatching {
            NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList() }.firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress
        }.getOrNull()
    }
}
