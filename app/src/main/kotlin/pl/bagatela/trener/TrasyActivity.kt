package pl.bagatela.trener

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.WindowManager
import android.widget.ScrollView
import android.widget.TextView
import io.hammerhead.karooext.KarooSystemService

/** Jednorazowe logowanie do Hammerheada. Dane wpisuje się na telefonie, hasło nie jest zapisywane. */
class TrasyActivity : Activity() {
    private lateinit var info: TextView
    private val karoo by lazy { KarooSystemService(this) }
    private val site = Strona(FORM, "Wpisz e-mail i hasło") { accept(it["email"].orEmpty(), it["haslo"].orEmpty()) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val ui = Ui(this)
        val page = ui.page()
        page.addView(ui.text("Trasy ze Stravy", 21f, true))
        info = ui.text("", 17f, false)
        page.addView(info)
        setContentView(ScrollView(this).apply { setBackgroundColor(Color.WHITE); addView(page) })
    }

    override fun onStart() {
        super.onStart()
        karoo.connect()
        val ip = Strona.address()
        info.text = if (ip == null) {
            "Najpierw połącz Karoo z domowym Wi-Fi i otwórz ten ekran ponownie."
        } else {
            "Na iPhonie w tym samym Wi-Fi otwórz w Safari:\n\nhttp://$ip:${Strona.PORT}\n\n" +
                "Tam zalogujesz się do Hammerheada. Ten ekran zostaw otwarty.\n\nRób to tylko w domowym Wi-Fi."
        }
        if (ip != null) site.start()
    }

    override fun onStop() {
        site.stop()
        karoo.disconnect()
        super.onStop()
    }

    private fun accept(email: String, password: String): Boolean {
        if ("@" !in email || password.isEmpty()) return false
        runOnUiThread {
            info.text = "Loguję do Hammerheada…"
            Trasy.onKaroo(this, karoo).login(email, password) { ok, status ->
                if (ok) {
                    RouteStore.status = status
                    Trasy.now?.invoke {}
                    finish()
                } else {
                    info.text = "Nie udało się: $status. Spróbuj jeszcze raz na telefonie."
                }
            }
        }
        return true
    }

    companion object {
        private const val FORM = "<h1>Trasy ze Stravy</h1><p>Zaloguj się kontem Hammerhead. Hasło idzie prosto do Hammerheada, " +
            "Karoo go nie zapisuje.</p><form method=post><input name=email type=email autocomplete=username placeholder='E-mail'>" +
            "<input name=haslo type=password autocomplete=current-password placeholder='Hasło'><button>Połącz</button></form>"
    }
}
