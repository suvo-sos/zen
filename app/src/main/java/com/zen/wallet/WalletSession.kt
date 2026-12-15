package com.zen.wallet

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The one real wallet connection, shared by everything that needs
 * it: the main page, the in-app island and the everywhere overlay
 * (which lives in a service and cannot reach the activity's
 * view model).
 *
 * Only what the wallet adapter actually hands us is stored here —
 * the account address it authorised. Nothing is invented.
 */
object WalletSession {

    private val _address = MutableStateFlow<String?>(null)

    /** Base58 Solana address of the connected account, or null. */
    val address: StateFlow<String?> = _address

    fun setAddress(address: String?) {
        _address.value = address
    }
}

/**
 * True while a wallet signing prompt is in flight (the connected
 * wallet's activity — Phantom for the owner — is in front of Zen
 * awaiting approval). Set only around the actual sign call in
 * MainViewModel's submit lambda.
 *
 * ZenIsland reads this to hide itself completely during the
 * prompt: the everywhere overlay window otherwise draws over the
 * wallet activity — pill over its top, Send sheet over its
 * bottom buttons — and swallows its taps, so the wallet was
 * unclickable (owner flaw report). Hiding is visual + window
 * flags only: the Send sheet stays composed so its state and
 * the awaiting submit coroutine survive the prompt.
 */
object WalletPromptStore {

    private val _active = MutableStateFlow(false)

    /** A wallet signing prompt is currently in front of Zen. */
    val active: StateFlow<Boolean> = _active

    fun setActive(active: Boolean) {
        _active.value = active
    }
}
