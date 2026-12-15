package com.zen

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewModelScope
import com.funkatronics.encoders.Base58
import com.solanamobile.seekerconnect.DappIdentity
import com.solanamobile.seekerconnect.SeekerConnect
import com.solanamobile.seekerconnect.SeekerConnectConfig
import com.solanamobile.seekerconnect.SeekerConnectException
import com.solanamobile.seekerconnect.android.MwaSeekerLink
import com.solanamobile.seekerconnect.compose.SeekerConnectDialogState
import com.zen.wallet.NetworkPrefs
import com.zen.wallet.PersistentAuthorizationCache
import com.zen.wallet.SendController
import com.zen.wallet.SolanaNetwork
import com.zen.wallet.WalletPromptStore
import com.zen.wallet.WalletSession
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class WalletUiState(
    val address: String? = null,
    val isLoading: Boolean = false,
    val message: String? = null,
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    val dialogs = SeekerConnectDialogState()

    // The app presents itself to the wallet as "Zen" at its own
    // https domain. Per the Seeker Connect quickstart the identity
    // URI must be an https URL (the wallet ends the session for a
    // custom scheme), and per the MWA spec the wallet verifies a
    // native dapp by checking the Digital Asset Links file on that
    // domain against the app's signing certificate, declining
    // authorization when it cannot verify. Connecting interactively
    // worked even with the SDK sample's fake yourdapp.com identity,
    // but every send's silent re-authorization was declined.
    // assetlinks.json is served by assetlinks-worker/ in this repo
    // (deployed to this domain) and lists this app's signing
    // certificate fingerprint.
    private val identity = DappIdentity("Zen", "https://zen.suvo-uio.workers.dev", null)
    private val link = MwaSeekerLink(application)
    private val cache = PersistentAuthorizationCache(application)

    /**
     * The wallet client for the currently selected chain.
     *
     * A wallet authorization is only valid on the chain it was granted
     * on: connecting on Mainnet and then sending a Devnet transaction
     * makes the wallet decline the request ("wallet declined
     * authorization") because the cached token does not cover that
     * chain. The client is therefore rebuilt whenever the Devnet /
     * Mainnet toggle flips, the old chain's authorization is forgotten,
     * and the wallet has to be reconnected on the new chain.
     */
    // Declared before the init block on purpose: the init launches
    // run inline on the main dispatcher, so anything they read must
    // already be initialized. (When this sat below the init block,
    // the relaunch validation compared the saved chain against a
    // null currentChain and wiped the token on every app open.)
    private var currentChain: String = NetworkPrefs.network.value.mwaChain

    private var seekerConnect: SeekerConnect<ComponentActivity> =
        createClient(NetworkPrefs.network.value)

    private var authJob: Job? = null

    private val _uiState = MutableStateFlow(WalletUiState())
    val uiState: StateFlow<WalletUiState> = _uiState.asStateFlow()

    init {
        // The wallet client stays private to the view model; the send
        // flow only gets the signing call. The lambda reads the current
        // client, so a chain switch is picked up automatically.
        SendController.submit = { host, payloads ->
            // Per the Seeker Connect quickstart, calls that open the
            // wallet run in the hosting activity's lifecycleScope, so
            // the activity lifecycle (not the sheet's composition)
            // governs the session. Awaiting from the sheet does not
            // cancel the wallet call if the sheet goes away.
            host.lifecycleScope.async {
                // The wallet's own signing activity is about to be
                // in front of Zen (Phantom for the owner): flag it
                // so ZenIsland and the overlay window hide fully
                // and pass every tap to the wallet until it returns.
                WalletPromptStore.setActive(true)
                try {
                    // Seeker Wallet reports
                    // supportsSignAndSendTransactions=false (official
                    // seeker-connect issue #44): it only signs.
                    // Use sign-and-send only when the wallet says it
                    // supports it, splicing its signature back into
                    // the payload; otherwise signTransactions, and the
                    // caller submits the signed transaction itself.
                    // Either way this lambda returns signed payloads.
                    val supportsSignAndSend = seekerConnect.authorization.value
                        ?.capabilities?.supportsSignAndSendTransactions == true
                    if (supportsSignAndSend) {
                        val signatures = seekerConnect.signAndSendTransactions(host, payloads)
                        signatures.mapIndexed { index, signature ->
                            val signed = payloads[index].copyOf()
                            // Our transactions carry one signature slot
                            // right after the 1-byte signature count.
                            signature.copyInto(signed, destinationOffset = 1 + index * 64)
                            signed
                        }
                    } else {
                        seekerConnect.signTransactions(host, payloads)
                    }
                } catch (e: SeekerConnectException) {
                    if (e.code == SeekerConnectException.Code.AUTHORIZATION_DECLINED) {
                        // The stored token is dead (the wallet refused
                        // the silent re-authorization): forget it so
                        // the next Connect is a fresh consent prompt,
                        // and surface the decline. No automatic retry —
                        // the docs warn against re-issuing wallet calls
                        // after a failed session.
                        seekerConnect.disconnect()
                    }
                    throw e
                } finally {
                    WalletPromptStore.setActive(false)
                }
            }.await()
        }

        observeAuthorization()
        viewModelScope.launch {
            // One-time cleanup for the identity change above:
            // authorizations granted to a previous identity are
            // worthless under the verified https identity, so forget
            // any stored token once instead of restoring a dead one.
            val prefs = getApplication<Application>()
                .getSharedPreferences("zen_prefs", android.content.Context.MODE_PRIVATE)
            if (!prefs.getBoolean(IDENTITY_V2_SEEN, false)) {
                prefs.edit().putBoolean(IDENTITY_V2_SEEN, true).commit()
                seekerConnect.disconnect()
            } else {
                // Restore first, exactly as the SDK intends: a stored
                // authorization survives the app being closed and puts
                // the user straight back into the connected state.
                // Only if the restored authorization belongs to a
                // different chain than the selected one is it dropped
                // (it could never sign on this chain). A record that
                // exists but cannot be read is cleared with a visible
                // message instead of silently looking disconnected.
                val restored = seekerConnect.restore()
                when {
                    restored != null && restored.chain != currentChain -> {
                        seekerConnect.disconnect()
                        _uiState.update {
                            it.copy(message = "Saved connection was for another network and was cleared. Please reconnect.")
                        }
                    }
                    restored == null && cache.hasRawStoredAuthorization() -> {
                        cache.clear()
                        _uiState.update {
                            it.copy(message = "Saved wallet connection could not be read. Please reconnect.")
                        }
                    }
                }
            }
        }

        // Follow the Devnet / Mainnet toggle: rebuild the client for
        // the new chain so no send ever mixes one chain's blockhash
        // with another chain's authorization.
        viewModelScope.launch {
            NetworkPrefs.network.collect { network ->
                if (network.mwaChain != currentChain) {
                    switchChain(network)
                }
            }
        }
    }

    private fun createClient(network: SolanaNetwork): SeekerConnect<ComponentActivity> =
        SeekerConnect(
            SeekerConnectConfig(
                identity = identity,
                chain = network.mwaChain,
            ),
            link,
            cache,
            dialogs,
        )

    private suspend fun switchChain(network: SolanaNetwork) {
        val wasConnected = _uiState.value.address != null
        currentChain = network.mwaChain
        authJob?.cancel()
        // Forget the old chain's authorization: its token is worthless
        // on this chain and would only get the next attempt declined.
        seekerConnect.disconnect()
        seekerConnect = createClient(network)
        WalletSession.setAddress(null)
        _uiState.update {
            it.copy(
                address = null,
                // Toggling before ever connecting just picks the
                // chain; there is nothing to reconnect yet.
                message = if (wasConnected) {
                    "Switched to ${network.label}. Reconnect your wallet to continue."
                } else {
                    null
                },
            )
        }
        observeAuthorization()
        seekerConnect.restore()
    }

    private fun observeAuthorization() {
        authJob?.cancel()
        authJob = viewModelScope.launch {
            seekerConnect.authorization.collect { authorization ->
                val address = authorization?.accounts?.first()?.address
                WalletSession.setAddress(address)
                _uiState.update { it.copy(address = address) }
            }
        }
    }

    fun connect(host: ComponentActivity) = host.lifecycleScope.launch {
        perform { seekerConnect.connect(host); null }
    }

    fun signMessage(host: ComponentActivity, message: String) = host.lifecycleScope.launch {
        perform {
            val address = checkNotNull(_uiState.value.address)
            val signature = seekerConnect.signMessages(host, listOf(address), listOf(message.encodeToByteArray())).single()
            "Signature: ${Base58.encodeToString(signature)}"
        }
    }

    fun disconnect() = viewModelScope.launch {
        perform { seekerConnect.disconnect(); null }
    }

    private suspend fun perform(action: suspend () -> String?) {
        _uiState.update { it.copy(isLoading = true, message = null) }
        try {
            val message = action()
            _uiState.update { it.copy(message = message) }
        } catch (e: SeekerConnectException) {
            _uiState.update { it.copy(message = "Failed: ${e.code}") }
        } finally {
            _uiState.update { it.copy(isLoading = false) }
        }
    }

    private companion object {
        const val IDENTITY_V2_SEEN = "identity_zen_https_seen"
    }
}
