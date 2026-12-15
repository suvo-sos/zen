package com.zen.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.zen.MainActivity
import com.zen.R
import com.zen.island.AlertStore
import com.zen.island.IslandPrefs
import com.zen.island.MorePrefs
import com.zen.island.ZenIsland
import com.zen.ui.theme.ZenTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Draws the island above every app through a
 * TYPE_APPLICATION_OVERLAY window.
 *
 * Layering note: overlay windows sit below the system status bar, so
 * the island docks just under it instead of replacing it. The window
 * is kept tight around the island (it grows only while the island is
 * expanded), so it never swallows touches meant for the app below.
 */
class OverlayIslandService : Service(),
    LifecycleOwner,
    SavedStateRegistryOwner,
    ViewModelStoreOwner {

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateRegistryController = SavedStateRegistryController.create(this)
    private val store = ViewModelStore()
    private val handler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private lateinit var windowManager: WindowManager
    private var root: ComposeView? = null
    private var params: WindowManager.LayoutParams? = null
    private var targetWidthDp = COMPACT_W_DP
    private var targetHeightDp = COMPACT_H_DP

    // Incremented on every ACTION_OUTSIDE the window watches (see
    // FLAG_WATCH_OUTSIDE_TOUCH in showIsland): the window is tight
    // around the island and not touch-modal, so taps anywhere else
    // on screen would otherwise never reach the island at all.
    private var outsideTapSignal by mutableIntStateOf(0)

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry
        get() = savedStateRegistryController.savedStateRegistry
    override val viewModelStore: ViewModelStore get() = store

    override fun onCreate() {
        super.onCreate()
        savedStateRegistryController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)

        IslandPrefs.load(this)
        MorePrefs.load(this)
        AlertStore.load(this)

        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        createChannel()
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification(),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            } else {
                0
            },
        )

        showIsland()
        // Geometry changes from the front page apply live: the
        // window docks at the chosen distance and side offset.
        serviceScope.launch {
            IslandPrefs.topOffsetDp.collect { resizeWindow() }
        }
        serviceScope.launch {
            IslandPrefs.xOffsetDp.collect { resizeWindow() }
        }
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        OverlayController.onServiceStarted()
    }

    private fun showIsland() {
        val density = resources.displayMetrics.density
        // Default dock overlaps the status bar (owner request).
        val topOffsetDp = maxOf(0f, IslandPrefs.topOffsetDp.value ?: 0f)

        val p = WindowManager.LayoutParams(
            widthPx(targetWidthDp, density),
            heightPx(targetHeightDp + topOffsetDp, density),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = clampedSideOffsetPx()
            y = 0
        }

        val view = ComposeView(this).apply {
            // FLAG_WATCH_OUTSIDE_TOUCH delivers ACTION_OUTSIDE here for
            // taps outside this (tight, not-touch-modal) window, while
            // the app underneath still receives the real touch. Forward
            // it so the island can retract like an in-app outside tap.
            // (ComposeView is final, so no dispatchTouchEvent override.)
            setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) {
                    outsideTapSignal++
                }
                false
            }
            setViewTreeLifecycleOwner(this@OverlayIslandService)
            setViewTreeSavedStateRegistryOwner(this@OverlayIslandService)
            setViewTreeViewModelStoreOwner(this@OverlayIslandService)
            setViewCompositionStrategy(
                ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed,
            )
            setContent {
                ZenTheme {
                    IslandContent()
                }
            }
        }

        root = view
        params = p
        try {
            windowManager.addView(view, p)
        } catch (e: Exception) {
            stopSelf()
        }
    }

    @Composable
    private fun IslandContent() {
        val metrics = resources.displayMetrics
        // Live pref, not the one-time capture from showIsland():
        // the topOffset param is also the sentinel that disables
        // the composition side offset in the overlay.
        val topOffsetDp by IslandPrefs.topOffsetDp.collectAsStateWithLifecycle()
        ZenIsland(
            modifier = Modifier.fillMaxSize(),
            topOffset = (topOffsetDp ?: 0f).dp,
            screenHeightDp = metrics.heightPixels / metrics.density,
            onTargetSizeChange = ::onTargetSize,
            // Shrink the window on the exact settle frame: the old
            // fixed 1.2s timer relayout landed long after the pill
            // stopped moving and read as a shake once per close.
            // (The timer remains as a safety net in onTargetSize.)
            onClosedSettled = {
                handler.removeCallbacks(shrinkRunnable)
                resizeWindow()
            },
            onFocusNeeded = ::setFocusable,
            outsideTapSignal = outsideTapSignal,
        )
    }

    /**
     * The island reports the size it is animating towards. Grow at
     * once so a sheet is never clipped; shrink only after the close
     * animation settles so the pill stays inside the window while
     * it retracts.
     */
    private fun onTargetSize(widthDp: Float, heightDp: Float) {
        val grew = widthDp > targetWidthDp + 0.5f || heightDp > targetHeightDp + 0.5f
        targetWidthDp = widthDp
        targetHeightDp = heightDp
        // Focus stays with whichever field the island reports as
        // showing keyboard input (scan paste field / sheet amount).
        handler.removeCallbacks(shrinkRunnable)
        if (grew) {
            resizeWindow()
        } else {
            handler.postDelayed(shrinkRunnable, CLOSE_SETTLE_MS)
        }
    }

    private fun screenHeightPx(): Int {
        val metrics = resources.displayMetrics
        return metrics.heightPixels
    }

    private var focusable = false

    private fun setFocusable(on: Boolean) {
        if (focusable == on) return
        focusable = on
        val view = root ?: return
        val p = params ?: return
        p.flags = if (on) {
            p.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        } else {
            p.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        }
        if (on) {
            // Let the sheet take the soft keyboard over other apps.
            // ADJUST_NOTHING: the sheet lifts itself with imePadding;
            // resizing the overlay window as well double-compensated
            // and made sheets jump when the keyboard opened.
            p.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
        }
        try {
            windowManager.updateViewLayout(view, p)
        } catch (e: Exception) {
            // Window gone; nothing to update.
        }
    }

    private val shrinkRunnable = Runnable { resizeWindow() }

    private fun resizeWindow() {
        val view = root ?: return
        val p = params ?: return
        val density = resources.displayMetrics.density
        val topOffsetDp = maxOf(0f, IslandPrefs.topOffsetDp.value ?: 0f)

        p.width = widthPx(targetWidthDp, density)
        p.height = heightPx(targetHeightDp + topOffsetDp, density)
        // Side offset only, clamped so the window (and the pill in
        // it) can never slide partly off-screen. No expanded shift
        // here or in composition: the island stays perfectly
        // centred (owner request — the old −28dp battery shift,
        // applied in both places, double-shifted the pill in
        // overlay and snapped back on close: the left shake).
        p.x = clampedSideOffsetPx()
        try {
            windowManager.updateViewLayout(view, p)
        } catch (e: Exception) {
            // Window gone; nothing to resize.
        }
    }

    /**
     * The user's side offset in px, clamped so the whole window
     * stays on screen at the current target width: at extreme
     * offsets the pill used to slide partly off the edge and get
     * cut when opening.
     */
    private fun clampedSideOffsetPx(): Int {
        val density = resources.displayMetrics.density
        val screenWDp = resources.displayMetrics.widthPixels / density
        // Clamp against the EXPANDED window width, never the current
        // target: with the compact width the clamp loosens at the
        // post-close window shrink, so on narrower screens the
        // user's offset suddenly applies in full and the whole
        // closed island jumps sideways ~1.2s after closing (owner
        // report: closed pill shakes left-right after every close).
        val windowWDp = expandedWidthDp(screenWDp) + WINDOW_EXTRA_W_DP
        val maxShiftDp = ((screenWDp - windowWDp) / 2f - 4f).coerceAtLeast(0f)
        val shiftDp = IslandPrefs.xOffsetDp.value.coerceIn(-maxShiftDp, maxShiftDp)
        return (shiftDp * density).roundToInt()
    }

    /** Mirrors ZenIsland's expanded-width derivation (same prefs). */
    private fun expandedWidthDp(screenWDp: Float): Float {
        val autoDp = minOf(432f, screenWDp - 32f)
        val pref = IslandPrefs.widthDp.value
        return (pref ?: autoDp).coerceIn(
            IslandPrefs.WIDTH_MIN,
            maxOf(IslandPrefs.WIDTH_MIN, autoDp),
        )
    }

    // The window is wider than the island target by WINDOW_EXTRA_W_DP
    // (32dp a side): absorbs the island shadow and any residual
    // spring overshoot so nothing clips at the window edge.
    private fun widthPx(dp: Float, density: Float) = ((dp + WINDOW_EXTRA_W_DP) * density).toInt()

    private fun heightPx(dp: Float, density: Float) = ((dp + 8f) * density).toInt()

    private fun statusBarHeightDp(): Float {
        val resId = resources.getIdentifier("status_bar_height", "dimen", "android")
        val px = if (resId > 0) {
            resources.getDimensionPixelSize(resId)
        } else {
            (24f * resources.displayMetrics.density).toInt()
        }
        return px / resources.displayMetrics.density
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Zen island",
                NotificationManager.IMPORTANCE_MIN,
            ).apply {
                description = "Keeps the Zen island on top of other apps."
                setShowBadge(false)
            }
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_zen_mark)
            .setContentTitle("Zen island is on")
            .setContentText("Showing over every app")
            .setContentIntent(open)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .build()
    }

    override fun onDestroy() {
        serviceScope.cancel()
        handler.removeCallbacksAndMessages(null)
        root?.let {
            try {
                windowManager.removeView(it)
            } catch (e: Exception) {
                // Already detached.
            }
        }
        root = null
        params = null

        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        store.clear()
        OverlayController.onServiceStopped()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private companion object {
        const val CHANNEL_ID = "zen_island"
        const val NOTIFICATION_ID = 4242
        const val COMPACT_W_DP = 190f
        const val COMPACT_H_DP = 32f
        const val WINDOW_EXTRA_W_DP = 64f
        // Must outlast the close spring's tail: shrinking the window
        // while the pill is still wider than the window clips it and
        // makes it jump sideways (visible left flicker on close).
        const val CLOSE_SETTLE_MS = 1200L
    }
}
