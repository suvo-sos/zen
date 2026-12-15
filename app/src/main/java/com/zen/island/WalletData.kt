package com.zen.island

import com.zen.wallet.SolPrice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Scanned-wallet data from the CoinGecko Wallet API, through the
 * zen-prices worker: normalized once here (holdings sorted by
 * value, PnL tokens by total movement, trades/transfers newest
 * first), then stats and the safety assessment are computed from
 * that one copy, exactly like the HTML's walletStats +
 * assessWallet.
 */
internal object WalletDataClient {

    // CoinGecko Wallet API via the zen-prices worker (both route
    // families are on its allowlist; the key stays server-side).
    // The four sections are fetched in parallel and merged into
    // the { balances, pnl, trades, transfers } payload normalize()
    // expects — the same four answers the old zen-coingecko-proxy
    // aggregated server-side, now with no opaque worker in between.
    private const val WALLET_BASE =
        "https://zen-prices.suvo-uio.workers.dev/onchain/wallets/"

    // Per-network trades/transfers base. The worker's allowlist is
    // prefix-based (/onchain/networks/), so bitcoin/ethereum/
    // polygon segments pass through with no worker change.
    private fun networkWalletsBase(network: String) =
        "https://zen-prices.suvo-uio.workers.dev/onchain/networks/$network/wallets/"

    /** Canonical mints the wallet API may not echo as a holding. */
    private val KNOWN_MINTS = mapOf(
        "So11111111111111111111111111111111111111112" to "SOL",
        "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v" to "USDC",
        "Es9vMFrzaCERmJfrF4H2FYD4KCoNkY11McCe8BenwNYB" to "USDT",
        "HzwqbKZw8HxMN6bF2yFZNrht3c2iXXzpKcFu7uBEDKtr" to "EURC",
        "2u1tszSeqZ3qBWF3uNGPFc8TzMk2tdiwknnRMWGWjGWH" to "USDG",
    )

    // [network] is the app-internal chain key: "solana" (default,
    // scanner/own-wallet), "bitcoin" (blockstream, see below), or
    // "ethereum" for Zen Check's EVM addresses. Wallet API ids
    // differ from the internal keys — probed live through the
    // proxy: balances accepts networks=eth (NOT "ethereum"), and
    // bitcoin/btc/polygon/matic are all rejected ("Invalid
    // networks… Only networks with wallet balance data are
    // supported"), so EVM maps to the "eth" segment only and a
    // Polygon-only address simply reads as empty there.
    suspend fun fetch(address: String, network: String = "solana"): WalletDetail? = withContext(Dispatchers.IO) {
        // Bitcoin never reaches the Wallet API below: its
        // balances call for networks=bitcoin fails, and the retry
        // loop turned that into a long skeleton then "could not
        // load this wallet" (owner report). Blockstream answers
        // BTC balances directly (see fetchBitcoin).
        if (network == "bitcoin") return@withContext fetchBitcoin(address)
        var attempt = 0
        while (true) {
            attempt++
            try {
                val encoded = URLEncoder.encode(address, "UTF-8")
                // Trades/transfers take a from+to window (max 30
                // days; omitting both means just the last 7), so
                // ask for the full 30 days to keep the history
                // depth the detail/History faces show.
                val now = System.currentTimeMillis()
                val stampFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US)
                    .apply { timeZone = TimeZone.getTimeZone("UTC") }
                // Window ends 2 minutes ago: CoinGecko rejects a
                // `to` even slightly in the future (clock skew)
                // and any window over exactly 30 days (verified
                // against the live worker).
                val windowEnd = now - 120_000L
                val window = "?from=${stampFmt.format(Date(windowEnd - 30L * 24 * 3600 * 1000))}" +
                    "&to=${stampFmt.format(Date(windowEnd))}&per_page=100"
                // Internal key -> Wallet API network id (see the
                // fetch doc: "ethereum" is rejected, "eth" works).
                val apiNetwork = if (network == "ethereum") "eth" else network
                val texts = coroutineScope {
                    listOf(
                        async {
                            getText(
                                "$WALLET_BASE$encoded/balances" +
                                    "?networks=$apiNetwork&sort=value_usd_desc&per_page=100",
                            )
                        },
                        async {
                            getText(
                                "$WALLET_BASE$encoded/pnl?networks=$apiNetwork&per_page=100",
                            )
                        },
                        async { getText("${networkWalletsBase(apiNetwork)}$encoded/trades$window") },
                        async { getText("${networkWalletsBase(apiNetwork)}$encoded/transfers$window") },
                    ).awaitAll()
                }
                // Balances are the one essential section: without
                // them there is nothing to render, so retry like
                // the old single-call fetch did. A failed optional
                // section just renders empty in its tab.
                val balancesText = texts[0]
                if (balancesText == null) {
                    if (attempt >= 3) return@withContext null
                    kotlinx.coroutines.delay(600L * attempt)
                    continue
                }
                val payload = JSONObject().put("balances", JSONObject(balancesText))
                texts[1]?.let { runCatching { payload.put("pnl", JSONObject(it)) } }
                texts[2]?.let { runCatching { payload.put("trades", JSONObject(it)) } }
                texts[3]?.let { runCatching { payload.put("transfers", JSONObject(it)) } }
                // Symbol lookups use the Solana onchain token
                // endpoint; other networks keep the API's labels.
                val extraSymbols = if (network == "solana") {
                    resolveTradeSymbols(payload)
                } else {
                    emptyMap()
                }
                val wallet = normalize(payload, address, extraSymbols)
                if (wallet == null) {
                    if (attempt >= 3) return@withContext null
                    kotlinx.coroutines.delay(600L * attempt)
                    continue
                }
                return@withContext wallet
            } catch (e: Exception) {
                if (attempt >= 3) return@withContext null
                kotlinx.coroutines.delay(600L * attempt)
            }
        }
        @Suppress("UNREACHABLE_CODE")
        null
    }

    /**
     * Bitcoin balance for the Detail face, from blockstream.info's
     * public Esplora API (no key): funded minus spent satoshis,
     * confirmed + mempool. Priced through the zen-prices worker's
     * CoinGecko simple/price. One attempt, no retries — a failure
     * returns null and the face shows its error at once instead
     * of spinning through the Wallet API retry loop. Trades/PnL
     * sections stay empty (partial), as when those Wallet API
     * sections fail for other networks.
     */
    private suspend fun fetchBitcoin(address: String): WalletDetail? {
        val encoded = URLEncoder.encode(address, "UTF-8")
        val statsText = getText("https://blockstream.info/api/address/$encoded")
            ?: return null
        val root = runCatching { JSONObject(statsText) }.getOrNull() ?: return null
        fun sats(node: JSONObject?): Long {
            if (node == null) return 0L
            return node.optLong("funded_txo_sum") - node.optLong("spent_txo_sum")
        }
        val balanceSats = sats(root.optJSONObject("chain_stats")) +
            sats(root.optJSONObject("mempool_stats"))
        val balanceBtc = balanceSats / 100_000_000.0

        var price: Double? = null
        var change24h: Double? = null
        getText(
            "https://zen-prices.suvo-uio.workers.dev/simple/price" +
                "?ids=bitcoin&vs_currencies=usd&include_24hr_change=true",
        )?.let { text ->
            val btc = runCatching { JSONObject(text).optJSONObject("bitcoin") }
                .getOrNull()
            price = btc?.optDouble("usd")?.takeIf { it > 0 }
            change24h = btc?.optDouble("bitcoin_usd_24h_change")
        }
        val valueUsd = price?.let { balanceBtc * it }
        val holdings = ArrayList<Holding>()
        if (balanceSats > 0L) {
            holdings += Holding(
                address = address,
                symbol = "BTC",
                name = "Bitcoin",
                balance = balanceBtc,
                valueUsd = valueUsd,
                priceUsd = price,
                change24h = change24h,
                tokenType = "native",
            )
        }
        return WalletDetail(
            address = address,
            partial = true,
            missing = listOf("PnL", "trades", "transfers"),
            totalValue = valueUsd ?: if (balanceSats > 0L) null else 0.0,
            totalHoldings = holdings.size.toDouble(),
            holdings = holdings,
            realized = null,
            unrealized = null,
            pnlTokens = emptyList(),
            trades = emptyList(),
            transfers = emptyList(),
            symbolByAddress = mapOf(address to "BTC"),
        )
    }

    /** One GET (12s timeouts); response body on 2xx, null otherwise. */
    private fun getText(url: String): String? = try {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 12_000
            connection.readTimeout = 12_000
            connection.setRequestProperty("Accept", "application/json")
            val code = connection.responseCode
            if (code !in 200..299) {
                null
            } else {
                connection.inputStream.bufferedReader().use { it.readText() }
            }
        } finally {
            connection.disconnect()
        }
    } catch (e: Exception) {
        null
    }

    /**
     * The wallet API wraps every section as
     * `{ "data": { "type": …, "attributes": { … } } }` (with a
     * `meta` sibling). Unwrap both levels; a flat payload still
     * works because each step only descends when the key exists.
     */
    private fun attrsOf(value: JSONObject?): JSONObject? {
        var node = value ?: return null
        node.optJSONObject("data")?.let { node = it }
        node.optJSONObject("attributes")?.let { node = it }
        return node
    }

    /** Trades/transfers are `{ id, type, attributes: {…} }` items. */
    private fun itemAttrs(item: JSONObject): JSONObject =
        item.optJSONObject("attributes") ?: item

    private val symbolCache = HashMap<String, String>()

    /**
     * Trade/transfer rows carry token mints but no symbols, so an
     * unknown token would render as a truncated address. Look the
     * symbols up via CoinGecko's OnChain token endpoint (cached
     * for the process); a failed lookup keeps the mint label.
     */
    private suspend fun resolveTradeSymbols(payload: JSONObject): Map<String, String> =
        coroutineScope {
            val mints = LinkedHashSet<String>()
            for (section in listOf("trades", "transfers")) {
                val array = listOf(payload.opt(section))
                for (index in 0 until array.length()) {
                    val raw = array.optJSONObject(index) ?: continue
                    val item = itemAttrs(raw)
                    for (key in listOf(
                        "from_token_address",
                        "to_token_address",
                        "token_address",
                        "mint",
                    )) {
                        val mint = item.optString(key)
                        if (mint.isNotEmpty()) mints += mint
                    }
                }
            }
            val unknown = mints
                .filter { it !in KNOWN_MINTS && symbolCache[it] == null }
                // Bound the wait: the face is already usable with mint
                // labels, so never stall the first paint on lookups.
                .take(12)
            if (unknown.isNotEmpty()) {
                val semaphore = Semaphore(4)
                unknown.map { mint ->
                    async(Dispatchers.IO) {
                        semaphore.withPermit {
                            runCatching {
                                withTimeoutOrNull(4_000) {
                                    MarketData.onchainInfo(mint)
                                }?.symbol?.takeIf { it.isNotEmpty() }
                            }.getOrNull()?.let { symbol ->
                                synchronized(symbolCache) { symbolCache[mint] = symbol }
                            }
                        }
                    }
                }.awaitAll()
            }
            synchronized(symbolCache) { HashMap(symbolCache) }
        }

    private fun listOf(value: Any?): JSONArray {
        return when (value) {
            is JSONArray -> value
            is JSONObject -> value.optJSONArray("data")
                ?: value.optJSONArray("items")
                ?: value.optJSONArray("results")
                ?: JSONArray()
            else -> JSONArray()
        }
    }

    private fun normalize(
        payload: JSONObject,
        address: String,
        extraSymbols: Map<String, String> = emptyMap(),
    ): WalletDetail? {
        val balancesRoot = attrsOf(payload.optJSONObject("balances") ?: payload) ?: return null
        val balancesArray = balancesRoot.optJSONArray("balances") ?: return null
        val holdings = ArrayList<Holding>()
        for (index in 0 until balancesArray.length()) {
            val item = balancesArray.optJSONObject(index) ?: continue
            holdings += Holding(
                address = item.optString("address"),
                symbol = item.optString("symbol"),
                name = item.optString("name").ifEmpty { item.optString("symbol") },
                balance = item.num("balance"),
                valueUsd = item.num("value_usd"),
                priceUsd = item.num("price_usd"),
                change24h = item.num("h24_price_change_percentage")
                    ?: item.num("change_24h") ?: item.num("change_24h_pct"),
                tokenType = item.optString("token_type"),
            )
        }
        holdings.sortByDescending { it.valueUsd ?: 0.0 }

        val pnlRoot = attrsOf(payload.optJSONObject("pnl")) ?: JSONObject()
        val pnlTokens = ArrayList<PnlToken>()
        val tokenStats = pnlRoot.optJSONArray("token_stats")
        if (tokenStats != null) {
            for (index in 0 until tokenStats.length()) {
                val item = tokenStats.optJSONObject(index) ?: continue
                pnlTokens += PnlToken(
                    address = item.optString("address"),
                    symbol = item.optString("symbol"),
                    realized = item.num("realized_pnl_usd"),
                    unrealized = item.num("unrealized_pnl_usd"),
                    buys = item.num("total_buy_count")?.toLong() ?: 0L,
                    sells = item.num("total_sell_count")?.toLong() ?: 0L,
                )
            }
        }
        pnlTokens.sortByDescending {
            abs(it.realized ?: 0.0) + abs(it.unrealized ?: 0.0)
        }

        val missing = ArrayList<String>()
        if (!payload.has("pnl") || payload.optJSONObject("pnl")?.has("error") == true) missing += "PnL"
        if (!payload.has("trades") || payload.optJSONObject("trades")?.has("error") == true) missing += "trades"
        if (!payload.has("transfers") || payload.optJSONObject("transfers")?.has("error") == true) missing += "transfers"

        val symbolByAddress = HashMap<String, String>()
        holdings.forEach { if (it.address.isNotEmpty() && it.symbol.isNotEmpty()) symbolByAddress[it.address] = it.symbol }
        pnlTokens.forEach { if (it.address.isNotEmpty() && it.symbol.isNotEmpty()) symbolByAddress[it.address] = it.symbol }
        // Canonical mints the API does not always echo as a holding.
        symbolByAddress.putAll(KNOWN_MINTS)
        symbolByAddress.putAll(extraSymbols)

        val priceByAddress = HashMap<String, Double>()
        holdings.forEach { h ->
            val price = h.priceUsd ?: (h.valueUsd?.takeIf { h.balance != null && h.balance != 0.0 }?.div(h.balance!!))
            if (price != null && price > 0) {
                if (h.address.isNotEmpty()) priceByAddress[h.address] = price
                // Transfers only carry a symbol in some responses.
                if (h.symbol.isNotEmpty()) priceByAddress[h.symbol.uppercase()] = price
            }
        }

        val trades = parseTrades(listOf(payload.opt("trades")), symbolByAddress)
        val transfers = parseTransfers(listOf(payload.opt("transfers")), priceByAddress)

        return WalletDetail(
            address = address,
            partial = missing.isNotEmpty(),
            missing = missing,
            totalValue = balancesRoot.num("total_value_usd"),
            totalHoldings = balancesRoot.num("total_holdings"),
            holdings = holdings,
            realized = pnlRoot.num("total_realized_pnl_usd"),
            unrealized = pnlRoot.num("total_unrealized_pnl_usd"),
            pnlTokens = pnlTokens,
            trades = trades,
            transfers = transfers,
            symbolByAddress = symbolByAddress,
        )
    }

    private fun parseTrades(array: JSONArray, symbols: Map<String, String>): List<TradeItem> {
        val out = ArrayList<TradeItem>()
        for (index in 0 until array.length()) {
            val raw = array.optJSONObject(index) ?: continue
            val item = itemAttrs(raw)
            val kind = item.optString("kind").ifEmpty { item.optString("type") }
                .ifEmpty { item.optString("side") }.lowercase()
            fun tokenSymbol(addressKey: String, vararg symbolKeys: String): String {
                for (key in symbolKeys) {
                    val value = item.optString(key)
                    if (value.isNotEmpty()) return value
                }
                val address = item.optString(addressKey)
                if (address.isEmpty()) return ""
                return symbols[address]
                    ?: (address.take(4) + "…" + address.takeLast(4))
            }
            out += TradeItem(
                kind = kind,
                volumeUsd = item.num("volume_in_usd") ?: item.num("volume_usd"),
                dex = item.pickString("pool_dex", "dex", "dex_name"),
                timeSec = tsOf(item),
                symbolIn = tokenSymbol(
                    "from_token_address",
                    "token_in_symbol", "in_symbol",
                ),
                symbolOut = tokenSymbol(
                    "to_token_address",
                    "token_out_symbol", "out_symbol",
                ),
                symbol = item.optString("symbol"),
            )
        }
        return out.sortedByDescending { it.timeSec ?: 0L }
    }

    private fun parseTransfers(
        array: JSONArray,
        prices: Map<String, Double>,
    ): List<TransferItem> {
        val out = ArrayList<TransferItem>()
        for (index in 0 until array.length()) {
            val raw = array.optJSONObject(index) ?: continue
            val item = itemAttrs(raw)
            val direction = item.optString("direction").lowercase()
                .ifEmpty { if (item.optString("type").contains("in", true)) "in" else "out" }
            val amount = item.num("amount") ?: item.num("ui_amount")
            // The API sends no USD value for transfers; value it from
            // the holding price for that token when we have one.
            val symbolText = item.optString("symbol")
            val price = prices[item.optString("token_address")]
                ?: prices[symbolText.uppercase()]
                ?: prices[item.optString("mint")]
            val value = item.num("value_usd") ?: item.num("amount_usd")
                ?: if (price != null && amount != null) price * amount else null
            out += TransferItem(
                direction = direction,
                from = item.pickString("from_address", "from", "sender"),
                to = item.pickString("to_address", "to", "recipient"),
                symbol = symbolText,
                amount = amount,
                valueUsd = value,
                timeSec = tsOf(item),
                signature = item.pickString("tx_hash", "signature", "hash"),
            )
        }
        return out.sortedByDescending { it.timeSec ?: 0L }
    }

    private fun tsOf(item: JSONObject): Long? {
        for (key in listOf(
            "timestamp", "block_timestamp", "block_time", "blockTime",
            "time", "created_at", "createdAt", "date",
        )) {
            if (!item.has(key)) continue
            val raw: Any = item.opt(key) ?: continue
            if (raw is Number) {
                val value = raw.toLong()
                return if (value > 1_000_000_000_000L) value / 1000 else value
            }
            val text = raw.toString()
            text.toLongOrNull()?.let { return if (it > 1_000_000_000_000L) it / 1000 else it }
            for (pattern in listOf("yyyy-MM-dd'T'HH:mm:ss'Z'", "yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'")) {
                try {
                    val format = SimpleDateFormat(pattern, Locale.US)
                    format.timeZone = TimeZone.getTimeZone("UTC")
                    return format.parse(text)?.time?.div(1000)
                } catch (e: Exception) {
                    // try next
                }
            }
        }
        return null
    }

    private fun JSONObject.num(key: String): Double? {
        if (!has(key) || isNull(key)) return null
        val value = opt(key)
        return when (value) {
            is Number -> value.toDouble()
            is String -> value.toDoubleOrNull()
            else -> null
        }
    }

    private fun JSONObject.pickString(vararg keys: String): String {
        for (key in keys) {
            if (has(key) && !isNull(key)) {
                val value = optString(key)
                if (value.isNotEmpty()) return value
            }
        }
        return ""
    }
}

internal data class Holding(
    val address: String,
    val symbol: String,
    val name: String,
    val balance: Double?,
    val valueUsd: Double?,
    val priceUsd: Double?,
    val change24h: Double?,
    val tokenType: String,
)

internal data class PnlToken(
    val address: String,
    val symbol: String,
    val realized: Double?,
    val unrealized: Double?,
    val buys: Long,
    val sells: Long,
)

internal data class TradeItem(
    val kind: String,
    val volumeUsd: Double?,
    val dex: String,
    val timeSec: Long?,
    val symbolIn: String,
    val symbolOut: String,
    val symbol: String,
)

internal data class TransferItem(
    val direction: String,
    val from: String,
    val to: String,
    val symbol: String,
    val amount: Double?,
    val valueUsd: Double?,
    val timeSec: Long?,
    val signature: String,
)

internal data class WalletDetail(
    val address: String,
    val partial: Boolean,
    val missing: List<String>,
    val totalValue: Double?,
    val totalHoldings: Double?,
    val holdings: List<Holding>,
    val realized: Double?,
    val unrealized: Double?,
    val pnlTokens: List<PnlToken>,
    val trades: List<TradeItem>,
    val transfers: List<TransferItem>,
    val symbolByAddress: Map<String, String>,
)

/** Stats ported from the HTML's walletStats(). */
internal data class WalletStats(
    val total: Double,
    val holdings: List<Holding>,
    val holdingCount: Int,
    val totalHoldings: Double?,
    val priced: Int,
    val unpriced: Int,
    val dust: Int,
    val stableValue: Double,
    val solBalance: Double,
    val solValue: Double,
    val hasSol: Boolean,
    val top: Holding?,
    val topShare: Double,
    val stableShare: Double,
    val bluechipShare: Double,
    val totalPnl: Double?,
    val buys: Long,
    val sells: Long,
    val winTokens: Int,
    val lossTokens: Int,
    val tradeVolume: Double,
    val topDex: String,
    val inCount: Int,
    val outCount: Int,
    val senderCount: Int,
    val receiverCount: Int,
    val peopleList: List<WalletPerson>,
    val activityCount: Int,
    val firstActivity: Long?,
    val lastActivity: Long?,
    val spanDays: Double,
    val lastAgeDays: Double?,
)

internal data class WalletPerson(
    val address: String,
    var inCount: Int = 0,
    var outCount: Int = 0,
    val tokens: MutableSet<String> = mutableSetOf(),
    var first: Long? = null,
    var last: Long? = null,
)

private val StableSymbols = setOf(
    "USDC", "USDT", "DAI", "EURC", "USDG", "FDUSD", "TUSD", "USDE", "PYUSD", "BUSD", "USD1", "USDS",
)

private val BluechipSymbols = setOf(
    "BTC", "ETH", "SOL", "BNB", "XRP", "ADA", "AVAX", "LINK", "DOT", "LTC", "BCH", "UNI", "ATOM", "NEAR", "POL", "MATIC",
)

internal fun isStableSymbol(symbol: String): Boolean = symbol.uppercase() in StableSymbols

internal fun walletStats(w: WalletDetail): WalletStats {
    val total = w.totalValue ?: 0.0
    var priced = 0
    var unpriced = 0
    var dust = 0
    var stableValue = 0.0
    var bluechipValue = 0.0
    var solBalance = 0.0
    var solValue = 0.0
    var hasSol = false
    w.holdings.forEach { h ->
        val value = h.valueUsd
        val price = h.priceUsd
        if (price != null && price > 0) priced++ else unpriced++
        if (value != null && value < 1) dust++
        if (isStableSymbol(h.symbol)) stableValue += value ?: 0.0
        if (h.symbol.uppercase() in BluechipSymbols) bluechipValue += value ?: 0.0
        if (h.symbol.equals("SOL", true) || h.tokenType == "native") {
            hasSol = true
            solBalance += h.balance ?: 0.0
            solValue += value ?: 0.0
        }
    }
    val top = w.holdings.firstOrNull()
    val topValue = top?.valueUsd ?: 0.0

    var buys = 0L
    var sells = 0L
    var winTokens = 0
    var lossTokens = 0
    w.pnlTokens.forEach { token ->
        buys += token.buys
        sells += token.sells
        val realized = token.realized
        if (realized != null && realized > 0) winTokens++
        if (realized != null && realized < 0) lossTokens++
    }

    var tradeVolume = 0.0
    val dexCounts = HashMap<String, Int>()
    w.trades.forEach { trade ->
        tradeVolume += trade.volumeUsd ?: 0.0
        if (trade.dex.isNotEmpty()) dexCounts[trade.dex] = (dexCounts[trade.dex] ?: 0) + 1
    }
    val topDex = dexCounts.maxByOrNull { it.value }?.key.orEmpty()

    var inCount = 0
    var outCount = 0
    val senders = HashSet<String>()
    val receivers = HashSet<String>()
    val people = HashMap<String, WalletPerson>()
    w.transfers.forEach { transfer ->
        val incoming = transfer.direction == "in"
        if (incoming) inCount++ else outCount++
        val other = if (incoming) transfer.from else transfer.to
        if (other.isEmpty()) return@forEach
        if (incoming) senders += other else receivers += other
        val person = people.getOrPut(other) { WalletPerson(address = other) }
        if (incoming) person.inCount++ else person.outCount++
        if (transfer.symbol.isNotEmpty()) person.tokens += transfer.symbol.uppercase()
        val ts = transfer.timeSec
        if (ts != null) {
            if (person.first == null || ts < person.first!!) person.first = ts
            if (person.last == null || ts > person.last!!) person.last = ts
        }
    }
    val peopleList = people.values.sortedWith(
        compareByDescending<WalletPerson> { it.inCount + it.outCount }
            .thenByDescending { it.last ?: 0L },
    )

    val times = ArrayList<Long>()
    w.trades.forEach { it.timeSec?.let(times::add) }
    w.transfers.forEach { it.timeSec?.let(times::add) }
    times.sort()
    val first = times.firstOrNull()
    val last = times.lastOrNull()
    val nowSec = System.currentTimeMillis() / 1000

    return WalletStats(
        total = total,
        holdings = w.holdings,
        holdingCount = w.holdings.size,
        totalHoldings = w.totalHoldings,
        priced = priced,
        unpriced = unpriced,
        dust = dust,
        stableValue = stableValue,
        solBalance = solBalance,
        solValue = solValue,
        hasSol = hasSol,
        top = top,
        topShare = if (total > 0) topValue / total else 0.0,
        stableShare = if (total > 0) stableValue / total else 0.0,
        bluechipShare = if (total > 0) bluechipValue / total else 0.0,
        totalPnl = if (w.realized != null || w.unrealized != null) {
            (w.realized ?: 0.0) + (w.unrealized ?: 0.0)
        } else {
            null
        },
        buys = buys,
        sells = sells,
        winTokens = winTokens,
        lossTokens = lossTokens,
        tradeVolume = tradeVolume,
        topDex = topDex,
        inCount = inCount,
        outCount = outCount,
        senderCount = senders.size,
        receiverCount = receivers.size,
        peopleList = peopleList,
        activityCount = w.trades.size + w.transfers.size,
        firstActivity = first,
        lastActivity = last,
        spanDays = if (first != null && last != null) (last - first) / 86400.0 else 0.0,
        lastAgeDays = last?.let { max(0.0, (nowSec - it) / 86400.0) },
    )
}

/** Safety assessment, ported from the HTML's assessWallet(). */
internal data class SafetyAssessment(
    val verdict: String,
    val tone: String,
    val sub: String,
    val score: Int,
    val labels: List<Pair<String, String>>,
    val reasons: List<Pair<String, String>>,
)

internal fun assessWallet(
    w: WalletDetail,
    st: WalletStats,
    // Wallet API network this wallet was fetched for. The SOL-fee
    // branch below is Solana-only: a BTC/EVM wallet has no SOL by
    // definition and must not be scored down for it.
    network: String = "solana",
): SafetyAssessment {
    var score = 40.0
    val labels = ArrayList<Triple<String, String, Int>>()
    val reasons = ArrayList<Pair<String, String>>()
    fun label(text: String, tone: String, prio: Int) {
        labels += Triple(text, tone, prio)
    }
    fun reason(tone: String, text: String) {
        reasons += tone to text
    }

    val total = st.total
    val empty = st.holdingCount == 0 && total <= 0
    val sellHeavy = st.sells >= 5 && st.buys <= max(1L, (st.sells * 0.2).toLong())
    val buyHeavy = st.buys >= 5 && st.sells <= max(1L, (st.buys * 0.2).toLong())
    val manySenders = st.senderCount >= 6
    val drainPattern = st.inCount >= 4 && st.outCount >= 4 && total < 20
    val dustSpam = (st.unpriced >= 5 || st.dust >= 8) && total < 50
    val oneWayIn = st.inCount >= 7 && st.outCount == 0 && total < 20
    val scamFlags = listOf(manySenders, sellHeavy, drainPattern, dustSpam, oneWayIn).count { it }
    val activityKnown = "trades" !in w.missing && "transfers" !in w.missing
    val veryNew = !empty && activityKnown && st.activityCount <= 2 &&
        w.pnlTokens.isEmpty() && st.holdingCount <= 2 && total < 100
    val dormant = !empty && ((st.lastAgeDays != null && st.lastAgeDays > 90) ||
        (st.lastActivity == null && total >= 100))

    when {
        total >= 100_000 -> { score += 12; label("Whale", "info", 20) }
        total >= 10_000 -> { score += 10; label("Large wallet", "good", 20) }
        total >= 1_000 -> { score += 8; label("Mid-size wallet", "good", 20) }
        total >= 100 -> score += 6
        total >= 10 -> { score += 3; label("Small wallet", "neutral", 20) }
        total > 0 -> { score -= 8; label("Micro wallet", "warn", 20) }
    }
    if (!empty) {
        reason(
            if (total >= 100) "good" else if (total >= 10) "info" else "warn",
            "Holds ${SolPrice.formatUsd(total)} across ${st.holdingCount} " +
                if (st.holdingCount == 1) "coin." else "coins.",
        )
    }

    if (st.holdingCount >= 8) { score += 5; label("Many coins", "info", 30) }
    else if (st.holdingCount >= 3) score += 4
    if (st.holdingCount > 0 && st.unpriced == 0) { score += 3; label("All coins priced", "good", 31) }
    if (st.unpriced >= 5 || (st.holdingCount >= 4 && st.unpriced.toDouble() / st.holdingCount > 0.5)) {
        score -= 15; label("Many unpriced coins", "bad", 12)
        reason("bad", "${st.unpriced} of ${st.holdingCount} coins have no price — often spam or dead coins.")
    } else if (st.unpriced > 0) {
        score -= 4; label("Some unpriced coins", "warn", 31)
        reason("warn", "${st.unpriced} ${if (st.unpriced == 1) "coin has" else "coins have"} no price.")
    }
    if (st.dust >= 8) {
        score -= 8; label("Dust-heavy", "warn", 13)
        reason("warn", "${st.dust} coins are worth under $1 each.")
    } else if (st.dust >= 4) {
        score -= 3; label("Some dust", "neutral", 32)
    }
    if (st.hasSol && st.solBalance > 0) {
        score += 4; label("SOL holder", "good", 33)
        reason("good", "Holds $st.solBalanceText SOL (${SolPrice.formatUsd(st.solValue)}) for fees.")
    } else if (!empty && network == "solana") {
        score -= 7; label("No SOL", "warn", 14)
        reason("warn", "No SOL in this wallet — it cannot pay its own fees.")
    }
    if (st.stableShare >= 0.5 && total >= 50) {
        score += 3; label("Stablecoin-heavy", "good", 34)
        reason("good", "${(st.stableShare * 100).roundToInt()}% sits in stablecoins (${SolPrice.formatUsd(st.stableValue)}).")
    } else if (st.stableShare >= 0.1) {
        score += 2; label("Holds stablecoins", "good", 34)
    }
    if (st.bluechipShare >= 0.7 && total >= 50) { score += 3; label("Blue-chip heavy", "good", 35) }
    if (st.holdingCount >= 3 && total >= 50 && st.topShare > 0 && st.topShare < 0.6) {
        score += 3; label("Diversified", "good", 36)
        reason("good", "Spread out — biggest coin is ${(st.topShare * 100).roundToInt()}% of the wallet.")
    } else if (st.topShare >= 0.9 && st.holdingCount >= 2 && st.top != null &&
        !isStableSymbol(st.top.symbol) && !st.top.symbol.equals("SOL", true)
    ) {
        score -= 6; label("All-in one coin", "warn", 15)
        reason("warn", "${(st.topShare * 100).roundToInt()}% is one coin: ${st.top.name.ifEmpty { st.top.symbol }}.")
    } else if (st.topShare >= 0.75 && st.holdingCount >= 3) {
        label("Concentrated", "warn", 36)
    }

    if (st.buys > 0 && st.sells > 0) { score += 3; label("Buys and sells", "good", 40) }
    if (st.buys > 0 && st.buys + st.sells >= 50) label("Frequent trader", "info", 41)
    else if (st.buys > 0 && st.buys + st.sells >= 10) label("Active trader", "info", 41)
    if (sellHeavy) {
        score -= 10; label("Sell-heavy", "bad", 11)
        reason("bad", "Sold ${st.sells} times but bought only ${st.buys} — coins mostly leave this wallet.")
    } else if (buyHeavy) {
        label("Buy-heavy", "info", 42)
        reason("info", "Bought ${st.buys} times, sold ${st.sells}.")
    }
    val realized = w.realized
    if (realized != null && realized > 0 && !sellHeavy) {
        score += 2; label("Profit maker", "good", 43)
        reason("good", "Realized profit ${SolPrice.formatUsd(realized)} so far.")
    } else if (realized != null && realized < 0 && total > 0 && abs(realized) > total) {
        score -= 6; label("Heavy losses", "warn", 16)
        reason("warn", "Realized loss of ${SolPrice.formatUsd(abs(realized))} — more than the wallet holds now.")
    } else if (st.totalPnl != null && st.totalPnl < 0) {
        label("In loss", "warn", 43)
    } else if (st.totalPnl != null && st.totalPnl > 0 && !sellHeavy) {
        label("In profit", "good", 43)
    }
    if (st.winTokens + st.lossTokens >= 3) {
        reason(
            if (st.winTokens >= st.lossTokens) "good" else "warn",
            "${st.winTokens} of ${st.winTokens + st.lossTokens} traded coins ended in profit.",
        )
    }
    if (st.tradeVolume >= 10_000) {
        label("High trade volume", "info", 44)
        reason("info", "Recent trades total ${SolPrice.formatUsd(st.tradeVolume)}${if (st.topDex.isNotEmpty()) ", mostly on ${st.topDex}" else ""}.")
    }

    if (!manySenders && st.peopleList.size in 2..10) { score += 2; label("Small circle", "good", 50) }
    if (manySenders) {
        score -= 8; label("Many senders", "bad", 10)
        reason("bad", "Received from ${st.senderCount} different wallets in recent transfers.")
    } else if (st.senderCount >= 4) {
        label("Several senders", "neutral", 51)
    }
    if (st.receiverCount >= 8) {
        label("Sends to many wallets", "warn", 51)
        reason("warn", "Sent to ${st.receiverCount} different wallets recently.")
    }
    if (drainPattern) {
        score -= 10; label("Money passes through", "bad", 9)
        reason("bad", "${st.inCount} transfers in and ${st.outCount} out, yet only ${SolPrice.formatUsd(total)} stays here.")
    }
    if (oneWayIn) {
        score -= 6; label("Only receives", "warn", 17)
        reason("warn", "${st.inCount} recent transfers in, none out.")
    }
    if (st.outCount >= 8 && st.inCount == 0) label("Only sends", "warn", 52)
    if (dustSpam) label("Spam-coin heavy", "bad", 12)

    if (st.activityCount >= 10 && !sellHeavy && !drainPattern) score += 4
    else if (st.activityCount >= 5 && !sellHeavy && !drainPattern) score += 2
    if (st.spanDays >= 30) {
        score += 4; label("Established activity", "good", 60)
        reason("good", "Activity spans at least ${st.spanDays.toInt()} days.")
    } else if (st.spanDays >= 7) {
        score += 2
        if (!dormant) label("Active for weeks", "good", 60)
    }
    val lastAge = st.lastAgeDays
    when {
        lastAge != null && lastAge <= 1 -> {
            score += 2; label("Active today", "info", 61)
            reason("info", "Last activity ${timeAgoText(st.lastActivity)}.")
        }
        lastAge != null && lastAge <= 7 -> {
            score += 1; label("Active this week", "info", 61)
            reason("info", "Last activity ${timeAgoText(st.lastActivity)}.")
        }
        lastAge != null && lastAge > 90 -> {
            score -= 6; label("Dormant", "warn", 18)
            reason("warn", "No activity for ${lastAge.toInt()} days — check this is the right address.")
        }
        lastAge != null && lastAge > 30 -> {
            label("Quiet lately", "neutral", 61)
            reason("info", "Last activity ${timeAgoText(st.lastActivity)}.")
        }
    }
    if (st.activityCount == 0 && !empty && activityKnown) {
        score -= 10; label("No recent activity", "warn", 18)
        reason("warn", "No recent trades or transfers came back for this wallet.")
    } else if (st.activityCount <= 2 && !empty && activityKnown) {
        score -= 5; label("Low activity", "warn", 62)
    }
    if (veryNew) {
        label("Very New", "warn", 5)
        reason("warn", "Very little history: ${st.holdingCount} ${if (st.holdingCount == 1) "coin" else "coins"}, ${st.activityCount} recent ${if (st.activityCount == 1) "move" else "moves"}. Double-check the address.")
    }
    if (w.partial) {
        score -= 4; label("Partial data", "warn", 6)
        reason("warn", "Some Wallet API sections did not load, so this check is incomplete.")
    }
    if (scamFlags >= 2) label("High-risk signs", "bad", 4)
    if (empty) {
        label("Empty", "warn", 3)
        label("No holdings", "neutral", 20)
        if (st.activityCount == 0) label("Very New", "warn", 5)
        reason("warn", "This wallet holds nothing right now.")
        if (st.activityCount > 0) {
            reason("info", "It still has ${st.activityCount} recent trades / transfers.")
        }
    }

    var finalScore = max(2, min(98, score.roundToInt()))
    var verdict: String
    var tone: String
    var sub: String
    when {
        empty -> {
            verdict = "Empty"; tone = "warn"; finalScore = min(finalScore, 18)
            sub = "No coins in this wallet"
        }
        scamFlags >= 3 && finalScore < 42 -> {
            verdict = "High-risk pattern"; tone = "bad"
            sub = "Several warning signs together — check carefully"
        }
        veryNew -> {
            verdict = "Very New"; tone = "warn"; finalScore = min(finalScore, 44)
            sub = "Little history — double-check before sending"
        }
        finalScore >= 86 -> {
            verdict = "Strong signals"; tone = "good"; sub = "Established wallet signals"
        }
        finalScore >= 70 -> {
            verdict = "Good signals"; tone = "good"; sub = "Mostly established signals"
        }
        finalScore >= 58 -> {
            verdict = "Mixed signals"; tone = "good"; sub = "Good and weak signals together"
        }
        finalScore >= 45 -> {
            verdict = "Mixed signals"; tone = "warn"; sub = "Check carefully before sending"
        }
        finalScore >= 32 -> {
            verdict = "Weak signals"; tone = "warn"; sub = "Weak or worrying signals"
        }
        else -> {
            verdict = "Weak signals"; tone = "bad"; sub = "Strong warning signals — check carefully"
        }
    }
    if (w.partial && verdict == "Strong signals") {
        verdict = "Good signals"; sub = "Good signals, some data missing"
        finalScore = min(finalScore, 84)
    }

    val rank = mapOf("bad" to 0, "warn" to 1, "info" to 2, "good" to 3, "neutral" to 2)
    val sortedReasons = reasons.sortedBy { rank[it.first] ?: 2 }
    val sortedLabels = labels.sortedBy { it.third }
        .filter { it.first != verdict }
        .distinctBy { it.first }

    return SafetyAssessment(
        verdict = verdict,
        tone = tone,
        sub = sub,
        score = finalScore,
        labels = sortedLabels.map { it.first to it.second },
        reasons = sortedReasons,
    )
}

private val WalletStats.solBalanceText: String
    get() = trimNum(solBalance)

internal fun trimNum(value: Double): String {
    val text = String.format(Locale.US, "%.4f", value)
    return if (text.contains('.')) text.trimEnd('0').trimEnd('.') else text
}

internal fun timeAgoText(sec: Long?): String {
    if (sec == null) return ""
    val diff = (System.currentTimeMillis() / 1000 - sec).coerceAtLeast(0)
    return when {
        diff < 60 -> "just now"
        diff < 3600 -> "${diff / 60}m ago"
        diff < 86400 -> "${diff / 3600}h ago"
        diff < 86400 * 30 -> "${diff / 86400}d ago"
        else -> {
            val format = SimpleDateFormat("MMM d, yyyy", Locale.US)
            format.format(java.util.Date(sec * 1000))
        }
    }
}

/** Shared detail state: the scanned wallet, its stats and safety. */
internal sealed interface WalletDetailState {
    data object Idle : WalletDetailState
    data class Loading(val address: String) : WalletDetailState
    data class Loaded(
        val wallet: WalletDetail,
        val stats: WalletStats,
        val safety: SafetyAssessment,
    ) : WalletDetailState
    data class Error(val address: String) : WalletDetailState
}

internal object WalletDetailStore {
    private val _state = MutableStateFlow<WalletDetailState>(WalletDetailState.Idle)
    val state: StateFlow<WalletDetailState> = _state.asStateFlow()

    private val cache = HashMap<String, WalletDetailState.Loaded>()

    @Synchronized
    fun cached(address: String): WalletDetailState.Loaded? = cache[address]

    suspend fun load(address: String, force: Boolean = false, network: String = "solana") {
        if (!force) {
            cached(address)?.let {
                _state.value = it
                return
            }
        } else {
            synchronized(this) { cache.remove(address) }
        }
        _state.value = WalletDetailState.Loading(address)
        val wallet = WalletDataClient.fetch(address, network)
        if (wallet == null) {
            _state.value = WalletDetailState.Error(address)
            return
        }
        val stats = walletStats(wallet)
        val loaded = WalletDetailState.Loaded(
            wallet, stats, assessWallet(wallet, stats, network),
        )
        synchronized(this) { cache[address] = loaded }
        _state.value = loaded
    }
}
