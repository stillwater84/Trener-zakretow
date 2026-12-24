package pl.bagatela.trener

import android.graphics.Bitmap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Logowanie kodem QR z telefonu, bez Karoo. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class TelefonTest {
    /** Hasło z telefonu przychodzi zaszyfrowane, a puste lub popsute jest odrzucane. */
    @Test fun phoneSendsPassword() {
        val pad = ByteArray(96) { (it * 7 + 3).toByte() }
        val secret = "długie Hasło&=\"'".toByteArray()
        val hex = secret.mapIndexed { n, b -> "%02x".format((b.toInt() xor pad[n].toInt()) and 255) }.joinToString("")
        assertEquals("długie Hasło&=\"'", Klucz(pad).open(hex))
        for (bad in listOf("", "abc", "zz", "00".repeat(97))) assertNull(Klucz(pad).open(bad))
        val screen = Robolectric.buildActivity(TrasyActivity::class.java).create().start()
        val address = "http://localhost:8080/"
        val form = URL(address).readText()
        File("build/podglad").mkdirs()
        File("build/podglad/strona_trasy.html").writeText(form)
        assertTrue(form.contains("kontem SRAM"))
        val reply = (URL(address).openConnection() as HttpURLConnection).run {
            requestMethod = "POST"
            doOutput = true
            outputStream.use { it.write("email=a%40b.pl&haslo=".toByteArray()) }
            inputStream.bufferedReader().readText()
        }
        assertTrue(reply.contains("Zeskanuj kod"))
        screen.stop()
        File("build/podglad/qr.png").outputStream().use { TrasyActivity.qr("http://192.168.100.123:8080/#${Klucz(pad).text}").compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
