package pl.bagatela.trener

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Dotknięcie kafelka warunków. Potwierdza głosem przez działającą usługę. */
class TapReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!intent.hasExtra(CONDITION)) return
        val clips = Store.choose(context.applicationContext, Condition.of(intent.getIntExtra(CONDITION, 0)))
        Store.say?.invoke(clips)
    }

    companion object {
        const val CONDITION = "warunki"
    }
}
