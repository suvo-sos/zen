package com.zen.wallet

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.IOException
import java.math.BigDecimal
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.DecimalFormat

/**
 * The connected account's real SOL balance. Mainnet comes from
 * CoinGecko's Wallet API (native balances, via the zen-prices
 * worker); Devnet keeps the cluster JSON-RPC (`getBalance`)
 * because CoinGecko's wallet/onchain APIs are mainnet-only —
 * there is no Devnet endpoint to call. Nothing is estimated or
 * made up: while it loads the UI shows "…", and if the call
 * fails it shows "—" rather than an invented number.
 */
object SolanaBalance {

    data class State(
        val address: String? = null,
        val network: SolanaNetwork? = null,
        val lamports: Long? = null,
        val loading: Boolean = false,
        val error: Boolean = false,
    ) {
        val text: String
            get() = when {
                loading && lamports == null -> "\u2026"
                error && lamports == null -> "\u2014"
                lamports != null -> formatSol(lamports)
                else -> "\u2014"
            }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    fun refresh(address: String?, network: SolanaNetwork) {
        job?.cancel()
        if (address == null) {
            _state.value = State(network = network)
            return
        }
        val previous = _state.value
        _state.value = State(
            address = address,
            network = network,
            lamports = if (previous.address == address) previous.lamports else null,
            loading = true,
        )
        job = scope.launch {
            _state.value = try {
                State(address = address, network = network, lamports = fetch(address, network))
            } catch (e: Exception) {
                State(address = address, network = network, error = true)
            }
        }
    }

    /** One-shot balance read for callers that need the value now
     * (the portfolio-value alert check), not the UI state flow. */
    suspend fun fetchLamports(address: String, network: SolanaNetwork): Long? =
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            runCatching { fetch(address, network) }.getOrNull()
        }

    private fun fetch(address: String, network: SolanaNetwork): Long =
        if (network == SolanaNetwork.Mainnet) {
            fetchCoinGeckoLamports(address)
        } else {
            fetchRpcLamports(address, network)
        }

    /**
     * Mainnet SOL balance from CoinGecko's Wallet API (native
     * balances for the wallet, via the zen-prices worker). The
     * SOL entry's balance converted to lamports; no SOL entry in
     * the answer means no native holding, i.e. 0.
     */
    private fun fetchCoinGeckoLamports(address: String): Long {
        val url = "https://zen-prices.suvo-uio.workers.dev/onchain/wallets/" +
            URLEncoder.encode(address, "UTF-8") +
            "/balances?networks=solana&token_type=native&per_page=10"
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "GET"
            connection.connectTimeout = 8_000
            connection.readTimeout = 12_000
            connection.setRequestProperty("Accept", "application/json")
            val code = connection.responseCode
            val stream =
                if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw IOException("wallet balances $code")

            val attrs = JSONObject(text).optJSONObject("data")
                ?.optJSONObject("attributes")
                ?: throw IOException("wallet balances shape")
            val balances = attrs.optJSONArray("balances") ?: return 0L
            for (i in 0 until balances.length()) {
                val entry = balances.optJSONObject(i) ?: continue
                val isSol = entry.optString("token_type") == "native" ||
                    entry.optString("address") == SOL_MINT ||
                    entry.optString("coingecko_coin_id") == "solana"
                if (!isSol) continue
                val decimals = entry.optInt("decimals", 9)
                val balance = entry.optString("balance")
                    .takeIf { it.isNotBlank() && it != "null" }
                val raw = entry.optString("balance_raw")
                    .takeIf { it.isNotBlank() && it != "null" }
                return when {
                    balance != null -> BigDecimal(balance)
                        .movePointRight(9).toBigInteger().toLong()
                    raw != null -> BigDecimal(raw)
                        .movePointRight(9 - decimals).toBigInteger().toLong()
                    else -> throw IOException("wallet balances fields")
                }
            }
            return 0L
        } finally {
            connection.disconnect()
        }
    }

    private const val SOL_MINT = "So11111111111111111111111111111111111111112"

    /** Devnet balance straight from the cluster RPC (`getBalance`). */
    private fun fetchRpcLamports(address: String, network: SolanaNetwork): Long {
        val body = JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", 1)
            .put("method", "getBalance")
            .put(
                "params",
                org.json.JSONArray()
                    .put(address)
                    .put(JSONObject().put("commitment", "confirmed")),
            )
            .toString()

        val connection = URL(network.rpcUrl).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 8_000
            connection.readTimeout = 8_000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("Accept", "application/json")
            connection.outputStream.use { it.write(body.toByteArray()) }

            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw IOException("rpc $code")

            val json = JSONObject(text)
            if (json.has("error")) throw IOException("rpc error")
            return json.getJSONObject("result").getLong("value")
        } finally {
            connection.disconnect()
        }
    }

    fun formatSol(lamports: Long): String {
        val sol = lamports / 1_000_000_000.0
        val format = if (sol >= 1_000) {
            DecimalFormat("#,##0.###")
        } else {
            DecimalFormat("0.######")
        }
        return format.format(sol) + " SOL"
    }
}
