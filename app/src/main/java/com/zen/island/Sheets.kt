package com.zen.island

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.os.Build
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaPlayer
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zen.R
import com.zen.wallet.SolPrice
import com.zen.wallet.SolanaNetwork
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.min

private val SheetEase = CubicBezierEasing(0.32f, 0.72f, 0f, 1f)
private val SheetBg = Color.Black
private val SheetFg = Color.White

/**
 * The shared bottom-sheet behavior every popup in the HTML uses:
 * light dim, slide up 500ms / out 320ms, and pull down by the
 * grabber to dismiss past 90dp (springs back if less).
 */
@Composable
internal fun BottomSheetScaffold(
    visible: Boolean,
    title: String,
    onClose: () -> Unit,
    onBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    // Display (screen) metrics, NOT LocalConfiguration: in the
    // overlay the configuration follows the window, which grows
    // when a sheet opens — a window-based width made the sheet
    // jump sideways mid-animation. Display metrics never change.
    val displayMetrics = LocalContext.current.resources.displayMetrics
    val sheetWidth = min(432f, displayMetrics.widthPixels / displayMetrics.density - 16f).dp

    val screenHeightPx = displayMetrics.heightPixels.toFloat()
    val offset = remember { Animatable(screenHeightPx) }
    var heightPx by remember { mutableStateOf(0f) }
    // The sheet is only composed while opening/open/closing. A
    // settled-closed sheet must not linger invisibly at the bottom
    // edge (it blocked touches and flashed on window resizes).
    var contentVisible by remember { mutableStateOf(false) }
    // No visual dim (owner request): the backdrop below is a fully
    // transparent tap-catcher only, so the page behind stays bright
    // and tapping outside still dismisses the sheet.
    val backdropAlpha by animateFloatAsState(
        targetValue = 0f,
        animationSpec = tween(350),
        label = "sheet-backdrop",
    )
    var dragY by remember { mutableStateOf(0f) }
    var dragActive by remember { mutableStateOf(false) }
    var slideJob by remember { mutableStateOf<Job?>(null) }
    val dismissThresholdPx = with(density) { 90.dp.toPx() }

    fun endDrag(dismiss: Boolean) {
        dragActive = false
        val from = dragY
        slideJob?.cancel()
        slideJob = scope.launch {
            offset.snapTo(from)
            dragY = 0f
            if (dismiss) {
                onClose()
            } else {
                offset.animateTo(0f, tween(500, easing = SheetEase))
            }
        }
    }

    LaunchedEffect(visible) {
        slideJob?.cancel()
        slideJob = launch {
            if (visible) {
                contentVisible = true
                // Start exactly one sheet-height below the bottom
                // edge (waiting for the first measure), so the sheet
                // rises smoothly into view instead of travelling a
                // full screen-height and popping in late.
                val startPx = withTimeoutOrNull(300) {
                    snapshotFlow { heightPx }.first { it > 0f }
                } ?: screenHeightPx
                offset.snapTo(minOf(startPx, screenHeightPx))
                offset.animateTo(0f, tween(500, easing = SheetEase))
            } else {
                offset.animateTo(
                    targetValue = if (heightPx > 0f) heightPx else screenHeightPx,
                    animationSpec = tween(320, easing = SheetEase),
                )
                contentVisible = false
            }
        }
    }

    Box(modifier.fillMaxSize()) {
        if (contentVisible) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = backdropAlpha))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { onClose() },
            )
        }

        if (contentVisible) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .width(sheetWidth)
                    .graphicsLayer { translationY = offset.value + dragY }
                    .onGloballyPositioned { heightPx = it.size.height.toFloat() }
                    .clip(RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp))
                    .background(SheetBg)
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 18.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(28.dp)
                        .pointerInput(visible) {
                            detectVerticalDragGestures(
                                onDragStart = {
                                    if (visible) {
                                        slideJob?.cancel()
                                        dragActive = true
                                        dragY = offset.value
                                        scope.launch { offset.snapTo(0f) }
                                    }
                                },
                                onDragEnd = {
                                    if (dragActive) endDrag(dragY > dismissThresholdPx)
                                },
                                onDragCancel = {
                                    if (dragActive) endDrag(dragY > dismissThresholdPx)
                                },
                                onVerticalDrag = { change, amount ->
                                    if (dragActive) {
                                        change.consume()
                                        dragY = (dragY + amount).coerceAtLeast(0f)
                                    }
                                },
                            )
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .size(width = 40.dp, height = 5.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(SheetFg.copy(alpha = 0.32f)),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = title,
                        color = SheetFg,
                        style = TextStyle(
                            fontFamily = IslandSans,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 17.sp,
                        ),
                    )
                    Spacer(Modifier.weight(1f))
                    // Back/close on a big visible circle disc.
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.12f))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) { (onBack ?: onClose)() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_arrow_left),
                            contentDescription = "Back",
                            tint = SheetFg,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                content()
            }
        }
    }
}

@Composable
internal fun SheetHeadSpacer() {
    Spacer(Modifier.height(4.dp))
}

/** A coin row shared by the picker and the alerts list. */
@Composable
internal fun CoinListRow(
    coin: ChartCoin,
    ticker: MarketData.Ticker?,
    trailing: String? = null,
    liked: Boolean = false,
    hasAlert: Boolean = false,
    // Selected coin in the picker: gray row background (the
    // trailing tick alone was too easy to miss).
    selected: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(
                if (selected) Color.White.copy(alpha = 0.12f) else Color.Transparent,
                RoundedCornerShape(14.dp),
            )
            .then(
                if (onLongClick != null) {
                    Modifier.combinedClickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onClick,
                        onLongClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            onLongClick()
                        },
                    )
                } else {
                    Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { onClick() }
                },
            )
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoinBadge(coin.symbol, coin.name, 34.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = coin.name,
                    color = SheetFg,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                    style = TextStyle(
                        fontFamily = IslandSans,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                    ),
                )
                if (liked) {
                    Spacer(Modifier.width(6.dp))
                    Icon(
                        painter = painterResource(R.drawable.ic_heart),
                        contentDescription = "Liked",
                        tint = Color(0xFFFF453A),
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
            Text(
                text = coin.symbol,
                color = SheetFg.copy(alpha = 0.5f),
                style = TextStyle(
                    fontFamily = IslandSans,
                    fontWeight = FontWeight.Normal,
                    fontSize = 12.5.sp,
                ),
            )
        }
        if (trailing != null) {
            Text(
                text = trailing,
                color = SheetFg.copy(alpha = 0.7f),
                maxLines = 1,
                style = TextStyle(
                    fontFamily = IslandMono,
                    fontWeight = FontWeight.Medium,
                    fontSize = 12.5.sp,
                    fontFeatureSettings = "tnum",
                ),
            )
            Spacer(Modifier.width(8.dp))
        }
        if (hasAlert) {
            Icon(
                painter = painterResource(R.drawable.ic_bell),
                contentDescription = "Alert set",
                tint = SheetFg.copy(alpha = 0.7f),
                modifier = Modifier.size(14.dp),
            )
            Spacer(Modifier.width(6.dp))
        }
        Column(horizontalAlignment = Alignment.End) {
            RollingText(
                text = ticker?.let { "$" + formatChartPrice(it.price) } ?: "—",
                color = SheetFg,
                maxLines = 1,
                style = TextStyle(
                    fontFamily = IslandMono,
                    fontWeight = FontWeight.Medium,
                    fontSize = 13.5.sp,
                    fontFeatureSettings = "tnum",
                ),
            )
            val change = ticker?.changePct
            if (change != null) {
                RollingText(
                    text = (if (change >= 0) "+" else "") +
                        String.format(java.util.Locale.US, "%.2f%%", change),
                    color = if (change >= 0) Color(0xFF30D158) else Color(0xFFFF453A),
                    style = TextStyle(
                        fontFamily = IslandMono,
                        fontWeight = FontWeight.Medium,
                        fontSize = 11.5.sp,
                        fontFeatureSettings = "tnum",
                    ),
                )
            }
        }
    }
}

/**
 * The shared coin picker sheet. With [directPick] a tap selects the
 * coin immediately; otherwise a tap opens the coin menu and the
 * caller decides what each menu action does. Long-press always
 * opens the coin menu.
 */
@Composable
internal fun CoinPickerSheet(
    visible: Boolean,
    title: String,
    coins: List<ChartCoin>,
    selectedId: String?,
    directPick: Boolean,
    onClose: () -> Unit,
    onPick: (ChartCoin) -> Unit,
    onCoinMenu: (ChartCoin) -> Unit,
    modifier: Modifier = Modifier,
) {
    var tickers by remember { mutableStateOf<Map<String, MarketData.Ticker>>(emptyMap()) }
    // Prices for coins with no CoinGecko ticker yet (EURC), keyed by pair.
    var onchainTickers by remember { mutableStateOf<Map<String, MarketData.Ticker>>(emptyMap()) }
    LaunchedEffect(visible) {
        if (visible) {
            val fresh = MarketData.allTickers()
            if (fresh.isNotEmpty()) tickers = fresh
            val missing = coins.filter { coin ->
                coin.pair !in fresh && sendMint(coin.symbol) != null
            }
            if (missing.isNotEmpty()) {
                val byMint = MarketData.onchainPrices(missing.mapNotNull { sendMint(it.symbol) })
                onchainTickers = missing.mapNotNull { coin ->
                    sendMint(coin.symbol)?.let { mint ->
                        byMint[mint]?.let { ticker -> coin.pair to ticker }
                    }
                }.toMap()
            }
        }
    }

    val likedIds by MorePrefs.likedIds.collectAsStateWithLifecycle()
    val savedAlerts by AlertStore.alerts.collectAsStateWithLifecycle()
    val haptics = LocalHapticFeedback.current
    // Liked coins pin to the top of the list (HTML syncLikedCoins).
    val displayCoins = remember(coins, likedIds) {
        coins.sortedByDescending { it.id in likedIds }
    }

    BottomSheetScaffold(visible = visible, title = title, onClose = onClose, modifier = modifier) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = 430.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            items(displayCoins, key = { it.id }) { coin ->
                CoinListRow(
                    coin = coin,
                    // Coins outside simple/price (EURC/USDT/USDG) price
                    // via CoinGecko OnChain by mint (onchainTickers).
                    ticker = tickers[coin.pair] ?: onchainTickers[coin.pair],
                    trailing = if (coin.id == selectedId) "✓" else null,
                    liked = coin.id in likedIds,
                    hasAlert = savedAlerts.any { it.coinId == coin.id },
                    selected = coin.id == selectedId,
                    // Long-press opens the coin menu (View chart /
                    // News / Alert…); a plain tap picks (directPick)
                    // or opens that menu pre-fix for non-direct.
                    onLongClick = { onCoinMenu(coin) },
                    onClick = {
                        if (directPick) {
                            onPick(coin)
                            onClose()
                        } else {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onCoinMenu(coin)
                        }
                    },
                )
            }
        }
    }
}

/** Coin menu: the tapped coin on top, then what can be done with it. */
@Composable
internal fun CoinMenuSheet(
    visible: Boolean,
    coin: ChartCoin?,
    onClose: () -> Unit,
    onViewChart: (ChartCoin) -> Unit,
    onNews: (ChartCoin) -> Unit,
    onSetAlert: (ChartCoin) -> Unit,
    onUseAsIslandCoin: (ChartCoin) -> Unit,
    modifier: Modifier = Modifier,
) {
    var ticker by remember { mutableStateOf<MarketData.Ticker?>(null) }
    LaunchedEffect(visible, coin) {
        ticker = if (visible && coin != null) MarketData.ticker24h(coin.pair) else null
    }
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val likedIds by MorePrefs.likedIds.collectAsStateWithLifecycle()
    var copiedId by remember(coin) { mutableStateOf(false) }
    LaunchedEffect(copiedId) {
        if (copiedId) {
            delay(1600)
            copiedId = false
        }
    }
    if (coin == null) return

    BottomSheetScaffold(visible = visible, title = coin.name, onClose = onClose, modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CoinBadge(coin.symbol, coin.name, 40.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = coin.symbol,
                    color = SheetFg.copy(alpha = 0.55f),
                    style = TextStyle(
                        fontFamily = IslandSans,
                        fontWeight = FontWeight.Normal,
                        fontSize = 13.sp,
                    ),
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = ticker?.let { "$" + formatChartPrice(it.price) } ?: "—",
                    color = SheetFg,
                    style = TextStyle(
                        fontFamily = IslandMono,
                        fontWeight = FontWeight.Medium,
                        fontSize = 16.sp,
                        fontFeatureSettings = "tnum",
                    ),
                )
                ticker?.let {
                    Text(
                        text = (if (it.changePct >= 0) "+" else "") +
                            String.format(java.util.Locale.US, "%.2f%%", it.changePct),
                        color = if (it.changePct >= 0) Color(0xFF30D158) else Color(0xFFFF453A),
                        style = TextStyle(
                            fontFamily = IslandMono,
                            fontWeight = FontWeight.Medium,
                            fontSize = 12.sp,
                            fontFeatureSettings = "tnum",
                        ),
                    )
                }
            }
        }

        CoinMenuRow(R.drawable.ic_chart_line, "View chart") { onViewChart(coin) }
        CoinMenuRow(R.drawable.ic_news, "News") { onNews(coin) }
        CoinMenuRow(R.drawable.ic_bell, "Set price alert") { onSetAlert(coin) }
        CoinMenuRow(R.drawable.ic_island_pill, "Use as closed-island coin") {
            onUseAsIslandCoin(coin)
        }
        CoinMenuRow(
            R.drawable.ic_heart,
            if (coin.id in likedIds) "Unlike" else "Like",
        ) {
            MorePrefs.toggleLiked(context, coin.id)
        }
        CoinMenuRow(
            R.drawable.ic_clipboard,
            if (copiedId) "Copied" else "Copy coin ID",
        ) {
            clipboard.setText(AnnotatedString(coin.cg))
            copiedId = true
        }
    }
}

@Composable
private fun CoinMenuRow(iconRes: Int, label: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { onClick() }
            .padding(horizontal = 10.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = SheetFg,
            modifier = Modifier.size(24.dp),
        )
        Spacer(Modifier.width(14.dp))
        Text(
            text = label,
            color = SheetFg,
            style = TextStyle(
                fontFamily = IslandSans,
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp,
            ),
        )
    }
}

/**
 * Recent Jupiter swaps for the connected wallet, read from chain
 * (see JupiterTrades). No account login exists for Jupiter — the
 * wallet address is the connection. Tap a trade to open it on
 * Solscan.
 */
@Composable
internal fun JupiterTradesSheet(
    visible: Boolean,
    walletAddress: String?,
    network: SolanaNetwork,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var trades by remember { mutableStateOf<List<JupiterTrade>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var reloadKey by remember { mutableIntStateOf(0) }
    val uriHandler = LocalUriHandler.current

    LaunchedEffect(visible, walletAddress, network, reloadKey) {
        if (!visible || walletAddress == null) return@LaunchedEffect
        loading = true
        failed = false
        val fresh = JupiterTrades.recentTrades(walletAddress, network)
        trades = fresh
        loading = false
        failed = fresh.isEmpty()
    }

    BottomSheetScaffold(visible = visible, title = "Trades", onClose = onClose, modifier = modifier) {
        when {
            walletAddress == null -> {
                Text(
                    text = "Connect a wallet to see its swaps.",
                    color = SheetFg.copy(alpha = 0.65f),
                    style = TextStyle(fontFamily = IslandSans, fontSize = 13.5.sp),
                    modifier = Modifier.padding(vertical = 18.dp),
                )
            }
            loading && trades.isEmpty() -> {
                Text(
                    text = "Loading trades…",
                    color = SheetFg.copy(alpha = 0.55f),
                    style = TextStyle(fontFamily = IslandSans, fontSize = 13.5.sp),
                    modifier = Modifier.padding(vertical = 18.dp),
                )
            }
            trades.isEmpty() -> {
                Column(Modifier.padding(vertical = 18.dp)) {
                    Text(
                        text = if (failed) {
                            "Could not load trades."
                        } else {
                            "No swaps found for this wallet yet."
                        },
                        color = SheetFg.copy(alpha = 0.7f),
                        style = TextStyle(fontFamily = IslandSans, fontSize = 13.5.sp),
                    )
                    Spacer(Modifier.height(12.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color.White)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) { reloadKey++ }
                            .padding(horizontal = 16.dp, vertical = 9.dp),
                    ) {
                        Text(
                            text = "Try again",
                            color = Color.Black,
                            style = TextStyle(
                                fontFamily = IslandSans,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp,
                            ),
                        )
                    }
                }
            }
            else -> {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 430.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    items(trades, key = { it.signature }) { trade ->
                        val title = when {
                            !trade.success -> "Failed swap"
                            trade.outLabel.isEmpty() -> trade.inLabel
                            else -> trade.inLabel + " → " + trade.outLabel
                        }
                        val subtitle = buildList {
                            if (trade.inAmount.isNotEmpty()) {
                                add("-" + trade.inAmount + " " + trade.inLabel)
                            }
                            if (trade.outAmount.isNotEmpty()) {
                                add("+" + trade.outAmount + " " + trade.outLabel)
                            }
                        }.joinToString(" · ").ifEmpty { "No balance change" }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                ) {
                                    runCatching {
                                        uriHandler.openUri("https://solscan.io/tx/" + trade.signature)
                                    }
                                }
                                .padding(horizontal = 10.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.10f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_swap),
                                    contentDescription = null,
                                    tint = SheetFg,
                                    modifier = Modifier.size(17.dp),
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = title,
                                    color = SheetFg,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = TextStyle(
                                        fontFamily = IslandSans,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 15.sp,
                                    ),
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = subtitle,
                                    color = SheetFg.copy(alpha = 0.55f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = TextStyle(
                                        fontFamily = IslandMono,
                                        fontWeight = FontWeight.Normal,
                                        fontSize = 12.sp,
                                        fontFeatureSettings = "tnum",
                                    ),
                                )
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    text = timeAgoText(trade.atMillis / 1000),
                                    color = SheetFg.copy(alpha = 0.45f),
                                    style = TextStyle(
                                        fontFamily = IslandSans,
                                        fontWeight = FontWeight.Normal,
                                        fontSize = 11.sp,
                                    ),
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = trade.signature.take(8) + "…",
                                    color = SheetFg.copy(alpha = 0.35f),
                                    style = TextStyle(
                                        fontFamily = IslandMono,
                                        fontWeight = FontWeight.Normal,
                                        fontSize = 11.sp,
                                    ),
                                )
                            }
                        }
                    }
                    item {
                        Text(
                            text = "Wallet swaps on Solana via CoinGecko. Tap a trade to view it on Solscan.",
                            color = SheetFg.copy(alpha = 0.4f),
                            style = TextStyle(
                                fontFamily = IslandSans,
                                fontWeight = FontWeight.Normal,
                                fontSize = 11.sp,
                            ),
                            modifier = Modifier.padding(top = 10.dp),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Coin search at the top of the More sheet (owner request):
 * search/list coins via CoinGecko, tap Add, and the coin joins every
 * coin list in the app — chart chooser, closed-island coin
 * picker, price alerts, Home closed-island chips, and the send
 * picker when CoinGecko resolves a verified mint for it. Tapping
 * “Added ✓” on a custom coin removes it again.
 */
@Composable
private fun CoinSearchSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<MarketData.CgSearchCoin>>(emptyList()) }
    var tickers by remember { mutableStateOf<Map<String, MarketData.Ticker>>(emptyMap()) }
    val customCoins by MorePrefs.customCoins.collectAsStateWithLifecycle()

    LaunchedEffect(query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) {
            results = emptyList()
            return@LaunchedEffect
        }
        delay(400)
        results = MarketData.coinGeckoSearch(q).take(30)
        if (results.isNotEmpty()) {
            val fresh = MarketData.allTickers()
            if (fresh.isNotEmpty()) tickers = fresh
            // Warm the result logos so rows show real icons.
            MarketData.ensureCoinLogos(context, results.map { it.id })
        }
    }

    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(999.dp))
                .background(Color.White.copy(alpha = 0.10f))
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicTextField(
                value = query,
                onValueChange = { input ->
                    query = input.filter { it.isLetterOrDigit() || it == ' ' }
                },
                singleLine = true,
                textStyle = TextStyle(
                    color = SheetFg,
                    fontFamily = IslandSans,
                    fontSize = 15.sp,
                ),
                cursorBrush = SolidColor(SheetFg),
                decorationBox = { inner ->
                    Box {
                        if (query.isEmpty()) {
                            Text(
                                text = "Search coins to add (e.g. LINK)",
                                color = SheetFg.copy(alpha = 0.4f),
                                style = TextStyle(
                                    fontFamily = IslandSans,
                                    fontSize = 15.sp,
                                ),
                            )
                        }
                        inner()
                    }
                },
                modifier = Modifier.weight(1f),
            )
        }
        if (query.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Coin data by CoinGecko",
                color = SheetFg.copy(alpha = 0.4f),
                textAlign = TextAlign.End,
                style = TextStyle(
                    fontFamily = IslandSans,
                    fontWeight = FontWeight.Normal,
                    fontSize = 10.sp,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = 4.dp, bottom = 2.dp),
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 196.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                if (results.isEmpty()) {
                    Text(
                        text = "No coins found",
                        color = SheetFg.copy(alpha = 0.5f),
                        style = TextStyle(
                            fontFamily = IslandSans,
                            fontWeight = FontWeight.Normal,
                            fontSize = 13.sp,
                        ),
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
                    )
                }
                results.forEach { result ->
                    val symbol = result.symbol
                    val addedCustom = customCoins.any {
                        it.coin.symbol.equals(symbol, ignoreCase = true)
                    }
                    val builtIn = ChartCoins.any { it.symbol.equals(symbol, ignoreCase = true) } ||
                        SendCoins.any { it.symbol.equals(symbol, ignoreCase = true) }
                    val ticker = tickers[symbol + "USDT"]
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CachedCoinImage(
                            key = result.id,
                            mint = null,
                            fallbackName = symbol,
                            modifier = Modifier.size(30.dp).clip(CircleShape),
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = symbol,
                                color = SheetFg,
                                style = TextStyle(
                                    fontFamily = IslandSans,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 15.sp,
                                ),
                            )
                            Text(
                                text = listOfNotNull(
                                    result.name.takeIf {
                                        it.isNotEmpty() && !it.equals(symbol, ignoreCase = true)
                                    },
                                    ticker?.let {
                                        "$" + formatChartPrice(it.price) + "  " +
                                            (if (it.changePct >= 0) "+" else "") +
                                            String.format(
                                                java.util.Locale.US,
                                                "%.2f%%",
                                                it.changePct,
                                            )
                                    },
                                ).joinToString(" · ").ifEmpty { symbol },
                                color = SheetFg.copy(alpha = 0.55f),
                                style = TextStyle(
                                    fontFamily = IslandSans,
                                    fontWeight = FontWeight.Normal,
                                    fontSize = 12.sp,
                                ),
                            )
                        }
                        val added = addedCustom || builtIn
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(
                                    if (added) Color.White.copy(alpha = 0.10f) else Color.White,
                                )
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                ) {
                                    when {
                                        addedCustom -> {
                                            MorePrefs.removeCustomCoin(context, symbol)
                                        }
                                        !added -> {
                                            scope.launch {
                                                val mintInfo = resolveMintForSymbol(symbol, result.id)
                                                MorePrefs.addCustomCoin(
                                                    context,
                                                    ChartCoin(
                                                        id = "custom-" + symbol.lowercase(),
                                                        symbol = symbol,
                                                        name = result.name.ifEmpty { symbol },
                                                        cg = result.id,
                                                    ),
                                                    mint = mintInfo?.first,
                                                    decimals = mintInfo?.second ?: 9,
                                                )
                                            }
                                        }
                                    }
                                }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = when {
                                    addedCustom -> "Added ✓"
                                    builtIn -> "In list"
                                    else -> "Add"
                                },
                                color = if (added) {
                                    SheetFg.copy(alpha = 0.65f)
                                } else {
                                    Color.Black
                                },
                                style = TextStyle(
                                    fontFamily = IslandSans,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 12.5.sp,
                                ),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** The More sheet: closed-island view, switches, alert sound, wallet name. */
@Composable
internal fun MoreSheet(
    visible: Boolean,
    onClose: () -> Unit,
    onOpenAlerts: () -> Unit,
    onPickIslandCoin: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var islandView by remember(visible) { mutableStateOf(false) }
    val mode by MorePrefs.closedMode.collectAsStateWithLifecycle()
    val compactCoinId by MorePrefs.compactCoinId.collectAsStateWithLifecycle()
    val hideBalance by MorePrefs.hideBalance.collectAsStateWithLifecycle()
    val vibrate by MorePrefs.vibrateOnAlert.collectAsStateWithLifecycle()
    val walletName by MorePrefs.walletName.collectAsStateWithLifecycle()
    val defaultSoundId by MorePrefs.defaultSoundId.collectAsStateWithLifecycle()
    val alerts by AlertStore.alerts.collectAsStateWithLifecycle()
    val notifEnabled by NotificationPrefs.enabled.collectAsStateWithLifecycle()
    val notifAlerts by NotificationPrefs.alerts.collectAsStateWithLifecycle()
    val notifTrades by NotificationPrefs.trades.collectAsStateWithLifecycle()
    val compactCoin = chartCoinById(compactCoinId)
    var ticker by remember { mutableStateOf<MarketData.Ticker?>(null) }

    LaunchedEffect(visible, compactCoinId) {
        if (visible) ticker = MarketData.ticker24h(compactCoin.pair)
    }

    BottomSheetScaffold(
        visible = visible,
        title = if (islandView) "Closed island" else "More",
        onClose = onClose,
        onBack = if (islandView) ({ islandView = false }) else null,
        modifier = modifier,
    ) {
        if (!islandView) {
            CoinSearchSection()
            Spacer(Modifier.height(14.dp))
            MoreRow(
                iconRes = R.drawable.ic_island_pill,
                name = "Closed island",
                value = when (mode) {
                    ClosedMode.Coin -> "${compactCoin.symbol} price"
                    ClosedMode.Balance -> "Balance"
                    ClosedMode.Trade -> "Trade status"
                    ClosedMode.Rotate -> "Rotating"
                    ClosedMode.Alerts -> "Price alerts"
                    ClosedMode.Time -> "Time & date"
                    ClosedMode.Plain -> "Plain"
                },
                chevron = true,
            ) { islandView = true }

            Spacer(Modifier.height(6.dp))
            MoreSwitchRow(R.drawable.ic_eye, "Hide balance", hideBalance) {
                MorePrefs.setHideBalance(context, it)
            }
            Spacer(Modifier.height(6.dp))
            MoreSwitchRow(R.drawable.ic_phone_vibrate, "Vibrate on alert", vibrate) {
                MorePrefs.setVibrateOnAlert(context, it)
            }

            Spacer(Modifier.height(6.dp))
            MoreRow(
                iconRes = R.drawable.ic_bell,
                name = "Price alerts",
                value = if (alerts.isEmpty()) "None" else "${alerts.size} set",
                chevron = true,
            ) { onOpenAlerts() }

            Spacer(Modifier.height(6.dp))
            // System notifications (permission asked when turning on).
            // Collapsible: tap the row to reveal the two sub-options
            // underneath; collapsed by default to save space.
            var notifExpanded by remember { mutableStateOf(false) }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { if (notifEnabled) notifExpanded = !notifExpanded }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_bell),
                    contentDescription = null,
                    tint = SheetFg,
                    modifier = Modifier.size(24.dp),
                )
                Spacer(Modifier.width(14.dp))
                Text(
                    text = "Notifications",
                    color = SheetFg,
                    style = TextStyle(
                        fontFamily = IslandSans,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                    ),
                    modifier = Modifier.weight(1f),
                )
                Switch(
                    checked = notifEnabled,
                    onCheckedChange = { want ->
                        if (want) {
                            val needsPermission =
                                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                    ContextCompat.checkSelfPermission(
                                        context,
                                        Manifest.permission.POST_NOTIFICATIONS,
                                    ) != PackageManager.PERMISSION_GRANTED
                            if (needsPermission) {
                                (context as? Activity)?.requestPermissions(
                                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                                    4417,
                                )
                            }
                            NotificationPrefs.setEnabled(context, true)
                        } else {
                            NotificationPrefs.setEnabled(context, false)
                            notifExpanded = false
                        }
                    },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.Black,
                        checkedTrackColor = Color.White,
                        checkedBorderColor = Color.Transparent,
                        uncheckedThumbColor = SheetFg.copy(alpha = 0.6f),
                        uncheckedTrackColor = Color.White.copy(alpha = 0.15f),
                        uncheckedBorderColor = Color.Transparent,
                    ),
                )
                Spacer(Modifier.width(8.dp))
                Icon(
                    painter = painterResource(R.drawable.ic_chevron_down),
                    contentDescription = if (notifExpanded) "Collapse notification options" else "Expand notification options",
                    tint = SheetFg.copy(alpha = 0.55f),
                    modifier = Modifier
                        .size(18.dp)
                        .graphicsLayer { rotationZ = if (notifExpanded) 180f else 0f },
                )
            }
            if (notifEnabled && notifExpanded) {
                Spacer(Modifier.height(6.dp))
                Box(Modifier.padding(start = 16.dp)) {
                    MoreSwitchRow(R.drawable.ic_chart_line, "Alert notifications", notifAlerts) {
                        NotificationPrefs.setAlerts(context, it)
                    }
                }
                Spacer(Modifier.height(6.dp))
                Box(Modifier.padding(start = 16.dp)) {
                    MoreSwitchRow(R.drawable.ic_swap, "Trade notifications", notifTrades) {
                        NotificationPrefs.setTrades(context, it)
                    }
                }
            }

            Spacer(Modifier.height(6.dp))
        } else {
            // Mini preview of the closed pill in the chosen mode: the
            // real CompactFace in that mode, not always the coin mode.
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 190.dp, height = 32.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color.White.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    CompactFace(
                        data = IslandData(),
                        mode = mode,
                        coinSymbol = compactCoin.symbol,
                        coinName = compactCoin.name,
                        coinTicker = ticker,
                        clockMillis = System.currentTimeMillis(),
                        nextAlertText = alerts.firstOrNull { it.enabled }?.let { alert ->
                            val label = if (alert.portfolio) {
                                "Wallet"
                            } else {
                                chartCoinById(alert.coinId).symbol
                            }
                            label + " " + (if (alert.above) "≥ $" else "≤ $") +
                                formatChartPrice(alert.target)
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            Spacer(Modifier.height(16.dp))

            // Removed modes (Alerts / Time / Plain) migrate to Coin
            // if still selected from before.
            LaunchedEffect(mode) {
                if (mode == ClosedMode.Alerts ||
                    mode == ClosedMode.Time ||
                    mode == ClosedMode.Plain
                ) {
                    MorePrefs.setClosedMode(context, ClosedMode.Coin)
                }
            }
            val modeIcons = listOf(
                ClosedMode.Coin to R.drawable.ic_coin_b,
                ClosedMode.Balance to R.drawable.ic_wallet,
                ClosedMode.Trade to R.drawable.ic_swap,
                ClosedMode.Rotate to R.drawable.ic_refresh,
            )
            modeIcons.forEachIndexed { index, (itemMode, iconRes) ->
                val selected = mode == itemMode
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        // Selected mode: gray row bg (same as picker).
                        .background(
                            if (selected) Color.White.copy(alpha = 0.12f) else Color.Transparent,
                            RoundedCornerShape(14.dp),
                        )
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { MorePrefs.setClosedMode(context, itemMode) }
                        .padding(horizontal = 10.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Big naked icons (no discs — small icons in
                    // circles rendered faint/glitchy).
                    Icon(
                        painter = painterResource(iconRes),
                        contentDescription = null,
                        tint = SheetFg,
                        modifier = Modifier.size(28.dp),
                    )
                    Spacer(Modifier.width(14.dp))
                    Text(
                        text = itemMode.label,
                        color = SheetFg,
                        style = TextStyle(
                            fontFamily = IslandSans,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 15.sp,
                        ),
                        modifier = Modifier.weight(1f),
                    )
                    if (selected) {
                        Icon(
                            painter = painterResource(R.drawable.ic_tick),
                            contentDescription = null,
                            tint = Color(0xFF30D158),
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                if (index < modeIcons.lastIndex) {
                    Spacer(Modifier.height(6.dp))
                }
            }

            Spacer(Modifier.height(12.dp))
            MoreRow(
                iconRes = R.drawable.ic_coin_b,
                name = "Coin",
                value = compactCoin.symbol,
                chevron = true,
            ) { onPickIslandCoin() }
        }
    }
}

@Composable
private fun MoreRow(
    iconRes: Int,
    name: String,
    value: String? = null,
    chevron: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { onClick() }
            .padding(horizontal = 10.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = SheetFg,
            modifier = Modifier.size(24.dp),
        )
        Spacer(Modifier.width(14.dp))
        Text(
            text = name,
            color = SheetFg,
            style = TextStyle(
                fontFamily = IslandSans,
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp,
            ),
            modifier = Modifier.weight(1f),
        )
        if (value != null) {
            Text(
                text = value,
                color = SheetFg.copy(alpha = 0.55f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = TextStyle(
                    fontFamily = IslandSans,
                    fontWeight = FontWeight.Normal,
                    fontSize = 14.sp,
                ),
            )
            Spacer(Modifier.width(6.dp))
        }
        if (chevron) {
            Icon(
                painter = painterResource(R.drawable.ic_chevron_down),
                contentDescription = null,
                tint = SheetFg.copy(alpha = 0.55f),
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun MoreSwitchRow(iconRes: Int, name: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val haptics = LocalHapticFeedback.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = SheetFg,
            modifier = Modifier.size(24.dp),
        )
        Spacer(Modifier.width(14.dp))
        Text(
            text = name,
            color = SheetFg,
            style = TextStyle(
                fontFamily = IslandSans,
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp,
            ),
            modifier = Modifier.weight(1f),
        )
        Box(
            modifier = Modifier
                .size(width = 50.dp, height = 30.dp)
                .clip(RoundedCornerShape(15.dp))
                .background(if (checked) Color(0xFF30D158) else Color.White.copy(alpha = 0.18f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onChange(!checked)
                }
                .padding(3.dp),
            contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
        ) {
            Box(
                Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(Color.White),
            )
        }
    }
}

/** Price alerts: coin list, then the editor for one coin. */
@Composable
internal fun AlertsSheet(
    visible: Boolean,
    onClose: () -> Unit,
    externalCoinId: String?,
    onExternalCoinConsumed: () -> Unit,
    // Long-press a coin row to open its coin menu (HTML hold gesture).
    onCoinMenu: (ChartCoin) -> Unit = {},
    // Current total wallet (SOL balance) value, for the
    // portfolio-value alert card/editor.
    walletTotalUsd: Double? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val alerts by AlertStore.alerts.collectAsStateWithLifecycle()
    val likedIds by MorePrefs.likedIds.collectAsStateWithLifecycle()
    val defaultSoundId by MorePrefs.defaultSoundId.collectAsStateWithLifecycle()
    var tickers by remember { mutableStateOf<Map<String, MarketData.Ticker>>(emptyMap()) }
    var editingCoinId by remember(visible) { mutableStateOf<String?>(null) }
    var editingPortfolio by remember(visible) { mutableStateOf(false) }
    var alertEnabled by remember { mutableStateOf(true) }
    var above by remember { mutableStateOf(true) }
    var targetText by remember { mutableStateOf("") }
    var sliderPct by remember { mutableFloatStateOf(0f) }
    var soundId by remember { mutableStateOf("chime") }
    var soundOpen by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(visible) {
        if (visible) {
            val fresh = MarketData.allTickers()
            if (fresh.isNotEmpty()) tickers = fresh
        }
    }

    LaunchedEffect(externalCoinId, visible) {
        if (visible && externalCoinId != null) {
            openEditor(externalCoinId, alerts, tickers, defaultSoundId) { coinId, isAbove, target, sound, enabled ->
                editingCoinId = coinId
                editingPortfolio = false
                above = isAbove
                targetText = target
                soundId = sound
                alertEnabled = enabled
                val coin = chartCoinById(coinId)
                val price = tickers[coin.pair]?.price
                sliderPct = if (price != null && price > 0) {
                    val parsed = target.toDoubleOrNull()
                    if (parsed != null) (((parsed - price) / price) * 100).toFloat().coerceIn(-50f, 50f) else 0f
                } else {
                    0f
                }
                error = null
            }
            onExternalCoinConsumed()
        }
    }

    val editingCoin = editingCoinId?.let(::chartCoinById)
    val editingTicker = editingCoin?.let { tickers[it.pair] }
    val existingAlert = alerts.firstOrNull { it.coinId == editingCoinId }

    BottomSheetScaffold(
        visible = visible,
        title = when {
            editingPortfolio -> "Wallet value alert"
            editingCoin != null -> "Price alert"
            else -> "Price alerts"
        },
        onClose = onClose,
        onBack = when {
            editingPortfolio -> ({ editingPortfolio = false })
            editingCoin != null -> ({ editingCoinId = null })
            else -> null
        },
        modifier = modifier,
    ) {
        if (editingPortfolio) {
            PortfolioAlertEditor(
                totalUsd = walletTotalUsd,
                existing = alerts.firstOrNull { it.portfolio },
                targetText = targetText,
                onTargetChange = { input ->
                    targetText = input.filter { it.isDigit() || it == '.' }
                    val total = walletTotalUsd
                    val parsed = targetText.toDoubleOrNull()
                    sliderPct = if (total != null && total > 0 && parsed != null) {
                        (((parsed - total) / total) * 100).toFloat().coerceIn(-50f, 50f)
                    } else {
                        sliderPct
                    }
                },
                sliderPct = sliderPct,
                onSliderChange = { pct ->
                    sliderPct = pct
                    above = pct >= 0f
                    val total = walletTotalUsd
                    if (total != null) {
                        targetText = trimNum(total * (1.0 + pct / 100.0))
                    }
                },
                soundId = soundId,
                onSoundChange = { soundId = it },
                enabled = alertEnabled,
                onEnabledChange = { alertEnabled = it },
                error = error,
                onRemove = {
                    AlertStore.remove(context, PORTFOLIO_ALERT_ID)
                    editingPortfolio = false
                },
                onSave = {
                    val target = targetText.toDoubleOrNull()
                    val total = walletTotalUsd
                    // Direction derived from target vs current total.
                    val effectiveAbove = if (total != null && total > 0 && target != null) {
                        target >= total
                    } else {
                        sliderPct >= 0f
                    }
                    if (target == null || target <= 0) {
                        error = "Enter a target value first."
                    } else if (total != null && total > 0 &&
                        ((effectiveAbove && target <= total) || (!effectiveAbove && target >= total))
                    ) {
                        error = "Target already reached at the current value — move it further."
                    } else {
                        AlertStore.upsert(
                            context,
                            PriceAlert(
                                coinId = PORTFOLIO_ALERT_ID,
                                above = effectiveAbove,
                                target = target,
                                soundId = soundId,
                                enabled = alertEnabled,
                                portfolio = true,
                            ),
                        )
                        editingPortfolio = false
                    }
                },
            )
        } else if (editingCoin == null) {
            val customCoins by MorePrefs.customCoins.collectAsStateWithLifecycle()
            val effectiveCoins = ChartCoins +
                customCoins.map { it.coin }.filter { c ->
                    ChartCoins.none { it.symbol.equals(c.symbol, ignoreCase = true) }
                }
            val setCoins = effectiveCoins.filter { c ->
                alerts.any { it.coinId == c.id && !it.portfolio }
            }
            val unsetCoins = effectiveCoins.filter { c ->
                alerts.none { it.coinId == c.id && !it.portfolio }
            }
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 430.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                // Portfolio total-value alert card.
                item(key = "portfolio-alert") {
                    val pAlert = alerts.firstOrNull { it.portfolio }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color.White.copy(alpha = 0.06f))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) {
                                editingPortfolio = true
                                editingCoinId = null
                                above = pAlert?.above ?: true
                                targetText = pAlert?.let { trimNum(it.target) }
                                    ?: walletTotalUsd?.let { trimNum(it * 1.05) }.orEmpty()
                                soundId = pAlert?.soundId ?: defaultSoundId
                                alertEnabled = pAlert?.enabled ?: true
                                val total = walletTotalUsd
                                val parsed = targetText.toDoubleOrNull()
                                sliderPct = if (total != null && total > 0 && parsed != null) {
                                    (((parsed - total) / total) * 100).toFloat()
                                        .coerceIn(-50f, 50f)
                                } else {
                                    0f
                                }
                                soundOpen = false
                                error = null
                            }
                            .padding(horizontal = 10.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_wallet),
                            contentDescription = null,
                            tint = SheetFg,
                            modifier = Modifier.size(28.dp),
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = "Total wallet value",
                            color = SheetFg,
                            style = TextStyle(
                                fontFamily = IslandSans,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 15.sp,
                            ),
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = walletTotalUsd?.let { "$" + formatChartPrice(it) } ?: "—",
                            color = SheetFg,
                            style = TextStyle(
                                fontFamily = IslandMono,
                                fontWeight = FontWeight.Medium,
                                fontSize = 15.sp,
                                fontFeatureSettings = "tnum",
                            ),
                        )
                        if (pAlert != null) {
                            Spacer(Modifier.width(8.dp))
                            Switch(
                                checked = pAlert.enabled,
                                onCheckedChange = {
                                    AlertStore.setEnabled(context, PORTFOLIO_ALERT_ID, it)
                                },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.Black,
                                    checkedTrackColor = Color.White,
                                    checkedBorderColor = Color.Transparent,
                                    uncheckedThumbColor = SheetFg.copy(alpha = 0.6f),
                                    uncheckedTrackColor = Color.White.copy(alpha = 0.15f),
                                    uncheckedBorderColor = Color.Transparent,
                                ),
                            )
                        }
                    }
                }
                // MY ALERTS (owner request): a dedicated section
                // listing every set coin alert — tap to edit the
                // target, switch to enable/pause, swipe-left to
                // delete, long-press for the coin menu. Unset
                // coins follow under ALL COINS (tap to set one).
                item(key = "my-alerts-title") {
                    Box(Modifier.padding(top = 4.dp)) { AlertLabel("MY ALERTS") }
                }
                if (setCoins.isEmpty()) {
                    item(key = "my-alerts-empty") {
                        Text(
                            text = "No alerts yet — tap a coin below to set one.",
                            color = SheetFg.copy(alpha = 0.5f),
                            style = TextStyle(
                                fontFamily = IslandSans,
                                fontWeight = FontWeight.Normal,
                                fontSize = 13.sp,
                            ),
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
                        )
                    }
                }
                items(setCoins, key = { it.id }) { coin ->
                    AlertCoinRow(
                        coin = coin,
                        ticker = tickers[coin.pair],
                        alert = alerts.firstOrNull { it.coinId == coin.id && !it.portfolio },
                        liked = coin.id in likedIds,
                        onLongClick = { onCoinMenu(coin) },
                        onToggleEnabled = { enabled ->
                            AlertStore.setEnabled(context, coin.id, enabled)
                        },
                        onDelete = { AlertStore.remove(context, coin.id) },
                        onClick = {
                            openEditor(coin.id, alerts, tickers, defaultSoundId) { coinId, isAbove, target, sound, enabled ->
                                editingCoinId = coinId
                                editingPortfolio = false
                                above = isAbove
                                targetText = target
                                soundId = sound
                                alertEnabled = enabled
                                val price = tickers[chartCoinById(coinId).pair]?.price
                                sliderPct = if (price != null && price > 0) {
                                    val parsed = target.toDoubleOrNull()
                                    if (parsed != null) (((parsed - price) / price) * 100).toFloat().coerceIn(-50f, 50f) else 0f
                                } else {
                                    0f
                                }
                                error = null
                            }
                        },
                    )
                }
                if (unsetCoins.isNotEmpty()) {
                    item(key = "all-coins-title") {
                        Box(Modifier.padding(top = 8.dp)) { AlertLabel("ALL COINS") }
                    }
                }
                items(unsetCoins, key = { it.id }) { coin ->
                    AlertCoinRow(
                        coin = coin,
                        ticker = tickers[coin.pair],
                        alert = alerts.firstOrNull { it.coinId == coin.id && !it.portfolio },
                        liked = coin.id in likedIds,
                        onLongClick = { onCoinMenu(coin) },
                        onToggleEnabled = { enabled ->
                            AlertStore.setEnabled(context, coin.id, enabled)
                        },
                        onDelete = { AlertStore.remove(context, coin.id) },
                        onClick = {
                            openEditor(coin.id, alerts, tickers, defaultSoundId) { coinId, isAbove, target, sound, enabled ->
                                editingCoinId = coinId
                                editingPortfolio = false
                                above = isAbove
                                targetText = target
                                soundId = sound
                                alertEnabled = enabled
                                val price = tickers[chartCoinById(coinId).pair]?.price
                                sliderPct = if (price != null && price > 0) {
                                    val parsed = target.toDoubleOrNull()
                                    if (parsed != null) (((parsed - price) / price) * 100).toFloat().coerceIn(-50f, 50f) else 0f
                                } else {
                                    0f
                                }
                                error = null
                            }
                        },
                    )
                }
            }
        } else {
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CoinBadge(editingCoin.symbol, editingCoin.name, 36.dp)
                    Spacer(Modifier.width(11.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = editingCoin.name,
                            color = SheetFg,
                            style = TextStyle(
                                fontFamily = IslandSans,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 15.sp,
                            ),
                        )
                        Text(
                            text = editingCoin.symbol,
                            color = SheetFg.copy(alpha = 0.5f),
                            style = TextStyle(
                                fontFamily = IslandSans,
                                fontWeight = FontWeight.Normal,
                                fontSize = 12.5.sp,
                            ),
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        RollingText(
                            text = editingTicker?.let { "$" + formatChartPrice(it.price) } ?: "—",
                            color = SheetFg,
                            style = TextStyle(
                                fontFamily = IslandMono,
                                fontWeight = FontWeight.Medium,
                                fontSize = 15.sp,
                                fontFeatureSettings = "tnum",
                            ),
                        )
                        Text(
                            text = "Current price",
                            color = SheetFg.copy(alpha = 0.45f),
                            style = TextStyle(
                                fontFamily = IslandSans,
                                fontWeight = FontWeight.Normal,
                                fontSize = 11.sp,
                            ),
                        )
                    }
                }

                if (existingAlert != null) {
                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Alert enabled",
                            color = SheetFg,
                            style = TextStyle(
                                fontFamily = IslandSans,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp,
                            ),
                            modifier = Modifier.weight(1f),
                        )
                        Switch(
                            checked = alertEnabled,
                            onCheckedChange = { enabled ->
                                alertEnabled = enabled
                                AlertStore.setEnabled(context, editingCoin.id, enabled)
                            },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.Black,
                                checkedTrackColor = Color.White,
                                checkedBorderColor = Color.Transparent,
                                uncheckedThumbColor = SheetFg.copy(alpha = 0.6f),
                                uncheckedTrackColor = Color.White.copy(alpha = 0.15f),
                                uncheckedBorderColor = Color.Transparent,
                            ),
                        )
                    }
                }

                Spacer(Modifier.height(18.dp))
                AlertLabel("ALERT ME WHEN PRICE GOES")
                // No Above/Below buttons (owner request): direction
                // follows the target vs the current price — set the
                // target (field, slider or % chips) and this chip
                // shows which side it lands on. Save derives the
                // same way, so direction can never disagree.
                AlertDirectionChip(above = sliderPct >= 0f)

                Spacer(Modifier.height(16.dp))
                AlertLabel("TARGET PRICE")
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "$",
                        color = SheetFg.copy(alpha = 0.55f),
                        style = TextStyle(
                            fontFamily = IslandMono,
                            fontWeight = FontWeight.Medium,
                            fontSize = 26.sp,
                        ),
                    )
                    Spacer(Modifier.width(4.dp))
                    BasicTextField(
                        value = targetText,
                        onValueChange = { input ->
                            targetText = input.filter { it.isDigit() || it == '.' }
                            val price = editingTicker?.price
                            val parsed = targetText.toDoubleOrNull()
                            sliderPct = if (price != null && price > 0 && parsed != null) {
                                (((parsed - price) / price) * 100).toFloat().coerceIn(-50f, 50f)
                            } else {
                                sliderPct
                            }
                            above = sliderPct >= 0f
                        },
                        singleLine = true,
                        textStyle = TextStyle(
                            fontFamily = IslandMono,
                            fontWeight = FontWeight.Medium,
                            fontSize = 26.sp,
                            color = SheetFg,
                            fontFeatureSettings = "tnum",
                        ),
                        cursorBrush = SolidColor(SheetFg),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        decorationBox = { inner ->
                            Box {
                                if (targetText.isEmpty()) {
                                    Text(
                                        text = "0.00",
                                        color = SheetFg.copy(alpha = 0.3f),
                                        style = TextStyle(
                                            fontFamily = IslandMono,
                                            fontWeight = FontWeight.Medium,
                                            fontSize = 26.sp,
                                        ),
                                    )
                                }
                                inner()
                            }
                        },
                        modifier = Modifier.weight(1f),
                    )
                    val pctText = remember(sliderPct, editingTicker?.price, targetText) {
                        val price = editingTicker?.price
                        val parsed = targetText.toDoubleOrNull()
                        if (price != null && price > 0 && parsed != null) {
                            String.format(java.util.Locale.US, "%+.1f%%", (parsed - price) / price * 100)
                        } else {
                            String.format(java.util.Locale.US, "%+.1f%%", sliderPct.toDouble())
                        }
                    }
                    Text(
                        text = pctText,
                        color = SheetFg.copy(alpha = 0.55f),
                        style = TextStyle(
                            fontFamily = IslandMono,
                            fontWeight = FontWeight.Medium,
                            fontSize = 14.sp,
                            fontFeatureSettings = "tnum",
                        ),
                    )
                }

                Slider(
                    value = sliderPct,
                    onValueChange = { pct ->
                        sliderPct = pct
                        above = pct >= 0f
                        val price = editingTicker?.price
                        if (price != null) {
                            targetText = trimNum(price * (1.0 + pct / 100.0))
                        }
                    },
                    valueRange = -50f..50f,
                    colors = SliderDefaults.colors(
                        thumbColor = SheetFg,
                        activeTrackColor = SheetFg,
                        inactiveTrackColor = SheetFg.copy(alpha = 0.2f),
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("-50%", color = SheetFg.copy(alpha = 0.45f), style = TextStyle(fontSize = 11.sp, fontFamily = IslandMono))
                    Text("Current", color = SheetFg.copy(alpha = 0.45f), style = TextStyle(fontSize = 11.sp, fontFamily = IslandSans))
                    Text("+50%", color = SheetFg.copy(alpha = 0.45f), style = TextStyle(fontSize = 11.sp, fontFamily = IslandMono))
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(-10f, -5f, 5f, 10f).forEach { pct ->
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(Color.White.copy(alpha = 0.10f))
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                ) {
                                    above = pct >= 0
                                    sliderPct = pct
                                    editingTicker?.price?.let { price ->
                                        targetText = trimNum(price * (1.0 + pct / 100.0))
                                    }
                                }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = String.format(java.util.Locale.US, "%+.0f%%", pct),
                                color = SheetFg,
                                style = TextStyle(
                                    fontFamily = IslandMono,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 12.sp,
                                    fontFeatureSettings = "tnum",
                                ),
                            )
                        }
                    }
                }

                if (error != null) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = error ?: "",
                        color = Color(0xFFFFD60A),
                        style = TextStyle(
                            fontFamily = IslandSans,
                            fontWeight = FontWeight.Normal,
                            fontSize = 13.sp,
                        ),
                    )
                }

                Spacer(Modifier.height(16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (existingAlert != null) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(Color.White.copy(alpha = 0.12f))
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                ) {
                                    AlertStore.remove(context, editingCoin.id)
                                    editingCoinId = null
                                }
                                .padding(horizontal = 18.dp, vertical = 12.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "Remove",
                                color = Color(0xFFFF453A),
                                style = TextStyle(
                                    fontFamily = IslandSans,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 14.5.sp,
                                ),
                            )
                        }
                    }
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .clip(RoundedCornerShape(24.dp))
                            .background(Color.White)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) {
                                val target = targetText.toDoubleOrNull()
                                val price = editingTicker?.price
                                // Direction is derived, not chosen:
                                // above when the target sits at/above
                                // the current price.
                                val effectiveAbove = if (price != null && price > 0 && target != null) {
                                    target >= price
                                } else {
                                    above
                                }
                                if (target == null || target <= 0) {
                                    error = "Enter a target price first."
                                } else if (price != null && price > 0 &&
                                    ((effectiveAbove && target <= price) || (!effectiveAbove && target >= price))
                                ) {
                                    error = "Target already reached at the current price — move it further."
                                } else {
                                    AlertStore.upsert(
                                        context,
                                        PriceAlert(
                                            coinId = editingCoin.id,
                                            above = effectiveAbove,
                                            target = target,
                                            soundId = soundId,
                                            enabled = alertEnabled,
                                        ),
                                    )
                                    editingCoinId = null
                                }
                            },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_bell),
                            contentDescription = null,
                            tint = Color.Black,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (existingAlert != null) "Update alert" else "Set alert",
                            color = Color.Black,
                            style = TextStyle(
                                fontFamily = IslandSans,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 15.sp,
                            ),
                        )
                    }
                }
            }
        }
    }
}

/**
 * One coin row in the alerts list: badge, name, live status line
 * (price/day-change with no alert, target + distance with one),
 * an enable switch when an alert exists, tap to edit, long-press
 * for the coin menu, swipe-left to delete the alert.
 */
@Composable
private fun AlertCoinRow(
    coin: ChartCoin,
    ticker: MarketData.Ticker?,
    alert: PriceAlert?,
    liked: Boolean,
    onLongClick: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onDelete: () -> Unit,
    onClick: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val dismissState = rememberSwipeToDismissBoxState(confirmValueChange = { value ->
        if (value == SwipeToDismissBoxValue.EndToStart && alert != null) {
            onDelete()
            false
        } else {
            false
        }
    })
    val statusText = when {
        alert == null -> ticker?.let {
            "$" + formatChartPrice(it.price) + "  " +
                (if (it.changePct >= 0) "+" else "") +
                String.format(java.util.Locale.US, "%.2f%%", it.changePct)
        } ?: "No alert · tap to set"
        !alert.enabled -> (if (alert.above) "Above $" else "Below $") +
            formatChartPrice(alert.target) + " · Paused"
        else -> (if (alert.above) "Above $" else "Below $") +
            formatChartPrice(alert.target) +
            ticker?.price?.let { price ->
                if (price > 0) {
                    " · " + String.format(
                        java.util.Locale.US,
                        "%+.1f%%",
                        (alert.target - price) / price * 100,
                    )
                } else {
                    ""
                }
            }.orEmpty()
    }
    val statusColor = when {
        alert != null -> SheetFg.copy(alpha = if (alert.enabled) 0.65f else 0.4f)
        ticker != null -> if (ticker.changePct >= 0) {
            Color(0xFF30D158)
        } else {
            Color(0xFFFF453A)
        }
        else -> SheetFg.copy(alpha = 0.55f)
    }
    SwipeToDismissBox(
        state = dismissState,
        enableDismissFromStartToEnd = false,
        backgroundContent = {
            Box(
                Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (alert != null) Color(0xFFFF453A) else Color.Transparent),
                contentAlignment = Alignment.CenterEnd,
            ) {
                if (alert != null) {
                    Text(
                        text = "Delete",
                        color = Color.White,
                        style = TextStyle(
                            fontFamily = IslandSans,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                        ),
                        modifier = Modifier.padding(end = 16.dp),
                    )
                }
            }
        },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(
                    if (alert != null) Color.White.copy(alpha = 0.06f) else Color.Transparent,
                    RoundedCornerShape(14.dp),
                )
                .combinedClickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onClick,
                    onLongClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        onLongClick()
                    },
                )
                .graphicsLayer { alpha = if (alert?.enabled == false) 0.45f else 1f }
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CoinBadge(coin.symbol, coin.name, 36.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = coin.name,
                        color = SheetFg,
                        style = TextStyle(
                            fontFamily = IslandSans,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 15.sp,
                        ),
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (liked) {
                        Spacer(Modifier.width(4.dp))
                        Icon(
                            painter = painterResource(R.drawable.ic_heart),
                            contentDescription = null,
                            tint = Color(0xFFFF453A),
                            modifier = Modifier.size(12.dp),
                        )
                    }
                }
                Spacer(Modifier.height(2.dp))
                RollingText(
                    text = statusText,
                    color = statusColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = TextStyle(
                        fontFamily = IslandSans,
                        fontWeight = FontWeight.Normal,
                        fontSize = 12.sp,
                    ),
                )
            }
            if (alert != null) {
                Spacer(Modifier.width(8.dp))
                Switch(
                    checked = alert.enabled,
                    onCheckedChange = onToggleEnabled,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.Black,
                        checkedTrackColor = Color.White,
                        checkedBorderColor = Color.Transparent,
                        uncheckedThumbColor = SheetFg.copy(alpha = 0.6f),
                        uncheckedTrackColor = Color.White.copy(alpha = 0.15f),
                        uncheckedBorderColor = Color.Transparent,
                    ),
                )
            } else {
                Icon(
                    painter = painterResource(R.drawable.ic_chevron_down),
                    contentDescription = null,
                    tint = SheetFg.copy(alpha = 0.5f),
                    modifier = Modifier
                        .size(16.dp)
                        .graphicsLayer { rotationZ = 270f },
                )
            }
        }
    }
}

/** Total-wallet-value alert editor (SOL balance value target). */
@Composable
private fun PortfolioAlertEditor(
    totalUsd: Double?,
    existing: PriceAlert?,
    targetText: String,
    onTargetChange: (String) -> Unit,
    sliderPct: Float,
    onSliderChange: (Float) -> Unit,
    soundId: String,
    onSoundChange: (String) -> Unit,
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    error: String?,
    onRemove: () -> Unit,
    onSave: () -> Unit,
) {
    val context = LocalContext.current
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_wallet),
                contentDescription = null,
                tint = SheetFg,
                modifier = Modifier.size(28.dp),
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = "Total wallet value",
                    color = SheetFg,
                    style = TextStyle(
                        fontFamily = IslandSans,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                    ),
                )
            }
            Text(
                text = totalUsd?.let { "$" + formatChartPrice(it) } ?: "—",
                color = SheetFg,
                style = TextStyle(
                    fontFamily = IslandMono,
                    fontWeight = FontWeight.Medium,
                    fontSize = 15.sp,
                    fontFeatureSettings = "tnum",
                ),
            )
        }

        if (existing != null) {
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Alert enabled",
                    color = SheetFg,
                    style = TextStyle(
                        fontFamily = IslandSans,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                    ),
                    modifier = Modifier.weight(1f),
                )
                Switch(
                    checked = enabled,
                    onCheckedChange = onEnabledChange,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.Black,
                        checkedTrackColor = Color.White,
                        checkedBorderColor = Color.Transparent,
                        uncheckedThumbColor = SheetFg.copy(alpha = 0.6f),
                        uncheckedTrackColor = Color.White.copy(alpha = 0.15f),
                        uncheckedBorderColor = Color.Transparent,
                    ),
                )
            }
        }

        Spacer(Modifier.height(16.dp))
        AlertLabel("ALERT ME WHEN VALUE GOES")
        // No Above/Below buttons (owner request): direction
        // follows the target vs the current total (see coin editor).
        AlertDirectionChip(above = sliderPct >= 0f)

        Spacer(Modifier.height(16.dp))
        AlertLabel("TARGET VALUE")
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "$",
                color = SheetFg.copy(alpha = 0.55f),
                style = TextStyle(
                    fontFamily = IslandMono,
                    fontWeight = FontWeight.Medium,
                    fontSize = 24.sp,
                ),
            )
            Spacer(Modifier.width(4.dp))
            BasicTextField(
                value = targetText,
                onValueChange = onTargetChange,
                singleLine = true,
                textStyle = TextStyle(
                    fontFamily = IslandMono,
                    fontWeight = FontWeight.Medium,
                    fontSize = 24.sp,
                    color = SheetFg,
                    fontFeatureSettings = "tnum",
                ),
                cursorBrush = SolidColor(SheetFg),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                decorationBox = { inner ->
                    Box {
                        if (targetText.isEmpty()) {
                            Text(
                                text = "0.00",
                                color = SheetFg.copy(alpha = 0.3f),
                                style = TextStyle(
                                    fontFamily = IslandMono,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 24.sp,
                                ),
                            )
                        }
                        inner()
                    }
                },
                modifier = Modifier.weight(1f),
            )
            val pctText = remember(sliderPct, totalUsd, targetText) {
                val parsed = targetText.toDoubleOrNull()
                if (totalUsd != null && totalUsd > 0 && parsed != null) {
                    String.format(java.util.Locale.US, "%+.1f%%", (parsed - totalUsd) / totalUsd * 100)
                } else {
                    String.format(java.util.Locale.US, "%+.1f%%", sliderPct.toDouble())
                }
            }
            Text(
                text = pctText,
                color = SheetFg.copy(alpha = 0.55f),
                style = TextStyle(
                    fontFamily = IslandMono,
                    fontWeight = FontWeight.Medium,
                    fontSize = 14.sp,
                    fontFeatureSettings = "tnum",
                ),
            )
        }
        Slider(
            value = sliderPct,
            onValueChange = onSliderChange,
            valueRange = -50f..50f,
            colors = SliderDefaults.colors(
                thumbColor = SheetFg,
                activeTrackColor = SheetFg,
                inactiveTrackColor = SheetFg.copy(alpha = 0.2f),
            ),
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("-50%", color = SheetFg.copy(alpha = 0.45f), style = TextStyle(fontSize = 11.sp, fontFamily = IslandMono))
            Text("Current", color = SheetFg.copy(alpha = 0.45f), style = TextStyle(fontSize = 11.sp, fontFamily = IslandSans))
            Text("+50%", color = SheetFg.copy(alpha = 0.45f), style = TextStyle(fontSize = 11.sp, fontFamily = IslandMono))
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(-10f, -5f, 5f, 10f).forEach { pct ->
                Box(
                    Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color.White.copy(alpha = 0.10f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) {
                            onSliderChange(pct)
                        }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = String.format(java.util.Locale.US, "%+.0f%%", pct),
                        color = SheetFg,
                        style = TextStyle(
                            fontFamily = IslandMono,
                            fontWeight = FontWeight.Medium,
                            fontSize = 12.sp,
                            fontFeatureSettings = "tnum",
                        ),
                    )
                }
            }
        }

        if (error != null) {
            Spacer(Modifier.height(10.dp))
            Text(
                text = error ?: "",
                color = Color(0xFFFFD60A),
                style = TextStyle(
                    fontFamily = IslandSans,
                    fontWeight = FontWeight.Normal,
                    fontSize = 13.sp,
                ),
            )
        }

        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (existing != null) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color.White.copy(alpha = 0.12f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { onRemove() }
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Remove",
                        color = Color(0xFFFF453A),
                        style = TextStyle(
                            fontFamily = IslandSans,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.5.sp,
                        ),
                    )
                }
            }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color.White)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { onSave() },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_bell),
                    contentDescription = null,
                    tint = Color.Black,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (existing != null) "Update alert" else "Set alert",
                    color = Color.Black,
                    style = TextStyle(
                        fontFamily = IslandSans,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                    ),
                )
            }
        }
    }
}

private fun openEditor(
    coinId: String,
    alerts: List<PriceAlert>,
    tickers: Map<String, MarketData.Ticker>,
    defaultSoundId: String,
    apply: (coinId: String, above: Boolean, target: String, soundId: String, enabled: Boolean) -> Unit,
) {
    val existing = alerts.firstOrNull { it.coinId == coinId }
    val coin = chartCoinById(coinId)
    val price = tickers[coin.pair]?.price
    if (existing != null) {
        apply(coinId, existing.above, trimNum(existing.target), existing.soundId, existing.enabled)
    } else {
        // Default 5% above current price: a new "Above" alert at
        // exactly the current price would fire on the next check.
        apply(coinId, true, price?.let { trimNum(it * 1.05) }.orEmpty(), defaultSoundId, true)
    }
}

@Composable
private fun AlertLabel(text: String) {
    Text(
        text = text,
        color = SheetFg.copy(alpha = 0.5f),
        style = TextStyle(
            fontFamily = IslandSans,
            fontWeight = FontWeight.SemiBold,
            fontSize = 11.sp,
        ),
        modifier = Modifier.padding(bottom = 8.dp),
    )
}

/**
 * Read-only direction readout replacing the old Above/Below
 * segmented buttons (owner request): the direction is derived
 * from the target vs the current price/value, so this chip just
 * shows which side the alert will fire on.
 */
@Composable
private fun AlertDirectionChip(above: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(999.dp))
            .background(Color.White.copy(alpha = 0.10f))
            .padding(vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(
            painter = painterResource(
                if (above) R.drawable.ic_arrow_up else R.drawable.ic_arrow_down,
            ),
            contentDescription = null,
            tint = SheetFg,
            modifier = Modifier.size(17.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = if (above) "Above current price" else "Below current price",
            color = SheetFg,
            style = TextStyle(
                fontFamily = IslandSans,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
            ),
        )
    }
}

/** More news topics popup: grouped topic chips. */
@Composable
internal fun NewsTopicsSheet(
    visible: Boolean,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var pendingTopic by remember { mutableStateOf<String?>(null) }
    BottomSheetScaffold(visible = visible, title = "News topics", onClose = onClose, modifier = modifier) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = 460.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            NewsTopicGroups.forEach { (groupTitle, topicIds) ->
                item(key = "group-$groupTitle") {
                    Column {
                        Text(
                            text = groupTitle,
                            color = SheetFg.copy(alpha = 0.55f),
                            style = TextStyle(
                                fontFamily = IslandSans,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.sp,
                            ),
                        )
                        Spacer(Modifier.height(9.dp))
                        // Chips in rows of three.
                        topicIds.chunked(3).forEach { row ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(bottom = 7.dp),
                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                            ) {
                                row.forEach { id ->
                                    val topic = newsTopic(id)
                                    if (topic != null) {
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(999.dp))
                                                .background(Color.White.copy(alpha = 0.12f))
                                                .clickable(
                                                    interactionSource = remember { MutableInteractionSource() },
                                                    indication = null,
                                                ) {
                                                    pendingTopic = id
                                                    NewsFilterBus.topicRequest = id
                                                    onClose()
                                                }
                                                .padding(horizontal = 8.dp, vertical = 9.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                text = topic.label,
                                                color = SheetFg,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                style = TextStyle(
                                                    fontFamily = IslandSans,
                                                    fontWeight = FontWeight.SemiBold,
                                                    fontSize = 12.5.sp,
                                                ),
                                            )
                                        }
                                    }
                                }
                                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                }
            }
        }
        // Consume the request marker so the news face owns the filter.
        LaunchedEffect(pendingTopic) {
            if (pendingTopic != null) pendingTopic = null
        }
    }
}

/**
 * Alert sounds synthesized from the HTML's oscillator patterns
 * (frequencies/timings from playAlertSound there), rendered to a
 * PCM buffer and played through AudioTrack — no audio files. The
 * HTML gains are quiet; peaks are scaled up for phone speakers.
 * Legacy ids (ping/knock/rise) map to the closest patterns.
 */
internal fun playAlertSound(context: Context, soundId: String) {
    // Bundled MP3 sounds first (capped at 5s so a long siren file
    // doesn't play to the end on every alert).
    val rawRes = AlertSounds.firstOrNull { it.id == soundId }?.rawRes ?: 0
    if (rawRes != 0) {
        try {
            val player = MediaPlayer.create(context, rawRes) ?: return
            player.setOnCompletionListener { it.release() }
            player.start()
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                runCatching {
                    if (player.isPlaying) player.stop()
                    player.release()
                }
            }, 5_000L)
            return
        } catch (e: Exception) {
            // Fall through to the synthesized tone below.
        }
    }
    try {
        data class Tone(val freq: Double, val delayMs: Int, val durMs: Int, val peak: Double)
        val tones = when (soundId) {
            "bell" -> listOf(
                Tone(1567.98, 0, 900, 0.22),
                Tone(2093.0, 0, 550, 0.07),
                Tone(1567.98, 450, 900, 0.16),
            )
            "coin", "rise" -> listOf(
                Tone(987.77, 0, 140, 0.16),
                Tone(1318.51, 90, 140, 0.16),
                Tone(1567.98, 180, 140, 0.16),
                Tone(2093.0, 270, 400, 0.16),
            )
            "beep", "ping" -> listOf(
                Tone(1046.5, 0, 140, 0.10),
                Tone(1046.5, 220, 140, 0.10),
                Tone(1046.5, 440, 220, 0.10),
            )
            "alarm", "knock" -> (0 until 6).map { i ->
                Tone(if (i % 2 == 1) 1174.66 else 880.0, i * 170, 160, 0.12)
            }
            else -> listOf( // chime
                Tone(880.0, 0, 400, 0.18),
                Tone(1318.51, 150, 550, 0.15),
            )
        }
        val rate = 44_100
        val totalMs = tones.maxOf { it.delayMs + it.durMs } + 80
        val frames = rate * totalMs / 1000
        val buffer = ShortArray(frames)
        tones.forEach { tone ->
            val start = tone.delayMs * rate / 1000
            val len = tone.durMs * rate / 1000
            for (i in 0 until len) {
                val idx = start + i
                if (idx >= frames) break
                val t = i.toDouble() / rate
                val attack = minOf(1.0, i / (0.015 * rate))
                val release = (1.0 - i.toDouble() / len).coerceIn(0.0, 1.0)
                val s = kotlin.math.sin(2 * kotlin.math.PI * tone.freq * t) *
                    tone.peak * 2.2 * attack * release
                val cur = buffer[idx].toDouble() / Short.MAX_VALUE
                buffer[idx] = ((cur + s).coerceIn(-1.0, 1.0) * Short.MAX_VALUE).toInt().toShort()
            }
        }
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(rate)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setBufferSizeInBytes(buffer.size * 2)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()
        track.write(buffer, 0, buffer.size)
        track.play()
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            runCatching { track.release() }
        }, totalMs + 400L)
    } catch (e: Exception) {
        // Sound is best-effort; the visual alert still shows.
    }
}

internal fun formatAlertPrice(value: Double): String = SolPrice.formatUsd(value)
