package pl.bagatela.trener

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Dotknięcie kafelka: warunki, włącznik albo tryb. Potwierdza głosem przez działającą usługę. */
class TapReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val clips = when {
            intent.hasExtra(CONDITION) -> Store.choose(app, Condition.of(intent.getIntExtra(CONDITION, 0)))
            intent.hasExtra(SWITCH) -> Store.setEnabled(app, !Store.enabled(app))
            intent.hasExtra(MODE) -> Store.setMode(app, if (Store.mode(app) == Mode.POWER) Mode.CORNERS else Mode.POWER)
            else -> return
        }
        Store.say?.invoke(clips)
    }

    companion object {
        const val CONDITION = "warunki"
        const val SWITCH = "wlacznik"
        const val MODE = "tryb"
    }
}
