package pl.bagatela.trener

import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import io.hammerhead.karooext.KarooSystemService
import io.hammerhead.karooext.extension.KarooExtension
import io.hammerhead.karooext.models.DataType
import io.hammerhead.karooext.models.HttpResponseState
import io.hammerhead.karooext.models.OnHttpResponse
import io.hammerhead.karooext.models.OnLocationChanged
import io.hammerhead.karooext.models.OnNavigationState
import io.hammerhead.karooext.models.OnStreamState
import io.hammerhead.karooext.models.PlayBeepPattern
import io.hammerhead.karooext.models.RideState
import io.hammerhead.karooext.models.StreamState
import io.hammerhead.karooext.models.SystemNotification
import io.hammerhead.karooext.models.UserProfile
import java.time.LocalDate
import kotlin.math.ceil

/** Usługa uruchamiana przez Karoo. Słucha jazdy, ocenia zakręty i liczy mocne minuty. */
class TrenerExtension : KarooExtension("trener", BuildConfig.VERSION_NAME) {
    private val karoo by lazy { KarooSystemService(this) }
    private val consumers = ArrayList<String>()
    private lateinit var thread: HandlerThread
    private lateinit var worker: Handler
    private lateinit var speaker: Speaker
    private lateinit var tracker: CornerTracker
    private lateinit var coach: PowerCoach
    private lateinit var kom: KomCoach
    private val doping = KomDoping()
    private var navigation: Pair<String, Boolean>? = null
    private var komsAt = -1e9
    private var speed = 0.0
    private var step: Step? = null
    private var lastMode = Mode.CORNERS
    private lateinit var summaries: Map<Int, LapSummary>
    private var recording = false
    private var paused = false
    private var planAt = -1e9
    private var routesAt = -1e9
    private lateinit var routes: Trasy

    override val types by lazy { listOf(CornerTile(extension), MinutesTile(extension), SwitchTile(extension), ModeTile(extension), KomTile(extension)) + Condition.entries.map { ConditionTile(extension, it) } }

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
        kom = KomCoach(Store.koms(this))
        Store.kom = { kom.view }
        Store.komBack = { worker.post { kom.back(seconds()) } }
        summaries = courses.associate { it.index to LapSummary(it.corners.size) }

        consumers += karoo.addConsumer { state: RideState ->
            worker.post {
                val started = state is RideState.Recording && !recording && !paused
                recording = state is RideState.Recording
                paused = state is RideState.Paused
                if (started) {
                    coach.startRide()
                    kom.startRide()
                    doping.startRide()
                    announce()
                }
                if (paused) {
                    // Karoo samo robi pauzę przy każdym zatrzymaniu. Wyścig, próba i czas na segmencie idą wtedy dalej.
                    tracker.reset()
                    coach.pause(seconds())
                    Store.saveHard(this, seconds())
                } else if (!recording) {
                    tracker.reset()
                    coach.reset()
                    kom.reset()
                    Store.saveHard(this, seconds())
                }
                refreshPlan()
                refreshRoutes()
                refreshKoms()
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
            val measured = event.value(DataType.Field.POWER)
            val now = seconds()
            worker.post {
                // Zero watów przy kręcących się korbach to zgubiony sygnał miernika, a nie odpoczynek.
                val watts = measured.takeUnless { it == 0.0 && cadence >= LOST_RPM && now - cadenceAt < 5 }
                tracker.onPower(watts, now)
                coach.onPower(watts, now)
                doping.onPower(watts, now)
                Store.onPower(this, watts, now, recording)?.let { say(listOf(it)) }
            }
        }
        consumers += karoo.addConsumer(OnStreamState.StartStreaming(DataType.Type.CADENCE)) { event: OnStreamState ->
            val rpm = event.value(DataType.Field.CADENCE)
            val now = seconds()
            worker.post {
                cadence = rpm ?: 0.0
                cadenceAt = now
            }
        }
        consumers += karoo.addConsumer(OnStreamState.StartStreaming(DataType.Type.HEART_RATE)) { event: OnStreamState ->
            val bpm = event.value(DataType.Field.HEART_RATE)
            val now = seconds()
            worker.post { coach.onHeart(bpm, now); doping.onHeart(bpm, now) }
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
        consumers += karoo.addConsumer { event: OnNavigationState ->
            val on = event.state as? OnNavigationState.NavigationState.NavigatingRoute
            worker.post {
                navigation = on?.let { it.routePolyline to it.reversed }
                kom.navigate(on?.routePolyline, on?.reversed == true)
                if (on != null) Log.i("Trener", "KOM-y na trasie: ${kom.plan()}")
            }
        }
        consumers += karoo.addConsumer { here: OnLocationChanged ->
            val now = seconds()
            worker.post { if (recording) onLocation(here, now) }
        }
        karoo.connect { connected ->
            Store.connected = connected
            Log.i("Trener", "Polaczenie z Karoo: $connected")
            if (connected) worker.post { refreshPlan(); refreshRoutes(); refreshKoms() }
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

    /** Lista KOM-ów i ustawienia wyścigu z GitHuba: nowe segmenty i liczba kółek nie wymagają nowej wersji dodatku. */
    private fun refreshKoms() {
        val now = seconds()
        if (recording || paused || now - komsAt < 600) return
        komsAt = now
        download(KOMS_URL) { text ->
            if (Store.saveKoms(this, text)) {
                kom = KomCoach(Store.koms(this)).also { it.navigate(navigation?.first, navigation?.second == true) }
            }
        }
        download(RACE_URL) { text -> if (Store.saveRace(this, text)) next = Store.nextRace(this) }
    }

    private fun download(url: String, use: (String) -> Unit) {
        karoo.addConsumer(
            OnHttpResponse.MakeHttpRequest(method = "GET", url = url),
            onError = { message -> Log.w("Trener", "$url: $message") },
            onComplete = {},
        ) { event: OnHttpResponse ->
            val state = event.state
            if (state is HttpResponseState.Complete && state.statusCode == 200) worker.post {
                // W trakcie jazdy nic się nie zmienia, żeby nie przerwać pomiaru.
                if (!recording && !paused) use(state.body?.let { Intervals.text(it) }.orEmpty())
            }
        }
    }

    /** Dźwięk z Karoo słychać bez słuchawek, głos idzie do słuchawek. */
    private fun onKom(here: OnLocationChanged, now: Double) {
        kom.roam = Store.mode(this) == Mode.KOM
        doping.rider = Store.rider(this)
        val cues = kom.onLocation(here.lat, here.lng, speed, now)
        for (cue in cues) {
            if (cue == KomCue.START) doping.start(now)
            val view = kom.view
            Log.i("Trener", "KOM: $cue ${view.name} ${view.meters.toInt()} m ${view.seconds} s")
            if (!Store.enabled(this)) continue
            karoo.dispatch(PlayBeepPattern(beeps(cue)))
            speaker.say(
                when (cue) {
                    KomCue.REST -> listOf("kom_odpoczywaj")
                    KomCue.REST_BESIDE -> listOf("kom_trasa_obok")
                    KomCue.BESIDE -> listOf("kom_obok")
                    KomCue.BACK -> listOf("kom_na_sladzie")
                    KomCue.MISSED -> listOf("kom_nie_zaliczy")
                    KomCue.GO -> listOf("kom_rozpedzaj")
                    KomCue.START -> listOf("kom_start")
                    KomCue.WON -> listOf("kom_zdobyty")
                    KomCue.LOST -> listOf("kom_zabraklo", "s${ceil(view.seconds).toInt().coerceIn(1, 40)}")
                },
                fresh = true,
            )
        }
        // Obok segmentu żadna moc nie pomoże, więc doping czeka na powrót na ślad.
        if (cues.isNotEmpty() || kom.view.phase != KomPhase.ON || kom.view.beside) return
        val clips = doping.onSecond(kom.view, now)
        if (clips.isEmpty()) return
        Log.i("Trener", "KOM: $clips ${kom.view.meters.toInt()} m, do mety ${kom.view.eta.toInt()} s, zapas ${doping.tank?.toInt()} J")
        if (Store.enabled(this)) speaker.say(clips, fresh = true)
    }

    private fun beeps(cue: KomCue): List<PlayBeepPattern.Tone> {
        fun tones(vararg t: Pair<Int?, Int>) = t.map { PlayBeepPattern.Tone(it.first, it.second) }
        return when (cue) {
            KomCue.REST -> tones(1200 to 400, null to 150, 900 to 600)
            KomCue.REST_BESIDE, KomCue.BESIDE, KomCue.MISSED -> tones(700 to 300, null to 100, 700 to 300, null to 100, 700 to 600)
            KomCue.BACK -> tones(1500 to 150, 2000 to 200)
            KomCue.GO -> tones(2000 to 150, null to 80, 2000 to 150, null to 80, 2000 to 150, null to 80, 2600 to 500)
            KomCue.START -> tones(2600 to 700)
            KomCue.WON -> tones(1500 to 150, 1900 to 150, 2300 to 150, 2800 to 600)
            KomCue.LOST -> tones(1200 to 250, 800 to 500)
        }
    }

    /** Wyłączony trener milczy. Potwierdzenia dotknięć idą osobno, przez Store.say. */
    private fun say(clips: List<String>) {
        if (Store.enabled(this) && !kom.busy) speaker.say(clips)
    }

    private fun onLocation(here: OnLocationChanged, now: Double) {
        onKom(here, now)
        val mode = Store.mode(this)
        if (mode != lastMode) {
            lastMode = mode
            tracker.reset()
            coach.pause(now)
        }
        when (mode) {
            Mode.POWER -> onPowerMode(here, now)
            Mode.CORNERS -> onCornerMode(here, now)
            Mode.KOM -> Unit
        }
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
            // Przed KOM-em się odpoczywa, więc trener mocy popędza wtedy tylko na swojej trasie.
            val quiet = kom.busy || kom.resting && coach.near(now) == null
            if (Store.enabled(this) && !quiet) speaker.say(clips, fresh = true)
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
        if (Store.mode(this) == Mode.KOM) return say(listOf("gotowy", Mode.KOM.clip))
        val chosen = Store.conditionChosen(this)
        say(listOf("gotowy", Store.condition(this).clip) + if (chosen) emptyList() else listOf("nie_wybrano"))
    }

    private var cadence = 0.0
    private var cadenceAt = -1e9

    /** Wyścig, na który trener jest ustawiony. */
    private var next: NextRace? = null

    override fun onDestroy() {
        consumers.forEach { karoo.removeConsumer(it) }
        karoo.disconnect()
        Store.connected = false
        Store.say = null
        Store.power = null
        Store.kom = null
        Store.komBack = null
        Trasy.now = null
        speaker.release()
        thread.quitSafely()
        super.onDestroy()
    }

    private companion object {
        private const val LOST_RPM = 50.0
        const val KOMS_URL = "https://raw.githubusercontent.com/stillwater84/Trener-zakretow/main/komy/komy.csv"
        const val RACE_URL = "https://raw.githubusercontent.com/stillwater84/Trener-zakretow/main/app/src/main/assets/wyscig.csv"
    }

    private fun seconds() = SystemClock.elapsedRealtime() / 1000.0

    private fun OnStreamState.value(field: String): Double? =
        (state as? StreamState.Streaming)?.dataPoint?.let { it.values[field] ?: it.singleValue }
}
