package com.zen.island

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.runtime.mutableStateMapOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Live market data from CoinGecko (owner request, CoinGecko
 * hackathon — every market-data fetch in the app goes through
 * CoinGecko, via the zen-prices worker): simple/price for tickers
 * and 24h changes, market_chart for chart candles, and the
 * OnChain tokens endpoints for tokens with no CoinGecko coin
 * listing (EURC price, mint symbols/logos). Results are cached
 * (tickers 30s, candles 60s) to respect rate limits; stale
 * candles are served when a fetch fails.
 */
internal object MarketData {

    data class Ticker(
        val symbol: String,
        val price: Double,
        val changePct: Double,
    )

    /** One CoinGecko search hit (id drives logos/news filters). */
    data class CgSearchCoin(
        val id: String,
        val name: String,
        val symbol: String,
        val image: String,
    )

    data class Candle(
        val time: Long,
        val open: Double,
        val high: Double,
        val low: Double,
        val close: Double,
    )

    // CoinGecko via the owner's zen-prices worker (Analyst key
    // server-side, never in the APK) — the public api.coingecko.com
    // host rate-limits unauthenticated calls within seconds, which
    // is what broke chart coin-switching. The worker forwards
    // /simple/price, /search and /coins/<id>/market_chart verbatim.
    private const val CG_BASE = "https://zen-prices.suvo-uio.workers.dev"

    private val tickerCache = HashMap<String, Pair<Ticker, Long>>()
    private val onchainCache = HashMap<String, Pair<Ticker, Long>>()
    private val ohlcCache = HashMap<Pair<String, Int>, Pair<List<Candle>, Long>>()

    // Persistent on-disk logo cache (the HTML caches data URLs in
    // localStorage and then fetches nothing, ever). Images live in
    // filesDir/coin_logos/{key}.img; a {key}.none marker records
    // "looked up, no logo" so those are never refetched either.
    // Keys are CoinGecko ids for chart/send coins, mints for detail
    // holdings. logoReady is Compose state so badges repaint when a
    // download lands; failures just keep the drawn fallback discs.
    private val logoReady = mutableStateMapOf<String, Boolean>()
    private val logoLock = Any()
    private var logoBatchInProgress = false
    private val mintInFlight = HashSet<String>()

    fun isLogoReady(key: String): Boolean = logoReady[key] == true

    fun logoFile(context: Context, key: String): File {
        val dir = File(context.filesDir, "coin_logos").apply { mkdirs() }
        return File(dir, key.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".img")
    }

    private fun logoNoneFile(context: Context, key: String): File {
        val dir = File(context.filesDir, "coin_logos").apply { mkdirs() }
        // ".none2": bumps past markers written by the old code,
        // which negative-cached transient download failures —
        // old markers are ignored and those logos re-lookup once.
        return File(dir, key.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".none2")
    }

    private fun logoCached(context: Context, key: String): Boolean {
        val img = logoFile(context, key)
        if (img.exists() && img.length() > 0) {
            logoReady[key] = true
            return true
        }
        return logoNoneFile(context, key).exists()
    }

    private enum class LogoDownload { Ok, BadContent, Transient }

    private fun downloadLogo(url: String, file: File): LogoDownload = try {
        val bytes = httpGetBytes(url)
        if (BitmapFactory.decodeByteArray(bytes, 0, bytes.size) == null) {
            LogoDownload.BadContent
        } else {
            file.writeBytes(bytes)
            LogoDownload.Ok
        }
    } catch (e: Exception) {
        // Network/timeout failure: callers must not negative-cache
        // this — one hiccup used to mean the fake drawn logo
        // forever (owner report).
        LogoDownload.Transient
    }

    /** Batch-fetch any missing CoinGecko logos (one markets call). */
    suspend fun ensureCoinLogos(context: Context, cgIds: List<String>) {
        val claimed = synchronized(logoLock) {
            if (logoBatchInProgress) false else {
                logoBatchInProgress = true
                true
            }
        }
        if (!claimed) return
        try {
            withContext(Dispatchers.IO) {
                val missing = cgIds.filter { it.isNotEmpty() && !logoCached(context, it) }
                if (missing.isEmpty()) return@withContext
                val array = getJsonArray(
                    "$CG_BASE/coins/markets?vs_currency=usd" +
                        "&per_page=100&ids=${missing.joinToString(",")}",
                ) ?: return@withContext
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val id = item.optString("id")
                    val image = item.optString("image")
                    if (id in missing &&
                        image.startsWith("https://coin-images.coingecko.com/")
                    ) {
                        if (downloadLogo(image, logoFile(context, id)) == LogoDownload.Ok) {
                            logoReady[id] = true
                        }
                    }
                }
            }
        } finally {
            synchronized(logoLock) { logoBatchInProgress = false }
        }
    }

    /**
     * Fetch one holding token's logo by mint (CoinGecko OnChain
     * token info), deduped in flight and cached on disk —
     * including a negative marker when the token has none.
     */
    suspend fun ensureMintLogo(context: Context, mint: String, network: String = "solana") {
        if (mint.isEmpty() || logoCached(context, mint)) return
        val claimed = synchronized(logoLock) { mintInFlight.add(mint) }
        if (!claimed) return
        try {
            withContext(Dispatchers.IO) {
                // null = lookup failed (retry next launch);
                // "" = looked up, no logo (negative-cached below).
                val iconUrl: String? = onchainInfo(mint, network)?.let { info ->
                    info.imageUrl?.takeIf { it.startsWith("https://") } ?: ""
                }
                when {
                    iconUrl == null -> Unit // transient failure: retry later
                    iconUrl.isEmpty() -> logoNoneFile(context, mint).writeBytes(ByteArray(0))
                    else -> when (downloadLogo(iconUrl, logoFile(context, mint))) {
                        LogoDownload.Ok -> logoReady[mint] = true
                        // Bad content will not fix itself; a
                        // transient network failure must NOT be
                        // negative-cached, or the drawn fallback
                        // logo sticks forever (owner report).
                        LogoDownload.BadContent ->
                            logoNoneFile(context, mint).writeBytes(ByteArray(0))
                        LogoDownload.Transient -> Unit
                    }
                }
            }
        } finally {
            synchronized(logoLock) { mintInFlight.remove(mint) }
        }
    }

    /**
     * Pair ("SOLUSDT" style cache key, retained from the Binance
     * era) -> CoinGecko id via the coin lists. Null when the coin
     * has no CoinGecko listing (EURC) or is unknown.
     */
    private fun cgIdForPair(pair: String): String? {
        val symbol = pair.removeSuffix("USDT")
        val coin = effectiveChartCoins().firstOrNull {
            it.symbol.equals(symbol, ignoreCase = true)
        } ?: SendCoins.firstOrNull { it.symbol.equals(symbol, ignoreCase = true) }
        return coin?.cg?.takeIf { it.isNotEmpty() }
    }

    private fun cgPriceTicker(pair: String, node: JSONObject?): Ticker? {
        val price = node?.optDouble("usd", 0.0) ?: return null
        if (price <= 0.0) return null
        return Ticker(
            symbol = pair,
            price = price,
            changePct = node.optDouble("usd_24h_change", 0.0),
        )
    }

    suspend fun ticker24h(pair: String): Ticker? = withContext(Dispatchers.IO) {
        tickerCache[pair]?.let { (ticker, at) ->
            if (System.currentTimeMillis() - at < 30_000) return@withContext ticker
        }
        val cgId = cgIdForPair(pair)
        val ticker = if (cgId != null) {
            val json = getJson(
                "$CG_BASE/simple/price?ids=$cgId&vs_currencies=usd&include_24hr_change=true",
            )
            cgPriceTicker(pair, json?.optJSONObject(cgId))
        } else {
            null
        }
        // No CoinGecko listing (EURC): CoinGecko OnChain price by mint.
        val resolved = ticker ?: sendMint(pair.removeSuffix("USDT"))?.let { mint ->
            onchainPrice(mint)?.let {
                Ticker(symbol = pair, price = it.price, changePct = it.changePct)
            }
        }
        if (resolved != null) {
            tickerCache[pair] = resolved to System.currentTimeMillis()
        }
        resolved
    }

    /** All chart coins' 24h tickers in two batch calls. */
    private var cgSearchCache: Pair<String, List<CgSearchCoin>>? = null

    /**
     * CoinGecko coin search for the More-sheet coin search
     * (owner request: search/list via CoinGecko). Public search
     * endpoint, debounced by the caller and cached per query for
     * the process (last query only — rate limits are tight
     * unauthenticated). Empty on failure.
     */
    suspend fun coinGeckoSearch(query: String): List<CgSearchCoin> =
        withContext(Dispatchers.IO) {
            val q = query.trim().lowercase()
            if (q.isEmpty()) return@withContext emptyList()
            cgSearchCache?.let { cached ->
                if (cached.first == q) return@withContext cached.second
            }
            val json = getJson(
                "$CG_BASE/search?query=" +
                    URLEncoder.encode(q, "UTF-8"),
            ) ?: return@withContext emptyList()
            val coins = json.optJSONArray("coins") ?: return@withContext emptyList()
            val out = ArrayList<CgSearchCoin>()
            for (index in 0 until coins.length()) {
                val entry = coins.optJSONObject(index) ?: continue
                val id = entry.optString("id")
                val symbol = entry.optString("symbol").uppercase()
                if (id.isEmpty() || symbol.isEmpty()) continue
                out += CgSearchCoin(
                    id = id,
                    name = entry.optString("name").ifEmpty { symbol },
                    symbol = symbol,
                    image = entry.optString("thumb"),
                )
            }
            cgSearchCache = q to out
            out
        }

    /**
     * All chart coins' tickers in ONE CoinGecko simple-price call
     * (ids joined), keyed by pair — the same map shape callers
     * used with the old Binance batch. Also seeds the per-pair
     * ticker cache so single-ticker reads right after are free.
     */
    suspend fun allTickers(): Map<String, Ticker> = withContext(Dispatchers.IO) {
        val coins = effectiveChartCoins().filter { it.cg.isNotEmpty() }
        if (coins.isEmpty()) return@withContext emptyMap()
        val ids = coins.joinToString(",") { it.cg }
        val json = getJson(
            "$CG_BASE/simple/price?ids=$ids&vs_currencies=usd&include_24hr_change=true",
        ) ?: return@withContext emptyMap()
        val now = System.currentTimeMillis()
        val out = HashMap<String, Ticker>()
        for (coin in coins) {
            val ticker = cgPriceTicker(coin.pair, json.optJSONObject(coin.cg)) ?: continue
            out[coin.pair] = ticker
            tickerCache[coin.pair] = ticker to now
        }
        out
    }

    /**
     * Chart candles from CoinGecko market_chart (the OHLC endpoint
     * returns 404 on the public API — verified live). Price points
     * become directional candles (open = previous close), windowed
     * to the requested span and downsampled to [limit]. Cached 60s
     * per (coin, bucket); stale data is served on fetch failure.
     * Signature kept: [pair] is the coin's symbol+USDT key.
     */
    suspend fun klines(pair: String, interval: String, limit: Int): List<Candle> =
        withContext(Dispatchers.IO) {
            val cgId = cgIdForPair(pair) ?: return@withContext emptyList()
            val intervalMinutes = when (interval) {
                "1m" -> 1.0
                "5m" -> 5.0
                "15m" -> 15.0
                "1h" -> 60.0
                "4h" -> 240.0
                "1d" -> 1440.0
                "1w" -> 10080.0
                "1M" -> 43200.0
                else -> 1440.0
            }
            val spanDays = (intervalMinutes * limit / 1440.0).coerceAtLeast(1.0)
            val bucket = if (spanDays > 365.0) {
                -1
            } else {
                listOf(1, 7, 30, 90, 180, 365).firstOrNull { it >= spanDays } ?: 365
            }
            val now = System.currentTimeMillis()

            // Keep only the requested span ending at the last point,
            // then downsample evenly to the requested count.
            fun sample(points: List<Candle>): List<Candle> {
                if (points.isEmpty()) return points
                val spanMs = (intervalMinutes * limit * 60_000).toLong()
                val windowStart = points.last().time - spanMs
                val windowed = if (spanMs > 0) points.filter { it.time >= windowStart } else points
                val inset = if (windowed.size > 1) windowed else points
                if (inset.size <= limit || limit <= 0) return inset
                val stride = kotlin.math.ceil(inset.size.toDouble() / limit).toInt()
                val picked = inset.filterIndexed { index, _ -> index % stride == 0 }
                val withLast =
                    if (picked.lastOrNull() != inset.lastOrNull()) picked + inset.last() else picked
                return withLast.takeLast(limit)
            }

            val staleCandles = ohlcCache[cgId to bucket]?.first
            ohlcCache[cgId to bucket]?.let { (candles, at) ->
                if (now - at < 60_000) return@withContext sample(candles)
            }

            val daysParam = if (bucket == -1) "max" else bucket.toString()
            val json = getJson(
                "$CG_BASE/coins/$cgId/market_chart?vs_currency=usd&days=$daysParam",
            ) ?: return@withContext staleCandles?.let { sample(it) } ?: emptyList()
            val prices = json.optJSONArray("prices")
                ?: return@withContext staleCandles?.let { sample(it) } ?: emptyList()
            val out = ArrayList<Candle>(prices.length())
            var prevClose = 0.0
            for (index in 0 until prices.length()) {
                val point = prices.optJSONArray(index) ?: continue
                if (point.length() < 2) continue
                val price = point.optDouble(1, 0.0)
                if (price <= 0.0) continue
                val open = if (prevClose > 0.0) prevClose else price
                out += Candle(
                    time = point.optLong(0),
                    open = open,
                    high = maxOf(open, price),
                    low = minOf(open, price),
                    close = price,
                )
                prevClose = price
            }
            if (out.isEmpty()) {
                return@withContext staleCandles?.let { sample(it) } ?: emptyList()
            }
            ohlcCache[cgId to bucket] = out to now
            sample(out)
        }

    /**
     * USD prices for tokens with no CoinGecko coin listing (EURC),
     * keyed by mint, from CoinGecko's OnChain tokens endpoint
     * (via the zen-prices worker) — fallback only; everything
     * with a CoinGecko id goes through simple/price above.
     * Cached 30s like the CG tickers; unknown/failed mints absent.
     */
    suspend fun onchainPrices(mints: List<String>): Map<String, Ticker> =
        withContext(Dispatchers.IO) {
            val wanted = mints.filter { it.isNotEmpty() }.distinct()
            if (wanted.isEmpty()) return@withContext emptyMap()
            val now = System.currentTimeMillis()
            val out = HashMap<String, Ticker>()
            val stale = ArrayList<String>()
            for (mint in wanted) {
                val hit = onchainCache[mint]
                if (hit != null && now - hit.second < 30_000) {
                    out[mint] = hit.first
                } else {
                    stale += mint
                }
            }
            if (stale.isEmpty()) return@withContext out
            for (mint in stale) {
                val info = onchainInfo(mint) ?: continue
                val price = info.priceUsd ?: continue
                if (price <= 0.0) continue
                val ticker = Ticker(
                    symbol = mint,
                    price = price,
                    changePct = info.change24h ?: 0.0,
                )
                out[mint] = ticker
                onchainCache[mint] = ticker to now
            }
            out
        }

    suspend fun onchainPrice(mint: String): Ticker? = onchainPrices(listOf(mint))[mint]

    /** What the CoinGecko OnChain token endpoints tell us about a mint. */
    internal data class OnchainToken(
        val symbol: String? = null,
        val name: String? = null,
        val imageUrl: String? = null,
        val priceUsd: Double? = null,
        val change24h: Double? = null,
    )

    /**
     * CoinGecko OnChain token info by Solana mint, through the
     * zen-prices worker: `/onchain/networks/solana/tokens/<mint>`
     * for price/symbol, topped up from `.../<mint>/info` (name/
     * logo) when the first answer lacks them — the same two calls
     * ZenLauncher's WalletData makes. Null only when both calls
     * fail; a token CoinGecko does not know answers empty fields.
     */
    suspend fun onchainInfo(
        mint: String,
        network: String = "solana",
    ): OnchainToken? = withContext(Dispatchers.IO) {
        if (mint.isEmpty()) return@withContext null
        val base = parseOnchainToken(
            getJson("$CG_BASE/onchain/networks/$network/tokens/$mint"),
        )
        if (base != null && !base.symbol.isNullOrEmpty() && !base.imageUrl.isNullOrEmpty()) {
            return@withContext base
        }
        val info = parseOnchainToken(
            getJson("$CG_BASE/onchain/networks/$network/tokens/$mint/info"),
        )
        when {
            base == null -> info
            info == null -> base
            else -> OnchainToken(
                symbol = info.symbol ?: base.symbol,
                name = info.name ?: base.name,
                imageUrl = info.imageUrl ?: base.imageUrl,
                priceUsd = info.priceUsd ?: base.priceUsd,
                change24h = info.change24h ?: base.change24h,
            )
        }
    }

    /**
     * Resolves a searched CoinGecko coin id to its Solana mint +
     * decimals from the coin detail (`platforms` /
     * `detail_platforms`), the allowlisted `/coins/<id>` route.
     * The detail's own symbol must match [symbol] — a mismatch
     * (or a coin with no Solana platform) returns null and the
     * coin stays chart/alerts-only instead of guessing a mint.
     */
    suspend fun coinMintInfo(cgId: String, symbol: String): Pair<String, Int>? =
        withContext(Dispatchers.IO) {
            if (cgId.isEmpty()) return@withContext null
            val json = getJson("$CG_BASE/coins/$cgId") ?: return@withContext null
            if (!json.optString("symbol").equals(symbol, ignoreCase = true)) {
                return@withContext null
            }
            val mint = json.optJSONObject("platforms")
                ?.optString("solana")?.takeIf { it.isNotEmpty() }
                ?: return@withContext null
            val detail = json.optJSONObject("detail_platforms")?.optJSONObject("solana")
            val decimals = if (detail != null && detail.has("decimal_place")) {
                detail.optInt("decimal_place", 9)
            } else {
                9
            }
            mint to decimals
        }

    /** Security/holder fields from CoinGecko's OnChain token info. */
    internal data class TokenChecks(
        val mintAuthority: String? = null,
        val freezeAuthority: String? = null,
        val honeypot: Boolean? = null,
        val gtScore: Double? = null,
        val devHoldingPct: Double? = null,
        val holdersCount: Int? = null,
        val top10Pct: Double? = null,
    )

    /** The largest pool for a token (CoinGecko OnChain pools). */
    internal data class TopPool(
        val name: String? = null,
        val reserveUsd: Double? = null,
        val createdAt: String? = null,
        val buys24h: Int? = null,
        val sells24h: Int? = null,
        val volume24hUsd: Double? = null,
    )

    private val tokenChecksCache = HashMap<String, Pair<TokenChecks, Long>>()
    private val topPoolCache = HashMap<String, Pair<TopPool, Long>>()

    /**
     * Token security + holder concentration for one mint from
     * CoinGecko's OnChain token info (`.../tokens/<mint>/info`):
     * mint/freeze authority state, honeypot flag, GT score,
     * developer holding, holder count and top-10 share. Cached
     * 10 minutes; failures are not cached (next expand retries).
     */
    suspend fun tokenChecks(mint: String): TokenChecks? =
        withContext(Dispatchers.IO) {
            if (mint.isEmpty()) return@withContext null
            val now = System.currentTimeMillis()
            tokenChecksCache[mint]?.let { (cached, at) ->
                if (now - at < 600_000) return@withContext cached
            }
            val attrs = getJson(
                "$CG_BASE/onchain/networks/solana/tokens/$mint/info",
            )?.optJSONObject("data")?.optJSONObject("attributes")
                ?: return@withContext null
            val holders = attrs.optJSONObject("holders")
            val distribution = holders?.optJSONObject("distribution_percentage")
            val honeypot = when (val v = attrs.opt("is_honeypot")) {
                is Boolean -> v
                is String -> if (v.equals("true", ignoreCase = true)) true else null
                else -> null
            }
            val checks = TokenChecks(
                mintAuthority = attrs.stringOrNull("mint_authority"),
                freezeAuthority = attrs.stringOrNull("freeze_authority"),
                honeypot = honeypot,
                gtScore = attrs.doubleOrNull("gt_score"),
                devHoldingPct = attrs.doubleOrNull("developer_holding_percentage"),
                holdersCount = holders?.doubleOrNull("count")?.toInt(),
                top10Pct = distribution?.doubleOrNull("top_10"),
            )
            tokenChecksCache[mint] = checks to now
            checks
        }

    /**
     * The token's top pool from CoinGecko's OnChain pools endpoint
     * (`.../tokens/<mint>/pools`, ranked by liquidity/volume):
     * name, reserve liquidity, creation time, 24h buy/sell counts
     * and volume. Cached 10 minutes; failures are not cached.
     */
    suspend fun topPool(mint: String): TopPool? = withContext(Dispatchers.IO) {
        if (mint.isEmpty()) return@withContext null
        val now = System.currentTimeMillis()
        topPoolCache[mint]?.let { (cached, at) ->
            if (now - at < 600_000) return@withContext cached
        }
        val attrs = getJson(
            "$CG_BASE/onchain/networks/solana/tokens/$mint/pools",
        )?.optJSONArray("data")?.optJSONObject(0)?.optJSONObject("attributes")
            ?: return@withContext null
        val h24 = attrs.optJSONObject("transactions")?.optJSONObject("h24")
        val pool = TopPool(
            name = attrs.stringOrNull("name"),
            reserveUsd = attrs.doubleOrNull("reserve_in_usd"),
            createdAt = attrs.stringOrNull("pool_created_at"),
            buys24h = h24?.doubleOrNull("buys")?.toInt(),
            sells24h = h24?.doubleOrNull("sells")?.toInt(),
            volume24hUsd = attrs.optJSONObject("volume_usd")?.doubleOrNull("h24"),
        )
        topPoolCache[mint] = pool to now
        pool
    }

    /**
     * Reads one OnChain token answer ({ data: { attributes } }).
     * Field names differ a little between the token and info
     * endpoints and between plans, so every read is forgiving
     * (string or number) — the ZenLauncher parsePrice approach.
     */
    private fun parseOnchainToken(root: JSONObject?): OnchainToken? {
        val attrs = root?.optJSONObject("data")?.optJSONObject("attributes")
            ?: return null
        val change = attrs.optJSONObject("price_change_percentage")?.doubleOrNull("h24")
            ?: attrs.doubleOrNull("price_change_percentage_24h")
            ?: attrs.doubleOrNull("price_change_percentage")
        return OnchainToken(
            symbol = attrs.stringOrNull("symbol"),
            name = attrs.stringOrNull("name"),
            imageUrl = attrs.stringOrNull("image_url")
                ?: attrs.optJSONObject("image")?.stringOrNull("small")
                ?: attrs.optJSONObject("image")?.stringOrNull("thumb")
                ?: attrs.optJSONObject("image")?.stringOrNull("large"),
            priceUsd = attrs.doubleOrNull("price_usd") ?: attrs.doubleOrNull("price"),
            change24h = change,
        )
    }

    private fun JSONObject.stringOrNull(key: String): String? {
        if (!has(key) || isNull(key)) return null
        return optString(key).takeIf { it.isNotBlank() && it != "null" }
    }

    private fun JSONObject.doubleOrNull(key: String): Double? {
        if (!has(key) || isNull(key)) return null
        val value = opt(key)
        return if (value is Number) value.toDouble()
        else (value as? String)?.toDoubleOrNull()
    }

    private fun getJson(url: String): JSONObject? = try {
        JSONObject(httpGet(url))
    } catch (e: Exception) {
        null
    }

    private fun getJsonArray(url: String): JSONArray? = try {
        JSONArray(httpGet(url))
    } catch (e: Exception) {
        null
    }

    private fun httpGet(url: String): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            connection.setRequestProperty("Accept", "application/json")
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw IllegalStateException("http $code")
            return text
        } finally {
            connection.disconnect()
        }
    }

    private fun httpGetBytes(url: String): ByteArray {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            val code = connection.responseCode
            if (code !in 200..299) throw IllegalStateException("http $code")
            return connection.inputStream.use { it.readBytes() }
        } finally {
            connection.disconnect()
        }
    }
}

/**
 * Chart ranges as the HTML defines them, plus 5Y (owner request).
 * Served from CoinGecko OHLC/market-chart in MarketData.klines;
 * intervals below are the legacy Binance names kept as range keys.
 */
internal enum class ChartRange(val label: String, val interval: String, val limit: Int, val liveMs: Long) {
    LIVE("LIVE", "1m", 60, 5_000),
    D1("1D", "15m", 96, 10_000),
    W1("1W", "1h", 168, 15_000),
    M1("1M", "4h", 180, 30_000),
    Y1("1Y", "1d", 365, 60_000),
    Y5("5Y", "1M", 60, 60_000),
    ALL("ALL", "1w", 1000, 60_000),
}
