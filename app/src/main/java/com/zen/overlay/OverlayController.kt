package com.zen.overlay

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Small gatekeeper for the everywhere-island: remembers whether the
 * user turned it on, exposes whether the service is alive (so the
 * in-app island can hide itself), and owns the start/stop calls.
 */
object OverlayController {

    private const val PREFS = "zen_overlay"
    private const val KEY_ENABLED = "enabled"

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running

    fun canDrawOverlays(context: Context): Boolean = Settings.canDrawOverlays(context)

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false)

    private fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ENABLED, enabled)
            .apply()
    }

    fun start(context: Context) {
        setEnabled(context, true)
        ContextCompat.startForegroundService(
            context,
            Intent(context, OverlayIslandService::class.java),
        )
    }

    fun stop(context: Context) {
        setEnabled(context, false)
        context.stopService(Intent(context, OverlayIslandService::class.java))
    }

    /** Called by the service, not by UI. */
    fun onServiceStarted() {
        _running.value = true
    }

    /** Called by the service, not by UI. */
    fun onServiceStopped() {
        _running.value = false
    }
}
