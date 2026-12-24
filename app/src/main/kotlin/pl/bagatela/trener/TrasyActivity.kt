package pl.bagatela.trener

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout

/**
 * Jednorazowe logowanie do Hammerheada przez konto SRAM, na prawdziwej stronie Hammerheada.
 * Hasło wpisuje się na stronie SRAM i dodatek go nie widzi. Zapisuje tylko przepustkę, którą strona dostaje po zalogowaniu.
 */
class TrasyActivity : Activity() {
    private var web: WebView? = null
    private var caught = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        val ui = Ui(this)
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
        }
        page.addView(ui.text("Potrzebne Wi-Fi. Zaloguj się e-mailem i hasłem SRAM.", 14f, false).apply { setPadding(ui.dp(8), ui.dp(4), ui.dp(8), ui.dp(4)) })
        val view = runCatching { browser() }.onFailure { Log.w("Trener", "Brak przeglądarki", it) }.getOrNull()
        if (view == null) {
            page.addView(ui.text("Na tym Karoo nie działa przeglądarka, więc nie mogę pokazać logowania.", 17f, false))
        } else {
            web = view
            page.addView(view, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        }
        setContentView(page)
        view?.loadUrl("$SITE/landing")
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun browser() = WebView(this).apply {
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        addJavascriptInterface(Catcher(), "Trener")
        webViewClient = object : WebViewClient() {
            // Kilka razy, bo podsłuch musi zdążyć przed skryptami strony. Drugie wstawienie nic nie robi.
            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) = hook(view, url)
            override fun onPageCommitVisible(view: WebView, url: String?) = hook(view, url)
            override fun onPageFinished(view: WebView, url: String?) = hook(view, url)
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

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val view = web
        if (view != null && view.canGoBack()) view.goBack() else super.onBackPressed()
    }

    override fun onDestroy() {
        web?.destroy()
        web = null
        super.onDestroy()
    }

    companion object {
        private const val SITE = "https://dashboard.hammerhead.io"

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
