package com.zen.wallet

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The Solana cluster the app is reading from. Devnet is the
 * default (this is a hackathon build, judged on Devnet); Mainnet
 * stays reachable from the home page's compact network toggle.
 */
enum class SolanaNetwork(
    val label: String,
    val rpcUrl: String,
    val mwaChain: String,
) {
    Mainnet(
        label = "Mainnet",
        rpcUrl = "https://api.mainnet-beta.solana.com",
        mwaChain = "solana:mainnet",
    ),
    Devnet(
        label = "Devnet",
        rpcUrl = "https://api.devnet.solana.com",
        mwaChain = "solana:devnet",
    ),
}

/** Remembers the chosen cluster across launches. */
object NetworkPrefs {

    private const val PREFS = "zen_network"
    private const val KEY = "network"

    private val _network = MutableStateFlow(SolanaNetwork.Devnet)
    val network: StateFlow<SolanaNetwork> = _network

    fun load(context: Context) {
        val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, null)
        // No saved choice yet (fresh install): Devnet, the
        // hackathon default. An explicit saved Mainnet — picked on
        // the home page toggle — is respected.
        _network.value = if (saved == SolanaNetwork.Mainnet.name) {
            SolanaNetwork.Mainnet
        } else {
            SolanaNetwork.Devnet
        }
    }

    fun set(context: Context, network: SolanaNetwork) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY, network.name)
            // Synchronous: the chosen chain must survive the app
            // being closed right after the toggle, or the next launch
            // pairs a different chain with the stored authorization
            // and has to drop it.
            .commit()
        _network.value = network
    }
}
