package com.zen

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import com.zen.island.IslandCheckStore
import com.zen.island.parseCheckText
import com.zen.overlay.OverlayController

/**
 * "Zen Check" in the text-selection toolbar: the user selects a
 * wallet address (or a token mint, or a tx signature) in any other
 * app — WhatsApp, Twitter, … — taps Zen Check next to Copy /
 * Select all, and the island opens on that thing's check instead
 * of the app losing the selection to a new screen.
 *
 * Transparent trampoline, like [CameraPermissionActivity]: parse
 * the selection, hand it to [IslandCheckStore], make sure the
 * island instance that should show it exists (the everywhere
 * overlay when it is on, the app otherwise), and finish with the
 * selection handed back unchanged.
 */
class ZenCheckActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val text = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
            // Share sheet path: ACTION_SEND carries the text in EXTRA_TEXT.
            ?: if (intent.action == Intent.ACTION_SEND) {
                intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
                    ?: intent.getStringExtra(Intent.EXTRA_TEXT)
            } else {
                null
            }
        val parsed = text?.let { parseCheckText(it) }

        if (parsed != null && text != null) {
            IslandCheckStore.submit(parsed, text)

            val overlayOn = OverlayController.isEnabled(this) ||
                OverlayController.running.value
            if (overlayOn && Settings.canDrawOverlays(this)) {
                // The already-running overlay island collects the
                // request live; a cold service composes it on start
                // and the StateFlow still holds the request.
                if (!OverlayController.running.value) {
                    OverlayController.start(this)
                }
            } else {
                // No everywhere island permitted: bring Zen forward
                // so its in-app island can open the check there.
                startActivity(
                    Intent(this, MainActivity::class.java)
                        .addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK or
                                Intent.FLAG_ACTIVITY_SINGLE_TOP,
                        ),
                )
            }

            // Hand the selection back untouched: Zen Check only
            // looks, it never rewrites what the user picked.
            setResult(
                RESULT_OK,
                Intent().putExtra(Intent.EXTRA_PROCESS_TEXT, text),
            )
        } else {
            setResult(RESULT_CANCELED)
        }
        finish()
    }
}
