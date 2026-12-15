package com.zen.island

import com.zen.wallet.SolanaNetwork
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.OffsetDateTime
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * The connected wallet's recent swaps, behind the Jupiter-connect
 * opt-in (JupiterPrefs). Jupiter has no account to "connect": the
 * wallet address is the only input needed.
 *
 * Mainnet comes from CoinGecko's Wallet API trades (via the
 * zen-prices worker): every DEX swap for the wallet in the last
 * 30 days, newest first — no per-transaction RPC parsing, and
 * the 60s cache makes the monitor's 20s poll cheap. Devnet keeps
 * the original read: recent signatures scanned on the cluster RPC
 * for transactions invoking a Jupiter-family aggregator program,
 * legs from pre/post token balance deltas (travel-mint hops net
 * to zero), native SOL from the lamport delta. CoinGecko's
 * wallet/onchain APIs are mainnet-only, so Devnet has no
 * CoinGecko endpoint to call.
 */
internal data class JupiterTrade(
    val signature: String,
    val atMillis: Long,
    val success: Boolean,
    val inLabel: String,
    val outLabel: String,
    val inAmount: String,
    val outAmount: String,
)

internal object JupiterTrades {

    /**
     * Jupiter's on-chain aggregator programs. The live v6 router is
     * `JUP6…tLUZoi5QNyVTaV4` (confirmed against Jupiter's own
     * /swap-instructions response); the previously hardcoded
     * `JUP6…HV6iQAV3W3iLows` was a wrong suffix — that account does
     * not exist on mainnet, so no swap was ever detected. Keep this
     * a set so a future router ID can be added without breaking
     * older history.
     */
    private val JUPITER_PROGRAMS = setOf(
        // Live v6 aggregator router.
        "JUP6LkbZbjS1jKKwapdHNy74zcZ3tLUZoi5QNyVTaV4",
        // Legacy Jupiter router (older history still settles here).
        "JUP4Fb2cqiRUcaTHdrPC8h2gNsA2ETXiPDD33WcGuJB",
        // Dflow aggregator: Jupiter Ultra/RFQ orders settle through
        // it, so swaps placed from Jupiter's own UI can invoke only
        // this program. Both IDs verified executable on mainnet.
        "DF1ow4tspfHX9JwWJsAb9epbkA8hmpSEAtxXy1V27QBH",
    )
    private const val WSOL_MINT = "So11111111111111111111111111111111111111112"

    /** CoinGecko Wallet API trades route, via the zen-prices worker. */
    private const val CG_WALLET_TRADES =
        "https://zen-prices.suvo-uio.workers.dev/onchain/networks/solana/wallets/"

    /** One CoinGecko wallet trade, before symbol resolution. */
    private data class CgTrade(
        val signature: String,
        val atMillis: Long,
        val inMint: String,
        val outMint: String,
        val inAmount: String,
        val outAmount: String,
    )

    // address -> (trades to fetchedAt); 60s so the monitor's 20s
    // poll and its per-signature parses share one upstream fetch
    // (and the worker's own 60s edge cache backs that).
    private var cgTradesCache: Pair<String, Pair<List<CgTrade>, Long>>? = null
    private val cgCacheLock = Any()

    private val KNOWN_SYMBOLS = mapOf(
        WSOL_MINT to "SOL",
        "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v" to "USDC",
        "Es9vMFrzaCERmJfrF4H2FYD4KCoNkY11McCe8BenwNYB" to "USDT",
        "HzwqbKZw8HxMN6bF2yFZNrht3c2iXXzpKcFu7uBEDKtr" to "EURC",
        "2u1tszSeqZ3qBWF3uNGPFc8TzMk2tdiwknnRMWGWjGWH" to "USDG",
    )

    private val symbolCache = HashMap<String, String>()

    /** One recent signature (newest-first lists come from RPC). */
    internal data class SigEntry(val signature: String, val blockTimeSec: Long)

    /**
     * Recent signatures for [address] — the monitor's cheap poll.
     * Null on RPC failure (distinct from a genuinely empty list,
     * so the monitor can surface an error instead of "no trades").
     */
    suspend fun signatures(
        address: String,
        network: SolanaNetwork,
        limit: Int = 100,
    ): List<SigEntry>? = withContext(Dispatchers.IO) {
        // Mainnet: CoinGecko wallet trades stand in for the
        // signature scan (signature = tx hash, newest first).
        if (network == SolanaNetwork.Mainnet) {
            return@withContext cgTrades(address)
                ?.take(limit)
                ?.map { SigEntry(it.signature, it.atMillis / 1000) }
        }
        runCatching {
            val sigParams = JSONArray()
                .put(address)
                .put(JSONObject().put("limit", limit).put("commitment", "confirmed"))
            val sigs = rpcResult(network.rpcUrl, "getSignaturesForAddress", sigParams)
                as? JSONArray ?: return@runCatching emptyList()
            val out = ArrayList<SigEntry>(sigs.length())
            for (i in 0 until sigs.length()) {
                val entry = sigs.optJSONObject(i) ?: continue
                val signature = entry.optString("signature")
                if (signature.isEmpty()) continue
                out.add(SigEntry(signature, entry.optLong("blockTime", 0)))
            }
            out
        }.getOrNull()
    }

    /** Full trade parse for one signature; null when not a Jupiter swap. */
    suspend fun tradeForSignature(
        entry: SigEntry,
        address: String,
        network: SolanaNetwork,
    ): RawTrade? = withContext(Dispatchers.IO) {
        // Mainnet: the trade CoinGecko already listed for this
        // signature — no per-transaction fetch needed.
        if (network == SolanaNetwork.Mainnet) {
            val trade = cgTrades(address)
                ?.firstOrNull { it.signature == entry.signature }
                ?: return@withContext null
            return@withContext RawTrade(
                signature = trade.signature,
                atMillis = trade.atMillis,
                success = true,
                inMint = trade.inMint,
                outMint = trade.outMint,
                inAmount = trade.inAmount,
                outAmount = trade.outAmount,
            )
        }
        // Devnet: newest formats first (v1-capable), then v0;
        // jsonParsed encoding with plain "json" fallback.
        // Meta/balances have the same shape in every combination.
        for (version in listOf(1, 0)) {
            for (encoding in listOf("jsonParsed", "json")) {
                val tx = try {
                    val txParams = JSONArray()
                        .put(entry.signature)
                        .put(
                            JSONObject()
                                .put("encoding", encoding)
                                .put("commitment", "confirmed")
                                .put("maxSupportedTransactionVersion", version),
                        )
                    rpcResult(network.rpcUrl, "getTransaction", txParams) as? JSONObject
                } catch (e: Exception) {
                    null
                } ?: continue
                return@withContext parseTrade(tx, address, entry.signature, entry.blockTimeSec)
            }
        }
        null
    }

    suspend fun tradesFromSignatures(
        entries: List<SigEntry>,
        address: String,
        network: SolanaNetwork,
        limit: Int = 20,
    ): List<JupiterTrade> = coroutineScope {
        // Parse in small parallel batches (5 at a time): sequential
        // parsing of 40 txs on the public RPC took long enough to
        // look like Connect did nothing. Order is preserved.
        val semaphore = Semaphore(5)
        val deferred = entries.map { entry ->
            async(Dispatchers.IO) {
                semaphore.withPermit {
                    withTimeoutOrNull(15_000) {
                        tradeForSignature(entry, address, network)
                    }
                }
            }
        }
        val raw = deferred.awaitAll().filterNotNull()
        if (raw.isEmpty()) return@coroutineScope emptyList()
        // Mint → symbol for tokens we do not know by heart, from
        // CoinGecko's OnChain token endpoint. Without it a swap leg
        // printed a truncated mint address instead of a name.
        val unknown = raw.flatMap { listOf(it.inMint, it.outMint) }
            .filter { it.isNotEmpty() && it !in KNOWN_SYMBOLS }
            .distinct()
        val resolved = resolveSymbols(unknown)
        raw.map { trade ->
            JupiterTrade(
                signature = trade.signature,
                atMillis = trade.atMillis,
                success = trade.success,
                inLabel = symbolForMint(trade.inMint, resolved),
                outLabel = if (trade.outMint.isEmpty()) "" else
                    symbolForMint(trade.outMint, resolved),
                inAmount = trade.inAmount,
                outAmount = trade.outAmount,
            )
        }.take(limit)
    }

    suspend fun recentTrades(
        address: String,
        network: SolanaNetwork,
        limit: Int = 15,
    ): List<JupiterTrade> = tradesFromSignatures(
        (signatures(address, network, 100) ?: emptyList()).take(40),
        address,
        network,
        limit,
    )

    private data class TokenDelta(val raw: BigInteger, val decimals: Int)

    /**
     * A parsed swap before symbol resolution: legs are mints, so the
     * page can name tokens it has never seen (pump.fun coins etc.)
     * through CoinGecko's OnChain token endpoint.
     */
    internal data class RawTrade(
        val signature: String,
        val atMillis: Long,
        val success: Boolean,
        val inMint: String,
        val outMint: String,
        val inAmount: String,
        val outAmount: String,
    )

    private data class Leg(val mint: String, val amount: String, val approx: Double)

    private fun parseTrade(
        tx: JSONObject,
        address: String,
        signature: String,
        blockTimeSec: Long,
    ): RawTrade? {
        val meta = tx.optJSONObject("meta") ?: return null
        val success = !meta.has("err") || meta.isNull("err")
        val message = tx.optJSONObject("transaction")?.optJSONObject("message")
            ?: return null
        val keys = message.optJSONArray("accountKeys") ?: return null
        var walletIndex = -1
        for (i in 0 until keys.length()) {
            val entry = keys.opt(i)
            val pubkey = when (entry) {
                is JSONObject -> entry.optString("pubkey")
                is String -> entry
                else -> ""
            }
            if (pubkey == address) {
                walletIndex = i
                break
            }
        }
        if (walletIndex < 0) return null
        val instructions = message.optJSONArray("instructions") ?: return null
        // jsonParsed instructions carry programId; plain-json ones
        // carry programIdIndex into accountKeys.
        fun programIdOf(ix: JSONObject): String {
            val direct = ix.optString("programId")
            if (direct.isNotEmpty()) return direct
            val index = ix.optInt("programIdIndex", -1)
            if (index !in 0 until keys.length()) return ""
            return when (val entry = keys.opt(index)) {
                is JSONObject -> entry.optString("pubkey")
                is String -> entry
                else -> ""
            }
        }
        fun containsJupiter(list: JSONArray): Boolean {
            for (i in 0 until list.length()) {
                val ix = list.optJSONObject(i) ?: continue
                if (programIdOf(ix) in JUPITER_PROGRAMS) return true
            }
            return false
        }
        var hasJupiter = containsJupiter(instructions)
        if (!hasJupiter) {
            // CPI-routed Jupiter calls (e.g. filled via another
            // program) only show up in inner instructions.
            val inners = meta.optJSONArray("innerInstructions")
            if (inners != null) {
                for (g in 0 until inners.length()) {
                    val inner = inners.optJSONObject(g)?.optJSONArray("instructions")
                        ?: continue
                    if (containsJupiter(inner)) {
                        hasJupiter = true
                        break
                    }
                }
            }
        }
        if (!hasJupiter) return null

        // preTokenBalances/postTokenBalances entries carry the token
        // ACCOUNT's index plus the owning wallet; filter by owner,
        // not by accountIndex (that is the token account, never the
        // wallet, so the old accountIndex check dropped every token
        // leg and left swaps as bare "Swap" → "").
        fun walletTokenMap(key: String): Map<String, TokenDelta> {
            val arr = meta.optJSONArray(key) ?: return emptyMap()
            val out = HashMap<String, TokenDelta>()
            for (i in 0 until arr.length()) {
                val e = arr.optJSONObject(i) ?: continue
                val owner = e.optString("owner")
                val matches = if (owner.isNotEmpty()) {
                    owner == address
                } else {
                    val tokenAccountIndex = e.optInt("accountIndex", -1)
                    tokenAccountIndex == walletIndex
                }
                if (!matches) continue
                val mint = e.optString("mint")
                if (mint.isEmpty()) continue
                val ui = e.optJSONObject("uiTokenAmount") ?: continue
                val raw = ui.optString("amount").toBigIntegerOrNull() ?: continue
                val decimals = ui.optInt("decimals", 0)
                val prev = out[mint]
                out[mint] = TokenDelta(
                    raw = (prev?.raw ?: BigInteger.ZERO) + raw,
                    decimals = decimals,
                )
            }
            return out
        }

        val pre = walletTokenMap("preTokenBalances")
        val post = walletTokenMap("postTokenBalances")
        val spent = ArrayList<Leg>()
        val received = ArrayList<Leg>()
        for (mint in (pre.keys + post.keys)) {
            val delta = (post[mint]?.raw ?: BigInteger.ZERO) -
                (pre[mint]?.raw ?: BigInteger.ZERO)
            if (delta == BigInteger.ZERO) continue
            val decimals = post[mint]?.decimals ?: pre[mint]?.decimals ?: 0
            val amount = formatAmount(delta.abs(), decimals)
            val leg = Leg(mint, amount, amount.toDoubleOrNull() ?: 0.0)
            if (delta < BigInteger.ZERO) spent.add(leg) else received.add(leg)
        }
        // Native SOL leg when the swap didn't use a wSOL token account.
        val preLamports = meta.optJSONArray("preBalances")?.optLong(walletIndex, 0) ?: 0
        val postLamports = meta.optJSONArray("postBalances")?.optLong(walletIndex, 0) ?: 0
        val solDelta = postLamports - preLamports
        if (spent.none { it.mint == WSOL_MINT } && solDelta < 0) {
            val amount = formatAmount(BigInteger.valueOf(-solDelta), 9)
            spent.add(Leg(WSOL_MINT, amount, amount.toDoubleOrNull() ?: 0.0))
        }
        if (received.none { it.mint == WSOL_MINT } && solDelta > 0) {
            val amount = formatAmount(BigInteger.valueOf(solDelta), 9)
            received.add(Leg(WSOL_MINT, amount, amount.toDoubleOrNull() ?: 0.0))
        }

        // A leg can split across several accounts (fee hops, wSOL
        // unwrap). Prefer a currency leg we can value (SOL/stables)
        // over a huge raw count of an unknown token, whose decimals
        // say nothing about its worth.
        fun pick(legs: List<Leg>): Leg? =
            legs.firstOrNull { it.mint in KNOWN_SYMBOLS }
                ?: legs.maxByOrNull { it.approx }

        val inLeg = pick(spent)
        val outLeg = pick(received)
        return RawTrade(
            signature = signature,
            atMillis = blockTimeSec * 1000,
            success = success,
            inMint = inLeg?.mint.orEmpty(),
            outMint = outLeg?.mint.orEmpty(),
            inAmount = inLeg?.amount.orEmpty(),
            outAmount = outLeg?.amount.orEmpty(),
        )
    }

    private fun symbolForMint(mint: String, resolved: Map<String, String> = emptyMap()): String =
        when {
            mint.isEmpty() -> ""
            KNOWN_SYMBOLS[mint] != null -> KNOWN_SYMBOLS.getValue(mint)
            resolved[mint] != null -> resolved.getValue(mint)
            else -> mint.take(4) + "…" + mint.takeLast(4)
        }

    /**
     * Real token symbols for mints we do not know, from CoinGecko's
     * OnChain token endpoint (via the zen-prices worker). Cached
     * for the process lifetime; a failed lookup just leaves the
     * mint label in place.
     */
    private suspend fun resolveSymbols(mints: List<String>): Map<String, String> =
        coroutineScope {
            val missing = mints.filter { symbolCache[it] == null }
            if (missing.isNotEmpty()) {
                val semaphore = Semaphore(4)
                missing.map { mint ->
                    async(Dispatchers.IO) {
                        semaphore.withPermit {
                            runCatching {
                                withTimeoutOrNull(8_000) {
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

    private fun formatAmount(rawAbs: BigInteger, decimals: Int): String {
        var value = BigDecimal(rawAbs).movePointLeft(decimals).stripTrailingZeros()
        if (value.scale() > 6) {
            value = value.setScale(6, RoundingMode.HALF_UP).stripTrailingZeros()
        }
        return value.toPlainString()
    }

    /**
     * Mainnet wallet trades from CoinGecko's Wallet API (via the
     * zen-prices worker), newest first over a 30-day from/to
     * window (the endpoint maximum; omitting both would mean
     * just 7 days). Cached 60s per address. Null on failure —
     * distinct from a genuinely empty list, like signatures().
     * Spent leg = from_token, received leg = to_token, for both
     * buys and sells.
     */
    private fun cgTrades(address: String): List<CgTrade>? {
        val now = System.currentTimeMillis()
        synchronized(cgCacheLock) {
            cgTradesCache?.let { (cachedAddress, cached) ->
                if (cachedAddress == address && now - cached.second < 60_000) {
                    return cached.first
                }
            }
        }
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }
        // End 2 minutes ago: CoinGecko rejects a `to` even
        // slightly in the future (clock skew) and windows over
        // exactly 30 days (verified against the live worker).
        val windowEnd = now - 120_000L
        val window = "?from=${fmt.format(Date(windowEnd - 30L * 24 * 3600 * 1000))}" +
            "&to=${fmt.format(Date(windowEnd))}&per_page=100"
        val text = getText(
            CG_WALLET_TRADES + URLEncoder.encode(address, "UTF-8") +
                "/trades" + window,
        ) ?: return null
        val data = runCatching { JSONObject(text).optJSONArray("data") }
            .getOrNull() ?: return null
        val out = ArrayList<CgTrade>()
        for (i in 0 until data.length()) {
            val attrs = data.optJSONObject(i)?.optJSONObject("attributes")
                ?: continue
            val signature = attrs.optString("tx_hash")
                .takeIf { it.isNotEmpty() } ?: continue
            val atMillis = parseCgTimestamp(attrs.optString("block_timestamp"))
                ?: continue
            out += CgTrade(
                signature = signature,
                atMillis = atMillis,
                inMint = attrs.optString("from_token_address"),
                outMint = attrs.optString("to_token_address"),
                inAmount = cleanAmount(attrs.optString("from_token_amount")),
                outAmount = cleanAmount(attrs.optString("to_token_amount")),
            )
        }
        synchronized(cgCacheLock) { cgTradesCache = address to (out to now) }
        return out
    }

    /** One GET (10s/15s timeouts); response body on 2xx, null otherwise. */
    private fun getText(url: String): String? = try {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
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

    private fun parseCgTimestamp(text: String): Long? {
        if (text.isEmpty()) return null
        runCatching { return Instant.parse(text).toEpochMilli() }
        runCatching { return OffsetDateTime.parse(text).toInstant().toEpochMilli() }
        val patterns = listOf(
            "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
        )
        for (pattern in patterns) {
            try {
                val format = SimpleDateFormat(pattern, Locale.US)
                format.timeZone = TimeZone.getTimeZone("UTC")
                format.parse(text)?.let { return it.time }
            } catch (e: Exception) {
                // try the next pattern
            }
        }
        return null
    }

    private fun cleanAmount(text: String): String = runCatching {
        BigDecimal(text).stripTrailingZeros().toPlainString()
    }.getOrDefault(text)

    /**
     * Public RPC rate-limits aggressively (429s): retry with
     * backoff before giving up, otherwise the monitor silently
     * reads as "no trades" forever.
     */
    private fun rpcResult(url: String, method: String, params: JSONArray): Any? {
        val body = JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", 1)
            .put("method", method)
            .put("params", params)
            .toString()
        var lastError: Exception? = null
        for (attempt in 0..2) {
            val connection = URL(url).openConnection() as HttpURLConnection
            try {
                connection.requestMethod = "POST"
                connection.connectTimeout = 10_000
                connection.readTimeout = 15_000
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.setRequestProperty("Accept", "application/json")
                connection.outputStream.use { it.write(body.toByteArray()) }
                val code = connection.responseCode
                val stream =
                    if (code in 200..299) connection.inputStream else connection.errorStream
                val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                if (code !in 200..299) throw IOException("rpc $code")
                val json = JSONObject(text)
                if (json.has("error")) {
                    val serverMessage = json.optJSONObject("error")
                        ?.optString("message").orEmpty()
                    throw IOException("rpc error: $serverMessage")
                }
                return if (json.isNull("result")) null else json.get("result")
            } catch (e: Exception) {
                lastError = e
                // Permanent parameter errors (unsupported version /
                // invalid param) will never succeed on retry.
                val message = e.message.orEmpty()
                if (message.contains("not supported") || message.contains("Invalid param")) {
                    break
                }
                if (attempt < 2) {
                    try {
                        Thread.sleep(700L * (attempt + 1))
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                    }
                }
            } finally {
                connection.disconnect()
            }
        }
        throw lastError ?: IOException("rpc failed")
    }
}
