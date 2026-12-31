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
import java.time.LocalDate

/** Usługa uruchamiana przez Karoo. Słucha jazdy, ocenia zakręty i liczy mocne minuty. */
class TrenerExtension : KarooExtension("trener", BuildConfig.VERSION_NAME) {
    private val karoo by lazy { KarooSystemService(this) }
    private val consumers = ArrayList<String>()
    private lateinit var thread: HandlerThread
    private lateinit var worker: Handler
    private lateinit var speaker: Speaker
    private lateinit var tracker: CornerTracker
    private lateinit var coach: PowerCoach
    private var speed = 0.0
    private var step: Step? = null
    private var lastMode = Mode.CORNERS
    private lateinit var summaries: Map<Int, LapSummary>
    private var recording = false
    private var paused = false
    private var planAt = -1e9
    private var routesAt = -1e9
    private lateinit var routes: Trasy

    override val types by lazy { listOf(CornerTile(extension), MinutesTile(extension), SwitchTile(extension), ModeTile(extension)) + Condition.entries.map { ConditionTile(extension, it) } }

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
        coach = PowerCoach(Store.tracks(this)).also { it.bests = Store.bests(this) }
        next = Store.nextRace(this)
        Store.power = { coach.view(seconds()) }
        summaries = courses.associate { it.index to LapSummary(it.corners.size) }

        consumers += karoo.addConsumer { state: RideState ->
            worker.post {
                val started = state is RideState.Recording && !recording && !paused
                recording = state is RideState.Recording
                paused = state is RideState.Paused
                if (started) {
                    coach.startRide()
                    announce()
                }
                if (!recording) {
                    tracker.reset()
                    coach.reset()
                    Store.saveHard(this, seconds())
                }
                refreshPlan()
                refreshRoutes()
            }
        }
        consumers += karoo.addConsumer(OnStreamState.StartStreaming(DataType.Type.SPEED)) { event: OnStreamState ->
            val speed = event.value(DataType.Field.SPEED)
            worker.post {
                if (speed != null) {
                    this.speed = speed
                    tracker.onSpeed(speed)
                }
            }
        }
        consumers += karoo.addConsumer(OnStreamState.StartStreaming(DataType.Type.POWER)) { event: OnStreamState ->
            val watts = event.value(DataType.Field.POWER)
            val now = seconds()
            worker.post {
                tracker.onPower(watts, now)
                coach.onPower(watts, now)
                Store.onPower(this, watts, now, recording)?.let { say(listOf(it)) }
            }
        }
        consumers += karoo.addConsumer(OnStreamState.StartStreaming(DataType.Type.HEART_RATE)) { event: OnStreamState ->
            val bpm = event.value(DataType.Field.HEART_RATE)
            val now = seconds()
            worker.post { coach.onHeart(bpm, now) }
        }
        consumers += karoo.addConsumer(OnStreamState.StartStreaming(DataType.Type.ELEVATION_GRADE)) { event: OnStreamState ->
            val grade = event.value(DataType.Field.ELEVATION_GRADE)
            val now = seconds()
            worker.post { coach.onGrade(grade, now) }
        }
        // Krok treningu uruchomionego na Karoo. Gdy treningu nie ma, zostaje cel z planu dnia.
        consumers += karoo.addConsumer(OnStreamState.StartStreaming(DataType.Type.WORKOUT_POWER_TARGET)) { event: OnStreamState ->
            val v = (event.state as? StreamState.Streaming)?.dataPoint?.values.orEmpty()
            val now = Step.of(
                v[DataType.Field.WORKOUT_STATE]?.toInt(), v[DataType.Field.WORKOUT_TARGET_VALUE],
                v[DataType.Field.WORKOUT_TARGET_MIN_VALUE], v[DataType.Field.WORKOUT_TARGET_MAX_VALUE],
            )
            worker.post { step = now }
        }
        consumers += karoo.addConsumer { user: UserProfile ->
            val zone5 = user.powerZones.getOrNull(4)?.min?.toDouble()?.minus(1) ?: (user.ftp * 1.05)
            if (zone5 > 50) Store.saveThreshold(this, zone5, false)
            if (user.ftp > 50) Store.saveKarooFtp(this, user.ftp.toDouble())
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

    /** Wyłączony trener milczy. Potwierdzenia dotknięć idą osobno, przez Store.say. */
    private fun say(clips: List<String>) {
        if (Store.enabled(this)) speaker.say(clips)
    }

    private fun onLocation(here: OnLocationChanged, now: Double) {
        val mode = Store.mode(this)
        if (mode != lastMode) {
            lastMode = mode
            tracker.reset()
            coach.reset()
        }
        if (mode == Mode.POWER) onPowerMode(here, now) else onCornerMode(here, now)
    }

    /** Zakręty z tego trybu nie trafiają do historii, bo odpuszcza się w nich celowo. */
    private fun onPowerMode(here: OnLocationChanged, now: Double) {
        coach.rider = Store.rider(this)
        coach.goal = Goal.pick(step, Goal.plan(Store.plan(this), next, LocalDate.now().toString(), coach.near(now)), coach.rider)
        val clips = coach.onLocation(here.lat, here.lng, speed, now, System.currentTimeMillis())
        coach.finished?.let { Store.saveLap(this, it) }
        coach.finished = null
        coach.newBest?.let { Store.saveBest(this, it) }
        coach.newBest = null
        if (clips.isNotEmpty()) {
            Log.i("Trener", "Moc: $clips ${coach.recent.toInt()} W, cel ${coach.aim.toInt()}, ${coach.pulse}")
            if (Store.enabled(this)) speaker.say(clips, fresh = true)
        }
    }

    private fun onCornerMode(here: OnLocationChanged, now: Double) {
        for (pass in tracker.onLocation(here.lat, here.lng, now, System.currentTimeMillis())) {
            val judged = Store.record(this, pass)
            Log.i("Trener", "${Codec.line(pass)} ${judged.verdict.label} ${judged.clip}")
            say(listOf(judged.clip))
            val course = Store.course(this, pass.corner)
            summaries[course.index]?.add(course.number(pass.corner), judged.verdict, judged.balance, judged.clip)?.let { say(it) }
        }
    }

    /** Na początek jazdy: trener działa i z jakimi warunkami porównuje. */
    private fun announce() {
        if (Store.mode(this) == Mode.POWER) {
            // W wyścigu od razu słychać, czy trener zna liczbę kółek.
            val plan = Goal.plan(Store.plan(this), next, LocalDate.now().toString(), null)
            val lap = if (plan?.race == true && !plan.trial) Voice.lap(1, plan.laps ?: Goal.LAPS) else null
            say(listOfNotNull("gotowy", Mode.POWER.clip, lap))
            return
        }
        val chosen = Store.conditionChosen(this)
        say(listOf("gotowy", Store.condition(this).clip) + if (chosen) emptyList() else listOf("nie_wybrano"))
    }

    /** Wyścig, na który trener jest ustawiony. */
    private var next: NextRace? = null

    override fun onDestroy() {
        consumers.forEach { karoo.removeConsumer(it) }
        karoo.disconnect()
        Store.connected = false
        Store.say = null
        Store.power = null
        Trasy.now = null
        speaker.release()
        thread.quitSafely()
        super.onDestroy()
    }

    private fun seconds() = SystemClock.elapsedRealtime() / 1000.0

    private fun OnStreamState.value(field: String): Double? =
        (state as? StreamState.Streaming)?.dataPoint?.let { it.values[field] ?: it.singleValue }
}
