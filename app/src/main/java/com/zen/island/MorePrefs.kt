package com.zen.island

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.zen.MainActivity
import com.zen.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** What the closed island shows, from the More sheet. */
internal enum class ClosedMode(val label: String) {
    Coin("Coin"),
    Balance("Balance"),
    Trade("Trade status"),
    Rotate("Rotate"),
    Alerts("Price alerts"),
    Time("Time & date"),
    Plain("Plain"),
}

/** More-sheet settings, persisted, with the defaults from the HTML. */
internal object MorePrefs {

    private const val PREFS = "zen_more"

    private val _closedMode = MutableStateFlow(ClosedMode.Coin)
    val closedMode: StateFlow<ClosedMode> = _closedMode.asStateFlow()

    private val _compactCoinId = MutableStateFlow("sol-sol")
    val compactCoinId: StateFlow<String> = _compactCoinId.asStateFlow()

    private val _hideBalance = MutableStateFlow(false)
    val hideBalance: StateFlow<Boolean> = _hideBalance.asStateFlow()

    private val _vibrateOnAlert = MutableStateFlow(true)
    val vibrateOnAlert: StateFlow<Boolean> = _vibrateOnAlert.asStateFlow()

    private val _walletName = MutableStateFlow("Suvo Main")
    val walletName: StateFlow<String> = _walletName.asStateFlow()

    private val _defaultSoundId = MutableStateFlow("chime")
    val defaultSoundId: StateFlow<String> = _defaultSoundId.asStateFlow()

    private val _likedIds = MutableStateFlow<Set<String>>(emptySet())
    val likedIds: StateFlow<Set<String>> = _likedIds.asStateFlow()

    /** Coins added from the More-sheet search (see Coins.kt). */
    private val _customCoins = MutableStateFlow<List<CustomCoin>>(emptyList())
    val customCoins: StateFlow<List<CustomCoin>> = _customCoins.asStateFlow()

    private var loaded = false

    fun load(context: Context) {
        if (loaded) return
        loaded = true
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        _closedMode.value = runCatching {
            ClosedMode.valueOf(prefs.getString("closedMode", ClosedMode.Coin.name)!!)
        }.getOrDefault(ClosedMode.Coin)
        _compactCoinId.value = prefs.getString("compactCoinId", "sol-sol") ?: "sol-sol"
        _hideBalance.value = prefs.getBoolean("hideBalance", false)
        _vibrateOnAlert.value = prefs.getBoolean("vibrateOnAlert", true)
        _walletName.value = prefs.getString("walletName", "Suvo Main") ?: "Suvo Main"
        _defaultSoundId.value = prefs.getString("defaultSoundId", "chime") ?: "chime"
        _likedIds.value = prefs.getString("likedIds", "")
            ?.split(',')?.filter { it.isNotEmpty() }?.toSet() ?: emptySet()
        _customCoins.value = prefs.getString("customCoins", "")
            ?.split('\n')
            ?.mapNotNull { line ->
                val parts = line.split('|')
                val symbol = parts.getOrNull(0)?.trim()?.uppercase().orEmpty()
                if (symbol.isEmpty()) {
                    null
                } else {
                    CustomCoin(
                        coin = ChartCoin(
                            id = "custom-" + symbol.lowercase(),
                            symbol = symbol,
                            name = parts.getOrNull(4)?.takeIf { it.isNotEmpty() } ?: symbol,
                            cg = parts.getOrNull(3)?.takeIf { it.isNotEmpty() } ?: "",
                        ),
                        mint = parts.getOrNull(1)?.takeIf { it.isNotEmpty() },
                        decimals = parts.getOrNull(2)?.toIntOrNull() ?: 9,
                    )
                }
            } ?: emptyList()
        NotificationPrefs.loadFrom(prefs)
        JupiterPrefs.loadFrom(prefs)
    }

    private fun edit(context: Context, block: (android.content.SharedPreferences.Editor) -> Unit) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.edit().apply { block(this) }.commit()
    }

    fun setClosedMode(context: Context, mode: ClosedMode) {
        _closedMode.value = mode
        edit(context) { it.putString("closedMode", mode.name) }
    }

    fun addCustomCoin(context: Context, coin: ChartCoin, mint: String?, decimals: Int) {
        if (_customCoins.value.any { it.coin.symbol.equals(coin.symbol, ignoreCase = true) }) return
        _customCoins.value = _customCoins.value + CustomCoin(coin, mint, decimals)
        persistCustomCoins(context)
    }

    fun removeCustomCoin(context: Context, symbol: String) {
        _customCoins.value = _customCoins.value.filterNot {
            it.coin.symbol.equals(symbol, ignoreCase = true)
        }
        persistCustomCoins(context)
    }

    private fun persistCustomCoins(context: Context) {
        val text = _customCoins.value.joinToString("\n") {
            "${it.coin.symbol}|${it.mint.orEmpty()}|${it.decimals}|${it.coin.cg}|${
                it.coin.name.replace("|", " ").replace("\n", " ")
            }"
        }
        edit(context) { editor ->
            if (text.isEmpty()) editor.remove("customCoins")
            else editor.putString("customCoins", text)
        }
    }

    fun setCompactCoin(context: Context, coinId: String) {
        _compactCoinId.value = coinId
        edit(context) { it.putString("compactCoinId", coinId) }
    }

    fun setHideBalance(context: Context, hide: Boolean) {
        _hideBalance.value = hide
        edit(context) { it.putBoolean("hideBalance", hide) }
    }

    fun setVibrateOnAlert(context: Context, vibrate: Boolean) {
        _vibrateOnAlert.value = vibrate
        edit(context) { it.putBoolean("vibrateOnAlert", vibrate) }
    }

    fun setWalletName(context: Context, name: String) {
        _walletName.value = name
        edit(context) { it.putString("walletName", name) }
    }

    fun setDefaultSound(context: Context, soundId: String) {
        _defaultSoundId.value = soundId
        edit(context) { it.putString("defaultSoundId", soundId) }
    }

    fun toggleLiked(context: Context, coinId: String) {
        val next = if (coinId in _likedIds.value) _likedIds.value - coinId
        else _likedIds.value + coinId
        _likedIds.value = next
        edit(context) { it.putString("likedIds", next.joinToString(",")) }
    }
}

/** System-notification toggles from the More sheet. */
internal object NotificationPrefs {

    private val _enabled = MutableStateFlow(true)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private val _alerts = MutableStateFlow(true)
    val alerts: StateFlow<Boolean> = _alerts.asStateFlow()

    private val _trades = MutableStateFlow(true)
    val trades: StateFlow<Boolean> = _trades.asStateFlow()

    fun loadFrom(prefs: android.content.SharedPreferences) {
        _enabled.value = prefs.getBoolean("notifEnabled", true)
        _alerts.value = prefs.getBoolean("notifAlerts", true)
        _trades.value = prefs.getBoolean("notifTrades", true)
    }

    private fun edit(context: Context, block: (android.content.SharedPreferences.Editor) -> Unit) {
        val prefs = context.applicationContext
            .getSharedPreferences("zen_more", Context.MODE_PRIVATE)
        prefs.edit().apply { block(this) }.commit()
    }

    fun setEnabled(context: Context, value: Boolean) {
        _enabled.value = value
        edit(context) { it.putBoolean("notifEnabled", value) }
    }

    fun setAlerts(context: Context, value: Boolean) {
        _alerts.value = value
        edit(context) { it.putBoolean("notifAlerts", value) }
    }

    fun setTrades(context: Context, value: Boolean) {
        _trades.value = value
        edit(context) { it.putBoolean("notifTrades", value) }
    }
}

/**
 * Jupiter connection: Jupiter has no account login — "connect"
 * means opting the connected wallet address into swap monitoring
 * (the ZenIsland monitor loop only runs for the connected
 * address). Disconnecting stops the monitor and clears trades.
 * Connecting also switches the closed-island mode to Jupiter
 * status so the pill shows Live/last-trade immediately.
 */
internal object JupiterPrefs {

    // Snapshot state (not a flow): reads in composition recompose
    // immediately on connect/disconnect, with no lifecycle
    // collection step that can lag or stall.
    var connectedAddress: String? by mutableStateOf(null)
        private set

    fun loadFrom(prefs: android.content.SharedPreferences) {
        connectedAddress = prefs.getString("jupiterAddress", null)
    }

    private fun edit(context: Context, block: (android.content.SharedPreferences.Editor) -> Unit) {
        val prefs = context.applicationContext
            .getSharedPreferences("zen_more", Context.MODE_PRIVATE)
        prefs.edit().apply { block(this) }.commit()
    }

    fun connect(context: Context, address: String) {
        connectedAddress = address
        edit(context) { it.putString("jupiterAddress", address) }
        // Owner request: connecting Jupiter switches the closed
        // island to Jupiter status (Live / last swap) right away,
        // instead of leaving the pill on Coin/Balance until the
        // user finds the Closed-island picker.
        MorePrefs.setClosedMode(context, ClosedMode.Trade)
    }

    fun disconnect(context: Context) {
        connectedAddress = null
        edit(context) { it.remove("jupiterAddress") }
    }
}

/**
 * Posts a heads-up system notification (tap opens Zen). Silent:
 * the island's own alert sound/toast already covers the in-app
 * case, this is for when Zen is in the background. No-op when
 * notifications are off or the POST_NOTIFICATIONS permission
 * hasn't been granted.
 */
internal fun postZenNotification(context: Context, notificationId: Int, title: String, text: String) {
    if (!NotificationPrefs.enabled.value) return
    try {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE)
            as? NotificationManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                "zen_alerts",
                "Zen alerts",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply { description = "Price alerts and trade updates" }
            manager.createNotificationChannel(channel)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            notificationId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, "zen_alerts")
            .setSmallIcon(R.drawable.ic_bell)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(pendingIntent)
            .build()
        manager.notify(notificationId, notification)
    } catch (e: Exception) {
        // Notifications are best-effort; the in-island toast stands.
    }
}

/**
 * One alert: a coin price target, or the total wallet value
 * target when [portfolio] (coinId is then [PORTFOLIO_ALERT_ID]).
 * [enabled] off = kept in the list but never checked/fired.
 */
internal data class PriceAlert(
    val coinId: String,
    val above: Boolean,
    val target: Double,
    val soundId: String,
    val enabled: Boolean = true,
    val portfolio: Boolean = false,
)

internal const val PORTFOLIO_ALERT_ID = "__portfolio__"

internal data class AlertSound(
    val id: String,
    val name: String,
    val desc: String,
    // Bundled MP3 for file-backed sounds; 0 = synthesized tone.
    val rawRes: Int = 0,
)

// Default sound set: the two synthesized tones plus the three
// bundled MP3s. Legacy ids (bell/coin/alarm) still play their
// synthesized patterns for alerts saved before this list existed.
internal val AlertSounds = listOf(
    AlertSound("chime", "Chime", "Soft two notes"),
    AlertSound("beep", "Beep", "Three short beeps"),
    AlertSound("civil_siren", "Civil Siren", "Air raid siren", R.raw.alert_civil_siren),
    AlertSound("police_siren", "Police Siren", "Classic police siren", R.raw.alert_police_siren),
    AlertSound("saxophone", "Saxophone", "Saxophone playing", R.raw.alert_saxophone),
)

internal fun alertSoundById(id: String): AlertSound =
    AlertSounds.firstOrNull { it.id == id } ?: AlertSounds[0]

/** Saved price alerts, checked by the island while it is alive. */
internal object AlertStore {

    private const val PREFS = "zen_alerts"

    private val _alerts = MutableStateFlow<List<PriceAlert>>(emptyList())
    val alerts: StateFlow<List<PriceAlert>> = _alerts.asStateFlow()

    private var loaded = false

    fun load(context: Context) {
        if (loaded) return
        loaded = true
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString("alerts", null) ?: return
        try {
            val array = JSONArray(raw)
            val out = ArrayList<PriceAlert>()
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                out += PriceAlert(
                    coinId = item.optString("coinId"),
                    above = item.optBoolean("above", true),
                    target = item.optDouble("target", 0.0),
                    soundId = item.optString("soundId", "chime"),
                    enabled = item.optBoolean("enabled", true),
                    portfolio = item.optBoolean("portfolio", false),
                )
            }
            _alerts.value = out
        } catch (e: Exception) {
            // Corrupt storage: start empty rather than crash.
            _alerts.value = emptyList()
        }
    }

    fun set(context: Context, alerts: List<PriceAlert>) {
        _alerts.value = alerts
        val array = JSONArray()
        alerts.forEach { alert ->
            array.put(
                JSONObject()
                    .put("coinId", alert.coinId)
                    .put("above", alert.above)
                    .put("target", alert.target)
                    .put("soundId", alert.soundId)
                    .put("enabled", alert.enabled)
                    .put("portfolio", alert.portfolio),
            )
        }
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString("alerts", array.toString())
            .commit()
    }

    fun upsert(context: Context, alert: PriceAlert) {
        val next = _alerts.value.filter { it.coinId != alert.coinId } + alert
        set(context, next)
    }

    fun remove(context: Context, coinId: String) {
        set(context, _alerts.value.filter { it.coinId != coinId })
    }

    fun setEnabled(context: Context, coinId: String, enabled: Boolean) {
        set(
            context,
            _alerts.value.map { if (it.coinId == coinId) it.copy(enabled = enabled) else it },
        )
    }
}
