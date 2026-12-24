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
import io.hammerhead.karooext.models.SystemNotification
import io.hammerhead.karooext.models.UserProfile

/** Usługa uruchamiana przez Karoo. Słucha jazdy, ocenia zakręty i liczy mocne minuty. */
class TrenerExtension : KarooExtension("trener", BuildConfig.VERSION_NAME) {
    private val karoo by lazy { KarooSystemService(this) }
    private val consumers = ArrayList<String>()
    private lateinit var thread: HandlerThread
    private lateinit var worker: Handler
    private lateinit var speaker: Speaker
    private lateinit var tracker: CornerTracker
    private lateinit var summaries: Map<Int, LapSummary>
    private var recording = false
    private var paused = false
    private var planAt = -1e9
    private var routesAt = -1e9
    private lateinit var routes: Trasy

    override val types by lazy { listOf(CornerTile(extension), MinutesTile(extension)) + Condition.entries.map { ConditionTile(extension, it) } }

    override fun onCreate() {
        super.onCreate()
        thread = HandlerThread("trener").also { it.start() }
        worker = Handler(thread.looper)
        speaker = Speaker(this)
        Store.say = { clips -> speaker.say(clips) }
        routes = Trasy.onKaroo(this, karoo)
        Trasy.now = { done -> routes.sync(done) }
        val courses = Store.courses(this)
        tracker = CornerTracker(courses.flatMap { it.corners })
        summaries = courses.associate { it.index to LapSummary(it.corners.size) }

        consumers += karoo.addConsumer { state: RideState ->
            worker.post {
                val started = state is RideState.Recording && !recording && !paused
                recording = state is RideState.Recording
                paused = state is RideState.Paused
                if (started) announce()
                if (!recording) {
                    tracker.reset()
                    Store.saveHard(this, seconds())
                }
                refreshPlan()
                refreshRoutes()
            }
        }
        consumers += karoo.addConsumer(OnStreamState.StartStreaming(DataType.Type.SPEED)) { event: OnStreamState ->
            val speed = event.value(DataType.Field.SPEED)
            worker.post { if (speed != null) tracker.onSpeed(speed) }
        }
        consumers += karoo.addConsumer(OnStreamState.StartStreaming(DataType.Type.POWER)) { event: OnStreamState ->
            val watts = event.value(DataType.Field.POWER)
            val now = seconds()
            worker.post {
                tracker.onPower(watts, now)
                Store.onPower(this, watts, now, recording)?.let { speaker.say(listOf(it)) }
            }
        }
        consumers += karoo.addConsumer { user: UserProfile ->
            val zone5 = user.powerZones.getOrNull(4)?.min?.toDouble()?.minus(1) ?: (user.ftp * 1.05)
            if (zone5 > 50) Store.saveThreshold(this, zone5, false)
        }
        consumers += karoo.addConsumer { here: OnLocationChanged ->
            val now = seconds()
            worker.post { if (recording) onLocation(here, now) }
        }
        karoo.connect { connected ->
            Store.connected = connected
            Log.i("Trener", "Polaczenie z Karoo: $connected")
            if (connected) worker.post { refreshPlan(); refreshRoutes() }
        }
    }

    /** Plan z Intervals: przy starcie Karoo i jazdy, potem nie częściej niż co 15 minut. */
    private fun refreshPlan() {
        val key = Store.key(this) ?: return
        val now = seconds()
        if (now - planAt < 900 && Store.plan(this) != null || now - planAt < 60) return
        planAt = now
        Intervals(applicationContext, karoo).refresh(key) { _, status -> Store.planStatus = status }
    }

    /** Trasy ze Stravy: przy starcie Karoo i po jeździe, nigdy w jej trakcie. */
    private fun refreshRoutes() {
        val now = seconds()
        if (recording || paused || now - routesAt < 600 || RouteStore.token(this) == null) return
        routesAt = now
        routes.sync { ok ->
            if (!ok) {
                karoo.dispatch(SystemNotification("trasy", "Trasy ze Stravy się nie pobrały", RouteStore.status, "Osobisty trener"))
            }
        }
    }

    private fun onLocation(here: OnLocationChanged, now: Double) {
        for (pass in tracker.onLocation(here.lat, here.lng, now, System.currentTimeMillis())) {
            val judged = Store.record(this, pass)
            Log.i("Trener", "${Codec.line(pass)} ${judged.verdict.label} ${judged.clip}")
            speaker.say(listOf(judged.clip))
            val course = Store.course(this, pass.corner)
            summaries[course.index]?.add(course.number(pass.corner), judged.verdict, judged.balance, judged.clip)?.let { speaker.say(it) }
        }
    }

    /** Na początek jazdy: trener działa i z jakimi warunkami porównuje. */
    private fun announce() {
        val chosen = Store.conditionChosen(this)
        speaker.say(listOf("gotowy", Store.condition(this).clip) + if (chosen) emptyList() else listOf("nie_wybrano"))
    }

    override fun onDestroy() {
        consumers.forEach { karoo.removeConsumer(it) }
        karoo.disconnect()
        Store.connected = false
        Store.say = null
        Trasy.now = null
        speaker.release()
        thread.quitSafely()
        super.onDestroy()
    }

    private fun seconds() = SystemClock.elapsedRealtime() / 1000.0

    private fun OnStreamState.value(field: String): Double? =
        (state as? StreamState.Streaming)?.dataPoint?.let { it.values[field] ?: it.singleValue }
}
