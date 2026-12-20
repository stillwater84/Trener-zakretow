package pl.bagatela.trener

import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import io.hammerhead.karooext.KarooSystemService
import io.hammerhead.karooext.extension.KarooExtension
import io.hammerhead.karooext.models.DataType
import io.hammerhead.karooext.models.OnLocationChanged
import io.hammerhead.karooext.models.OnStreamState
import io.hammerhead.karooext.models.RideState
import io.hammerhead.karooext.models.StreamState

/** Usługa uruchamiana przez Karoo. Słucha jazdy i ocenia każdy zakręt. */
class TrenerExtension : KarooExtension("trener", BuildConfig.VERSION_NAME) {
    private val karoo by lazy { KarooSystemService(this) }
    private val consumers = ArrayList<String>()
    private lateinit var thread: HandlerThread
    private lateinit var worker: Handler
    private lateinit var speaker: Speaker
    private lateinit var tracker: CornerTracker
    private lateinit var summary: LapSummary
    private var recording = false

    override fun onCreate() {
        super.onCreate()
        thread = HandlerThread("trener").also { it.start() }
        worker = Handler(thread.looper)
        speaker = Speaker(this)
        val corners = Store.corners(this)
        tracker = CornerTracker(corners)
        summary = LapSummary(corners.last().id)

        consumers += karoo.addConsumer { state: RideState ->
            worker.post {
                recording = state is RideState.Recording
                if (!recording) tracker.reset()
            }
        }
        consumers += karoo.addConsumer(OnStreamState.StartStreaming(DataType.Type.SPEED)) { event: OnStreamState ->
            val speed = event.value(DataType.Field.SPEED)
            worker.post { if (speed != null) tracker.onSpeed(speed) }
        }
        consumers += karoo.addConsumer(OnStreamState.StartStreaming(DataType.Type.POWER)) { event: OnStreamState ->
            val watts = event.value(DataType.Field.POWER)
            val now = seconds()
            worker.post { tracker.onPower(watts, now) }
        }
        consumers += karoo.addConsumer { here: OnLocationChanged ->
            val now = seconds()
            worker.post { if (recording) onLocation(here, now) }
        }
        karoo.connect { connected ->
            Store.connected = connected
            Log.i("Trener", "Polaczenie z Karoo: $connected")
        }
    }

    private fun onLocation(here: OnLocationChanged, now: Double) {
        for (pass in tracker.onLocation(here.lat, here.lng, now, System.currentTimeMillis())) {
            val verdict = Store.record(this, pass)
            Log.i("Trener", "${Codec.line(pass)} ${verdict.label}")
            speaker.say(listOf(verdict.clip))
            summary.add(pass.corner, verdict)?.let { speaker.say(it) }
        }
    }

    override fun onDestroy() {
        consumers.forEach { karoo.removeConsumer(it) }
        karoo.disconnect()
        Store.connected = false
        speaker.release()
        thread.quitSafely()
        super.onDestroy()
    }

    private fun seconds() = SystemClock.elapsedRealtime() / 1000.0

    private fun OnStreamState.value(field: String): Double? =
        (state as? StreamState.Streaming)?.dataPoint?.let { it.values[field] ?: it.singleValue }
}
