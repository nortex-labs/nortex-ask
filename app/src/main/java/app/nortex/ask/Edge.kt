package app.nortex.ask

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.AppOpsManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import android.widget.TextView
import androidx.core.content.ContextCompat
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/*
 * Жест «Волна»: у края экрана стоит полоска. Потянул её внутрь — открылась карточка и слушает, пока держишь палец.
 * Весь жест в этом файле. Снаружи только App.edge, раздел «Вызов» в настройках и hold/release/giveUp у AskViewModel.
 */

/** Полоска поверх других приложений. Просто лежит и ждёт касания: ничего не опрашивает, батарею не тратит. */
class WaveEdge(private val app: App) {
    private val windows = app.getSystemService(WindowManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val prefs get() = app.prefs
    private var strip: Strip? = null

    val wanted get() = prefs.edge && Settings.canDrawOverlays(app)

    /** Когда волну трогали в последний раз. Живёт здесь, а не в полоске: та ставится заново после каждой разблокировки. */
    private var usedAt = SystemClock.elapsedRealtime()
    private val rest get() = if (prefs.edgeRests) restOf(SystemClock.elapsedRealtime() - usedAt) else Rest.Awake

    /** Волну потянули или поменяли её настройки: она снова яркая, отсчёт сначала. */
    fun wake() {
        usedAt = SystemClock.elapsedRealtime()
        strip?.age()
    }

    /** Привести полоску к настройкам. Звать после каждой их перемены. */
    fun sync() {
        if (!wanted) {
            if (strip != null) {
                remove()
                // Ещё не поднялась: увидит сама, что не нужна. Остановить её раньше уведомления нельзя, Android закроет приложение.
                if (EdgeService.up) app.stopService(Intent(app, EdgeService::class.java))
                jobs.cancel(JOB)
            }
            return
        }
        val s = strip ?: Strip().also { fresh ->
            // Разрешение могли забрать в эту самую секунду.
            if (runCatching { windows.addView(fresh, fresh.place()) }.isFailure) return
            strip = fresh
        }
        s.update()
        s.age()
        // Служба не даёт телефону закрыть приложение: ни ночью, ни когда его смахнули из недавних.
        val start = { runCatching { ContextCompat.startForegroundService(app, Intent(app, EdgeService::class.java)) }.isSuccess }
        if (!EdgeService.up && !start()) main.postDelayed({ if (strip != null) start() }, 1_500)
        // Пока телефон заблокирован, полоски не видно, и служба останавливается. Закроют и приложение — вернёт эта редкая проверка.
        if (jobs.getPendingJob(JOB) == null) runCatching {
            jobs.schedule(JobInfo.Builder(JOB, ComponentName(app, EdgeJob::class.java)).setPeriodic(15 * 60_000L).setPersisted(true).build())
        }
    }

    private val jobs get() = app.getSystemService(JobScheduler::class.java)

    private fun remove() {
        val old = strip ?: return
        strip = null
        old.drop()
        runCatching { windows.removeView(old) }
    }

    /** Полоска заново. После блокировки старая бывает спрятана: на экране блокировки свои правила, и она о конце их не узнаёт. */
    private fun renew() {
        if (strip?.held == true) return
        remove()
        sync()
    }

    private fun window(width: Int, height: Int, flags: Int) = WindowManager.LayoutParams(
        width, height, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or if (prefs.edgeSide == EdgeSide.Right) Gravity.RIGHT else Gravity.LEFT
        title = "Nortex Ask"
    }

    /** Своё сообщение поверх экрана: обычные всплывающие подсказки Android 13 из фона не показывает. */
    private fun tell(text: String) {
        val dp = app.resources.displayMetrics.density
        val note = TextView(app).apply {
            this.text = text
            textSize = 15f
            setTextColor(Color.WHITE)
            runCatching { typeface = resources.getFont(R.font.golos) }
            setPadding((20 * dp).toInt(), (14 * dp).toInt(), (20 * dp).toInt(), (14 * dp).toInt())
            background = GradientDrawable().apply { cornerRadius = 18 * dp; setColor(0xFF1C1E33.toInt()) }
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        val p = window(app.resources.displayMetrics.widthPixels - (32 * dp).toInt(), WindowManager.LayoutParams.WRAP_CONTENT, 0)
        p.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        p.y = (72 * dp).toInt()
        if (runCatching { windows.addView(note, p) }.isFailure) return
        val close = Runnable { runCatching { windows.removeView(note) } }
        note.setOnClickListener { close.run() }
        main.postDelayed(close, 7_000)
    }

    private val unlocked = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = renew()
    }

    /** То, за что берутся пальцем. */
    @SuppressLint("ViewConstructor")
    private inner class Strip : View(app), ComponentCallbacks {
        private val dp = resources.displayMetrics.density
        private var swell: Swell? = null
        private var fullscreen = false
        private var downX = 0f
        private var downY = 0f
        /** Палец уже тянет внутрь, а не просто нажал. До этого волна его не замечает. */
        private var pulled = false
        private var fired = false
        private var over = true
        /** За полоску держатся прямо сейчас. */
        val held get() = !over
        private val hide = Runnable { fullscreen = true; if (over) update() }
        /** Сколько от волны осталось на виду: 1 яркая, 0 ушла за край. Место касания остаётся всегда, за него её и возвращают. */
        private var seen = rest.seen
        private var fade: ValueAnimator? = null
        private val older = Runnable { age() }

        /** Привести вид к тому, сколько волну не трогали, и проснуться к следующей перемене. */
        fun age() {
            main.removeCallbacks(older)
            val now = rest
            if (prefs.edgeRests && now != Rest.Gone) main.postDelayed(older, (if (now == Rest.Awake) DIM_MS else GONE_MS) - (SystemClock.elapsedRealtime() - usedAt) + 50)
            fade?.cancel()
            if (seen == now.seen) return
            // Возвращается сразу, гаснет медленно: перемена на краю глаза не должна отвлекать.
            if (now == Rest.Awake) { seen = 1f; invalidate(); return }
            fade = ValueAnimator.ofFloat(seen, now.seen).apply {
                duration = 1_200
                addUpdateListener { seen = it.animatedValue as Float; invalidate() }
                start()
            }
        }

        init {
            contentDescription = tr("Nortex Ask: спросить голосом", "Nortex Ask: ask by voice")
            isClickable = true
            app.registerComponentCallbacks(this)
            ContextCompat.registerReceiver(app, unlocked, IntentFilter(Intent.ACTION_USER_PRESENT), ContextCompat.RECEIVER_NOT_EXPORTED)
            if (Build.VERSION.SDK_INT >= 30) setOnApplyWindowInsetsListener { _, i -> screenChanged(!i.isVisible(WindowInsets.Type.statusBars())); i }
            else @Suppress("DEPRECATION") setOnSystemUiVisibilityChangeListener { screenChanged(it and SYSTEM_UI_FLAG_FULLSCREEN != 0) }
        }

        /** Окно убрал не я, а телефон: ставлю новое. */
        override fun onDetachedFromWindow() {
            super.onDetachedFromWindow()
            if (strip === this) main.postDelayed({ if (strip === this) renew() }, 300)
        }

        fun drop() {
            main.removeCallbacks(hide)
            main.removeCallbacks(older)
            fade?.cancel()
            app.unregisterComponentCallbacks(this)
            runCatching { app.unregisterReceiver(unlocked) }
            swell?.close()
            app.ask.release()
        }

        private val screen: Rect
            get() = if (Build.VERSION.SDK_INT >= 30) windows.maximumWindowMetrics.bounds
            else android.graphics.Point().also { @Suppress("DEPRECATION") windows.defaultDisplay.getRealSize(it) }.let { Rect(0, 0, it.x, it.y) }

        /** Игра, видео на весь экран или телефон на боку: полоски там не должно быть вовсе. */
        private val away get() = fullscreen || screen.width() > screen.height()

        fun place() = window((TOUCH * dp).toInt(), (LENGTH * dp).toInt(), if (away) WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE else 0).apply {
            y = (screen.height() * prefs.edgePlace.at - LENGTH * dp / 2).toInt()
        }

        fun update() {
            runCatching { windows.updateViewLayout(this, place()) }
            invalidate()
        }

        private fun screenChanged(full: Boolean) {
            main.removeCallbacks(hide)
            if (full == fullscreen) return
            // Окна сменяют друг друга, и верхняя строка пропадает на миг: из-за этого полоска мерцала. Прячемся, только если это надолго.
            if (full) { main.postDelayed(hide, 600); return }
            fullscreen = false
            // Прямо из раскладки окно менять нельзя.
            post { if (over) update() }
        }

        override fun onConfigurationChanged(c: Configuration) { post { if (over) update() } }
        @Deprecated("Deprecated in Java")
        override fun onLowMemory() {}

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            // Просим систему не считать движение отсюда жестом «Назад».
            if (Build.VERSION.SDK_INT >= 29) systemGestureExclusionRects = listOf(Rect(0, 0, width, height))
        }

        override fun onDraw(canvas: Canvas) {
            if (away || swell != null || seen == 0f) return
            // Из тусклой волна не только гаснет, но и уезжает за край.
            val gone = (1 - seen / Rest.Dim.seen).coerceAtLeast(0f) * 2 * REST * dp
            canvas.translate(if (prefs.edgeSide == EdgeSide.Right) gone else -gone, 0f)
            wave(canvas, dp, width.toFloat(), height / 2f, prefs.edgeSide, depth = REST * dp, reach = LENGTH * dp / 2, shift = 0f, night(), prefs.edgeLook.alpha * seen)
        }

        override fun performClick(): Boolean {
            super.performClick()
            open()
            return true
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    over = false
                    pulled = false
                    fired = false
                    downX = e.rawX
                    downY = e.rawY
                    swell?.close()
                    swell = null
                    invalidate()
                }
                MotionEvent.ACTION_MOVE -> {
                    val pull = ((e.rawX - downX) * if (prefs.edgeSide == EdgeSide.Right) -1 else 1).coerceAtLeast(0f)
                    if (!pulled) {
                        // Нажатие, прокрутка вдоль края, ладонь на краю: спрятанная волна остаётся спрятанной.
                        if (!pulls(pull / dp, (e.rawY - downY) / dp)) return true
                        pulled = true
                        wake()
                        swell = Swell(e.rawY).also { it.begin() }
                        invalidate()
                    }
                    // Волна растёт с нуля, а не прыгает к пальцу, и к срабатыванию его догоняет.
                    swell?.follow((pull - START * dp).coerceAtLeast(0f) * FIRE / (FIRE - START), e.rawY)
                    if (over) return true
                    if (!fired && pull > FIRE * dp && pull > abs(e.rawY - downY)) {
                        fired = true
                        performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                        // Карточка уже открыта: это уточнение, разговор не начинаем заново.
                        if (!app.ask.hold()) open()
                    } else if (fired && pull < BACK * dp) {
                        // Вернул палец к краю: передумал.
                        over = true
                        app.ask.giveUp()
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    over = true
                    if (fired) app.ask.release()
                    if (pulled) wake()
                    // Пока палец лежал на полоске, перемены экрана ждали: без волны под пальцем применяем их сразу.
                    swell?.leave { swell = null; update() } ?: update()
                }
            }
            return true
        }

        private fun open() {
            val before = app.ask.session
            app.startActivity(AskActivity.open(app))
            // MIUI открывает окна из фона только с отдельным разрешением и отказывает молча.
            main.postDelayed({
                if (app.ask.session == before) {
                    app.ask.release()
                    tell(tr("Телефон не дал открыть карточку. Зайди в Nortex Ask, «Настройки», «Вызов» и проверь разрешения.", "The phone blocked the card. In Nortex Ask, open “Settings”, “Launch” and check the permissions."))
                }
            }, 2_000)
        }

        /** Волна под пальцем. Живёт, пока палец на экране. */
        private inner class Swell(private val startY: Float) : View(app) {
            private var depth = REST * dp
            private var center = 0f
            private var born = System.nanoTime()
            private var back: ValueAnimator? = null
            private var gone = false
            private val mic = app.getDrawable(R.drawable.ic_mic)!!.mutate()

            fun begin() {
                val h = (SPAN * dp).toInt()
                // Окно, которое не ловит касаний, Android делает полупрозрачным, поэтому такой просьбы здесь нет: жест уже идёт в полоску.
                val p = window((ROOM * dp).toInt(), h, 0)
                p.y = (startY - h / 2).toInt()
                center = h / 2f
                if (runCatching { windows.addView(this, p) }.isFailure) gone = true
            }

            fun follow(pull: Float, y: Float) {
                // Чем дальше тянешь, тем туже: волна не уходит за палец без конца.
                depth = REST * dp + MAX * dp * (1 - exp(-pull / (MAX * dp)))
                // Не height: первое движение приходит раньше, чем окно получит размер.
                center = SPAN * dp / 2 + ((y - startY) * 0.7f).coerceIn(-SPAN * dp / 6, SPAN * dp / 6)
                invalidate()
            }

            fun leave(then: () -> Unit) {
                back = ValueAnimator.ofFloat(depth, REST * dp).apply {
                    duration = 260
                    interpolator = OvershootInterpolator(1.4f)
                    addUpdateListener { depth = (it.animatedValue as Float).coerceAtLeast(0f); invalidate() }
                    addListener(object : android.animation.AnimatorListenerAdapter() {
                        override fun onAnimationEnd(a: android.animation.Animator) { close(); then() }
                    })
                    start()
                }
            }

            fun close() {
                if (gone) return
                gone = true
                back?.removeAllListeners()
                back?.cancel()
                runCatching { windows.removeView(this) }
            }

            override fun onDraw(canvas: Canvas) {
                val time = (System.nanoTime() - born) / 1e9f
                // Говоришь громче — волна выше, как на карточке.
                val voice = if (fired) app.ask.level * 14 * dp else 0f
                val open = ((depth - 34 * dp) / (30 * dp)).coerceIn(0f, 1f)
                wave(canvas, dp, width.toFloat(), center, prefs.edgeSide, depth + voice, 66 * dp + depth * 0.7f, time * 3f, night(), 1f)
                if (open > 0f) {
                    val half = 12 * dp * (0.6f + 0.4f * open)
                    val x = (depth * 0.48f).let { if (prefs.edgeSide == EdgeSide.Right) width - it else it }
                    mic.alpha = (255 * open).toInt()
                    mic.setTint(if (night()) 0xFF151A4A.toInt() else Color.WHITE)
                    mic.setBounds((x - half).toInt(), (center - half).toInt(), (x + half).toInt(), (center + half).toInt())
                    mic.draw(canvas)
                }
                if (!gone) postInvalidateOnAnimation()
            }
        }

        private fun night() = when (prefs.look) {
            Look.System -> app.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
            else -> prefs.look == Look.Dark
        }
    }

    private val path = Path()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    /** Две волны Nortex, вставшие на бок: бирюзовая сзади, синяя спереди. */
    private fun wave(c: Canvas, dp: Float, width: Float, center: Float, side: EdgeSide, depth: Float, reach: Float, shift: Float, night: Boolean, alpha: Float) {
        if (alpha == 0f) return
        fun crest(depth: Float, reach: Float, center: Float, color: Int) {
            path.rewind()
            var t = -1f
            while (t <= 1.001f) {
                val d = depth * (0.5f + 0.5f * cos(t * PI.toFloat())) * (1 + 0.05f * sin(t * 6f + shift))
                val x = if (side == EdgeSide.Right) width - d else d
                if (t == -1f) path.moveTo(x, center + t * reach) else path.lineTo(x, center + t * reach)
                t += 0.04f
            }
            path.close()
            paint.color = color
            paint.alpha = (255 * alpha).toInt()
            c.drawPath(path, paint)
        }
        val lift = (depth * 0.18f).coerceIn(1.5f * dp, 10 * dp)
        crest(depth + lift, reach, center + depth * 0.12f * sin(shift * 0.7f + 1f), if (night) 0xFF3E8F86.toInt() else 0xFF5CC8B8.toInt())
        crest(depth, reach * 0.96f, center, if (night) 0xFFA9B4FF.toInt() else 0xFF3546D6.toInt())
    }

    /** Волна без дела: сперва тускнеет, потом уходит за край. */
    enum class Rest(val seen: Float) { Awake(1f), Dim(0.35f), Gone(0f) }

    companion object {
        private const val JOB = 1
        const val DIM_MS = 60_000L
        const val GONE_MS = 5 * 60_000L

        fun restOf(idle: Long) = if (idle < DIM_MS) Rest.Awake else if (idle < GONE_MS) Rest.Dim else Rest.Gone

        /** Палец тянет от края, а не нажал и не прокручивает вдоль него. В dp: сколько прошёл внутрь экрана и сколько вдоль края. */
        fun pulls(inward: Float, along: Float) = inward > START && inward > abs(along)

        /** Всё в dp: ширина и длина полоски, её вид в покое, сколько тянуть до появления волны, до срабатывания и до отмены. */
        private const val TOUCH = 20f
        private const val LENGTH = 112f
        private const val REST = 5f
        private const val START = 12f
        private const val FIRE = 44f
        private const val BACK = 14f
        /** Самая высокая волна и окно, в котором она рисуется. */
        private const val MAX = 84f
        private const val ROOM = 140f
        private const val SPAN = 420f
    }
}

/**
 * Пока волна включена, приложение нельзя закрыть за ненадобностью. Android требует за это уведомление.
 * С Android 13 его не видно: разрешения на уведомления мы не просим. Раньше оно лежит в самом низу шторки, без звука и значка.
 * Закрыли всё-таки: система сама поднимет службу, а с ней и [App].
 */
class EdgeService : Service() {
    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as App
        // Без уведомления система сочтёт это ошибкой и закроет приложение, поэтому сначала оно, а потом уже «не нужна».
        up = runCatching { show() }.isSuccess
        if (!app.edge.wanted) stopSelf()
        return START_STICKY
    }

    override fun onDestroy() { up = false }

    private fun show() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, tr("Волна у края экрана", "Wave at the screen edge"), NotificationManager.IMPORTANCE_MIN).apply { setShowBadge(false) }
        )
        val note = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_tile)
            .setContentTitle(tr("Волна включена", "Wave is on"))
            .setContentText(tr("Настроить или выключить: «Настройки», «Вызов»", "Adjust or turn off: “Settings”, “Launch”"))
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(NOTE, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(NOTE, note)
    }

    companion object {
        private const val CHANNEL = "edge"
        private const val NOTE = 1
        /** Служба работает и держит приложение. */
        @Volatile var up = false
            private set
    }
}

/** Поднимает приложение, если его закрыли, пока телефон лежал заблокированным. Полоску ставит [App.onCreate]. */
class EdgeJob : JobService() {
    override fun onStartJob(p: JobParameters?): Boolean { (application as App).edge.sync(); return false }
    override fun onStopJob(p: JobParameters?) = false
}

/** Телефон включили или приложение обновили. Полоску ставит [App.onCreate], она уже отработала. */
class EdgeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {}
}

/**
 * Разрешения MIUI и HyperOS, которых нет в обычном Android. Публичного способа их узнать нет,
 * поэтому спрашиваем по номеру. null: это не Xiaomi, или номер больше не работает.
 */
object Miui {
    /** «Открывать новые окна во время работы в фоновом режиме». */
    fun popups(context: Context) = allowed(context, 10021)
    fun autostart(context: Context) = allowed(context, 10008)

    /** Экономия батареи: из-за неё Xiaomi закрывает приложения ночью. */
    fun battery(context: Context): Boolean? =
        if (!xiaomi) null else context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)

    @SuppressLint("BatteryLife")
    fun batteryScreen(context: Context): Intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.fromParts("package", context.packageName, null))

    private val xiaomi = Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true)

    private fun allowed(context: Context, op: Int): Boolean? = if (!xiaomi) null else runCatching {
        val check = AppOpsManager::class.java.getMethod("checkOpNoThrow", Int::class.java, Int::class.java, String::class.java)
        check.invoke(context.getSystemService(AppOpsManager::class.java), op, Process.myUid(), context.packageName) == AppOpsManager.MODE_ALLOWED
    }.getOrNull()

    fun permissions(context: Context): Intent = Intent("miui.intent.action.APP_PERM_EDITOR")
        .setClassName("com.miui.securitycenter", "com.miui.permcenter.permissions.PermissionsEditorActivity").putExtra("extra_pkgname", context.packageName)

    fun autostartList(): Intent = Intent().setClassName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")
}
