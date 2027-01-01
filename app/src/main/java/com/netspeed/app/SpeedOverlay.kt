package com.netspeed.app

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.hardware.input.InputManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView

/**
 * The speed text drawn in the status bar row, e.g. "↓ 20 Mb  ↑ 5 Kb".
 *
 * Android doesn't let normal apps add text to the real status bar, so this is a
 * transparent overlay window lined up exactly with it. The status bar's own
 * icons and touches stay on top. SpeedService keeps it alive in the background.
 * The meter also stays above ordinary immersive fullscreen apps. Platform
 * security-sensitive windows can still hide application overlays.
 */
@SuppressLint("StaticFieldLeak") // only ever holds the application context
object SpeedOverlay {
    private val handler = Handler(Looper.getMainLooper())
    private var app: Context? = null
    private var wm: WindowManager? = null
    @Volatile private var view: TextView? = null
    private var params: WindowManager.LayoutParams? = null
    private var meter: SpeedMeter? = null
    private var screenOn = true

    /** Latest reading, for the settings screen. */
    var lastDown: String = "0 Kb"
        private set
    var lastUp: String = "0 Kb"
        private set
    var listener: ((down: String, up: String) -> Unit)? = null
    /** Called after every reading, for the graph on Home. */
    var onReading: (() -> Unit)? = null
    internal val history = SpeedHistory()

    private val refresh = AdaptiveRefresh()
    private var reportedPacing = false
    private val display = RateDisplay()
    private val renderReading: (String, String) -> Unit = ::show
    private var reportedDisplay = false
    private var reportedTick = false
    private var lastReading = SpeedMeter.Reading(0.0, 0.0)
    private var byteUnits = false
    private var cadence: MeterCadence? = null
    private var measurementTicks = 0L
    private var powerManager: PowerManager? = null
    private val screenOff = ScreenOffSession()

    val isRunning get() = view != null

    private val tick = object : Runnable {
        override fun run() {
            // Fullscreen remains visible; only screen-off suspends sampling.
            if (!screenOn) return
            val ctx = app ?: return
            val m = meter ?: return
            measurementTicks++
            val r = m.sample()
            if (r == null) {
                // Only a starting point so far: keep the last text and measure again soon.
                refresh.reset()
                placeIfScreenChanged()
                handler.postDelayed(this, FIRST_READING_MS)
                return
            }
            lastReading = r
            val config = readCadence(ctx)
            if (config.needsReschedule(cadence)) {
                cadence = config
                refresh.reset()
            }
            val saver = config.automatic && powerManager?.isPowerSaveMode == true
            val now = SystemClock.elapsedRealtime()
            val fused = refresh.planTick(config.intervalMs,r.downBps,r.upBps,byteUnits,saver,config.automatic,now)
            if (fused) {
                display.updatePlanned(r.downBps,r.upBps,byteUnits,refresh.plannedDisplay,renderReading)
                if (!reportedTick) {
                    reportedTick=true
                    AppLog.add("METER","TICK_ENGINE rust")
                }
            } else showLastReading()
            if (!reportedDisplay && display.usedRust) {
                reportedDisplay = true
                AppLog.add("METER", "DISPLAY_ENGINE rust")
            }
            if (r.available) {
                history.add(r.downBps, r.upBps)
                onReading?.invoke()
            }
            placeIfScreenChanged()
            if (screenOn) {
                val delay = if (fused) refresh.plannedDelay else refresh.nextDelayMs(
                    chosenMs = config.intervalMs,
                    // Unknown counters have a separate retry streak, not inferred inactivity.
                    bitsPerSecond = if (r.available) r.downBps + r.upBps else Double.NaN,
                    batterySaver = saver,
                    automatic = config.automatic,
                    nowMs = now,
                )
                if (config.automatic && !reportedPacing) {
                    reportedPacing = true
                    AppLog.add("METER", "PACING_ENGINE " + if (refresh.usedRust) "rust" else "fallback")
                }
                handler.postDelayed(this, delay)
            }
        }
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                // Pause while the screen is off to save battery.
                Intent.ACTION_SCREEN_OFF -> {
                    screenOn = false
                    handler.removeCallbacks(tick)
                    AppLog.add("METER", "SCREEN_OFF samples=$measurementTicks")
                    screenOff.begin(SystemClock.elapsedRealtime(),meter?.counter())
                }
                Intent.ACTION_SCREEN_ON -> {
                    screenOn = true
                    AppLog.add("METER", "SCREEN_ON samples=$measurementTicks")
                    learnScreenOff(c)
                    refresh.reset()
                    meter?.reset()
                    handler.removeCallbacks(tick)
                    handler.post(tick)
                }
            }
        }
    }

    /** Compares the finished screen-off stretch with the usual ones, then learns from it. */
    private fun learnScreenOff(ctx: Context) {
        if (!screenOff.pending) return
        val completed = screenOff.finish(SystemClock.elapsedRealtime(),meter?.counter()) ?: return
        val duration = completed.durationMs
        val used = completed.bytes
        val model = Prefs.screenOffModel(ctx)
        val observation = model.observe(duration,used)
        Prefs.saveScreenOff(ctx, observation.updated, ScreenOffPeriod(duration, used, observation.unusual))
        AppLog.add("INSIGHT", if (observation.unusual) "SCREEN_OFF_USE_UNUSUAL" else "SCREEN_OFF_USE_NORMAL")
        AppLog.add("INSIGHT", "SCREEN_OFF_MODEL " + if (observation.usedRust) "rust" else "fallback")
    }

    /** Shows the meter. Returns false if "display over other apps" isn't allowed yet. */
    fun start(context: Context): Boolean {
        val ctx = context.applicationContext
        if (!Settings.canDrawOverlays(ctx)) return false
        if (view != null) {
            // Re-evaluate bounds after a display/configuration change.
            placeIfScreenChanged()
            return true
        }

        val maximum = if (Build.VERSION.SDK_INT >= 31) runCatching {
            ctx.getSystemService(InputManager::class.java)?.maximumObscuringOpacityForTouch
        }.getOrNull() else null
        val opacity = MeterVisibility.windowAlpha(Build.VERSION.SDK_INT, maximum) ?: run {
            AppLog.add("METER", "OVERLAY_NOT_STARTED touch-opacity unavailable")
            return false
        }
        app = ctx
        meter = SpeedMeter(ctx)
        measurementTicks = 0L
        reportedPacing = false
        reportedDisplay = false
        reportedTick = false
        display.reset()
        cadence = readCadence(ctx)
        byteUnits = Prefs.byteUnits(ctx)
        lastReading = SpeedMeter.Reading(0.0, 0.0)
        showLastReading()
        // Initialize the state before adding the view, since insets callbacks
        // can fire as soon as WindowManager attaches it.
        powerManager = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
        screenOn = powerManager?.isInteractive != false
        refresh.reset()
        val windowManager = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        wm = windowManager

        val tv = TextView(ctx).apply {
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
            includeFontPadding = false
            maxLines = 1
            text = composed()
        }
        view = tv

        val p = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            statusBarHeight(ctx),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            // Anchored by its RIGHT edge, so as the number grows it grows to the
            // left and never runs into the clock on its right.
            gravity = Gravity.TOP or Gravity.RIGHT
            alpha = opacity
            y = 0
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        params = p
        applyStyle()

        tv.setOnApplyWindowInsetsListener { _, insets ->
            // Coalesce geometry updates outside the window layout callback.
            handler.removeCallbacks(place)
            handler.post(place)
            insets
        }
        try {
            windowManager.addView(tv, p)
            AppLog.add("METER", "OVERLAY_TOUCH_OPACITY alpha=$opacity limit=${maximum ?: 1f}")
        } catch (_: Exception) {
            stop()
            return false
        }

        val f = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        if (runCatching { ctx.registerReceiver(screenReceiver, f) }.isFailure) {
            stop()
            return false
        }

        handler.removeCallbacks(tick)
        if (screenOn) handler.post(tick)
        return true
    }

    fun stop() {
        handler.removeCallbacks(tick)
        handler.removeCallbacks(place)
        val ctx = app
        if (ctx != null) runCatching { ctx.unregisterReceiver(screenReceiver) }
        view?.let { v -> runCatching { wm?.removeView(v) } }
        view = null
        params = null
        meter = null
        cadence = null
        powerManager = null
        screenOff.reset()
        wm = null
        app = null
        screenOn = true
    }

    /** Appearance/units and recovery do not perturb the next traffic measurement. */
    fun applySettings() {
        if (view == null) return
        applyStyle()
        updateWindow()
        byteUnits = Prefs.byteUnits(app ?: return)
        showLastReading()
    }

    /** Dragging a position moves only the window, not text style or traffic cadence. */
    fun applyPositionSettings() {
        if (view == null) return
        applyPosition()
        updateWindow()
    }

    private fun readCadence(ctx: Context) =
        MeterCadence(Prefs.intervalSec(ctx) * 1000L, Prefs.automaticRefresh(ctx))

    /** A settled cadence change schedules the next reading without a burst or a short sample. */
    fun applyRefreshSettings() {
        val ctx = app ?: return
        val next = readCadence(ctx)
        if (!next.needsReschedule(cadence)) return
        cadence = next
        refresh.reset()
        handler.removeCallbacks(tick)
        if (screenOn) handler.postDelayed(tick, next.intervalMs)
    }

    private fun showLastReading() =
        display.update(lastReading.downBps, lastReading.upBps, byteUnits, renderReading)

    private val place = Runnable { placeIfScreenChanged() }
    private const val FIRST_READING_MS = 1_000L

    private fun applyStyle() {
        val ctx = app ?: return
        val v = view ?: return
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, Prefs.textSize(ctx).toFloat())
        val white = Prefs.whiteText(ctx)
        v.setTextColor(if (white) 0xFFFFFFFF.toInt() else 0xFF000000.toInt())
        // Faint outline so it stays readable on any background.
        v.setShadowLayer(2f, 0f, 0f, if (white) 0x99000000.toInt() else 0x99FFFFFF.toInt())
        applyPosition()
    }

    private fun applyPosition(): Boolean {
        val ctx = app ?: return false
        val p = params ?: return false
        val v = view ?: return false
        val bounds = if (Build.VERSION.SDK_INT >= 30) runCatching { wm?.currentWindowMetrics?.bounds }.getOrNull() else null
        val w = bounds?.width() ?: ctx.resources.displayMetrics.widthPixels
        val h = bounds?.height() ?: ctx.resources.displayMetrics.heightPixels
        if (w <= 0 || h <= 0) return false
        val cutout = if (Build.VERSION.SDK_INT >= 28) v.rootWindowInsets?.displayCutout else null
        val left = if (Build.VERSION.SDK_INT >= 28) cutout?.safeInsetLeft ?: 0 else 0
        val right = if (Build.VERSION.SDK_INT >= 28) cutout?.safeInsetRight ?: 0 else 0
        val maxWidth = (w - left - right).coerceAtLeast(1)
        if (v.maxWidth != maxWidth) v.maxWidth = maxWidth
        val rowHeight = statusBarHeight(ctx).coerceIn(1, h)
        val textWidth = kotlin.math.ceil(v.paint.measureText(v.text.toString()).toDouble())
            .toInt().coerceIn(1, maxWidth)
        val topCutout = if (Build.VERSION.SDK_INT >= 28) cutout?.boundingRects?.firstOrNull { it.top == 0 && it.bottom > 0 } else null
        val placement = MeterVisibility.placement(w, h, textWidth, rowHeight,
            Prefs.position(ctx), (Prefs.verticalDp(ctx) * ctx.resources.displayMetrics.density).toInt(),
            left, right, topCutout?.left ?: 0, topCutout?.right ?: 0, topCutout?.bottom ?: 0)
        val changed = p.x != placement.xFromRight || p.y != placement.y || p.height != rowHeight
        p.x = placement.xFromRight
        p.y = placement.y
        p.height = rowHeight
        return changed
    }

    /** Re-evaluate actual display and measured text geometry, without extra
     * traffic sampling or window relayout when position is unchanged. */
    private fun placeIfScreenChanged() {
        if (applyPosition()) updateWindow()
    }

    private fun updateWindow() {
        val v = view ?: return
        val p = params ?: return
        runCatching { wm?.updateViewLayout(v, p) }
    }

    private fun composed() = "↓ $lastDown  ↑ $lastUp"

    private fun show(down: String, up: String) {
        // No text/layout invalidation when rounded traffic values are unchanged.
        // Sampling still runs at the user-selected rate while screen is on.
        if (lastDown == down && lastUp == up) return
        lastDown = down
        lastUp = up
        view?.text = composed()
        listener?.invoke(down, up)
    }

    private fun statusBarHeight(ctx: Context): Int {
        val id = ctx.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) ctx.resources.getDimensionPixelSize(id)
        else (24 * ctx.resources.displayMetrics.density).toInt()
    }
}
