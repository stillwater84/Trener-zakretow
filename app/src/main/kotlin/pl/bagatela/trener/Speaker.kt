package pl.bagatela.trener

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.util.Log

/** Odtwarza krótkie nagrania jedno po drugim przez słuchawki sparowane z Karoo. */
class Speaker(private val context: Context) {
    private val main = Handler(Looper.getMainLooper())
    private val audio = context.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attributes)
        .build()
    private val queue = ArrayDeque<String>()
    private var player: MediaPlayer? = null

    /** fresh: nieaktualne komunikaty z kolejki przepadają, bo spóźniona uwaga jest gorsza niż żadna. */
    fun say(clips: List<String>, fresh: Boolean = false) {
        main.post {
            if (fresh) queue.clear()
            queue.addAll(clips)
            if (player == null) {
                audio.requestAudioFocus(focus)
                next()
            }
        }
    }

    fun release() {
        main.post {
            queue.clear()
            player?.release()
            player = null
            audio.abandonAudioFocusRequest(focus)
        }
    }

    private fun next() {
        player?.release()
        player = null
        val clip = queue.removeFirstOrNull()
        if (clip == null) {
            audio.abandonAudioFocusRequest(focus)
            return
        }
        val id = context.resources.getIdentifier(clip, "raw", context.packageName)
        val mp = if (id == 0) null else MediaPlayer.create(context, id, attributes, audio.generateAudioSessionId())
        if (mp == null) {
            Log.w("Trener", "Brak nagrania: $clip")
            next()
            return
        }
        player = mp
        mp.setOnCompletionListener { next() }
        mp.setOnErrorListener { _, _, _ ->
            next()
            true
        }
        mp.start()
    }

    companion object {
        fun headphones(context: Context): Boolean =
            context.getSystemService(AudioManager::class.java)
                .getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                .any { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }
    }
}
