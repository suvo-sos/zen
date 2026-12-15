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
