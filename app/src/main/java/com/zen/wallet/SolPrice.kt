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
import java.net.HttpURLConnection
import java.net.URL

/**
 * The live USD price of one SOL, used to value the balance the
 * Receive pill shows. Public CoinGecko endpoint, the same one the
 * HTML falls back to — if it cannot answer, the value is simply
 * omitted rather than guessed.
 */
object SolPrice {

    // Via the owner's zen-prices worker (key server-side): the
    // public host rate-limits unauthenticated calls quickly.
    private const val URL_PRICE =
        "https://zen-prices.suvo-uio.workers.dev/simple/price?ids=solana&vs_currencies=usd"
    private const val CACHE_MS = 60_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private var fetchedAt = 0L

    private val _usd = MutableStateFlow<Double?>(null)
    val usd: StateFlow<Double?> = _usd

    fun refresh(force: Boolean = false) {
        if (!force && job?.isActive == true) return
        if (!force && System.currentTimeMillis() - fetchedAt < CACHE_MS) return

        job = scope.launch {
            try {
                val price = fetch()
                if (price != null && price > 0) {
                    _usd.value = price
                    fetchedAt = System.currentTimeMillis()
                }
            } catch (e: Exception) {
                // Keep the last known price; the UI hides the value
                // when there is none.
            }
        }
    }

    private fun fetch(): Double? {
        val connection = URL(URL_PRICE).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "GET"
            connection.connectTimeout = 8_000
            connection.readTimeout = 8_000
            connection.setRequestProperty("Accept", "application/json")

            val code = connection.responseCode
            if (code !in 200..299) throw IOException("price $code")
            val text = connection.inputStream.bufferedReader().use { it.readText() }
            return JSONObject(text).optJSONObject("solana")?.optDouble("usd")
        } finally {
            connection.disconnect()
        }
    }

    fun formatUsd(value: Double): String {
        val symbols = java.text.DecimalFormatSymbols(java.util.Locale.US)
        val format = java.text.DecimalFormat("$#,##0.00", symbols)
        return format.format(value)
    }
}
