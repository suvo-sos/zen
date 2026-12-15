package com.zen.island

/**
 * The one Receive network this build supports.
 *
 * Zen is built for Solana, and Seeker Connect authorises a Solana
 * account, so Solana is the only network with a real address — and
 * one Solana address receives every coin on Solana.
 */
data class ReceiveNetwork(
    val name: String,
    val coins: List<String>,
) {
    val coinsLabel: String
        get() = if (coins.size > 3) {
            coins.take(3).joinToString(" \u00B7 ") + " +" + (coins.size - 3)
        } else {
            coins.joinToString(" \u00B7 ")
        }
}

internal val ReceiveNetworks: List<ReceiveNetwork> = listOf(
    ReceiveNetwork("Solana", listOf("SOL", "USDC", "USDT", "EURC", "USDG")),
)
