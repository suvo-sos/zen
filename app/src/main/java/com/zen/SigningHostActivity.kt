package com.zen

import android.os.Bundle
import androidx.activity.ComponentActivity
import com.zen.wallet.SendController

/**
 * Transparent signing host for sends started from the everywhere
 * overlay while MainActivity is not alive.
 *
 * Signing must run in an activity's lifecycleScope, and
 * `SendController.host` is only set while MainActivity lives —
 * sending from the floating island after Zen's activity was
 * closed used to fail with "Open Zen to sign this transfer."
 * (owner report). This trampoline (same pattern as
 * [CameraPermissionActivity]) registers itself as the host,
 * stays alive under the wallet's own prompt while the sign
 * call runs in its lifecycleScope, and is finished by
 * SendController as soon as signing returns — landing the user
 * back in whatever app the island was floating over.
 *
 * No `noHistory`: the wallet activity covers this one while
 * prompting, and destroying it then would cancel the scope the
 * sign call is awaiting.
 */
class SigningHostActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SendController.deliverSigningHost(this)
    }
}
