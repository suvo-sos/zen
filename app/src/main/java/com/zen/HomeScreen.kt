package com.zen

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.sp
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.TextButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.core.content.ContextCompat
import com.zen.island.AlertSounds
import com.zen.island.ClosedMode
import com.zen.island.DataAttribution
import com.zen.island.IslandMono
import com.zen.island.IslandSans
import com.zen.island.JupiterPrefs
import com.zen.island.MarketData
import com.zen.island.RollingText
import com.zen.island.loadIslandBackgroundBitmap
import com.zen.island.MorePrefs
import com.zen.island.NotificationPrefs
import com.zen.island.alertSoundById
import com.zen.island.playAlertSound
import com.zen.ui.theme.ZenTheme
import com.zen.wallet.NetworkPrefs
import com.zen.island.IslandPrefs
import com.zen.wallet.SolPrice
import com.zen.wallet.SolanaBalance
import com.zen.wallet.SolanaNetwork
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The app's main page. The island lives above it; the wallet
 * connection controls sit at the bottom, so connect / disconnect
 * is always reachable from here.
 */
@Composable
fun HomeScreen(
    state: WalletUiState,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    modifier: Modifier = Modifier,
    overlayEnabled: Boolean = false,
    onToggleOverlay: (Boolean) -> Unit = {},
) {
    val context = LocalContext.current
    val network by NetworkPrefs.network.collectAsStateWithLifecycle()

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ZenBg),
    ) {
        var selectedTab by remember { mutableIntStateOf(0) }
        Column(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .padding(top = stableStatusBarTopPadding())
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(horizontal = 24.dp),
            ) {
                BrandHeader()
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp),
            ) {
                Spacer(Modifier.height(24.dp))
                when (selectedTab) {
                    0 -> {
                        HeroWalletCard(
                            state = state,
                            onConnect = onConnect,
                            onDisconnect = onDisconnect,
                        )
                        Spacer(Modifier.height(12.dp))
                        JupiterCard(state = state)
                        Spacer(Modifier.height(24.dp))
                    }
                    1 -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(20.dp))
                                .background(Color.White)
                                .border(1.dp, Color.Black.copy(alpha = 0.08f), RoundedCornerShape(20.dp))
                                .padding(horizontal = 18.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_island_pill),
                                contentDescription = null,
                                tint = ZenInk,
                                modifier = Modifier.size(26.dp),
                            )
                            Spacer(Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Island everywhere",
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = ZenInk,
                                )
                                Text(
                                    text = "Show the island above the status bar and other apps; requires Accessibility access",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = ZenInk.copy(alpha = 0.6f),
                                )
                            }
                            Switch(
                                checked = overlayEnabled,
                                onCheckedChange = onToggleOverlay,
                                colors = SwitchDefaults.colors(
                                    checkedTrackColor = Color.Black,
                                    checkedThumbColor = Color.White,
                                    checkedBorderColor = Color.Transparent,
                                    uncheckedTrackColor = Color.Black.copy(alpha = 0.12f),
                                    uncheckedThumbColor = Color.White,
                                    uncheckedBorderColor = Color.Black.copy(alpha = 0.15f),
                                ),
                            )
                        }
                        IslandSettingsCard()
                        Spacer(Modifier.height(12.dp))
                        IslandBackgroundCard()
                        Spacer(Modifier.height(12.dp))
                        ClosedIslandCard()
                        Spacer(Modifier.height(12.dp))
                        Spacer(Modifier.height(24.dp))
                    }
                    else -> {
                        SettingsCard()
                        Spacer(Modifier.height(24.dp))
                    }
                }
            }
            // Bottom tabs: the selected pill wraps icon + text together.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.White)
                    .navigationBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(
                    R.drawable.ic_wallet to "Wallet",
                    R.drawable.ic_island_pill to "Island",
                    R.drawable.ic_more to "Settings",
                ).forEachIndexed { index, (iconRes, label) ->
                    val selected = selectedTab == index
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(999.dp))
                            .background(
                                if (selected) Color.Black.copy(alpha = 0.08f) else Color.Transparent,
                            )
                            .clickable { selectedTab = index }
                            .padding(vertical = 9.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                painter = painterResource(iconRes),
                                contentDescription = null,
                                tint = if (selected) Color.Black else Color.Black.copy(alpha = 0.55f),
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = label,
                                color = if (selected) Color.Black else Color.Black.copy(alpha = 0.55f),
                                style = TextStyle(
                                    fontFamily = IslandSans,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.sp,
                                ),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HeroWalletCard(
    state: WalletUiState,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
) {
    val network by NetworkPrefs.network.collectAsStateWithLifecycle()
    val balance by SolanaBalance.state.collectAsStateWithLifecycle()
    val solUsd by SolPrice.usd.collectAsStateWithLifecycle()
    val walletName by MorePrefs.walletName.collectAsStateWithLifecycle()
    var solTicker by remember { mutableStateOf<MarketData.Ticker?>(null) }

    LaunchedEffect(state.address, network) {
        solTicker = null
        val address = state.address
        if (address != null) {
            SolanaBalance.refresh(address, network)
            SolPrice.refresh()
            solTicker = MarketData.ticker24h("SOLUSDT")
        }
    }

    val fresh = state.address != null &&
        balance.address == state.address && balance.network == network
    val lamports = if (fresh) balance.lamports else null
    val usd = lamports?.let { solUsd?.let { price -> it / 1_000_000_000.0 * price } }
    val change = solTicker?.changePct

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(Color.Black)
            .padding(horizontal = 20.dp, vertical = 18.dp),
    ) {
        if (state.address == null) {
            Text(
                text = "Zen Wallet",
                color = Color.White.copy(alpha = 0.65f),
                style = TextStyle(fontFamily = IslandSans, fontSize = 13.sp),
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Connect to start",
                color = Color.White,
                style = TextStyle(
                    fontFamily = IslandSans,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 26.sp,
                ),
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "Your Solana island wallet, right at the top of your screen.",
                color = Color.White.copy(alpha = 0.6f),
                style = TextStyle(
                    fontFamily = IslandSans,
                    fontWeight = FontWeight.Normal,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                ),
            )
            Spacer(Modifier.height(16.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .clip(RoundedCornerShape(25.dp))
                    .background(Color.White)
                    .clickable(enabled = !state.isLoading) { onConnect() },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (state.isLoading) "Connecting…" else "Connect wallet",
                    color = Color.Black,
                    style = TextStyle(
                        fontFamily = IslandSans,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                    ),
                )
            }
        } else {
            Row(verticalAlignment = Alignment.Top) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = walletName,
                        color = Color.White.copy(alpha = 0.65f),
                        style = TextStyle(fontFamily = IslandSans, fontSize = 13.sp),
                    )
                    Spacer(Modifier.height(4.dp))
                    RollingText(
                        text = usd?.let { SolPrice.formatUsd(it) }
                            ?: lamports?.let { SolanaBalance.formatSol(it) }
                            ?: if (balance.loading) "…" else "—",
                        color = Color.White,
                        maxLines = 1,
                        style = TextStyle(
                            fontFamily = IslandSans,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 30.sp,
                            fontFeatureSettings = "tnum",
                        ),
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color.White.copy(alpha = 0.12f))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF30D158)),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "${state.address.take(4)}…${state.address.takeLast(4)}",
                            color = Color.White.copy(alpha = 0.85f),
                            style = TextStyle(
                                fontFamily = IslandMono,
                                fontWeight = FontWeight.Normal,
                                fontSize = 11.sp,
                            ),
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (change != null) {
                    val positive = change >= 0
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(
                                (if (positive) Color(0xFF30D158) else Color(0xFFFF453A))
                                    .copy(alpha = 0.18f),
                            )
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    ) {
                        RollingText(
                            text = (if (positive) "+" else "") +
                                String.format(java.util.Locale.US, "%.2f%%", change),
                            color = if (positive) Color(0xFF30D158) else Color(0xFFFF453A),
                            style = TextStyle(
                                fontFamily = IslandMono,
                                fontWeight = FontWeight.Medium,
                                fontSize = 12.sp,
                                fontFeatureSettings = "tnum",
                            ),
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                }
                RollingText(
                    text = lamports?.let { SolanaBalance.formatSol(it) } ?: "—",
                    color = Color.White.copy(alpha = 0.6f),
                    style = TextStyle(
                        fontFamily = IslandMono,
                        fontWeight = FontWeight.Normal,
                        fontSize = 12.5.sp,
                        fontFeatureSettings = "tnum",
                    ),
                )
                Spacer(Modifier.weight(1f))
                // Disconnect pill (owner request): small text +
                // icon on a background matching the address pill
                // above — the plain word used to wrap
                // ("Disconnec t") beside the SOL amount.
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color.White.copy(alpha = 0.12f))
                        .clickable(enabled = !state.isLoading) { onDisconnect() }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_disconnect),
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.85f),
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = "Disconnect",
                        color = Color.White.copy(alpha = 0.85f),
                        style = TextStyle(
                            fontFamily = IslandSans,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 11.sp,
                            lineHeight = 11.sp,
                        ),
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            DataAttribution(
                text = "Price data by CoinGecko",
                color = Color.White.copy(alpha = 0.62f),
            )
        }

        state.message?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.6f),
                modifier = Modifier.padding(top = 10.dp),
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
fun HomeScreenConnectedPreview() {
    ZenTheme {
        HomeScreen(
            state = WalletUiState(address = "Ho5vmods3ZvjAegHJ8mZTnDa1zbp2Rw4HDNy8Ni2bjfU"),
            onConnect = {},
            onDisconnect = {},
        )
    }
}

@Preview(showBackground = true)
@Composable
fun HomeScreenDisconnectedPreview() {
    ZenTheme {
        HomeScreen(
            state = WalletUiState(),
            onConnect = {},
            onDisconnect = {},
        )
    }
}

/**
 * Jupiter connection on the app page: connecting opts the
 * connected wallet into swap monitoring on the island's Trades
 * page (no Jupiter login exists — the wallet address is it).
 */
@Composable
private fun JupiterCard(state: WalletUiState) {
    val context = LocalContext.current
    val jupiterAddress = JupiterPrefs.connectedAddress
    val connected = state.address != null && jupiterAddress == state.address

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(Color.White)
            .border(1.dp, Color.Black.copy(alpha = 0.08f), RoundedCornerShape(20.dp))
            .padding(horizontal = 18.dp, vertical = 16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                painter = painterResource(R.drawable.ic_swap),
                contentDescription = null,
                tint = ZenInk,
                modifier = Modifier.size(26.dp),
            )
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Trade monitoring",
                    style = MaterialTheme.typography.bodyLarge,
                    color = ZenInk,
                )
                Text(
                    text = when {
                        connected -> "Monitoring ${state.address?.take(4) ?: ""}…${state.address?.takeLast(4) ?: ""}"
                        state.address != null -> "See your wallet swaps on the island"
                        else -> "Connect a wallet first"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = ZenInk.copy(alpha = 0.6f),
                )
            }
            if (connected) {
                OutlinedButton(
                    onClick = { JupiterPrefs.disconnect(context) },
                    shape = RoundedCornerShape(22.dp),
                    modifier = Modifier.height(44.dp),
                    border = BorderStroke(1.dp, Color.Black.copy(alpha = 0.22f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.Black),
                ) {
                    Text("Disconnect", color = ZenInk)
                }
            } else {
                Button(
                    onClick = { state.address?.let { JupiterPrefs.connect(context, it) } },
                    enabled = state.address != null,
                    shape = RoundedCornerShape(22.dp),
                    modifier = Modifier.height(44.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.Black,
                        contentColor = Color.White,
                    ),
                ) {
                    Text(
                        text = "Connect",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

/** Closed-island settings on the Island tab: mode + tracked coin. */
@Composable
private fun ClosedIslandCard() {
    val context = LocalContext.current
    val mode by MorePrefs.closedMode.collectAsStateWithLifecycle()
    val compactCoinId by MorePrefs.compactCoinId.collectAsStateWithLifecycle()
    val compactCoin = com.zen.island.chartCoinById(compactCoinId)
    val chipCustomCoins by MorePrefs.customCoins.collectAsStateWithLifecycle()
    val chipCoins = com.zen.island.ChartCoins +
        chipCustomCoins.map { it.coin }.filter { c ->
            com.zen.island.ChartCoins.none { it.symbol.equals(c.symbol, ignoreCase = true) }
        }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(Color.White)
            .border(1.dp, Color.Black.copy(alpha = 0.08f), RoundedCornerShape(20.dp))
            .padding(horizontal = 18.dp, vertical = 16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                painter = painterResource(R.drawable.ic_island_pill),
                contentDescription = null,
                tint = ZenInk,
                modifier = Modifier.size(26.dp),
            )
            Spacer(Modifier.width(14.dp))
            Column {
                Text(
                    text = "Closed island",
                    style = MaterialTheme.typography.bodyLarge,
                    color = ZenInk,
                )
                Text(
                    text = "What the closed pill shows",
                    style = MaterialTheme.typography.bodySmall,
                    color = ZenInk.copy(alpha = 0.6f),
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        // Removed modes migrate to Coin if still selected.
        LaunchedEffect(mode) {
            if (mode == ClosedMode.Alerts ||
                mode == ClosedMode.Time ||
                mode == ClosedMode.Plain
            ) {
                MorePrefs.setClosedMode(context, ClosedMode.Coin)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(
                ClosedMode.Coin, ClosedMode.Balance,
                ClosedMode.Trade, ClosedMode.Rotate,
            ).forEach { itemMode ->
                val selected = closedModeSelected(mode, itemMode)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (selected) Color.Black else Color.Black.copy(alpha = 0.06f))
                        .clickable { MorePrefs.setClosedMode(context, itemMode) }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = itemMode.label,
                        color = if (selected) Color.White else ZenInk.copy(alpha = 0.7f),
                        style = TextStyle(
                            fontFamily = IslandSans,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.5.sp,
                        ),
                        maxLines = 1,
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_coin_b),
                contentDescription = null,
                tint = ZenInk,
                modifier = Modifier.size(24.dp),
            )
            Spacer(Modifier.width(12.dp))
            Text(
                text = "Coin",
                style = MaterialTheme.typography.bodyMedium,
                color = ZenInk,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = compactCoin.symbol,
                style = MaterialTheme.typography.bodyMedium,
                color = ZenInk.copy(alpha = 0.6f),
            )
        }
        // Tracked-coin picker: scrollable symbol pills.
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            chipCoins.forEach { coin ->
                val selected = coin.id == compactCoinId
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(
                            if (selected) Color.Black else Color.Black.copy(alpha = 0.06f),
                        )
                        .clickable { MorePrefs.setCompactCoin(context, coin.id) }
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                ) {
                    Text(
                        text = coin.symbol,
                        color = if (selected) Color.White else ZenInk.copy(alpha = 0.7f),
                        style = TextStyle(
                            fontFamily = IslandSans,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.5.sp,
                        ),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

private fun closedModeSelected(current: ClosedMode, item: ClosedMode): Boolean =
    current == item

/**
 * App-page settings: hide balance, vibrate, default sound,
 * notifications, wallet name — bound to the same prefs as the
 * island More sheet. (Closed-island mode lives on the Island tab.)
 */
@Composable
private fun SettingsCard() {
    val context = LocalContext.current
    val hideBalance by MorePrefs.hideBalance.collectAsStateWithLifecycle()
    val vibrate by MorePrefs.vibrateOnAlert.collectAsStateWithLifecycle()
    val walletName by MorePrefs.walletName.collectAsStateWithLifecycle()
    val defaultSoundId by MorePrefs.defaultSoundId.collectAsStateWithLifecycle()
    val notifEnabled by NotificationPrefs.enabled.collectAsStateWithLifecycle()
    val notifAlerts by NotificationPrefs.alerts.collectAsStateWithLifecycle()
    val notifTrades by NotificationPrefs.trades.collectAsStateWithLifecycle()
    // Permission result drives the pref: denied = switch stays off
    // (previously it flipped "on" even when permission was denied,
    // so notifications silently never posted).
    val notifPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted -> NotificationPrefs.setEnabled(context, granted) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(Color.White)
            .border(1.dp, Color.Black.copy(alpha = 0.08f), RoundedCornerShape(20.dp))
            .padding(horizontal = 18.dp, vertical = 14.dp),
    ) {
        Text(
            text = "Settings",
            style = MaterialTheme.typography.bodyLarge,
            color = ZenInk,
            modifier = Modifier.padding(bottom = 10.dp),
        )
        HomeSwitchRow(R.drawable.ic_eye, "Hide balance", hideBalance) { MorePrefs.setHideBalance(context, it) }
        HomeSwitchRow(R.drawable.ic_phone_vibrate, "Vibrate on alert", vibrate) { MorePrefs.setVibrateOnAlert(context, it) }
        // Default alert sound: dropdown menu listing every sound.
        var soundMenuExpanded by remember { mutableStateOf(false) }
        Box(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { soundMenuExpanded = true }
                    .padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_music),
                    contentDescription = null,
                    tint = ZenInk,
                    modifier = Modifier.size(24.dp),
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    text = "Default alert sound",
                    style = MaterialTheme.typography.bodyMedium,
                    color = ZenInk,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = alertSoundById(defaultSoundId).name,
                    style = MaterialTheme.typography.bodyMedium,
                    color = ZenInk.copy(alpha = 0.6f),
                )
                Spacer(Modifier.width(6.dp))
                Icon(
                    painter = painterResource(R.drawable.ic_chevron_down),
                    contentDescription = "Change default sound",
                    tint = ZenInk.copy(alpha = 0.6f),
                    modifier = Modifier.size(18.dp),
                )
            }
            DropdownMenu(
                expanded = soundMenuExpanded,
                onDismissRequest = { soundMenuExpanded = false },
                modifier = Modifier.width(260.dp),
                containerColor = Color(0xFF1E1E20),
            ) {
                AlertSounds.forEach { sound ->
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text(
                                    text = sound.name,
                                    style = TextStyle(
                                        fontFamily = IslandSans,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 13.sp,
                                    ),
                                    color = Color.White,
                                )
                                Text(
                                    text = sound.desc,
                                    style = TextStyle(
                                        fontFamily = IslandSans,
                                        fontWeight = FontWeight.Normal,
                                        fontSize = 11.sp,
                                    ),
                                    color = Color.White.copy(alpha = 0.55f),
                                )
                            }
                        },
                        onClick = {
                            MorePrefs.setDefaultSound(context, sound.id)
                            playAlertSound(context, sound.id)
                            soundMenuExpanded = false
                        },
                        trailingIcon = if (sound.id == defaultSoundId) {
                            {
                                Icon(
                                    painter = painterResource(R.drawable.ic_tick),
                                    contentDescription = null,
                                    tint = Color(0xFF30D158),
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        } else {
                            null
                        },
                    )
                }
            }
        }
        HomeSwitchRow(R.drawable.ic_bell, "Notifications", notifEnabled) { want ->
            if (want) {
                val alreadyGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                    ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.POST_NOTIFICATIONS,
                    ) == PackageManager.PERMISSION_GRANTED
                if (alreadyGranted) {
                    NotificationPrefs.setEnabled(context, true)
                } else {
                    notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            } else {
                NotificationPrefs.setEnabled(context, false)
            }
        }
        if (notifEnabled) {
            HomeSwitchRow(R.drawable.ic_chart_line, "Alert notifications", notifAlerts) {
                NotificationPrefs.setAlerts(context, it)
            }
            HomeSwitchRow(R.drawable.ic_swap, "Trade notifications", notifTrades) {
                NotificationPrefs.setTrades(context, it)
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_wallet),
                contentDescription = null,
                tint = ZenInk,
                modifier = Modifier.size(24.dp),
            )
            Spacer(Modifier.width(12.dp))
            Text(
                text = "Wallet name",
                style = MaterialTheme.typography.bodyMedium,
                color = ZenInk,
                modifier = Modifier.weight(1f),
            )
            BasicTextField(
                value = walletName,
                onValueChange = { input -> MorePrefs.setWalletName(context, input.take(24)) },
                singleLine = true,
                textStyle = TextStyle(
                    fontFamily = IslandSans,
                    fontWeight = FontWeight.Normal,
                    fontSize = 15.sp,
                    color = ZenInk.copy(alpha = 0.75f),
                ),
                cursorBrush = SolidColor(ZenInk),
                modifier = Modifier.width(130.dp),
            )
        }
    }
}

@Composable
private fun HomeSwitchRow(iconRes: Int, title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = ZenInk,
            modifier = Modifier.size(24.dp),
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            color = ZenInk,
            modifier = Modifier.weight(1f),
        )
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedTrackColor = Color.Black,
                checkedThumbColor = Color.White,
                checkedBorderColor = Color.Transparent,
                uncheckedTrackColor = Color.Black.copy(alpha = 0.12f),
                uncheckedThumbColor = Color.White,
                uncheckedBorderColor = Color.Black.copy(alpha = 0.15f),
            ),
        )
    }
}

/**
 * Island geometry controls on the front page: move the island down
 * from the top, shift it sideways, change its width, overall size
 * and corner roundness. Changes apply live in-app and in the
 * everywhere overlay, and survive closing the app.
 */
@Composable
private fun IslandSettingsCard() {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val topOffset by IslandPrefs.topOffsetDp.collectAsStateWithLifecycle()
    val xOffset by IslandPrefs.xOffsetDp.collectAsStateWithLifecycle()
    val width by IslandPrefs.widthDp.collectAsStateWithLifecycle()
    val scale by IslandPrefs.scale.collectAsStateWithLifecycle()
    val heightScale by IslandPrefs.heightScale.collectAsStateWithLifecycle()
    val radius by IslandPrefs.radiusDp.collectAsStateWithLifecycle()

    val autoWidth = min(432f, configuration.screenWidthDp - 32f)
    // Steppers step from the Auto dock (5dp from the top).
    val autoTopOffset = IslandPrefs.autoTopOffsetDp()
    // Always open (owner request): adjusters visible immediately.
    var expanded by remember { mutableStateOf(true) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(Color.White)
            .border(1.dp, Color.Black.copy(alpha = 0.08f), RoundedCornerShape(20.dp))
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Island position & size",
                style = MaterialTheme.typography.bodyMedium,
                color = ZenInk,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { IslandPrefs.reset(context) }) {
                Text("Reset", color = Color.Black, style = MaterialTheme.typography.bodySmall)
            }
            Icon(
                painter = painterResource(R.drawable.ic_chevron_down),
                contentDescription = if (expanded) "Collapse" else "Expand",
                tint = ZenInk.copy(alpha = 0.6f),
                modifier = Modifier
                    .size(18.dp)
                    .graphicsLayer { rotationZ = if (expanded) 180f else 0f },
            )
        }

        if (expanded) {
            // Size presets: one tap sets Width + Height + Overall.
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf("Small", "Default", "Large").forEach { preset ->
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color.Black.copy(alpha = 0.06f))
                            .clickable {
                                when (preset) {
                                    "Small" -> {
                                        IslandPrefs.setWidth(context, 300f)
                                        IslandPrefs.setHeightScale(context, 0.85f)
                                        IslandPrefs.setScale(context, 0.9f)
                                    }
                                    "Large" -> {
                                        IslandPrefs.setWidth(context, 420f)
                                        IslandPrefs.setHeightScale(context, 1.1f)
                                        IslandPrefs.setScale(context, 1.05f)
                                    }
                                    else -> {
                                        IslandPrefs.setWidth(context, null)
                                        IslandPrefs.setHeightScale(context, 1f)
                                        IslandPrefs.setScale(context, 1f)
                                    }
                                }
                            }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                    ) {
                        Text(
                            text = preset,
                            color = ZenInk,
                            style = TextStyle(
                                fontFamily = IslandSans,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.sp,
                            ),
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            // One full-width row per setting in a single long list
            // (owner request): the old two-column slider grid was
            // cramped on phones, and dragging a slider fired a
            // synchronous prefs commit + full island recomposition
            // on every movement tick while the island moved live.
            // Steppers tap once per change instead — no drag path.
            // Each tap moves 1dp (0.01× for the scale rows), not
            // the old 5dp/10dp/0.05× jumps (owner request).
            Column(modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
                GeometryStepper(
                    label = "Distance from top",
                    valueText = topOffset?.let { "${it.roundToInt()}dp" } ?: "Auto",
                    onMinus = {
                        IslandPrefs.setTopOffset(
                            context,
                            ((topOffset ?: autoTopOffset) - 1f).coerceIn(IslandPrefs.TOP_MIN, IslandPrefs.TOP_MAX),
                        )
                    },
                    onPlus = {
                        IslandPrefs.setTopOffset(
                            context,
                            ((topOffset ?: autoTopOffset) + 1f).coerceIn(IslandPrefs.TOP_MIN, IslandPrefs.TOP_MAX),
                        )
                    },
                    onAuto = if (topOffset != null) {
                        { IslandPrefs.setTopOffset(context, null) }
                    } else {
                        null
                    },
                )
                GeometryDivider()
                GeometryStepper(
                    label = "Side position",
                    valueText = when {
                        xOffset > 0.5f -> "+${xOffset.roundToInt()}dp"
                        xOffset < -0.5f -> "${xOffset.roundToInt()}dp"
                        else -> "0dp"
                    },
                    onMinus = {
                        IslandPrefs.setXOffset(
                            context,
                            (xOffset - 1f).coerceIn(IslandPrefs.SIDE_MIN, IslandPrefs.SIDE_MAX),
                        )
                    },
                    onPlus = {
                        IslandPrefs.setXOffset(
                            context,
                            (xOffset + 1f).coerceIn(IslandPrefs.SIDE_MIN, IslandPrefs.SIDE_MAX),
                        )
                    },
                )
                GeometryDivider()
                GeometryStepper(
                    label = "Width",
                    valueText = width?.let { "${it.roundToInt()}dp" } ?: "Auto",
                    onMinus = {
                        IslandPrefs.setWidth(
                            context,
                            ((width ?: autoWidth) - 1f).coerceIn(IslandPrefs.WIDTH_MIN, IslandPrefs.WIDTH_MAX),
                        )
                    },
                    onPlus = {
                        IslandPrefs.setWidth(
                            context,
                            ((width ?: autoWidth) + 1f).coerceIn(IslandPrefs.WIDTH_MIN, IslandPrefs.WIDTH_MAX),
                        )
                    },
                    onAuto = if (width != null) {
                        { IslandPrefs.setWidth(context, null) }
                    } else {
                        null
                    },
                )
                GeometryDivider()
                GeometryStepper(
                    label = "Height",
                    valueText = String.format(java.util.Locale.US, "%.2f×", heightScale),
                    onMinus = {
                        IslandPrefs.setHeightScale(
                            context,
                            (heightScale - 0.01f).coerceIn(IslandPrefs.HEIGHT_MIN, IslandPrefs.HEIGHT_MAX),
                        )
                    },
                    onPlus = {
                        IslandPrefs.setHeightScale(
                            context,
                            (heightScale + 0.01f).coerceIn(IslandPrefs.HEIGHT_MIN, IslandPrefs.HEIGHT_MAX),
                        )
                    },
                )
                GeometryDivider()
                GeometryStepper(
                    label = "Overall size",
                    valueText = String.format(java.util.Locale.US, "%.2f×", scale),
                    onMinus = {
                        IslandPrefs.setScale(
                            context,
                            (scale - 0.01f).coerceIn(IslandPrefs.SCALE_MIN, IslandPrefs.SCALE_MAX),
                        )
                    },
                    onPlus = {
                        IslandPrefs.setScale(
                            context,
                            (scale + 0.01f).coerceIn(IslandPrefs.SCALE_MIN, IslandPrefs.SCALE_MAX),
                        )
                    },
                )
                GeometryDivider()
                GeometryStepper(
                    label = "Corner radius",
                    valueText = radius?.let { "${it.roundToInt()}dp" } ?: "Auto",
                    onMinus = {
                        IslandPrefs.setRadius(
                            context,
                            ((radius ?: 32f) - 1f).coerceIn(IslandPrefs.RADIUS_MIN, IslandPrefs.RADIUS_MAX),
                        )
                    },
                    onPlus = {
                        IslandPrefs.setRadius(
                            context,
                            ((radius ?: 32f) + 1f).coerceIn(IslandPrefs.RADIUS_MIN, IslandPrefs.RADIUS_MAX),
                        )
                    },
                    onAuto = if (radius != null) {
                        { IslandPrefs.setRadius(context, null) }
                    } else {
                        null
                    },
                )
            }
        }
    }
}

/**
 * Island main-page background photo (owner request): pick any
 * image from the device; it fills the wallet page behind a dark
 * scrim. Chosen here in the Zen app; the island reads the
 * persisted URI in both in-app and overlay instances.
 */
@Composable
private fun IslandBackgroundCard() {
    val context = LocalContext.current
    val backgroundUri by IslandPrefs.backgroundUri.collectAsStateWithLifecycle()
    var preview by remember(backgroundUri) {
        mutableStateOf<ImageBitmap?>(null)
    }
    LaunchedEffect(backgroundUri) {
        preview = backgroundUri?.let { uri ->
            loadIslandBackgroundBitmap(context, uri, maxDimPx = 160)
        }
    }
    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            // Persistable grant so the photo survives reboot.
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            IslandPrefs.setBackgroundUri(context, uri.toString())
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(Color.White)
            .border(1.dp, Color.Black.copy(alpha = 0.08f), RoundedCornerShape(20.dp))
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Island background",
                    style = MaterialTheme.typography.bodyMedium,
                    color = ZenInk,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "Photo on the island main page",
                    style = MaterialTheme.typography.bodySmall,
                    color = ZenInk.copy(alpha = 0.6f),
                )
            }
            if (preview != null) {
                Image(
                    bitmap = preview!!,
                    contentDescription = "Background preview",
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(12.dp)),
                    contentScale = ContentScale.Crop,
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color.Black)
                    .clickable { picker.launch(arrayOf("image/*")) }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                Text(
                    text = if (backgroundUri == null) "Choose image" else "Change image",
                    color = Color.White,
                    style = TextStyle(
                        fontFamily = IslandSans,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                    ),
                )
            }
            if (backgroundUri != null) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .border(1.dp, Color.Black.copy(alpha = 0.15f), RoundedCornerShape(999.dp))
                        .clickable { IslandPrefs.setBackgroundUri(context, null) }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    Text(
                        text = "Remove",
                        color = ZenInk,
                        style = TextStyle(
                            fontFamily = IslandSans,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun GeometryDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(Color.Black.copy(alpha = 0.07f)),
    )
}

/**
 * One island-geometry row: label on the left, a − / value / +
 * stepper on the right (owner request: single full-width rows in
 * one long list, tap adjusters instead of draggable sliders).
 * Each tap applies exactly one change — no drag stream, so the
 * island never recomposes in a burst while a finger moves.
 */
@Composable
private fun GeometryStepper(
    label: String,
    valueText: String,
    onMinus: () -> Unit,
    onPlus: () -> Unit,
    onAuto: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = ZenInk,
            modifier = Modifier.weight(1f),
        )
        if (onAuto != null) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color.Black.copy(alpha = 0.06f))
                    .clickable { onAuto() }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Text(
                    text = "Auto",
                    color = Color.Black,
                    style = TextStyle(
                        fontFamily = IslandSans,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 12.sp,
                    ),
                )
            }
            Spacer(Modifier.width(10.dp))
        }
        StepperButton("−", onMinus)
        Text(
            text = valueText,
            color = ZenInk,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            style = TextStyle(
                fontFamily = IslandSans,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
            ),
            modifier = Modifier.width(72.dp),
        )
        StepperButton("+", onPlus)
    }
}

@Composable
private fun StepperButton(symbol: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(42.dp)
            .clip(CircleShape)
            .background(Color.Black)
            .clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = symbol,
            color = Color.White,
            style = TextStyle(
                fontFamily = IslandSans,
                fontWeight = FontWeight.SemiBold,
                fontSize = 20.sp,
            ),
        )
    }
}

@Composable
private fun BrandHeader() {
    val context = LocalContext.current
    val network by NetworkPrefs.network.collectAsStateWithLifecycle()

    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 30.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(46.dp)
                .clip(CircleShape)
                .background(Color.Black)
                .border(1.dp, Color.Black.copy(alpha = 0.12f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_zen_mark),
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(25.dp),
            )
        }
        Spacer(Modifier.width(13.dp))
        Column {
            Text(
                text = "ZEN",
                style = TextStyle(
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 3.sp,
                ),
                color = ZenInk,
            )
        }
        Spacer(Modifier.weight(1f))
        CompactNetworkToggle(
            selected = network,
            onSelect = { NetworkPrefs.set(context, it) },
        )
    }
}

/** Full-width Mainnet/Devnet segmented toggle (gate screen). */
@Composable
internal fun NetworkToggle(
    selected: SolanaNetwork,
    onSelect: (SolanaNetwork) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(999.dp))
            .background(Color.White)
            .border(1.dp, Color.Black.copy(alpha = 0.08f), RoundedCornerShape(999.dp))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        SolanaNetwork.entries.forEach { network ->
            val isSelected = network == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (isSelected) Color.Black else Color.Transparent)
                    .clickable { onSelect(network) }
                    .padding(vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = network.label,
                    color = if (isSelected) Color.White else ZenInk.copy(alpha = 0.65f),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
private fun CompactNetworkToggle(
    selected: SolanaNetwork,
    onSelect: (SolanaNetwork) -> Unit,
) {
    Row(
        modifier = Modifier
            .width(156.dp)
            .height(40.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(Color(0xFFEDEDEF))
            .border(1.dp, Color.Black.copy(alpha = 0.10f), RoundedCornerShape(999.dp))
            .padding(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SolanaNetwork.entries.forEach { network ->
            val isSelected = network == selected
            val contentColor = if (isSelected) Color.White else Color.Black.copy(alpha = 0.55f)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(32.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (isSelected) Color.Black else Color.Transparent)
                    .clickable { onSelect(network) },
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = network.label,
                        color = contentColor,
                        style = TextStyle(
                            fontFamily = IslandSans,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 11.5.sp,
                        ),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
