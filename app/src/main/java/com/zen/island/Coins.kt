package com.zen.island

/**
 * Coins for the chart, the closed island and the pickers, from the
 * HTML's CHART_COIN_IDS order. Prices and candles come from
 * CoinGecko (see MarketData), resolved by each coin's CoinGecko id.
 */
internal data class ChartCoin(
    val id: String,
    val symbol: String,
    val name: String,
    val cg: String,
) {
    /** Legacy pair key (e.g. SOLUSDT) used as the ticker-map key. */
    val pair: String get() = symbol + "USDT"
}

internal val ChartCoins: List<ChartCoin> = listOf(
    ChartCoin("sol-sol", "SOL", "Solana", "solana"),
    ChartCoin("btc-btc", "BTC", "Bitcoin", "bitcoin"),
    ChartCoin("eth-eth", "ETH", "Ethereum", "ethereum"),
    ChartCoin("xrp-xrp", "XRP", "XRP", "ripple"),
    ChartCoin("bnb-bnb", "BNB", "BNB", "binancecoin"),
    ChartCoin("doge-doge", "DOGE", "Dogecoin", "dogecoin"),
    ChartCoin("ada-ada", "ADA", "Cardano", "cardano"),
    ChartCoin("trx-trx", "TRX", "TRON", "tron"),
    ChartCoin("avax-avax", "AVAX", "Avalanche", "avalanche-2"),
    ChartCoin("ton-ton", "TON", "Toncoin", "the-open-network"),
    ChartCoin("sui-sui", "SUI", "Sui", "sui"),
    ChartCoin("near-near", "NEAR", "NEAR Protocol", "near"),
    ChartCoin("apt-apt", "APT", "Aptos", "aptos"),
    ChartCoin("ltc-ltc", "LTC", "Litecoin", "litecoin"),
    ChartCoin("dot-dot", "DOT", "Polkadot", "polkadot"),
    ChartCoin("arb-arb", "ARB", "Arbitrum", "arbitrum"),
    ChartCoin("op-op", "OP", "Optimism", "optimism"),
    ChartCoin("pol-pol", "POL", "Polygon", "polygon-ecosystem-token"),
    ChartCoin("usdc-sol", "USDC", "USD Coin", "usd-coin"),
)

/**
 * A coin the user added from the More-sheet search: a CoinGecko
 * id (price/chart/alerts/closed pill) plus, when CoinGecko's
 * coin detail names a Solana mint for it, the SPL mint +
 * decimals that make it sendable.
 */
internal data class CustomCoin(
    val coin: ChartCoin,
    val mint: String?,
    val decimals: Int,
)

internal fun chartCoinById(id: String): ChartCoin =
    ChartCoins.firstOrNull { it.id == id }
        ?: SendCoins.firstOrNull { it.id == id }
        ?: MorePrefs.customCoins.value.firstOrNull { it.coin.id == id }?.coin
        ?: ChartCoins[0]

/** Built-in chart coins plus the user's added coins (deduped by symbol). */
internal fun effectiveChartCoins(): List<ChartCoin> {
    val known = ChartCoins.map { it.symbol.uppercase() }.toSet()
    return ChartCoins +
        MorePrefs.customCoins.value.map { it.coin }
            .filter { it.symbol.uppercase() !in known }
}

/** Sendable coins: built-ins plus added coins that resolved a mint. */
internal fun effectiveSendCoins(): List<ChartCoin> {
    val known = SendCoins.map { it.symbol.uppercase() }.toSet()
    return SendCoins +
        MorePrefs.customCoins.value
            .filter { it.mint != null && it.coin.symbol.uppercase() !in known }
            .map { it.coin }
}

/**
 * Coins the Send sheet can actually send. USDT lives here, not in
 * [ChartCoins]: its "pair" key would be USDTUSDT (meaningless),
 * so chartCoinById("usdt-sol") used to fall back to SOL and the
 * picker showed a duplicate SOL row. Send prices for USDT use
 * its $1 peg instead of a ticker.
 */
internal val SendCoins: List<ChartCoin> = listOf(
    ChartCoins[0],
    ChartCoins.first { it.id == "usdc-sol" },
    ChartCoin("usdt-sol", "USDT", "Tether", "tether"),
    // EURC (Circle) and USDG (Paxos Global Dollar): verified mints,
    // 6 decimals each. USDG prices come from CoinGecko
    // (global-dollar); EURC has no CoinGecko coin listing, so its
    // price comes from CoinGecko's OnChain token endpoint by mint
    // and its badge from the mint logo (blank cg id — CoinBadge
    // falls back there).
    ChartCoin("eurc-sol", "EURC", "Euro Coin", ""),
    ChartCoin("usdg-sol", "USDG", "Global Dollar", "global-dollar"),
)

/** SPL token decimals for a sendable coin (built-in stables are 6). */
internal fun sendDecimals(symbol: String): Int {
    MorePrefs.customCoins.value
        .firstOrNull { it.coin.symbol.equals(symbol, ignoreCase = true) }
        ?.let { return it.decimals }
    return when (symbol.uppercase()) {
        "USDC", "USDT", "EURC", "USDG" -> 6
        else -> 9
    }
}

/** Solana mainnet mint for a sendable token, or null for SOL/other. */
internal fun sendMint(symbol: String): String? {
    val builtIn = when (symbol.uppercase()) {
        "USDC" -> "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v"
        "USDT" -> "Es9vMFrzaCERmJfrF4H2FYD4KCoNkY11McCe8BenwNYB"
        "EURC" -> "HzwqbKZw8HxMN6bF2yFZNrht3c2iXXzpKcFu7uBEDKtr"
        "USDG" -> "2u1tszSeqZ3qBWF3uNGPFc8TzMk2tdiwknnRMWGWjGWH"
        else -> null
    }
    if (builtIn != null) return builtIn
    return MorePrefs.customCoins.value
        .firstOrNull { it.coin.symbol.equals(symbol, ignoreCase = true) }
        ?.mint
}

/** The send coin a Solana Pay `spl-token` mint names, if known. */
internal fun sendCoinForMint(mint: String): ChartCoin? =
    effectiveSendCoins().firstOrNull { sendMint(it.symbol) == mint }

internal fun chartCoinBySymbol(symbol: String): ChartCoin? =
    ChartCoins.firstOrNull { it.symbol.equals(symbol, ignoreCase = true) }
        ?: MorePrefs.customCoins.value
            .firstOrNull { it.coin.symbol.equals(symbol, ignoreCase = true) }?.coin

/**
 * Resolves a searched coin to a Solana mint + decimals via its
 * CoinGecko coin detail (platforms / detail_platforms), for
 * making an added coin sendable. No Solana platform (or the
 * detail's symbol does not match) -> null (chart/alerts only,
 * not in the send picker).
 */
internal suspend fun resolveMintForSymbol(
    symbol: String,
    cgId: String,
): Pair<String, Int>? = MarketData.coinMintInfo(cgId, symbol)
