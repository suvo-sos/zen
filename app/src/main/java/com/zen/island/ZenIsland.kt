package com.zen.island

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zen.R
import com.zen.wallet.NetworkPrefs
import com.zen.wallet.SolanaNetwork
import com.zen.wallet.WalletPromptStore
import com.zen.wallet.SolPrice
import com.zen.wallet.SolanaBalance
import com.zen.wallet.WalletSession
import com.zen.ui.theme.ZenTheme
import kotlinx.coroutines.delay
import kotlin.math.min

enum class ChangeDirection { Neutral, Positive, Negative }

/**
 * Everything the island shows. Values are placeholders for now;
 * the data phase replaces them with live CoinGecko quotes through
 * the same proxy the HTML uses.
 */
data class IslandData(
    val coinCode: String = "SOL",
    val coinBadge: String = "S",
    val price: String = "$142.36",
    val change: String = "+2.41%",
    val changeDirection: ChangeDirection = ChangeDirection.Positive,
    val walletName: String = "Suvo Main",
    val balance: String = "$1,520.25",
    val balanceChange: String = "+$10.71\u00A0\u00A0+0.70%",
    val balanceDirection: ChangeDirection = ChangeDirection.Positive,
)

private enum class IslandFace { Wallet, Receive, Scan, Detail, Tx, Holdings, History }

/** One stop in the closed-island Rotate loop (see ZenIsland). */
private sealed interface RotateItem {
    data class Coin(val coin: ChartCoin) : RotateItem
    data object Balance : RotateItem
    data object Trade : RotateItem
}

private val Green = Color(0xFF30D158)
private val Red = Color(0xFFFF453A)
private val White = Color.White

/**
 * The Dynamic Island, ported 1:1 from index.html.
 *
 * Geometry: compact 190×32dp radius 16, expanded 208dp tall at
 * min(432dp, screen - 32dp) radius 32, docked flush to the top
 * edge in Auto. Android draws the system status bar over app
 * overlays, so its icons can overlap the island there. Receive grows the island to
 * expandedWidth + 74dp for the square QR card.
 */
@Composable
fun ZenIsland(
    modifier: Modifier = Modifier,
    data: IslandData = IslandData(),
    initiallyExpanded: Boolean = false,
    topOffset: Dp? = null,
    screenHeightDp: Float? = null,
    onTargetSizeChange: (widthDp: Float, heightDp: Float) -> Unit = { _, _ -> },
    // Fired once when the springs finish settling closed, so the
    // overlay host can shrink its window at that exact frame
    // instead of on a timer (a late discrete relayout read as a
    // shake after every close).
    onClosedSettled: () -> Unit = {},
    // The overlay window must be focusable while a text field is on
    // screen (the scanner's paste field, the sheet's amount field).
    onFocusNeeded: (Boolean) -> Unit = {},
    // The connected wallet's signing prompt is in front of Zen
    // (see WalletPromptStore). The overlay host hides its window
    // (pass-through, no tap window) while this is true, so the
    // wallet screen stays clickable; in-app the activity is
    // behind the wallet anyway and the root just fades out.
    onWalletPrompt: (Boolean) -> Unit = {},
    // Outside taps reported by the host window. In-app the full-screen
    // outside-tap layer below handles these itself; in the overlay the
    // window is tight around the island, so outside taps never reach
    // that layer and the service forwards them through here instead
    // (ACTION_OUTSIDE via FLAG_WATCH_OUTSIDE_TOUCH).
    outsideTapSignal: Int = 0,
    // Closed accessibility overlays use a small touch window over the
    // pill while the wide visual window is pass-through.
    openTapSignal: Int = 0,
) {
    var expanded by rememberSaveable { mutableStateOf(initiallyExpanded) }
    var face by rememberSaveable { mutableStateOf(IslandFace.Wallet) }

    // The Send sheet lives outside the island: it slides up from the
    // bottom while the pill stays docked at the top. The sheet only
    // opens once a recipient has come back from the scanner.
    var sendOpen by rememberSaveable { mutableStateOf(false) }
    var scannedRecipient by remember { mutableStateOf<ScanResult?>(null) }
    // "Zen Check" (selected text in another app): an address check
    // reuses the Detail face but must NOT auto-open the Send sheet
    // the way a scan does — it is a look, not a send.
    var detailFromCheck by remember { mutableStateOf(false) }
    // Opening your OWN wallet from the wallet face (All tokens /
    // Transactions): also a look, not a send — no auto sheet.
    var detailOwnWallet by remember { mutableStateOf(false) }
    var detailInitialTab by remember { mutableIntStateOf(0) }
    var checkedSignature by remember { mutableStateOf<String?>(null) }
    var checkedNonce by remember { mutableLongStateOf(0L) }
    var handledCheckNonce by remember { mutableLongStateOf(0L) }
    val checkRequest by IslandCheckStore.current.collectAsStateWithLifecycle()
    var sentFace by remember { mutableStateOf<SentReceipt?>(null) }
    // Last completed send, kept after the Sent face reverts: this is
    // what the Trade closed-island mode shows (HTML lastTrade).
    var lastTrade by remember { mutableStateOf<SentReceipt?>(null) }
    var sentTimerArmed by remember { mutableStateOf(false) }

    // Pages inside the wallet view: 0 wallet, 1 chart, 2 news.
    var page by rememberSaveable { mutableIntStateOf(0) }
    var chartCoin by remember { mutableStateOf(ChartCoins[0]) }
    var newsCoin by remember { mutableStateOf(ChartCoins[0]) }

    // Bottom sheets hosted above the page, below the island.
    var coinPickerOpen by remember { mutableStateOf(false) }
    var pickerCoins by remember { mutableStateOf<List<ChartCoin>>(ChartCoins) }
    var pickerTitle by remember { mutableStateOf("Choose coin") }
    var pickerDirect by remember { mutableStateOf(false) }
    var pickerTarget by remember { mutableStateOf("chart") }
    var pickerSelectedId by remember { mutableStateOf<String?>(null) }
    var coinMenuCoin by remember { mutableStateOf<ChartCoin?>(null) }
    var alertsOpen by remember { mutableStateOf(false) }
    var alertsExternalCoin by remember { mutableStateOf<String?>(null) }
    var moreOpen by remember { mutableStateOf(false) }
    var topicsOpen by remember { mutableStateOf(false) }
    // Jupiter trades monitor state (page 2 feed + closed Trade mode).
    var jupiterTrades by remember { mutableStateOf<List<JupiterTrade>>(emptyList()) }
    var tradesCheckedAt by remember { mutableLongStateOf(0L) }
    var tradesRefreshing by remember { mutableStateOf(false) }
    var tradesError by remember { mutableStateOf(false) }
    var tradesReloadKey by remember { mutableIntStateOf(0) }
    var alertToast by remember { mutableStateOf<PriceAlert?>(null) }
    var alertToastPrice by remember { mutableStateOf<Double?>(null) }
    var sendCoin by remember { mutableStateOf(ChartCoins[0]) }
    var sendTokenBalance by remember { mutableStateOf<Long?>(null) }
    val anySheetOpen = sendOpen || coinPickerOpen || coinMenuCoin != null ||
        alertsOpen || moreOpen || topicsOpen
    // Wallet signing prompt in front of Zen: the whole island +
    // sheet hide while it is up (owner flaw report: with the
    // everywhere overlay on, the bottom sheet never hid, covered
    // Phantom's buttons and swallowed its taps). Everything stays
    // composed underneath — only the root alpha drops — so Send
    // sheet state and its awaiting submit coroutine survive.
    val walletPromptActive by WalletPromptStore.active.collectAsStateWithLifecycle()

    // One popup sheet at a time (the coin menu sits over the picker
    // by design): if two ever open together, the later-opening,
    // higher-priority one wins and the others close cleanly instead
    // of their backdrops and slide animations stacking.
    LaunchedEffect(coinPickerOpen, alertsOpen, moreOpen, topicsOpen) {
        val openCount = listOf(
            coinPickerOpen, alertsOpen, moreOpen, topicsOpen,
        ).count { it }
        if (openCount > 1) {
            if (coinPickerOpen) {
                alertsOpen = false
                moreOpen = false
                topicsOpen = false
            } else if (alertsOpen) {
                moreOpen = false
                topicsOpen = false
            } else if (moreOpen) {
                topicsOpen = false
            }
        }
    }

    val islandContext = LocalContext.current
    val haptics = LocalHapticFeedback.current

    // System animations-off (animator duration scale 0) snaps the
    // island springs straight to their targets, like the HTML's
    // prefers-reduced-motion handling.
    val reducedMotion = remember {
        runCatching {
            android.provider.Settings.Global.getFloat(
                islandContext.contentResolver,
                android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            ) == 0f
        }.getOrDefault(false)
    }

    // More-sheet settings.
    val closedMode by MorePrefs.closedMode.collectAsStateWithLifecycle()
    val compactCoinId by MorePrefs.compactCoinId.collectAsStateWithLifecycle()
    val hideBalance by MorePrefs.hideBalance.collectAsStateWithLifecycle()
    val walletName by MorePrefs.walletName.collectAsStateWithLifecycle()
    val savedAlerts by AlertStore.alerts.collectAsStateWithLifecycle()
    val compactCoin = chartCoinById(compactCoinId)

    // Live compact-coin ticker and clock for the closed modes.
    var compactTicker by remember { mutableStateOf<MarketData.Ticker?>(null) }
    LaunchedEffect(compactCoin) {
        while (true) {
            compactTicker = MarketData.ticker24h(compactCoin.pair)
            delay(20_000)
        }
    }
    var solTicker by remember { mutableStateOf<MarketData.Ticker?>(null) }
    // Batch fetch of real CoinGecko coin logos for the badges,
    // retried periodically (owner: seeing fake fallback logos):
    // this composition can live forever in the overlay service,
    // so a one-shot batch that failed at first launch (offline,
    // proxy hiccup) would never retry. ensureCoinLogos is a
    // no-op network-wise once everything is cached on disk.
    LaunchedEffect(Unit) {
        while (true) {
            MarketData.ensureCoinLogos(
                islandContext,
                (ChartCoins + SendCoins + MorePrefs.customCoins.value.map { it.coin })
                    .map { it.cg }.distinct(),
            )
            delay(60_000)
        }
    }
    LaunchedEffect(Unit) {
        while (true) {
            solTicker = MarketData.ticker24h("SOLUSDT")
            delay(20_000)
        }
    }
    var clockMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(closedMode) {
        while (closedMode == ClosedMode.Time) {
            clockMillis = System.currentTimeMillis()
            delay(1_000)
        }
    }

    // The real connected account; the receive code is generated
    // from it, never from a demo payload.
    val connectedAddress by WalletSession.address.collectAsStateWithLifecycle()
    val jupiterConnectedAddress = JupiterPrefs.connectedAddress

    // The Trades page exists only while Jupiter is connected for
    // this wallet (owner request): pager is wallet/chart/news
    // (3 pages, news at index 2) until Connect, then
    // wallet/chart/trades/news (news at index 3).
    val tradesEnabled = connectedAddress != null &&
        jupiterConnectedAddress == connectedAddress
    val newsPageIndex = if (tradesEnabled) 3 else 2
    LaunchedEffect(tradesEnabled) {
        if (!tradesEnabled && page == 2) {
            page = 1
        } else if (!tradesEnabled && page > 2) {
            page = 2
        }
    }

    // Closed-island rotation (owner request): in Rotate mode the
    // pill cycles every 4s through the compact coin price, the top
    // holdings, Balance, then Jupiter trade status.
    val rotateCustomCoins by MorePrefs.customCoins.collectAsStateWithLifecycle()
    val ownDetailState by WalletDetailStore.state.collectAsStateWithLifecycle()
    // Guarded by !expanded: reloading our own wallet into the shared
    // store while the island is open could flip the Detail face's
    // data mid-view. Rotation only renders while closed anyway.
    LaunchedEffect(closedMode, connectedAddress, expanded) {
        val address = connectedAddress
        if (closedMode == ClosedMode.Rotate && address != null && !expanded) {
            WalletDetailStore.load(address)
            while (true) {
                delay(60_000)
                WalletDetailStore.load(address, force = true)
            }
        }
    }
    var rotateTickers by remember {
        mutableStateOf<Map<String, MarketData.Ticker>>(emptyMap())
    }
    LaunchedEffect(closedMode, expanded) {
        if (closedMode == ClosedMode.Rotate && !expanded) {
            while (true) {
                val fresh = MarketData.allTickers()
                if (fresh.isNotEmpty()) rotateTickers = fresh
                delay(20_000)
            }
        }
    }
    val ownHoldings = (ownDetailState as? WalletDetailState.Loaded)?.wallet
        ?.takeIf { connectedAddress != null && it.address == connectedAddress }
        ?.holdings.orEmpty()
    val rotationItems: List<RotateItem> = if (closedMode != ClosedMode.Rotate) {
        emptyList()
    } else {
        buildList {
            add(RotateItem.Coin(compactCoin))
            ownHoldings.sortedByDescending { it.valueUsd ?: 0.0 }.take(3).forEach { h ->
                if (h.symbol.isNotEmpty() &&
                    !h.symbol.equals(compactCoin.symbol, ignoreCase = true)
                ) {
                    add(
                        RotateItem.Coin(
                            chartCoinBySymbol(h.symbol) ?: ChartCoin(
                                id = "hold-" + h.symbol.lowercase(),
                                symbol = h.symbol.uppercase(),
                                name = h.name.ifEmpty { h.symbol },
                                cg = "",
                            ),
                        ),
                    )
                }
            }
            add(RotateItem.Balance)
            add(RotateItem.Trade)
        }
    }
    var rotateIndex by remember { mutableIntStateOf(0) }
    LaunchedEffect(closedMode, expanded, rotationItems.size) {
        if (closedMode == ClosedMode.Rotate && !expanded && rotationItems.size > 1) {
            while (true) {
                delay(4_000)
                rotateIndex = (rotateIndex + 1) % rotationItems.size
            }
        }
    }
    val rotateCurrent = if (closedMode == ClosedMode.Rotate && rotationItems.isNotEmpty()) {
        rotationItems[rotateIndex.coerceIn(0, rotationItems.lastIndex)]
    } else {
        null
    }
    val effectiveClosedMode = when (rotateCurrent) {
        is RotateItem.Coin -> ClosedMode.Coin
        RotateItem.Balance -> ClosedMode.Balance
        RotateItem.Trade -> ClosedMode.Trade
        null -> closedMode
    }
    val effectiveCompactCoin = (rotateCurrent as? RotateItem.Coin)?.coin ?: compactCoin
    val effectiveCompactTicker = when (val rc = rotateCurrent) {
        is RotateItem.Coin -> rotateTickers[rc.coin.pair]
            ?: if (rc.coin.id == compactCoin.id) compactTicker else null
        else -> compactTicker
    }
    val network by NetworkPrefs.network.collectAsStateWithLifecycle()
    val balance by SolanaBalance.state.collectAsStateWithLifecycle()
    val solUsd by SolPrice.usd.collectAsStateWithLifecycle()

    // User geometry from the front page (see IslandPrefs).
    val prefsTopOffset by IslandPrefs.topOffsetDp.collectAsStateWithLifecycle()
    val prefsXOffset by IslandPrefs.xOffsetDp.collectAsStateWithLifecycle()
    val prefsWidth by IslandPrefs.widthDp.collectAsStateWithLifecycle()
    val prefsScale by IslandPrefs.scale.collectAsStateWithLifecycle()
    val prefsHeightScale by IslandPrefs.heightScale.collectAsStateWithLifecycle()
    val prefsRadius by IslandPrefs.radiusDp.collectAsStateWithLifecycle()
    // User-chosen photo behind the main (wallet) page, picked in
    // the Zen app's Island tab. Downsampled once per URI change.
    val backgroundUri by IslandPrefs.backgroundUri.collectAsStateWithLifecycle()
    var backgroundBitmap by remember(backgroundUri) {
        mutableStateOf<ImageBitmap?>(null)
    }
    LaunchedEffect(backgroundUri) {
        backgroundBitmap = backgroundUri?.let { uri ->
            loadIslandBackgroundBitmap(islandContext, uri, maxDimPx = 720)
        }
    }
    val geometryScale = prefsScale.coerceIn(IslandPrefs.SCALE_MIN, IslandPrefs.SCALE_MAX)
    val heightScale = prefsHeightScale.coerceIn(IslandPrefs.HEIGHT_MIN, IslandPrefs.HEIGHT_MAX)

    // Real SOL balance for the connected account on the selected
    // cluster; refreshed when the wallet, cluster or view changes.
    // The balance is valued with the live SOL price.
    LaunchedEffect(connectedAddress, network, face, sendOpen, expanded, page) {
        if (face == IslandFace.Receive || face == IslandFace.Detail || sendOpen ||
            (expanded && face == IslandFace.Wallet)
        ) {
            SolanaBalance.refresh(connectedAddress, network)
            SolPrice.refresh()
        }
    }
    val freshBalance = if (balance.address == connectedAddress && balance.network == network) {
        balance
    } else {
        SolanaBalance.State(address = connectedAddress, network = network)
    }
    val balanceUsdText = freshBalance.lamports?.let { lamports ->
        solUsd?.let { SolPrice.formatUsd(lamports / 1_000_000_000.0 * it) }
    }
    // Real day change for the wallet face: SOL balance value moved
    // by SOL's real 24h percent (never a demo string).
    val balanceChangeText = run {
        val lamports = freshBalance.lamports
        val price = solUsd
        val pct = solTicker?.changePct
        if (lamports == null || price == null || pct == null) {
            "\u2014"
        } else {
            val usd = lamports / 1_000_000_000.0 * price
            val changeUsd = usd * pct / 100.0
            (if (changeUsd >= 0) "+" else "-") +
                SolPrice.formatUsd(kotlin.math.abs(changeUsd)) +
                "  " +
                (if (pct >= 0) "+" else "") +
                String.format(java.util.Locale.US, "%.2f%%", pct)
        }
    }
    val balanceChangePositive = (solTicker?.changePct ?: 0.0) >= 0

    val setExpanded: (Boolean) -> Unit = { next ->
        if (next != expanded) expanded = next
    }

    val configuration = LocalConfiguration.current
    // Display width, not LocalConfiguration: in the overlay the
    // configuration follows the (tight) window, which grows when a
    // sheet opens — deriving the island width from it made the
    // island resize/move whenever a popup opened. Display metrics
    // are constant, so the island geometry never jumps.
    val screenWidthDp = (islandContext.resources.displayMetrics.widthPixels /
        islandContext.resources.displayMetrics.density).toInt()
    val hostScreenHeightDp = screenHeightDp ?: configuration.screenHeightDp.toFloat()
    val autoWidthDp = min(432f, screenWidthDp - 32f)
    val expandedWidthDp = (prefsWidth ?: autoWidthDp)
        .coerceIn(
            IslandPrefs.WIDTH_MIN,
            maxOf(IslandPrefs.WIDTH_MIN, autoWidthDp),
        )
    // Closed pill width follows the Width slider proportionally
    // (190dp at auto width — smaller than the HTML's 228, owner
    // ask), still scaled by Overall size, so
    // Width + Height tune the closed island too.
    val compactWidthDp = (expandedWidthDp * (190f / autoWidthDp.coerceAtLeast(1f)) *
        geometryScale).coerceAtLeast(160f)
    val qrHeightDp = expandedWidthDp + 74f * geometryScale

    val detailHeightDp = maxOf(
        320f,
        // Taller than the HTML's 540 cap: on a 1385dp-tall screen the
        // safety card + tabs alone filled 540dp and the holdings the
        // user actually came to check stayed below the fold (owner
        // feedback after testing Zen Check on device).
        minOf(620f, hostScreenHeightDp * 0.60f, hostScreenHeightDp - 350f),
    ) * heightScale
    val newsHeightDp = maxOf(
        400f,
        minOf(540f, hostScreenHeightDp * 0.66f, hostScreenHeightDp - 120f),
    ) * heightScale

    val motion = rememberIslandMotion(
        target = if (expanded) 1f else 0f,
        viewTarget = if (face == IslandFace.Receive) 1f else 0f,
        scanTarget = if (face == IslandFace.Scan) 1f else 0f,
        detailTarget = if (face == IslandFace.Detail) 1f else 0f,
        txTarget = if (face == IslandFace.Tx) 1f else 0f,
        holdingsTarget = if (face == IslandFace.Holdings) 1f else 0f,
        historyTarget = if (face == IslandFace.History) 1f else 0f,
        chartTarget = if (face == IslandFace.Wallet) page.toFloat() else 0f,
        expandedWidthDp = expandedWidthDp,
        compactWidthDp = compactWidthDp,
        compactHeightDp = 32f * heightScale,
        expandedHeightDp = 208f * heightScale,
        qrHeightDp = qrHeightDp,
        scanHeightDp = 364f * heightScale,
        detailHeightDp = detailHeightDp,
        txHeightDp = detailHeightDp,
        holdingsHeightDp = detailHeightDp,
        historyHeightDp = detailHeightDp,
        chartHeightDp = 360f * heightScale,
        tradesHeightDp = newsHeightDp,
        newsHeightDp = newsHeightDp,
        tradesEnabled = tradesEnabled,
        compactRadiusDp = (prefsRadius ?: 32f) * 16f / 32f,
        expandedRadiusDp = prefsRadius ?: 32f,
        reducedMotion = reducedMotion,
        onSettledClosed = onClosedSettled,
    )

    // A "Zen Check" request opens the island on the checked thing:
    // an address/mint on the Detail face, a signature on the Tx
    // face. Runs once per nonce; the store is cleared when the
    // check face is left so a recreated island never re-opens it.
    LaunchedEffect(checkRequest) {
        val request = checkRequest ?: return@LaunchedEffect
        if (request.nonce == handledCheckNonce) return@LaunchedEffect
        handledCheckNonce = request.nonce
        checkedNonce = request.nonce
        sendOpen = false
        coinPickerOpen = false
        coinMenuCoin = null
        alertsOpen = false
        moreOpen = false
        topicsOpen = false
        when (request) {
            is IslandCheckRequest.Address -> {
                detailFromCheck = true
                detailOwnWallet = false
                detailInitialTab = 0
                scannedRecipient = ScanResult(
                    raw = request.raw,
                    address = request.address,
                    network = request.network,
                )
                face = IslandFace.Detail
            }
            is IslandCheckRequest.Transaction -> {
                checkedSignature = request.signature
                face = IslandFace.Tx
            }
        }
        expanded = true
    }

    // Closing from the QR retracts straight to the pill; the face
    // resets while invisible so the next open starts on the wallet.
    LaunchedEffect(expanded) {
        if (!expanded) {
            delay(520)
            if (face != IslandFace.Wallet) face = IslandFace.Wallet
            if (detailFromCheck || checkedSignature != null) {
                IslandCheckStore.clear(checkedNonce)
                detailFromCheck = false
                checkedSignature = null
            }
            detailOwnWallet = false
        } else {
            // Opening the island clears the sent face at once.
            sentFace = null
            sentTimerArmed = false
        }
    }

    // Let the island land on the address first, then the sheet pops
    // up from the bottom, like iOS presenting over it.
    LaunchedEffect(face, scannedRecipient, expanded, detailFromCheck, detailOwnWallet) {
        if (face == IslandFace.Detail && expanded && !detailFromCheck && !detailOwnWallet &&
            scannedRecipient?.hasAddress == true
        ) {
            delay(380)
            if (face == IslandFace.Detail && expanded) sendOpen = true
        }
    }

    // Price-alert checking while the island is alive: poll the
    // alerted coins, and when one crosses its target, toast it. A
    // fired alert removes itself (HTML behaviour) so it never rings
    // twice; the first crossing of a poll is the one toasted.
    val currentAddress by rememberUpdatedState(connectedAddress)
    val currentNetwork by rememberUpdatedState(network)
    LaunchedEffect(savedAlerts) {
        // Disabled alerts are never checked (effect restarts when
        // the saved list changes, including enable toggles).
        val enabledAlerts = savedAlerts.filter { it.enabled }
        while (enabledAlerts.isNotEmpty()) {
            var firedAlert: PriceAlert? = null
            var firedPrice = 0.0
            enabledAlerts.forEach { alert ->
                val currentValue: Double? = if (alert.portfolio) {
                    // Total wallet value = SOL balance (RPC) x SOL
                    // price (CoinGecko simple price, cached).
                    val address = currentAddress
                    if (address != null) {
                        val lamports = SolanaBalance.fetchLamports(address, currentNetwork)
                        val solPrice = MarketData.ticker24h("SOLUSDT")?.price
                        if (lamports != null && solPrice != null) {
                            lamports / 1_000_000_000.0 * solPrice
                        } else null
                    } else null
                } else {
                    MarketData.ticker24h(chartCoinById(alert.coinId).pair)?.price
                }
                if (currentValue != null) {
                    val crossed = if (alert.above) {
                        currentValue >= alert.target
                    } else {
                        currentValue <= alert.target
                    }
                    if (crossed) {
                        AlertStore.remove(islandContext, alert.coinId)
                        if (firedAlert == null) {
                            firedAlert = alert
                            firedPrice = currentValue
                        }
                    }
                }
            }
            val toFire = firedAlert
            if (toFire != null) {
                // Toast shows only the first crossing, but sound +
                // notification must fire for every crossed alert —
                // a busy toast previously deleted alerts silently.
                if (alertToast == null) {
                    alertToast = toFire
                    alertToastPrice = firedPrice
                }
                if (MorePrefs.vibrateOnAlert.value) {
                    runCatching {
                        val vibrator = islandContext.getSystemService(
                            android.content.Context.VIBRATOR_SERVICE,
                        ) as? android.os.Vibrator
                        vibrator?.vibrate(
                            android.os.VibrationEffect.createOneShot(
                                220,
                                android.os.VibrationEffect.DEFAULT_AMPLITUDE,
                            ),
                        )
                    }
                }
                playAlertSound(islandContext, toFire.soundId)
                if (NotificationPrefs.alerts.value) {
                    val label = if (toFire.portfolio) {
                        "Wallet"
                    } else {
                        chartCoinById(toFire.coinId).symbol
                    }
                    postZenNotification(
                        islandContext,
                        1001,
                        label + " " + (if (toFire.above) "above $" else "below $") +
                            formatChartPrice(toFire.target),
                        "Now $" + formatChartPrice(firedPrice),
                    )
                }
            }
            delay(20_000)
        }
    }

    // Jupiter trade status on the closed island (owner request):
    // whenever Jupiter is connected for the current wallet — at
    // connect time (JupiterPrefs.connect also does this) or already
    // connected when the island starts — the closed pill shows
    // Jupiter status. Runs once per (wallet, Jupiter-address) pair;
    // manually switching the pill mode afterwards still sticks
    // until the next wallet/Jupiter change.
    LaunchedEffect(connectedAddress, jupiterConnectedAddress) {
        val address = connectedAddress
        if (address != null && jupiterConnectedAddress == address) {
            MorePrefs.setClosedMode(islandContext, ClosedMode.Trade)
        }
    }

    // Jupiter trades monitor: full scan on (re)start, then a cheap
    // signature poll every 20s while the island composition lives;
    // only signatures newer than the last seen one get parsed.
    LaunchedEffect(connectedAddress, network, tradesReloadKey, jupiterConnectedAddress) {
        val address = connectedAddress
        if (address == null || jupiterConnectedAddress != address) {
            // Jupiter not connected for this wallet: monitor idle.
            jupiterTrades = emptyList()
            tradesCheckedAt = 0L
            tradesRefreshing = false
            return@LaunchedEffect
        }
        tradesRefreshing = true
        val initialSigs = JupiterTrades.signatures(address, network, 100)
        var seenSig: String? = null
        if (initialSigs == null) {
            // RPC unreachable/rate-limited: honest error state,
            // the poll loop below keeps retrying every 20s.
            tradesError = true
        } else {
            tradesError = false
            seenSig = initialSigs.firstOrNull()?.signature
            jupiterTrades = JupiterTrades.tradesFromSignatures(
                initialSigs.take(40),
                address,
                network,
                limit = 20,
            )
            tradesCheckedAt = System.currentTimeMillis()
        }
        tradesRefreshing = false
        while (true) {
            delay(20_000)
            val sigs = JupiterTrades.signatures(address, network, 15)
            if (sigs == null) {
                tradesError = true
                continue
            }
            tradesError = false
            val newest = sigs.firstOrNull()?.signature
            if (newest != null && newest != seenSig) {
                val freshSigs = sigs.takeWhile { it.signature != seenSig }
                val freshTrades = JupiterTrades.tradesFromSignatures(
                    freshSigs,
                    address,
                    network,
                    limit = 30,
                )
                if (freshTrades.isNotEmpty()) {
                    jupiterTrades = (freshTrades + jupiterTrades)
                        .distinctBy { it.signature }
                        .take(30)
                }
                seenSig = newest
            }
            tradesCheckedAt = System.currentTimeMillis()
        }
    }

    // The alert toast auto-hides after 7s, like the HTML.
    LaunchedEffect(alertToast) {
        if (alertToast != null) {
            delay(7_000)
            alertToast = null
            alertToastPrice = null
        }
    }

    // The sent face stays while the sheet is up, then a few seconds
    // after Done it eases back to the usual closed face.
    LaunchedEffect(sentTimerArmed, sentFace) {
        if (sentTimerArmed && sentFace != null) {
            delay(3_500)
            sentFace = null
            sentTimerArmed = false
        }
    }

    val targetHeightDp = when {
        !expanded -> 32f * heightScale
        face == IslandFace.Receive -> qrHeightDp
        face == IslandFace.Scan -> 364f * heightScale
        face == IslandFace.Detail -> detailHeightDp
        face == IslandFace.Tx -> detailHeightDp
        face == IslandFace.Holdings -> detailHeightDp
        face == IslandFace.History -> detailHeightDp
        face == IslandFace.Wallet && page == 1 -> 360f * heightScale
        face == IslandFace.Wallet && page >= 2 -> newsHeightDp
        else -> 208f * heightScale
    }
    val targetWidthDp = if (expanded) expandedWidthDp else compactWidthDp
    LaunchedEffect(
        expanded, face, page, sendOpen, coinPickerOpen, alertsOpen,
        moreOpen, topicsOpen, coinMenuCoin, heightScale,
        targetWidthDp, targetHeightDp,
    ) {
        if (anySheetOpen) {
            // The sheet is a full-width popup at the bottom, so the
            // host window has to cover the screen while it is open.
            // The overlay adds the dock offset on top of this height,
            // so take it off to land exactly on the bottom edge.
            onTargetSizeChange(
                screenWidthDp.toFloat(),
                hostScreenHeightDp - maxOf(0f, topOffset?.value ?: 0f),
            )
        } else {
            onTargetSizeChange(targetWidthDp, targetHeightDp)
        }
    }

    LaunchedEffect(
        face, sendOpen, coinPickerOpen, alertsOpen, moreOpen, topicsOpen,
        walletPromptActive,
    ) {
        onFocusNeeded(
            !walletPromptActive && (face == IslandFace.Scan || anySheetOpen),
        )
    }

    LaunchedEffect(walletPromptActive) {
        onWalletPrompt(walletPromptActive)
    }

    // Overlay outside taps (see outsideTapSignal): same rules as the
    // in-app outside-tap layer — only while expanded, no sheet open.
    LaunchedEffect(outsideTapSignal) {
        if (outsideTapSignal > 0 && expanded && !anySheetOpen) {
            setExpanded(false)
        }
    }

    LaunchedEffect(openTapSignal) {
        if (openTapSignal > 0 && !expanded) setExpanded(true)
    }

    // System Back (the Android Escape): close the topmost sheet, or
    // retract the island when no sheet is open. Sheets outrank the
    // island, coin menu outranks everything below it.
    // Guarded: the overlay window has no Activity back dispatcher in
    // its view tree, and composing BackHandler there crashes the
    // service on start. In the overlay, system Back belongs to the
    // foreground app anyway (outside taps retract the island).
    if (LocalOnBackPressedDispatcherOwner.current != null) {
        BackHandler(enabled = expanded || anySheetOpen) {
            when {
                coinMenuCoin != null -> coinMenuCoin = null
                coinPickerOpen -> coinPickerOpen = false
                alertsOpen -> alertsOpen = false
                moreOpen -> moreOpen = false
                topicsOpen -> topicsOpen = false
                sendOpen -> {
                    sendOpen = false
                    if (sentFace != null) sentTimerArmed = true
                }
                else -> setExpanded(false)
            }
        }
    }

    // Auto docks flush to the top edge. A TYPE_APPLICATION_OVERLAY
    // sits below the system status-bar window, so status icons may
    // draw over the part of the island in that area.
    val autoTopPadding = IslandPrefs.AUTO_TOP_MIN_DP.dp
    val explicitTopOffsetDp = prefsTopOffset
    val topPadding = when {
        explicitTopOffsetDp != null -> maxOf(0f, explicitTopOffsetDp).dp
        topOffset != null -> maxOf(0f, topOffset.value).dp
        else -> autoTopPadding
    }

    // Status bar stays fully visible (owner request: clock and
    // battery always seen). Android has no public API to hide
    // single status-bar items, and this OEM's SystemUI ignores the
    // icon_blacklist secure setting at runtime (verified on device
    // with wifi,mobile and a broad slot list — glyphs unchanged),
    // so the network cluster cannot be removed selectively; a
    // black patch behind it hid the glyphs but looked bad and was
    // removed at owner request. The island is centred and shifts
    // 28dp left when expanded, so on wide screens the cluster at
    // the far right never overlaps the pill either way.

    val freshBalanceNow = freshBalance.lamports

    // Alpha 0 while the wallet prompt is up: fully hidden, still
    // composed (see walletPromptActive above).
    Box(
        modifier
            .fillMaxSize()
            .graphicsLayer { alpha = if (walletPromptActive) 0f else 1f },
    ) {
        // Tap anywhere outside to retract, like the page behind the
        // island in the HTML. Only present while expanded, so the
        // collapsed island never steals touches from the app.
        // Retracts only on taps nothing else consumed (checked in
        // the Final pass, after the page below had its Main pass):
        // interacting with the app page — e.g. dragging the island
        // position sliders — must not close the island.
        if (expanded && !anySheetOpen) {
            Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val down = awaitPointerEvent(PointerEventPass.Initial)
                                    .changes.firstOrNull() ?: continue
                                if (!down.changedToDown() || down.isConsumed) continue
                                var upConsumed = false
                                var upSeen = false
                                while (!upSeen) {
                                    val event = awaitPointerEvent(PointerEventPass.Final)
                                    val change = event.changes.firstOrNull() ?: continue
                                    if (change.changedToUp()) {
                                        upConsumed = change.isConsumed
                                        upSeen = true
                                    }
                                }
                                if (!upConsumed) setExpanded(false)
                            }
                        }
                    },
            )
        }


        // The island stays perfectly steady while sheets open and
        // close — no press squish (it read as the island moving
        // before the popup appeared). This source only consumes taps.
        val islandPressSource = remember { MutableInteractionSource() }

        // Horizontal placement: the side offset (in-app only; the
        // overlay service shifts its window instead), clamped so
        // the expanded island can never slide partly off-screen
        // and get cut while opening. Perfectly centred otherwise:
        // every form of expanded left shift (fixed −28dp, then a
        // dynamic battery-clear shift) read as "a little on the
        // left when opening" / shaking, and is removed (owner
        // request).
        val maxSideShiftDp =
            ((screenWidthDp - expandedWidthDp) / 2f - 4f).coerceAtLeast(0f)
        val effectiveSideOffsetDp =
            prefsXOffset.coerceIn(-maxSideShiftDp, maxSideShiftDp)
        // Perfectly centred while opening/closing (owner request):
        // no expanded battery shift at all — only the user's own
        // side offset (clamped above) moves the island.
        val totalShiftDp = (if (topOffset == null) effectiveSideOffsetDp else 0f)
            .coerceIn(-maxSideShiftDp, maxSideShiftDp)

        Box(
            Modifier
                .align(Alignment.TopCenter)
                .padding(top = topPadding)
                .offset(x = totalShiftDp.dp),
        ) {
            val shape = RoundedCornerShape(motion.radius.dp)
            Box(
                Modifier
                    .width(motion.width.dp)
                    .height(motion.height.dp)
                    .shadow(6.dp, shape)
                    .clip(shape)
                    .background(Color.Black)
                    // Consume taps on the island itself: without this,
                    // taps on the empty parts of the expanded faces fall
                    // through to the outside-tap layer behind and close
                    // it. Only taps that miss the island retract it.
                    // Children (buttons, drags) sit on top and still win.
                    .clickable(
                        interactionSource = islandPressSource,
                        indication = null,
                    ) {},
            ) {
                if (motion.compactAlpha > 0.001f) {
                    CompactFace(
                        data = data,
                        sent = sentFace,
                        lastTrade = lastTrade,
                        lastJupiterTrade = jupiterTrades.firstOrNull(),
                        mode = effectiveClosedMode,
                        coinSymbol = effectiveCompactCoin.symbol,
                        coinName = effectiveCompactCoin.name,
                        coinTicker = effectiveCompactTicker,
                        walletName = walletName,
                        balanceUsdText = if (hideBalance) {
                            "••••••"
                        } else {
                            balanceUsdText ?: "—"
                        },
                        solChangePct = solTicker?.changePct,
                        clockMillis = clockMillis,
                        nextAlertText = savedAlerts.firstOrNull { it.enabled }?.let { alert ->
                            val label = if (alert.portfolio) {
                                "Wallet"
                            } else {
                                chartCoinById(alert.coinId).symbol
                            }
                            label + " " + (if (alert.above) "≥ $" else "≤ $") +
                                formatChartPrice(alert.target)
                        },
                        jupiterConnected = connectedAddress != null &&
                            jupiterConnectedAddress == connectedAddress,
                        morphAlpha = motion.compactAlpha,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                alpha = motion.compactAlpha
                                scaleX = motion.compactScale
                                scaleY = motion.compactScale
                            }
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) { if (!expanded) setExpanded(true) },
                    )
                }
                if (motion.faceAlpha > 0.001f) {
                    ExpandedFace(
                        data = data,
                        motion = motion,
                        background = backgroundBitmap,
                        walletName = walletName,
                        balanceText = if (hideBalance) {
                            "••••••"
                        } else {
                            balanceUsdText ?: "\u2014"
                        },
                        balanceChangeText = if (hideBalance) {
                            "••••••"
                        } else {
                            balanceChangeText
                        },
                        balanceChangePositive = balanceChangePositive,
                        onBell = { alertsOpen = true },
                        bellBadge = savedAlerts.isNotEmpty(),
                        onMore = { moreOpen = true },
                        onSend = { face = IslandFace.Scan },
                        onReceive = { face = IslandFace.Receive },
                        // Own-wallet browsing: dedicated Holdings /
                        // History faces (owner request: separate
                        // views instead of reusing the scanned-
                        // address Detail face for your own wallet).
                        onTokens = { face = IslandFace.Holdings },
                        onActivity = { face = IslandFace.History },
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(face, page) {
                                var total = 0f
                                detectVerticalDragGestures(
                                    onDragStart = { total = 0f },
                                    onDragEnd = {
                                        if (total < -140f && face == IslandFace.Wallet && page == 0) {
                                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            page = 1
                                        }
                                    },
                                    onDragCancel = { total = 0f },
                                ) { change, amount ->
                                    total += amount
                                    if (kotlin.math.abs(total) > 24f) change.consume()
                                }
                            }
                            .graphicsLayer {
                                alpha = motion.faceAlpha
                                scaleX = motion.faceScale
                                scaleY = motion.faceScale
                                translationY = motion.faceShift
                            },
                    )
                }
                if (motion.qrAlpha > 0.001f) {
                    QrFace(
                        address = connectedAddress,
                        balanceText = freshBalance.text,
                        valueText = balanceUsdText,
                        motion = motion,
                        onBack = { face = IslandFace.Wallet },
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                alpha = motion.qrAlpha
                                scaleX = motion.qrScale
                                scaleY = motion.qrScale
                                translationY = motion.qrShift
                            },
                    )
                }
                if (motion.scanAlpha > 0.001f) {
                    ScanFace(
                        active = face == IslandFace.Scan,
                        onBack = { face = IslandFace.Wallet },
                        onScanned = { result ->
                            detailFromCheck = false
                            detailOwnWallet = false
                            detailInitialTab = 0
                            scannedRecipient = result
                            // A Solana Pay spl-token names the coin to
                            // send; known mints select it, anything else
                            // keeps the current coin (HTML behaviour).
                            sendCoinForMint(result.token)?.let { sendCoin = it }
                            // The address detail opens on top, then the
                            // sheet pops up over it (see the effect on
                            // face), exactly like the HTML.
                            face = IslandFace.Detail
                        },
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                alpha = motion.scanAlpha
                                scaleX = motion.scanScale
                                scaleY = motion.scanScale
                                translationY = motion.scanShift
                            },
                    )
                }
                if (motion.detailAlpha > 0.001f) {
                    DetailFace(
                        address = scannedRecipient?.address.orEmpty(),
                        active = face == IslandFace.Detail,
                        network = scannedRecipient?.network ?: "solana",
                        initialTab = detailInitialTab,
                        onBack = {
                            sendOpen = false
                            face = IslandFace.Wallet
                            detailOwnWallet = false
                            if (detailFromCheck) {
                                IslandCheckStore.clear(checkedNonce)
                                detailFromCheck = false
                            }
                        },
                        onScanAgain = {
                            sendOpen = false
                            face = IslandFace.Scan
                            detailOwnWallet = false
                            if (detailFromCheck) {
                                IslandCheckStore.clear(checkedNonce)
                                detailFromCheck = false
                            }
                        },
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                alpha = motion.detailAlpha
                                scaleX = motion.detailScale
                                scaleY = motion.detailScale
                                translationY = motion.detailShift
                            },
                    )
                }
                if (motion.txAlpha > 0.001f) {
                    TxFace(
                        signature = checkedSignature.orEmpty(),
                        active = face == IslandFace.Tx,
                        onBack = {
                            face = IslandFace.Wallet
                            IslandCheckStore.clear(checkedNonce)
                            checkedSignature = null
                        },
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                alpha = motion.txAlpha
                                scaleX = motion.txScale
                                scaleY = motion.txScale
                                translationY = motion.txShift
                            },
                    )
                }
                if (motion.holdingsAlpha > 0.001f) {
                    HoldingsFace(
                        address = connectedAddress,
                        active = face == IslandFace.Holdings,
                        onBack = { face = IslandFace.Wallet },
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                alpha = motion.holdingsAlpha
                                scaleX = motion.holdingsScale
                                scaleY = motion.holdingsScale
                                translationY = motion.holdingsShift
                            },
                    )
                }
                if (motion.historyAlpha > 0.001f) {
                    HistoryFace(
                        address = connectedAddress,
                        active = face == IslandFace.History,
                        onBack = { face = IslandFace.Wallet },
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                alpha = motion.historyAlpha
                                scaleX = motion.historyScale
                                scaleY = motion.historyScale
                                translationY = motion.historyShift
                            },
                    )
                }
                if (motion.chartAlpha > 0.001f) {
                    ChartFace(
                        coin = chartCoin,
                        active = expanded && face == IslandFace.Wallet && page == 1,
                        // Vertical page swipes: up to news, down back
                        // to the wallet (guarded so a second detector
                        // for the same drag cannot flip twice).
                        onSwipeUp = {
                            if (page == 1) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                page = 2
                            }
                        },
                        onSwipeDown = {
                            if (page == 1) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                page = 0
                            }
                        },
                        onCoinClick = {
                            pickerTarget = "chart"
                            pickerCoins = effectiveChartCoins()
                            pickerTitle = "Choose coin"
                            // Tap a coin = change the chart coin
                            // now; long-press opens the coin menu.
                            pickerDirect = true
                            pickerSelectedId = chartCoin.id
                            coinPickerOpen = true
                        },
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                alpha = motion.chartAlpha
                                scaleX = motion.chartScale
                                scaleY = motion.chartScale
                                translationY = motion.chartShift
                            },
                    )
                }
                if (motion.tradesAlpha > 0.001f) {
                    TradesFace(
                        trades = jupiterTrades,
                        walletAddress = connectedAddress,
                        dataProvidedByCoinGecko = network == SolanaNetwork.Mainnet,
                        jupiterConnected = connectedAddress != null &&
                            jupiterConnectedAddress == connectedAddress,
                        loadFailed = tradesError,
                        checkedAtMillis = tradesCheckedAt,
                        refreshing = tradesRefreshing,
                        onRefresh = { tradesReloadKey++ },
                        onConnectJupiter = {
                            connectedAddress?.let { JupiterPrefs.connect(islandContext, it) }
                        },
                        onDisconnectJupiter = { JupiterPrefs.disconnect(islandContext) },
                        onSwipeUp = {
                            if (page == 2) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                page = 3
                            }
                        },
                        onSwipeDown = {
                            if (page == 2) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                page = 1
                            }
                        },
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                alpha = motion.tradesAlpha
                                scaleX = motion.tradesScale
                                scaleY = motion.tradesScale
                                translationY = motion.tradesShift
                            },
                    )
                }
                if (motion.newsAlpha > 0.001f) {
                    NewsFace(
                        coin = newsCoin,
                        active = expanded && face == IslandFace.Wallet && page == newsPageIndex,
                        // Pull/swipe down flips back to trades when
                        // Jupiter is connected, else to the chart.
                        onSwipeDown = {
                            if (page == newsPageIndex) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                page = if (tradesEnabled) 2 else 1
                            }
                        },

                        onMoreTopics = { topicsOpen = true },
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                alpha = motion.newsAlpha
                                scaleX = motion.newsScale
                                scaleY = motion.newsScale
                                translationY = motion.newsShift
                            },
                    )
                }
                if (motion.dotsAlpha > 0.001f && face == IslandFace.Wallet) {
                    PageDots(
                        page = page,
                        nearWallet = motion.dotNearWallet,
                        nearChart = motion.dotNearChart,
                        nearTrades = motion.dotNearTrades,
                        nearNews = motion.dotNearNews,
                        showTrades = tradesEnabled,
                        newsPage = newsPageIndex,
                        alpha = motion.dotsAlpha,
                        onSelect = { page = it },
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            // Owner request: dots a little further
                            // right (was 8dp from the edge).
                            .padding(end = 2.dp),
                    )
                }
            }
        }

        // First-open warm-up (owner report: the very first tap-open
        // was not smooth, later ones were): the wallet face's
        // header/pill icons rasterise + upload on their first draw,
        // which used to land exactly on the first morph frames.
        // Draw them once at startup in an invisible 1dp row so the
        // first real open reuses the warmed caches.
        var warmIcons by remember { mutableStateOf(true) }
        LaunchedEffect(Unit) {
            delay(1_500)
            warmIcons = false
        }
        if (warmIcons) {
            Row(
                Modifier.graphicsLayer { alpha = 0.01f },
            ) {
                listOf(
                    R.drawable.ic_bell,
                    R.drawable.ic_coins,
                    R.drawable.ic_clock,
                    R.drawable.ic_more,
                    R.drawable.ic_send,
                    R.drawable.ic_receive,
                ).forEach { res ->
                    Icon(
                        painter = painterResource(res),
                        contentDescription = null,
                        modifier = Modifier.size(1.dp),
                    )
                }
            }
        }
        // The Send sheet (with its own dim). Composed after the
        // island box, with the other bottom popups (owner request,
        // flaw report): below the island its recipient row and
        // amount field slid under the expanded island while the
        // keyboard lifted the sheet, so amounts were typed blind.
        // Above the island the flying coins simply draw over the
        // retracted pill as they land in it. It opens only after
        // the scanner handed back a recipient. Diverges from the
        // HTML, where the sheet also sits under the island.
        val detailState by WalletDetailStore.state.collectAsStateWithLifecycle()
        val loadedSafety = (detailState as? WalletDetailState.Loaded)?.safety
        val safetyMatchesScan = loadedSafety != null &&
            (detailState as WalletDetailState.Loaded).wallet.address ==
                scannedRecipient?.address
        LaunchedEffect(sendCoin, sendOpen, connectedAddress, network) {
            val owner = connectedAddress
            sendTokenBalance = if (owner != null && sendCoin.symbol != "SOL") {
                val mint = sendMint(sendCoin.symbol)
                mint?.let {
                    com.zen.wallet.SendController.tokenBalanceBaseUnits(
                        network, owner, it,
                    )
                }
            } else {
                null
            }
        }

        SendSheet(
            visible = sendOpen,
            sendCoin = sendCoin,
            tokenBalanceBaseUnits = sendTokenBalance,
            onCoinClick = {
                pickerTarget = "send"
                pickerCoins = effectiveSendCoins()
                pickerTitle = "Choose coin to send"
                pickerDirect = true
                pickerSelectedId = sendCoin.id
                coinPickerOpen = true
            },
            safety = if (safetyMatchesScan) loadedSafety else null,
            safetyChecking = detailState is WalletDetailState.Loading,
            onSafetyClick = { sendOpen = false },
            network = network,
            recipient = scannedRecipient,
            balanceLamports = freshBalanceNow,
            solUsd = solUsd,
            islandCenterY = topPadding + 19.dp,
            onSendingStart = { setExpanded(false) },
            onClose = {
                sendOpen = false
                if (sentFace != null) sentTimerArmed = true
            },
            onSent = { receipt ->
                sentFace = receipt
                lastTrade = receipt
                if (NotificationPrefs.trades.value) {
                    postZenNotification(
                        islandContext,
                        1002,
                        "Trade sent",
                        "-" + receipt.amountText + " · " + receipt.address,
                    )
                }
            },
            onDone = { receipt ->
                sentFace = receipt
                lastTrade = receipt
                sentTimerArmed = true
            },
        )


        // Bottom popups draw ABOVE the island (owner request):
        // composed after the island box so no sheet title or
        // content is ever covered by the island.
        // Send sheet (above), picker, coin menu, alerts, More and
        // news-topics sheets.
        CoinPickerSheet(
            visible = coinPickerOpen && coinMenuCoin == null,
            title = pickerTitle,
            coins = pickerCoins,
            selectedId = pickerSelectedId,
            directPick = pickerDirect,
            onClose = { coinPickerOpen = false },
            onPick = { coin ->
                when (pickerTarget) {
                    "island" -> MorePrefs.setCompactCoin(islandContext, coin.id)
                    "send" -> sendCoin = coin
                    "chart" -> chartCoin = coin
                    "news" -> newsCoin = coin
                }
            },
            onCoinMenu = { coin -> coinMenuCoin = coin },
        )

        AlertsSheet(
            visible = alertsOpen,
            externalCoinId = alertsExternalCoin,
            onExternalCoinConsumed = { alertsExternalCoin = null },
            onClose = { alertsOpen = false },
            onCoinMenu = { coin -> coinMenuCoin = coin },
            walletTotalUsd = freshBalance.lamports?.let { lamports ->
                solUsd?.let { lamports / 1_000_000_000.0 * it }
            },
        )

        MoreSheet(
            visible = moreOpen,
            onClose = { moreOpen = false },
            onOpenAlerts = {
                moreOpen = false
                alertsOpen = true
            },
            onPickIslandCoin = {
                pickerTarget = "island"
                pickerCoins = effectiveChartCoins()
                pickerTitle = "Closed island coin"
                pickerDirect = true
                pickerSelectedId = compactCoin.id
                coinPickerOpen = true
            },
        )

        NewsTopicsSheet(
            visible = topicsOpen,
            onClose = { topicsOpen = false },
        )

        // Composed last so the coin menu draws over whichever sheet
        // opened it (picker, alerts via long-press, More).
        CoinMenuSheet(
            visible = coinMenuCoin != null,
            coin = coinMenuCoin,
            onClose = { coinMenuCoin = null },
            onViewChart = { coin ->
                coinMenuCoin = null
                coinPickerOpen = false
                alertsOpen = false
                chartCoin = coin
                face = IslandFace.Wallet
                page = 1
                setExpanded(true)
            },
            onNews = { coin ->
                coinMenuCoin = null
                coinPickerOpen = false
                alertsOpen = false
                newsCoin = coin
                face = IslandFace.Wallet
                page = 3
                setExpanded(true)
            },
            onSetAlert = { coin ->
                coinMenuCoin = null
                coinPickerOpen = false
                alertsExternalCoin = coin.id
                alertsOpen = true
            },
            onUseAsIslandCoin = { coin ->
                MorePrefs.setCompactCoin(islandContext, coin.id)
                coinMenuCoin = null
                coinPickerOpen = false
                alertsOpen = false
            },
        )

        // Triggered price-alert pill.
        alertToast?.let { alert ->
            val alertLabel = if (alert.portfolio) {
                "Wallet"
            } else {
                chartCoinById(alert.coinId).symbol
            }
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 26.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(White)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) {
                        alertToast = null
                        alertToastPrice = null
                    }
                    .padding(horizontal = 16.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_bell),
                    contentDescription = null,
                    tint = Color.Black,
                    modifier = Modifier.size(17.dp),
                )
                Text(
                    text = alertLabel + " " + (if (alert.above) "above $" else "below $") +
                        formatChartPrice(alert.target) +
                        alertToastPrice?.let { " \u2014 now $" + formatChartPrice(it) }.orEmpty(),
                    color = Color.Black,
                    style = TextStyle(
                        fontFamily = IslandSans,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.5.sp,
                    ),
                )
            }
        }

    }
}

private data class RollingParts(
    val prefix: String,
    val magnitude: Double,
    val decimals: Int,
    val grouping: Boolean,
    val suffix: String,
)

private fun parseRolling(text: String): RollingParts? {
    val m = Regex("^(.{0,}?)(\\d[\\d,]*(?:\\.\\d+)?)(.*)$", RegexOption.DOT_MATCHES_ALL)
        .matchEntire(text) ?: return null
    val num = m.groupValues[2]
    val mag = num.replace(",", "").toDoubleOrNull() ?: return null
    return RollingParts(
        prefix = m.groupValues[1],
        magnitude = mag,
        decimals = num.substringAfter('.', "").length,
        grouping = num.contains(','),
        suffix = m.groupValues[3],
    )
}

/**
 * Price text that counts between values instead of snapping, like
 * the HTML's rolling numbers (170ms when updates land <350ms
 * apart, else 300ms). The $/+/% decoration stays still; the
 * numeric magnitude tweens. Non-numeric text renders plainly.
 */
@Composable
internal fun RollingText(
    text: String,
    color: Color,
    style: TextStyle,
    modifier: Modifier = Modifier,
    textAlign: TextAlign = TextAlign.Start,
    maxLines: Int = 1,
    overflow: TextOverflow = TextOverflow.Ellipsis,
) {
    val parts = remember(text) { parseRolling(text) }
    if (parts == null) {
        Text(text, color = color, style = style, modifier = modifier,
            textAlign = textAlign, maxLines = maxLines, overflow = overflow)
        return
    }
    // Animatable is Float-only here, so tween a 0..1 progress between
    // the previous and new Double magnitudes instead.
    var fromMag by remember { mutableDoubleStateOf(parts.magnitude) }
    var toMag by remember { mutableDoubleStateOf(parts.magnitude) }
    val progress = remember { Animatable(0f) }
    var lastRollMs by remember { mutableLongStateOf(0L) }
    LaunchedEffect(text) {
        fromMag = fromMag + (toMag - fromMag) * progress.value
        toMag = parts.magnitude
        progress.snapTo(0f)
        val now = System.currentTimeMillis()
        val duration = if (now - lastRollMs < 350) 170 else 300
        lastRollMs = now
        progress.animateTo(1f, tween(duration))
    }
    val shownMag = fromMag + (toMag - fromMag) * progress.value
    val fmt = remember(parts.decimals, parts.grouping) {
        java.text.DecimalFormat(
            "#,##0",
            java.text.DecimalFormatSymbols(java.util.Locale.US),
        ).apply {
            minimumFractionDigits = parts.decimals
            maximumFractionDigits = parts.decimals
            isGroupingUsed = parts.grouping
        }
    }
    Text(
        parts.prefix + fmt.format(shownMag) + parts.suffix,
        color = color, style = style, modifier = modifier,
        textAlign = textAlign, maxLines = maxLines, overflow = overflow,
    )
}

/** The four page dots down the island's right edge. */
@Composable
private fun PageDots(
    page: Int,
    nearWallet: Float,
    nearChart: Float,
    nearTrades: Float,
    nearNews: Float,
    showTrades: Boolean = true,
    newsPage: Int = 3,
    alpha: Float,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Wallet, chart, [trades only while Jupiter is connected],
    // news — three dots until Connect, four after.
    val dotPages = buildList {
        add(0 to nearWallet)
        add(1 to nearChart)
        if (showTrades) add(2 to nearTrades)
        add(newsPage to nearNews)
    }
    Column(
        modifier = modifier.graphicsLayer { this.alpha = alpha },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        dotPages.forEach { (pageIndex, near) ->
            val height = (5f + 5f * near).dp
            // Touch target (28x11dp) around the small visual dot —
            // the bare 5dp dot was untappable. Rows are deliberately
            // tight (11dp pitch, like the HTML's 12px buttons + 3px
            // gap) so the column reads as one strip of dots instead
            // of four dots spread down the edge.
            Box(
                modifier = Modifier
                    .size(width = 28.dp, height = 11.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { onSelect(pageIndex) },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 5.dp, height = height)
                        .clip(RoundedCornerShape(999.dp))
                        .background(
                            White.copy(alpha = 0.35f + 0.65f * near),
                        ),
                )
            }
        }
    }
}

/**
 * Compact face: icon + code on the left, price over change
 * stacked on the right, 15dp side padding.
 *
 * While a send is showing, the pill crossfades to the sent face:
 * the wallet disc with its green done circle on the left, "Sent",
 * and the destination address over the sent amount on the right.
 */
@Composable
internal fun CompactFace(
    data: IslandData,
    sent: SentReceipt? = null,
    lastTrade: SentReceipt? = null,
    lastJupiterTrade: JupiterTrade? = null,
    modifier: Modifier = Modifier,
    mode: ClosedMode = ClosedMode.Coin,
    coinSymbol: String = "SOL",
    coinName: String = "Solana",
    coinTicker: MarketData.Ticker? = null,
    balanceUsdText: String = "—",
    walletName: String = "",
    solChangePct: Double? = null,
    clockMillis: Long = 0L,
    nextAlertText: String? = null,
    jupiterConnected: Boolean = false,
    // Morph crossfade alpha (1 when settled closed): the size-fit
    // scale below blends to 1 while fading so the content cannot
    // pop-shrink mid-morph and read as shake.
    morphAlpha: Float = 1f,
) {
    data class CompactContent(
        val iconRes: Int?,
        val useCoinBadge: Boolean,
        val code: String,
        val top: String,
        val bottom: String,
        val bottomPositive: Boolean?,
    )

    val coinChangeText = coinTicker?.let { ticker ->
        (if (ticker.changePct >= 0) "+" else "") +
            String.format(java.util.Locale.US, "%.2f%%", ticker.changePct)
    } ?: "\u2014"
    val content = when (mode) {
        // Rotate is resolved to a concrete mode by ZenIsland before
        // CompactFace is called; this branch is only a fallback.
        ClosedMode.Coin, ClosedMode.Rotate -> CompactContent(
            iconRes = null,
            useCoinBadge = true,
            code = coinSymbol,
            top = coinTicker?.let { "$" + formatCompactPrice(it.price) } ?: "\u2014",
            bottom = coinChangeText,
            bottomPositive = coinTicker?.let { it.changePct >= 0 },
        )
        // Balance mode (owner request): no wallet icon and no SOL
        // amount on the left — the wallet name in very small text
        // instead; the dollar total (smaller, see the right stack)
        // over the tiny day-change chip carries the balance.
        ClosedMode.Balance -> CompactContent(
            iconRes = null,
            useCoinBadge = false,
            code = walletName.ifBlank { "Wallet" },
            top = balanceUsdText,
            bottom = solChangePct?.let {
                (if (it >= 0) "+" else "") +
                    String.format(java.util.Locale.US, "%.2f%%", it)
            } ?: "—",
            bottomPositive = solChangePct?.let { it >= 0 },
        )
        ClosedMode.Trade -> when {
            // Latest Jupiter swap from the monitor wins the pill.
            lastJupiterTrade != null -> CompactContent(
                iconRes = R.drawable.ic_swap,
                useCoinBadge = false,
                code = "Trade",
                top = if (lastJupiterTrade.outLabel.isEmpty()) {
                    lastJupiterTrade.inLabel
                } else {
                    lastJupiterTrade.inLabel + " → " + lastJupiterTrade.outLabel
                },
                bottom = if (lastJupiterTrade.outAmount.isNotEmpty()) {
                    "+" + lastJupiterTrade.outAmount + " " + lastJupiterTrade.outLabel
                } else {
                    "-" + lastJupiterTrade.inAmount + " " + lastJupiterTrade.inLabel
                },
                bottomPositive = null,
            )
            lastTrade != null -> CompactContent(
                iconRes = R.drawable.ic_swap,
                useCoinBadge = false,
                code = "Sent",
                top = shortAddress(lastTrade.address),
                bottom = "-" + lastTrade.amountText,
                bottomPositive = null,
            )
            // No swap to show: report whether Jupiter is actually
            // monitoring instead of a misleading "No trades".
            !jupiterConnected -> CompactContent(
                iconRes = R.drawable.ic_swap,
                useCoinBadge = false,
                code = "Trades",
                top = "Off",
                bottom = "Connect",
                bottomPositive = null,
            )
            else -> {
            CompactContent(
                iconRes = R.drawable.ic_swap,
                useCoinBadge = false,
                code = "Trades",
                top = "Live",
                bottom = "No swaps",
                bottomPositive = null,
            )
            }
        }
        ClosedMode.Alerts -> CompactContent(
            iconRes = R.drawable.ic_bell,
            useCoinBadge = false,
            code = "Alerts",
            top = nextAlertText ?: "None",
            bottom = if (nextAlertText != null) "set" else "yet",
            bottomPositive = null,
        )
        ClosedMode.Time -> {
            val timeFormat = java.text.SimpleDateFormat("HH:mm", java.util.Locale.US)
            val dateFormat = java.text.SimpleDateFormat("EEE, MMM d", java.util.Locale.US)
            val yearFormat = java.text.SimpleDateFormat("yyyy", java.util.Locale.US)
            val date = java.util.Date(clockMillis)
            CompactContent(
                iconRes = R.drawable.ic_clock,
                useCoinBadge = false,
                code = timeFormat.format(date),
                top = dateFormat.format(date),
                bottom = yearFormat.format(date),
                bottomPositive = null,
            )
        }
        ClosedMode.Plain -> CompactContent(
            iconRes = null,
            useCoinBadge = false,
            code = "",
            top = "",
            bottom = "",
            bottomPositive = null,
        )
    }

    val sentAlpha by animateFloatAsState(
        targetValue = if (sent != null) 1f else 0f,
        animationSpec = tween(380, easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f)),
        label = "sent-face",
    )

    // No graphics-layer content scaling: scaling measured content
    // up (old 190x32 reference -> ~1.2x on the default pill) made
    // the layout overflow its own bounds, so the pill's rounded
    // clip cut the text off (owner report: balance content cut on
    // the closed island). Long values instead shrink via the
    // adaptive font sizes below, and alignment is by layout, not
    // by scaling.
    Box(modifier) {
        if (mode != ClosedMode.Plain) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 15.dp)
                .graphicsLayer {
                    alpha = 1f - sentAlpha
                    val s = 1f - 0.08f * sentAlpha
                    scaleX = s
                    scaleY = s
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
        // Left label takes its natural width (icon + code); the
        // right stack takes the rest. Splitting the pill 50/50
        // squeezed long balance codes into an ellipsis.
        Row(
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (content.useCoinBadge) {
                // Real coin logo badge (the drawn mark's Solana disc
                // is black-on-black and vanished on the island).
                CoinBadge(coinSymbol, coinName, 24.dp)
            } else if (content.iconRes != null) {
                Box(
                    modifier = Modifier
                        .size(23.dp)
                        .clip(CircleShape)
                        .background(White.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(content.iconRes),
                        contentDescription = null,
                        tint = White,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
            if (content.useCoinBadge || content.iconRes != null) {
                Spacer(Modifier.width(7.dp))
            }
            if (mode == ClosedMode.Balance) {
                // Wallet name in very small text, no icon (owner
                // request); same 62% white as the expanded face's
                // name, capped so a long name cannot squeeze the
                // dollar total off the pill.
                Text(
                    text = content.code,
                    color = White.copy(alpha = 0.62f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = TextStyle(
                        fontFamily = IslandSans,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 8.5.sp,
                        lineHeight = 8.5.sp,
                        platformStyle = PlatformTextStyle(includeFontPadding = false),
                    ),
                    modifier = Modifier.widthIn(max = 104.dp),
                )
            } else {
            // Adaptive size: long amounts shrink instead of
            // ellipsizing. RollingText so a changing amount counts
            // like the prices do; plain words (SOL/Trade/Alerts)
            // render unchanged.
            val codeFontSize = when {
                content.code.length <= 6 -> 13.5.sp
                content.code.length <= 9 -> 12.5.sp
                content.code.length <= 12 -> 11.5.sp
                else -> 10.5.sp
            }
            RollingText(
                text = content.code,
                color = White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = TextStyle(
                    fontFamily = IslandSans,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = codeFontSize,
                    lineHeight = codeFontSize,
                    letterSpacing = if (content.code.length <= 6) 0.145.sp else 0.sp,
                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                ),
                modifier = Modifier.widthIn(min = 52.dp),
            )
            }
        }

        Spacer(Modifier.width(8.dp))

        Box(
            modifier = Modifier.weight(1f),
            contentAlignment = Alignment.CenterEnd,
        ) {
        // Right-aligned stack (owner request: perfectly aligned):
        // price and its change chip share the pill's right edge
        // instead of the chip floating centred under the price.
        Column(horizontalAlignment = Alignment.End) {
            // Adaptive amount size: longer amounts shrink in steps
            // instead of ellipsizing on the closed pill. Balance
            // mode's dollar total runs smaller (owner request).
            val topFontSize = if (mode == ClosedMode.Balance) {
                when {
                    content.top.length <= 7 -> 11.sp
                    content.top.length <= 9 -> 10.5.sp
                    content.top.length <= 11 -> 10.sp
                    else -> 9.sp
                }
            } else when {
                content.top.length <= 7 -> 12.5.sp
                content.top.length <= 9 -> 11.5.sp
                content.top.length <= 11 -> 11.sp
                else -> 10.sp
            }
            RollingText(
                text = content.top,
                color = White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.End,
                style = TextStyle(
                    fontFamily = IslandMono,
                    fontWeight = FontWeight.Medium,
                    fontSize = topFontSize,
                    lineHeight = topFontSize,
                    fontFeatureSettings = "tnum",
                    // No font padding: removes the hidden space
                    // under the price that read as a gap.
                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                ),
            )
            if (content.bottomPositive != null) {
                // Day-change %: tight 0-padding tinted bg chip hugging
                // the text (green up / red down), a touch smaller,
                // pulled 3dp up so the price-to-change gap closes.
                Box(
                    Modifier
                        // Day-change label centered under the price
                        // number (the column hugs the price width).
                        .offset(y = (-3).dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(
                            if (content.bottomPositive == true) {
                                Green.copy(alpha = 0.18f)
                            } else {
                                Red.copy(alpha = 0.18f)
                            },
                        ),
                ) {
                    RollingText(
                        text = content.bottom,
                        color = when (content.bottomPositive) {
                            true -> Green
                            false -> Red
                            null -> White.copy(alpha = 0.55f)
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.End,
                        style = TextStyle(
                            fontFamily = IslandMono,
                            fontWeight = FontWeight.Medium,
                            fontSize = 7.5.sp,
                            lineHeight = 8.sp,
                            fontFeatureSettings = "tnum",
                            platformStyle = PlatformTextStyle(includeFontPadding = false),
                        ),
                    )
                }
            } else {
                RollingText(
                    text = content.bottom,
                    color = White.copy(alpha = 0.55f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.End,
                    style = TextStyle(
                        fontFamily = IslandMono,
                        fontWeight = FontWeight.Medium,
                        fontSize = 10.sp,
                        lineHeight = 10.sp,
                        fontFeatureSettings = "tnum",
                    ),
                )
            }
        }
        }
        }

        // The sent face: wallet disc with the green done circle,
        // "Sent", then the destination address over the amount.
        if (sentAlpha > 0.001f) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 15.dp)
                    .graphicsLayer {
                        alpha = sentAlpha
                        val s = 0.92f + 0.08f * sentAlpha
                        scaleX = s
                        scaleY = s
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SentWalletDisc(sent != null)
                    Spacer(Modifier.width(7.dp))
                    Text(
                        text = "Sent",
                        color = White,
                        maxLines = 1,
                        style = TextStyle(
                            fontFamily = IslandSans,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.5.sp,
                            letterSpacing = 0.145.sp,
                        ),
                    )
                }
                Spacer(Modifier.width(8.dp))
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.End,
                ) {
                    Text(
                        text = sent?.address?.let(::shortAddress) ?: "\u2014",
                        color = White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.End,
                        style = TextStyle(
                            fontFamily = IslandMono,
                            fontWeight = FontWeight.Medium,
                            fontSize = 11.5.sp,
                            lineHeight = 13.sp,
                            fontFeatureSettings = "tnum",
                        ),
                    )
                    Spacer(Modifier.height(1.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "-" + (sent?.amountText ?: "\u2014"),
                            color = Green,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = TextStyle(
                                fontFamily = IslandMono,
                                fontWeight = FontWeight.Medium,
                                fontSize = 10.5.sp,
                                lineHeight = 12.sp,
                                fontFeatureSettings = "tnum",
                            ),
                        )
                        Spacer(Modifier.width(4.dp))
                        CachedCoinImage(
                            key = "solana",
                            mint = null,
                            fallbackName = "Solana",
                            modifier = Modifier.size(13.dp).clip(CircleShape),
                        )
                    }
                }
            }
        }
    }
}
}

/** The wallet disc with the green done circle on its corner. */
@Composable
private fun SentWalletDisc(animate: Boolean) {
    val pop = remember { Animatable(0f) }
    LaunchedEffect(animate) {
        if (animate) {
            pop.snapTo(0f)
            pop.animateTo(
                targetValue = 1f,
                animationSpec = keyframes {
                    durationMillis = 650
                    0f at 0
                    0.55f at 358
                    0.78f at 507
                    1f at 650
                },
            )
        }
    }
    val ring = remember { Animatable(0f) }
    LaunchedEffect(animate) {
        if (animate) {
            delay(80)
            ring.snapTo(0f)
            ring.animateTo(1f, tween(800, easing = FastOutSlowInEasing))
        }
    }

    Box(Modifier.size(23.dp)) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(CircleShape)
                .background(White.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_wallet),
                contentDescription = null,
                tint = White,
                modifier = Modifier.size(15.dp),
            )
        }
        if (ring.value > 0f) {
            Canvas(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(15.dp)
                    .graphicsLayer {
                        val s = 0.7f + 1.2f * ring.value
                        scaleX = s
                        scaleY = s
                        alpha = 0.8f * (1f - ring.value)
                    },
            ) {
                drawCircle(
                    color = Green,
                    radius = size.minDimension / 2f,
                    style = Stroke(width = 1.5.dp.toPx()),
                )
            }
        }
        if (pop.value > 0f) {
            val scale = when {
                pop.value < 0.55f -> 0.4f + 0.82f * (pop.value / 0.55f)
                pop.value < 0.78f -> 1.22f - 0.28f * ((pop.value - 0.55f) / 0.23f)
                else -> 0.94f + 0.06f * ((pop.value - 0.78f) / 0.22f)
            }
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .offset(x = 4.dp, y = 3.dp)
                    .size(15.dp)
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        rotationZ = -24f + 24f * pop.value
                        alpha = min(1f, pop.value / 0.35f)
                    }
                    .clip(CircleShape)
                    .background(Green),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_tick),
                    contentDescription = null,
                    tint = Color.Black,
                    modifier = Modifier.size(9.dp),
                )
            }
        }
    }
}

private fun shortAddress(address: String): String =
    if (address.length > 10) {
        address.take(5) + "\u2026" + address.takeLast(5)
    } else {
        address
    }

/**
 * Expanded face: account row, then the balance block sitting low
 * just above the action pills, with the free space collecting
 * between them.
 */
@Composable
private fun ExpandedFace(
    data: IslandData,
    motion: IslandMotion,
    onSend: () -> Unit,
    onReceive: () -> Unit,
    modifier: Modifier = Modifier,
    walletName: String = data.walletName,
    balanceText: String = data.balance,
    balanceChangeText: String = data.balanceChange,
    balanceChangePositive: Boolean = true,
    onBell: () -> Unit = {},
    onMore: () -> Unit = {},
    bellBadge: Boolean = false,
    onTokens: () -> Unit = {},
    onActivity: () -> Unit = {},
    background: ImageBitmap? = null,
) {
    Box(modifier = modifier) {
        // User photo on the main page only (picked in the Zen app),
        // cropped to fill, under a scrim so the white wallet text
        // stays readable over any image. The island surface clips
        // both to its rounded shape.
        if (background != null) {
            Image(
                bitmap = background,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.48f)),
            )
        }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(
                start = 20.dp,
                end = 20.dp,
                top = 16.dp,
                bottom = 18.dp,
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    alpha = motion.topAlpha
                    translationY = motion.topShift
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = walletName,
                color = White.copy(alpha = 0.62f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = TextStyle(
                    fontFamily = IslandSans,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp,
                ),
            )
            Spacer(Modifier.weight(1f))
            Box {
                IconAction(
                    iconRes = R.drawable.ic_bell,
                    contentDescription = "Price alerts",
                    onClick = onBell,
                )
                if (bellBadge) {
                    Box(
                        Modifier
                            .align(Alignment.TopEnd)
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(Color(0xFFFF453A)),
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            IconAction(
                iconRes = R.drawable.ic_coins,
                contentDescription = "All tokens",
                onClick = onTokens,
            )
            Spacer(Modifier.width(8.dp))
            IconAction(
                iconRes = R.drawable.ic_clock,
                contentDescription = "Transactions",
                onClick = onActivity,
            )
            Spacer(Modifier.width(8.dp))
            IconAction(
                iconRes = R.drawable.ic_more,
                contentDescription = "More options",
                onClick = onMore,
            )
        }

        Spacer(Modifier.weight(1f))

        Column(
            modifier = Modifier.graphicsLayer {
                alpha = motion.bottomAlpha
                translationY = motion.bottomShift
            },
        ) {
            RollingText(
                text = balanceText,
                color = White,
                maxLines = 1,
                style = TextStyle(
                    fontFamily = IslandMono,
                    fontWeight = FontWeight.Medium,
                    fontSize = 40.sp,
                    lineHeight = 42.sp,
                    fontFeatureSettings = "tnum",
                ),
            )
            Spacer(Modifier.height(6.dp))
            // "+$1.70  +0.09%": roll each number separately so both
            // count instead of the second snapping.
            Row {
                balanceChangeText.split("  ").forEachIndexed { partIndex, part ->
                    if (partIndex > 0) Spacer(Modifier.width(10.dp))
                    RollingText(
                        text = part,
                        color = if (balanceChangePositive) Green else Red,
                        maxLines = 1,
                        style = TextStyle(
                            fontFamily = IslandMono,
                            fontWeight = FontWeight.Medium,
                            fontSize = 15.sp,
                            fontFeatureSettings = "tnum",
                        ),
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 14.dp)
                .graphicsLayer {
                    alpha = motion.actionsAlpha
                    translationY = motion.actionsShift
                },
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ActionPill(
                label = "Send",
                iconRes = R.drawable.ic_send,
                container = White,
                content = Color.Black,
                onClick = onSend,
                modifier = Modifier.weight(1f),
            )
            ActionPill(
                label = "Receive",
                iconRes = R.drawable.ic_receive,
                container = White.copy(alpha = 0.14f),
                content = White,
                onClick = onReceive,
                modifier = Modifier.weight(1f),
            )
        }
    }
    }
}

/**
 * Receive face: a square white card holding the dotted code,
 * the network logo in a white ring at its centre, and the
 * network pill + back arrow underneath.
 */
@Composable
private fun QrFace(
    address: String?,
    balanceText: String,
    valueText: String?,
    motion: IslandMotion,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // This build is Solana-only: one address per Solana account,
    // and every coin on Solana arrives at the same one.
    val network = ReceiveNetworks.first()

    Column(
        modifier = modifier.padding(start = 16.dp, end = 16.dp, top = 32.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(26.dp))
                .background(White),
            contentAlignment = Alignment.Center,
        ) {
            if (address == null) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = "No wallet connected",
                        color = Color(0xFF0A0A0A),
                        textAlign = TextAlign.Center,
                        style = TextStyle(
                            fontFamily = IslandSans,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 16.sp,
                        ),
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Connect your wallet to show its real receive code.",
                        color = Color(0xFF0A0A0A).copy(alpha = 0.55f),
                        textAlign = TextAlign.Center,
                        style = TextStyle(
                            fontFamily = IslandSans,
                            fontWeight = FontWeight.Normal,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                        ),
                    )
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .widthIn(max = 368.dp)
                            .fillMaxWidth()
                            .aspectRatio(1f),
                        contentAlignment = Alignment.Center,
                    ) {
                        DottedQr(
                            content = address,
                            modifier = Modifier.fillMaxSize(),
                        )
                        // White ring with 5dp padding, logo inside.
                        Box(
                            modifier = Modifier
                                .fillMaxSize(0.21f)
                                .shadow(4.dp, CircleShape)
                                .clip(CircleShape)
                                .background(White)
                                .padding(5.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CachedCoinImage(
                                key = "solana",
                                mint = null,
                                fallbackName = network.name,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            NetworkPill(
                network = network,
                balanceText = balanceText,
                valueText = valueText,
                modifier = Modifier.weight(1f),
            )
            BackButton(onClick = onBack)
        }
    }
}

@Composable
private fun NetworkPill(
    network: ReceiveNetwork,
    balanceText: String,
    valueText: String?,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .height(48.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(White.copy(alpha = 0.14f))
            .padding(start = 8.dp, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CachedCoinImage(
            key = "solana",
            mint = null,
            fallbackName = network.name,
            modifier = Modifier.size(32.dp).clip(CircleShape),
        )
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = network.name,
                color = White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = TextStyle(
                    fontFamily = IslandSans,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp,
                    lineHeight = 18.4.sp,
                ),
            )
            Text(
                text = balanceText,
                color = White.copy(alpha = 0.55f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = TextStyle(
                    fontFamily = IslandMono,
                    fontWeight = FontWeight.Medium,
                    fontSize = 12.sp,
                    lineHeight = 13.8.sp,
                    fontFeatureSettings = "tnum",
                ),
            )
        }
        if (valueText != null) {
            Spacer(Modifier.width(10.dp))
            Text(
                text = valueText,
                color = White,
                maxLines = 1,
                style = TextStyle(
                    fontFamily = IslandMono,
                    fontWeight = FontWeight.Medium,
                    fontSize = 15.sp,
                    fontFeatureSettings = "tnum",
                ),
            )
        }
    }
}

@Composable
private fun BackButton(onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(Color(0xFF2C2C2E).copy(alpha = 0.9f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_arrow_left),
            contentDescription = "Back to wallet",
            tint = White,
            modifier = Modifier.size(22.dp),
        )
    }
}

@Composable
private fun IconAction(
    iconRes: Int,
    contentDescription: String,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(32.dp)
            .clip(CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = contentDescription,
            tint = White,
            modifier = Modifier.size(23.dp),
        )
    }
}

@Composable
private fun ActionPill(
    label: String,
    iconRes: Int,
    container: Color,
    content: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .height(44.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(container)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = label,
                color = content,
                style = TextStyle(
                    fontFamily = IslandSans,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp,
                ),
            )
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = content,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
fun ZenIslandCollapsedPreview() {
    ZenTheme {
        Box(Modifier.fillMaxSize().background(Color.White)) {
            ZenIsland(modifier = Modifier.fillMaxSize())
        }
    }
}

@Preview(showBackground = true)
@Composable
fun ZenIslandExpandedPreview() {
    ZenTheme {
        Box(Modifier.fillMaxSize().background(Color.White)) {
            ZenIsland(modifier = Modifier.fillMaxSize(), initiallyExpanded = true)
        }
    }
}
