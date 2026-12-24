package pl.bagatela.trener

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import org.json.JSONObject

/**
 * Jednorazowe logowanie do Hammerheada przez konto SRAM. Telefon skanuje kod QR i wysyła dane do Karoo,
 * a Karoo wpisuje je na prawdziwej stronie SRAM. Hasło nie jest zapisywane, zostaje tylko przepustka.
 */
class TrasyActivity : Activity() {
    private lateinit var panel: View
    private lateinit var code: ImageView
    private lateinit var info: TextView
    private var web: WebView? = null
    private var key = Klucz()
    private var login: Pair<String, String>? = null
    private var ready = false
    private var sent = false
    private var clicks = 0
    private var caught = false
    private val site = Strona { form -> accept(form["email"].orEmpty().trim(), form["haslo"].orEmpty()) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val ui = Ui(this)
        val page = ui.page()
        page.addView(ui.text("Zeskanuj iPhonem", 21f, true))
        code = ImageView(this).apply { adjustViewBounds = true }
        page.addView(code, LinearLayout.LayoutParams(ui.dp(225), ui.dp(225)).apply { gravity = Gravity.CENTER_HORIZONTAL })
        info = ui.text("", 16f, false)
        page.addView(info)
        panel = ScrollView(this).apply { setBackgroundColor(Color.WHITE); addView(page) }
        val root = FrameLayout(this)
        web = runCatching { browser() }.onFailure { Log.w("Trener", "Brak przeglądarki", it) }.getOrNull()
        web?.let { root.addView(it, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)) }
        root.addView(panel, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        setContentView(root)
        web?.loadUrl("$SITE/landing")
    }

    override fun onStart() {
        super.onStart()
        show("Telefon i Karoo w tym samym Wi-Fi.")
        site.start()
    }

    /** Strona dla telefonu działa tylko wtedy, gdy ten ekran jest otwarty. */
    override fun onStop() {
        site.stop()
        super.onStop()
    }

    /** Nowy kod z nowym kluczem. */
    private fun show(message: String) {
        val ip = Strona.address()
        key = Klucz()
        login = null
        sent = false
        panel.visibility = View.VISIBLE
        code.visibility = if (ip == null || web == null) View.GONE else View.VISIBLE
        info.text = when {
            web == null -> "Na tym Karoo nie działa przeglądarka, więc nie mogę się zalogować."
            ip == null -> "Najpierw połącz Karoo z domowym Wi-Fi i otwórz ten ekran ponownie."
            else -> message
        }
        if (ip != null) code.setImageBitmap(qr("http://$ip:${Strona.PORT}/#${key.text}"))
    }

    private fun accept(email: String, hidden: String): Boolean {
        val password = key.open(hidden)
        if ("@" !in email || password == null) return false
        runOnUiThread {
            login = email to password
            code.visibility = View.GONE
            info.text = "Loguję do SRAM. To potrwa chwilę…"
            fill()
            // Gdy strona pyta o coś jeszcze, na przykład o kod, trzeba ją zobaczyć.
            panel.postDelayed({ if (!caught && login != null) panel.visibility = View.GONE }, 45_000)
        }
        return true
    }

    /** Wpisuje dane na stronie SRAM, gdy jest gotowa i gdy telefon już je przysłał. */
    private fun fill() {
        val (email, password) = login ?: return
        if (!ready || sent) return
        sent = true
        web?.evaluateJavascript(FILL.replace("EMAIL", JSONObject.quote(email)).replace("HASLO", JSONObject.quote(password)), null)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun browser() = WebView(this).apply {
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        addJavascriptInterface(Catcher(), "Trener")
        webViewClient = object : WebViewClient() {
            // Kilka razy, bo podsłuch musi zdążyć przed skryptami strony. Drugie wstawienie nic nie robi.
            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                ready = false
                hook(view, url)
            }

            override fun onPageCommitVisible(view: WebView, url: String?) = hook(view, url)

            override fun onPageFinished(view: WebView, url: String?) {
                hook(view, url)
                arrived(view, url.orEmpty())
            }
        }
    }

    private fun arrived(view: WebView, url: String) {
        when {
            url.startsWith("$SITE/landing") -> if (clicks++ < 3) view.evaluateJavascript(CLICK, null)
            url.startsWith("$SRAM/u/login?") -> view.evaluateJavascript("window.__trener?1:0") { filled ->
                ready = true
                // Po wysłaniu formularza przyszła świeża strona logowania, czyli SRAM odrzucił dane.
                if (sent && filled == "0") show("E-mail lub hasło nie pasuje. Zeskanuj kod jeszcze raz.") else fill()
            }
            url.startsWith("$SRAM/u/") -> panel.visibility = View.GONE
        }
    }

    private fun hook(view: WebView, url: String?) {
        if (url?.startsWith("$SITE/") == true) view.evaluateJavascript(HOOK, null)
    }

    private inner class Catcher {
        @JavascriptInterface
        fun reply(body: String) = runOnUiThread { onReply(body) }
    }

    /** Odpowiedź logowania z dashboardu. Inne odpowiedzi nie mają przepustki i są pomijane. */
    internal fun onReply(body: String) {
        if (caught || Trasy.keep(this, body) == null) return
        caught = true
        login = null
        RouteStore.status = "połączone"
        forget()
        Trasy.now?.invoke {}
        finish()
    }

    /** Przeglądarka nie może dalej używać tej samej przepustki, bo unieważniłaby zapisaną. */
    private fun forget() {
        web?.let {
            it.stopLoading()
            it.loadUrl("about:blank")
        }
        CookieManager.getInstance().removeAllCookies(null)
        WebStorage.getInstance().deleteAllData()
    }

    override fun onDestroy() {
        web?.destroy()
        web = null
        super.onDestroy()
    }

    companion object {
        private const val SITE = "https://dashboard.hammerhead.io"
        private const val SRAM = "https://sramid-auth.sram.com"

        fun qr(text: String): Bitmap {
            val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 2))
            val size = 8
            return Bitmap.createBitmap(m.width * size, m.height * size, Bitmap.Config.ARGB_8888).apply {
                for (y in 0 until height) for (x in 0 until width) setPixel(x, y, if (m.get(x / size, y / size)) Color.BLACK else Color.WHITE)
            }
        }

        /** Naciska „Continue to Log in”, a gdy nie ma okienka, przycisk logowania na stronie. Czeka, aż się pojawi. */
        internal const val CLICK = """(function(){var n=0,t=setInterval(function(){
var d=document.querySelectorAll('[role=dialog] button'),m=document.querySelectorAll('main button[type=submit]');
var b=d.length?d[d.length-1]:(n>6?m[0]:null);
if(b){clearInterval(t);b.click()}else if(++n>40)clearInterval(t)},500)})()"""

        internal const val FILL = """(function(){window.__trener=1;
var p=document.querySelector('input[name=password]'),u=document.querySelector('input[name=username]');if(!p||!u)return;
function put(e,v){Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value').set.call(e,v);
['input','change','blur'].forEach(function(n){e.dispatchEvent(new Event(n,{bubbles:true}))})}
put(u,EMAIL);put(p,HASLO);setTimeout(function(){p.form.querySelector('button[type=submit][name=action]').click()},300)})()"""

        /** Przekazuje dodatkowi odpowiedzi na zapytania strony o logowanie (/v1/auth/). */
        internal const val HOOK = """(function(){
if(window.__trener||location.host!=='dashboard.hammerhead.io')return;window.__trener=1;
function ours(u){return new URL(String(u),location.href).href.indexOf(location.origin+'/v1/auth/')===0}
var open=XMLHttpRequest.prototype.open;
XMLHttpRequest.prototype.open=function(m,u){
if(ours(u))this.addEventListener('load',function(){try{var r=this.response;Trener.reply(typeof r==='string'?r:JSON.stringify(r))}catch(e){}});
return open.apply(this,arguments)};
var get=window.fetch;
if(get)window.fetch=function(q){var u=q&&q.url||q;return get.apply(this,arguments).then(function(r){
try{if(ours(u))r.clone().text().then(function(t){Trener.reply(t)})}catch(e){}return r})};
})()"""
    }
}
