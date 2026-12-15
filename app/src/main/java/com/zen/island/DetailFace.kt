package com.zen.island

import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zen.R
import com.zen.wallet.SolPrice
import kotlinx.coroutines.launch

private val DetailGreen = Color(0xFF30D158)
private val DetailRed = Color(0xFFFF453A)
private val DetailWarn = Color(0xFFFFD60A)
private val DetailBlue = Color(0xFF0A84FF)

private fun toneColor(tone: String): Color = when (tone) {
    "good" -> DetailGreen
    "bad" -> DetailRed
    "warn" -> DetailWarn
    else -> Color.White.copy(alpha = 0.55f)
}

/**
 * The scanned-address face, ported from the HTML: back/refresh/scan
 * head, the address card with copy, the safety verdict card, tabs
 * that jump between the sections, and the wallet's overview,
 * holdings, PnL, trades, transfers and people in one scroll.
 * Data comes from WalletDetailStore (cached per address).
 */
@Composable
internal fun DetailFace(
    address: String,
    active: Boolean,
    // Wallet API network segment for this address ("solana"
    // default; Zen Check passes "bitcoin"/"ethereum" for the
    // address kinds it detected in the selected text).
    network: String = "solana",
    // Tab to land on (0 overview, 1 coins, 4 moves): set when the
    // wallet face opens your own wallet via All tokens/Transactions.
    initialTab: Int = 0,
    onBack: () -> Unit,
    onScanAgain: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by WalletDetailStore.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var showAllChecks by remember(address) { mutableStateOf(false) }
    var fullAddress by remember(address) { mutableStateOf(false) }
    var copied by remember(address) { mutableStateOf(false) }
    var holdingsQuery by remember(address) { mutableStateOf("") }
    var holdingsFilter by remember(address) { mutableStateOf("all") }
    var holdingsSort by remember(address) { mutableStateOf("value") }
    var transferFilter by remember(address) { mutableStateOf("all") }
    var activeTab by remember(address, initialTab) { mutableStateOf(initialTab) }
    var expandedKey by remember(address) { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current

    fun copyText(label: String, text: String) {
        val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
            as? android.content.ClipboardManager
        clipboard?.setPrimaryClip(android.content.ClipData.newPlainText(label, text))
    }

    fun toggleKey(key: String) {
        expandedKey = if (expandedKey == key) null else key
    }

    LaunchedEffect(address, active, network) {
        if (active && address.isNotEmpty()) {
            WalletDetailStore.load(address, network = network)
        }
    }

    val loaded = state as? WalletDetailState.Loaded
    val isLoading = state is WalletDetailState.Loading

    // LazyColumn index where each tab section starts, computed from
    // the real emitted item counts (address, safety, tabs, overview,
    // holdings header, holding rows-or-empty, pnl header, ...). The
    // old hardcoded indices assumed one row per section.
    val sectionStarts: List<Int> = remember(
        loaded, holdingsQuery, holdingsFilter, holdingsSort, transferFilter,
    ) {
        if (loaded == null) {
            List(6) { 0 }
        } else {
            val w = loaded.wallet
            fun count(n: Int) = if (n == 0) 1 else n
            val shownH = filteredHoldings(w.holdings, holdingsQuery, holdingsFilter, holdingsSort)
            val shownT = w.transfers.filter {
                transferFilter == "all" || it.direction == transferFilter
            }
            val starts = mutableListOf(3, 4)
            var next = 5 + count(shownH.size)
            starts += next
            next += 1 + count(w.pnlTokens.size)
            starts += next
            next += 1 + count(minOf(30, w.trades.size))
            starts += next
            next += 1 + count(minOf(30, shownT.size))
            starts += next
            starts
        }
    }

    // Land on the requested tab once data arrives (own-wallet entry).
    LaunchedEffect(address, initialTab, loaded != null) {
        if (initialTab > 0 && loaded != null) {
            listState.animateScrollToItem(sectionStarts.getOrElse(initialTab) { 0 })
        }
    }

    // Scroll-spy: the active tab follows manual scrolling (the HTML
    // behaviour), not just clicks.
    LaunchedEffect(listState, sectionStarts) {
        snapshotFlow { listState.firstVisibleItemIndex }.collect { first ->
            var tab = 0
            sectionStarts.forEachIndexed { index, start ->
                if (first >= start) tab = index
            }
            if (tab != activeTab) activeTab = tab
        }
    }
    val isError = state is WalletDetailState.Error

    val tabTargets = listOf("overview", "holdings", "pnl", "trades", "transfers", "people")

    Column(modifier.fillMaxSize().padding(horizontal = 18.dp).padding(top = 14.dp, bottom = 12.dp)) {
        // Head: back, spacer, refresh, scan again.
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DetailIconButton(R.drawable.ic_arrow_left, "Back to wallet", onBack)
            Spacer(Modifier.weight(1f))
            DetailIconButton(R.drawable.ic_refresh, "Refresh wallet data") {
                scope.launch { WalletDetailStore.load(address, force = true) }
            }
            Spacer(Modifier.width(8.dp))
            DetailIconButton(R.drawable.ic_scan, "Scan again", onScanAgain)
        }

        Spacer(Modifier.height(8.dp))

        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxWidth().weight(1f),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Address card.
            item(key = "address") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_wallet),
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(26.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = if (fullAddress || address.length <= 20) {
                            address
                        } else {
                            address.take(8) + "\u2026" + address.takeLast(8)
                        },
                        color = Color.White,
                        maxLines = if (fullAddress) 3 else 1,
                        overflow = TextOverflow.Ellipsis,
                        style = TextStyle(
                            fontFamily = IslandMono,
                            fontWeight = FontWeight.Medium,
                            fontSize = 13.sp,
                            fontFeatureSettings = "tnum",
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) { fullAddress = !fullAddress },
                    )
                    Spacer(Modifier.width(10.dp))
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color.White.copy(alpha = 0.12f))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) {
                                val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                                    as? android.content.ClipboardManager
                                clipboard?.setPrimaryClip(
                                    android.content.ClipData.newPlainText("address", address),
                                )
                                copied = true
                                scope.launch {
                                    kotlinx.coroutines.delay(1300)
                                    copied = false
                                }
                            }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_copy),
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(15.dp),
                        )
                        Text(
                            text = if (copied) "Copied" else "Copy",
                            color = Color.White,
                            style = TextStyle(
                                fontFamily = IslandSans,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp,
                            ),
                        )
                    }
                }
            }

            if (isError) {
                item(key = "error") {
                    Column {
                        Text(
                            text = "Could not load this wallet.",
                            color = DetailWarn,
                            style = TextStyle(
                                fontFamily = IslandSans,
                                fontWeight = FontWeight.Normal,
                                fontSize = 13.5.sp,
                            ),
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(Color.White)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                ) { scope.launch { WalletDetailStore.load(address, force = true) } }
                                .padding(horizontal = 16.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_refresh),
                                contentDescription = null,
                                tint = Color.Black,
                                modifier = Modifier.size(16.dp),
                            )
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
            }

            if (loaded != null) {
                val wallet = loaded.wallet
                val stats = loaded.stats
                val safety = loaded.safety

                item(key = "safety") {
                    SafetyCard(
                        safety = safety,
                        showAllChecks = showAllChecks,
                        onToggleChecks = { showAllChecks = !showAllChecks },
                    )
                }

                item(key = "tabs") {
                    // Six pills do not fit the island width: scroll the
                    // strip instead of squeezing the last one into a
                    // vertical column of single letters.
                    val tabsScroll = rememberScrollState()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(tabsScroll),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val labels = listOf("Home", "Coins", "PnL", "Trades", "Moves", "People")
                        labels.forEachIndexed { index, label ->
                            val selected = activeTab == index
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(if (selected) Color.White else Color.White.copy(alpha = 0.12f))
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                    ) {
                                        activeTab = index
                                        scope.launch {
                                            listState.animateScrollToItem(
                                                sectionStarts[index],
                                            )
                                        }
                                    }
                                    .padding(horizontal = 11.dp, vertical = 7.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = label,
                                    color = if (selected) Color.Black else Color.White.copy(alpha = 0.8f),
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

                // Overview.
                item(key = "overview") {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                painter = painterResource(R.drawable.ic_wallet),
                                contentDescription = null,
                                tint = Color.White.copy(alpha = 0.6f),
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "Total",
                                color = Color.White.copy(alpha = 0.6f),
                                style = TextStyle(
                                    fontFamily = IslandSans,
                                    fontWeight = FontWeight.Normal,
                                    fontSize = 13.sp,
                                ),
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = SolPrice.formatUsd(wallet.totalValue ?: 0.0),
                            color = Color.White,
                            style = TextStyle(
                                fontFamily = IslandMono,
                                fontWeight = FontWeight.Medium,
                                fontSize = 26.sp,
                                fontFeatureSettings = "tnum",
                            ),
                        )
                        Text(
                            text = "${(stats.totalHoldings ?: stats.holdingCount.toDouble()).toInt()} coins" +
                                if (wallet.partial) " · some sections missing" else "",
                            color = Color.White.copy(alpha = 0.5f),
                            style = TextStyle(
                                fontFamily = IslandSans,
                                fontWeight = FontWeight.Normal,
                                fontSize = 12.5.sp,
                            ),
                        )
                        Spacer(Modifier.height(14.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            PnlCell("Realized", wallet.realized, Modifier.weight(1f))
                            PnlCell("Unrealized", wallet.unrealized, Modifier.weight(1f))
                            PnlCell("Total", stats.totalPnl, Modifier.weight(1f))
                        }
                        Spacer(Modifier.height(14.dp))
                        val traded = stats.winTokens + stats.lossTokens
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            StatRow("Coins", "${(stats.totalHoldings ?: stats.holdingCount.toDouble()).toInt()}")
                            StatRow("SOL", trimNum(stats.solBalance))
                            StatRow("Stables", SolPrice.formatUsd(stats.stableValue))
                            StatRow("Buys / Sells", "${stats.buys} / ${stats.sells}")
                            StatRow(
                                "Win rate",
                                if (traded > 0) "${(stats.winTokens * 100 / traded)}%" else "—",
                            )
                            StatRow("Last active", timeAgoText(stats.lastActivity))
                        }
                        AllocationBar(wallet, stats)
                    }
                }

                // Holdings.
                item(key = "holdings") {
                    val filtered = filteredHoldings(wallet.holdings, holdingsQuery, holdingsFilter, holdingsSort)
                    Column {
                        SectionHeader(R.drawable.ic_coins, "Coins", filtered.size)
                        Spacer(Modifier.height(10.dp))
                        DetailSearchField(holdingsQuery) { holdingsQuery = it }
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf("all" to "All", "priced" to "Priced", "unpriced" to "No price", "dust" to "Dust", "stable" to "Stables")
                                .forEach { (id, label) ->
                                    FilterChip(label, holdingsFilter == id) { holdingsFilter = id }
                                }
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("value" to "Value", "change" to "24h", "balance" to "Balance", "name" to "Name")
                                .forEach { (id, label) ->
                                    FilterChip(label, holdingsSort == id) { holdingsSort = id }
                                }
                        }
                    }
                }
                val shownHoldings = filteredHoldings(wallet.holdings, holdingsQuery, holdingsFilter, holdingsSort)
                if (shownHoldings.isEmpty()) {
                    item(key = "holdings-empty") { EmptyRow("No coins match.") }
                } else {
                    items(shownHoldings, key = { "h-" + it.address + it.symbol }) { holding ->
                        HoldingRow(
                            holding = holding,
                            network = network,
                            expanded = expandedKey == "h-" + holding.address + holding.symbol,
                            sharePct = holding.valueUsd?.let { value ->
                                val total = wallet.totalValue
                                if (total != null && total > 0) value / total * 100 else null
                            },
                            onToggle = {
                                toggleKey("h-" + holding.address + holding.symbol)
                            },
                            onCopyMint = { copyText("mint", holding.address) },
                            onViewCoin = {
                                runCatching {
                                    uriHandler.openUri("https://solscan.io/token/${holding.address}")
                                }
                            },
                        )
                    }
                }

                // PnL.
                item(key = "pnl") {
                    SectionHeader(R.drawable.ic_chart_line, "PnL", wallet.pnlTokens.size)
                }
                if (wallet.pnlTokens.isEmpty()) {
                    item(key = "pnl-empty") { EmptyRow("No PnL data yet.") }
                } else {
                    items(wallet.pnlTokens, key = { "p-" + it.address + it.symbol }) { token ->
                        val total = (token.realized ?: 0.0) + (token.unrealized ?: 0.0)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                ) { toggleKey("p-" + token.address + token.symbol) }
                                .padding(vertical = 7.dp),
                        ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CoinBadge(
                                token.symbol, token.symbol, 26.dp,
                                // BTC native has no mint: symbol logo
                                // via the batch cache instead.
                                mint = if (network == "bitcoin") null else token.address,
                                network = if (network == "ethereum") "eth" else network,
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = token.symbol.ifEmpty { "?" },
                                color = Color.White,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = TextStyle(
                                    fontFamily = IslandSans,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 14.sp,
                                ),
                            )
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    text = signedUsd(total),
                                    color = if (total >= 0) DetailGreen else DetailRed,
                                    style = TextStyle(
                                        fontFamily = IslandMono,
                                        fontWeight = FontWeight.Medium,
                                        fontSize = 13.sp,
                                        fontFeatureSettings = "tnum",
                                    ),
                                )
                                Text(
                                    text = "R ${signedUsd(token.realized ?: 0.0)} · U ${signedUsd(token.unrealized ?: 0.0)}",
                                    color = Color.White.copy(alpha = 0.45f),
                                    style = TextStyle(
                                        fontFamily = IslandMono,
                                        fontWeight = FontWeight.Normal,
                                        fontSize = 11.sp,
                                        fontFeatureSettings = "tnum",
                                    ),
                                )
                            }
                        }
                        if (expandedKey == "p-" + token.address + token.symbol) {
                            DetailKV("Realized", signedUsd(token.realized ?: 0.0))
                            DetailKV("Unrealized", signedUsd(token.unrealized ?: 0.0))
                            DetailKV("Total", signedUsd(total))
                            DetailKV("Buys / Sells", "${token.buys} / ${token.sells}")
                            DetailKV("Mint", shortAddr(token.address))
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FooterLink("Copy mint") { copyText("mint", token.address) }
                                FooterLink("View coin") {
                                    runCatching {
                                        uriHandler.openUri("https://solscan.io/token/${token.address}")
                                    }
                                }
                            }
                        }
                        }
                    }
                }

                // Trades.
                item(key = "trades") {
                    SectionHeader(R.drawable.ic_swap, "Trades", wallet.trades.size)
                }
                if (wallet.trades.isEmpty()) {
                    item(key = "trades-empty") { EmptyRow("No trades found.") }
                } else {
                    items(wallet.trades.take(30), key = { "t-" + it.timeSec + it.volumeUsd }) { trade ->
                        val isBuy = trade.kind == "buy"
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                ) { toggleKey("t-" + trade.timeSec + trade.volumeUsd) }
                                .padding(vertical = 7.dp),
                        ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_send),
                                contentDescription = null,
                                tint = if (isBuy) DetailGreen else DetailRed,
                                modifier = Modifier.size(17.dp),
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = trade.symbol.ifEmpty {
                                        listOf(trade.symbolOut, trade.symbolIn).firstOrNull { it.isNotEmpty() } ?: "Trade"
                                    },
                                    color = Color.White,
                                    maxLines = 1,
                                    style = TextStyle(
                                        fontFamily = IslandSans,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 13.5.sp,
                                    ),
                                )
                                Text(
                                    text = listOf(timeAgoText(trade.timeSec), trade.dex)
                                        .filter { it.isNotEmpty() }.joinToString(" · "),
                                    color = Color.White.copy(alpha = 0.45f),
                                    style = TextStyle(
                                        fontFamily = IslandSans,
                                        fontWeight = FontWeight.Normal,
                                        fontSize = 11.5.sp,
                                    ),
                                )
                            }
                            Text(
                                text = trade.volumeUsd?.let { SolPrice.formatUsd(it) } ?: "—",
                                color = Color.White.copy(alpha = 0.8f),
                                style = TextStyle(
                                    fontFamily = IslandMono,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 12.5.sp,
                                    fontFeatureSettings = "tnum",
                                ),
                            )
                        }
                        if (expandedKey == "t-" + trade.timeSec + trade.volumeUsd) {
                            DetailKV("Type", trade.kind)
                            DetailKV("Volume", trade.volumeUsd?.let { SolPrice.formatUsd(it) } ?: "")
                            DetailKV("DEX", trade.dex)
                            DetailKV("Time", timeAgoText(trade.timeSec))
                            DetailKV(
                                "Pair",
                                listOfNotNull(
                                    trade.symbolOut.ifEmpty { null },
                                    trade.symbolIn.ifEmpty { null },
                                ).joinToString(" \u2192 "),
                            )
                            DetailKV("Coin", trade.symbol)
                        }
                        }
                    }
                }

                // Transfers.
                item(key = "transfers") {
                    Column {
                        SectionHeader(R.drawable.ic_clock, "Transfers", wallet.transfers.size)
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("all" to "All", "in" to "Received", "out" to "Sent").forEach { (id, label) ->
                                FilterChip(label, transferFilter == id) { transferFilter = id }
                            }
                        }
                    }
                }
                val shownTransfers = wallet.transfers.filter {
                    transferFilter == "all" || it.direction == transferFilter
                }
                if (shownTransfers.isEmpty()) {
                    item(key = "transfers-empty") { EmptyRow("No transfers match.") }
                } else {
                    items(shownTransfers.take(30), key = { "x-" + it.signature + it.timeSec + it.symbol }) { transfer ->
                        val incoming = transfer.direction == "in"
                        val other = if (incoming) transfer.from else transfer.to
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                ) { toggleKey("x-" + transfer.signature + transfer.timeSec + transfer.symbol) }
                                .padding(vertical = 7.dp),
                        ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_receive),
                                contentDescription = null,
                                tint = if (incoming) DetailGreen else DetailRed,
                                modifier = Modifier.size(17.dp),
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = listOfNotNull(
                                        transfer.symbol.ifEmpty { null },
                                        transfer.amount?.let { trimNum(it) },
                                    ).joinToString(" "),
                                    color = Color.White,
                                    maxLines = 1,
                                    style = TextStyle(
                                        fontFamily = IslandSans,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 13.5.sp,
                                    ),
                                )
                                Text(
                                    text = listOf(shortAddr(other), timeAgoText(transfer.timeSec))
                                        .filter { it.isNotEmpty() }.joinToString(" · "),
                                    color = Color.White.copy(alpha = 0.45f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = TextStyle(
                                        fontFamily = IslandSans,
                                        fontWeight = FontWeight.Normal,
                                        fontSize = 11.5.sp,
                                    ),
                                )
                            }
                            transfer.valueUsd?.let { value ->
                                Text(
                                    text = SolPrice.formatUsd(value),
                                    color = Color.White.copy(alpha = 0.8f),
                                    style = TextStyle(
                                        fontFamily = IslandMono,
                                        fontWeight = FontWeight.Medium,
                                        fontSize = 12.5.sp,
                                        fontFeatureSettings = "tnum",
                                    ),
                                )
                            }
                        }
                        if (expandedKey == "x-" + transfer.signature + transfer.timeSec + transfer.symbol) {
                            DetailKV("Direction", if (incoming) "Received" else "Sent")
                            DetailKV(
                                "Amount",
                                listOfNotNull(
                                    transfer.amount?.let { trimNum(it) },
                                    transfer.symbol.ifEmpty { null },
                                ).joinToString(" "),
                            )
                            DetailKV("Value", transfer.valueUsd?.let { SolPrice.formatUsd(it) } ?: "")
                            DetailKV("Time", timeAgoText(transfer.timeSec))
                            DetailKV("From", shortAddr(transfer.from))
                            DetailKV("To", shortAddr(transfer.to))
                            DetailKV("Tx", shortAddr(transfer.signature))
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FooterLink("Copy address") { copyText("address", other) }
                                FooterLink("View wallet") {
                                    runCatching {
                                        uriHandler.openUri("https://solscan.io/account/$other")
                                    }
                                }
                                if (transfer.signature.isNotEmpty()) {
                                    FooterLink("View tx") {
                                        runCatching {
                                            uriHandler.openUri("https://solscan.io/tx/${transfer.signature}")
                                        }
                                    }
                                }
                            }
                        }
                        }
                    }
                }

                // People.
                item(key = "people") {
                    SectionHeader(R.drawable.ic_people, "People", stats.peopleList.size)
                }
                if (stats.peopleList.isEmpty()) {
                    item(key = "people-empty") { EmptyRow("No people found.") }
                } else {
                    items(stats.peopleList.take(30), key = { "ppl-" + it.address }) { person ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                ) { toggleKey("ppl-" + person.address) }
                                .padding(vertical = 7.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = shortAddr(person.address),
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = TextStyle(
                                        fontFamily = IslandMono,
                                        fontWeight = FontWeight.Medium,
                                        fontSize = 13.sp,
                                        fontFeatureSettings = "tnum",
                                    ),
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = "In ${person.inCount} · Out ${person.outCount}",
                                    color = Color.White.copy(alpha = 0.55f),
                                    style = TextStyle(
                                        fontFamily = IslandSans,
                                        fontWeight = FontWeight.Normal,
                                        fontSize = 12.sp,
                                    ),
                                )
                            }
                            if (person.tokens.isNotEmpty()) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = person.tokens.joinToString(" · "),
                                    color = Color.White.copy(alpha = 0.45f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = TextStyle(
                                        fontFamily = IslandSans,
                                        fontWeight = FontWeight.Normal,
                                        fontSize = 11.5.sp,
                                    ),
                                )
                            }
                            if (expandedKey == "ppl-" + person.address) {
                                DetailKV("In", person.inCount.toString())
                                DetailKV("Out", person.outCount.toString())
                                DetailKV("Coins", person.tokens.joinToString(" · "))
                                DetailKV("Last seen", timeAgoText(person.last))
                                DetailKV("Address", shortAddr(person.address))
                                Spacer(Modifier.height(8.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FooterLink("Copy address") { copyText("address", person.address) }
                                    FooterLink("View wallet") {
                                        runCatching {
                                            uriHandler.openUri("https://solscan.io/account/${person.address}")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                item(key = "footer") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FooterLink("Solscan") {
                            runCatching { uriHandler.openUri("https://solscan.io/account/$address") }
                        }
                        FooterLink("Explorer") {
                            runCatching { uriHandler.openUri("https://explorer.solana.com/address/$address") }
                        }
                        Spacer(Modifier.weight(1f))
                        DataAttribution("Powered by CoinGecko API")
                    }
                }
            } else if (isLoading) {
                item(key = "loading") {
                    // The wallet API takes a few seconds on a cold
                    // address: show the shape of what is coming
                    // instead of a lone "Loading…" in a black box.
                    val pulse = rememberInfiniteTransition(label = "detail-skeleton")
                    val alpha by pulse.animateFloat(
                        initialValue = 0.06f,
                        targetValue = 0.16f,
                        animationSpec = androidx.compose.animation.core.infiniteRepeatable(
                            animation = tween(900),
                            repeatMode = androidx.compose.animation.core.RepeatMode.Reverse,
                        ),
                        label = "detail-skeleton-alpha",
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SkeletonBlock(alpha, height = 96.dp, radius = 18.dp)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            repeat(4) {
                                SkeletonBlock(alpha, width = 62.dp, height = 28.dp)
                            }
                        }
                        SkeletonBlock(alpha, height = 84.dp, radius = 14.dp)
                        SkeletonBlock(alpha, height = 54.dp, radius = 14.dp)
                        SkeletonBlock(alpha, height = 54.dp, radius = 14.dp)
                        Text(
                            text = "Loading wallet…",
                            color = Color.White.copy(alpha = 0.4f),
                            style = TextStyle(
                                fontFamily = IslandSans,
                                fontWeight = FontWeight.Normal,
                                fontSize = 12.sp,
                            ),
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun DetailIconButton(iconRes: Int, description: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = description,
            tint = Color.White,
            modifier = Modifier.size(23.dp),
        )
    }
}

/** One gray placeholder bar/box for the detail skeleton. */
@Composable
internal fun SkeletonBlock(
    alpha: Float,
    height: androidx.compose.ui.unit.Dp = 28.dp,
    width: androidx.compose.ui.unit.Dp? = null,
    radius: androidx.compose.ui.unit.Dp = 999.dp,
) {
    Box(
        modifier = Modifier
            .then(if (width != null) Modifier.width(width) else Modifier.fillMaxWidth())
            .height(height)
            .clip(RoundedCornerShape(radius))
            .background(Color.White.copy(alpha = alpha)),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SafetyCard(    safety: SafetyAssessment,
    showAllChecks: Boolean,
    onToggleChecks: () -> Unit,
) {
    val tone = toneColor(safety.tone)
    val meter by animateFloatAsState(
        targetValue = safety.score / 100f,
        animationSpec = tween(700),
        label = "safety-meter",
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Color.White.copy(alpha = 0.07f))
            .border(1.dp, tone.copy(alpha = 0.35f), RoundedCornerShape(18.dp))
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(tone.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_shield),
                    contentDescription = null,
                    tint = tone,
                    modifier = Modifier.size(22.dp),
                )
            }
            Spacer(Modifier.width(11.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = safety.verdict,
                    color = Color.White,
                    style = TextStyle(
                        fontFamily = IslandSans,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 16.sp,
                    ),
                )
                if (safety.sub.isNotEmpty()) {
                    Text(
                        text = safety.sub,
                        color = tone,
                        style = TextStyle(
                            fontFamily = IslandSans,
                            fontWeight = FontWeight.Normal,
                            fontSize = 12.sp,
                        ),
                    )
                }
            }
            Text(
                text = "${safety.score}",
                color = Color.White,
                style = TextStyle(
                    fontFamily = IslandMono,
                    fontWeight = FontWeight.Medium,
                    fontSize = 20.sp,
                    fontFeatureSettings = "tnum",
                ),
            )
            Text(
                text = "/100",
                color = Color.White.copy(alpha = 0.45f),
                style = TextStyle(
                    fontFamily = IslandMono,
                    fontWeight = FontWeight.Normal,
                    fontSize = 12.sp,
                ),
            )
        }
        Spacer(Modifier.height(12.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(Color.White.copy(alpha = 0.10f)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(meter.coerceIn(0f, 1f))
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(3.dp))
                    .background(tone),
            )
        }
        if (safety.labels.isNotEmpty()) {
            Spacer(Modifier.height(11.dp))
            // Up to five chips: wrap instead of squeezing the last
            // one into an ellipsis the moment the texts are long.
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                safety.labels.take(5).forEach { (text, labelTone) ->
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(toneColor(labelTone).copy(alpha = 0.14f))
                            .padding(horizontal = 9.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = text,
                            color = Color.White.copy(alpha = 0.85f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = TextStyle(
                                fontFamily = IslandSans,
                                fontWeight = FontWeight.Medium,
                                fontSize = 11.5.sp,
                            ),
                        )
                    }
                }
            }
        }
        if (showAllChecks && safety.reasons.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                safety.reasons.forEach { (reasonTone, text) ->
                    Row(verticalAlignment = Alignment.Top) {
                        Box(
                            modifier = Modifier
                                .size(18.dp)
                                .clip(CircleShape)
                                .background(toneColor(reasonTone).copy(alpha = 0.18f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = painterResource(
                                    if (reasonTone == "good") R.drawable.ic_tick else R.drawable.ic_shield,
                                ),
                                contentDescription = null,
                                tint = toneColor(reasonTone),
                                modifier = Modifier.size(11.dp),
                            )
                        }
                        Spacer(Modifier.width(9.dp))
                        Text(
                            text = text,
                            color = Color.White.copy(alpha = 0.78f),
                            style = TextStyle(
                                fontFamily = IslandSans,
                                fontWeight = FontWeight.Normal,
                                fontSize = 12.5.sp,
                                lineHeight = 17.sp,
                            ),
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
        if (safety.reasons.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text(
                text = if (showAllChecks) "Hide checks" else "All checks",
                color = tone,
                style = TextStyle(
                    fontFamily = IslandSans,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp,
                ),
                modifier = Modifier.clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) { onToggleChecks() },
            )
        }
    }
}

@Composable
private fun PnlCell(label: String, value: Double?, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.07f))
            .padding(11.dp),
    ) {
        Text(
            text = label,
            color = Color.White.copy(alpha = 0.5f),
            style = TextStyle(
                fontFamily = IslandSans,
                fontWeight = FontWeight.Normal,
                fontSize = 11.5.sp,
            ),
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = value?.let { signedUsd(it) } ?: "—",
            color = when {
                value == null -> Color.White
                value >= 0 -> DetailGreen
                else -> DetailRed
            },
            style = TextStyle(
                fontFamily = IslandMono,
                fontWeight = FontWeight.Medium,
                fontSize = 14.sp,
                fontFeatureSettings = "tnum",
            ),
        )
    }
}

@Composable
private fun StatRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = label,
            color = Color.White.copy(alpha = 0.55f),
            style = TextStyle(
                fontFamily = IslandSans,
                fontWeight = FontWeight.Normal,
                fontSize = 13.sp,
            ),
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            color = Color.White.copy(alpha = 0.9f),
            style = TextStyle(
                fontFamily = IslandMono,
                fontWeight = FontWeight.Medium,
                fontSize = 13.sp,
                fontFeatureSettings = "tnum",
            ),
        )
    }
}

@Composable
private fun AllocationBar(wallet: WalletDetail, stats: WalletStats) {
    val priced = wallet.holdings.filter { (it.valueUsd ?: 0.0) > 0 }
    if (priced.isEmpty() || stats.total <= 0) return
    val colors = listOf(DetailGreen, DetailBlue, DetailWarn, Color(0xFFBF5AF2), Color(0xFFFF9F0A), Color(0xFF8E8E93))
    val parts = priced.take(4).map { (it.symbol.ifEmpty { "?" }) to (it.valueUsd ?: 0.0) }.toMutableList()
    val rest = priced.drop(4).sumOf { it.valueUsd ?: 0.0 }
    if (rest > 0) parts += "Other" to rest
    Column(Modifier.padding(top = 14.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(4.dp)),
        ) {
            parts.forEachIndexed { index, (_, value) ->
                Box(
                    modifier = Modifier
                        .weight((value / stats.total).toFloat().coerceAtLeast(0.01f))
                        .fillMaxHeight()
                        .background(colors[index % colors.size]),
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = parts.joinToString("  ·  ") { (symbol, value) ->
                "$symbol ${(value / stats.total * 100).toInt()}%"
            },
            color = Color.White.copy(alpha = 0.55f),
            style = TextStyle(
                fontFamily = IslandSans,
                fontWeight = FontWeight.Normal,
                fontSize = 11.5.sp,
            ),
        )
    }
}

@Composable
private fun SectionHeader(iconRes: Int, title: String, count: Int) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.7f),
            modifier = Modifier.size(19.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = title,
            color = Color.White,
            style = TextStyle(
                fontFamily = IslandSans,
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp,
            ),
        )
        Spacer(Modifier.width(7.dp))
        Text(
            text = "$count",
            color = Color.White.copy(alpha = 0.45f),
            style = TextStyle(
                fontFamily = IslandMono,
                fontWeight = FontWeight.Medium,
                fontSize = 12.sp,
            ),
        )
    }
}

@Composable
private fun DetailSearchField(value: String, onChange: (String) -> Unit) {
    androidx.compose.foundation.text.BasicTextField(
        value = value,
        onValueChange = onChange,
        singleLine = true,
        textStyle = TextStyle(
            fontFamily = IslandSans,
            fontWeight = FontWeight.Normal,
            fontSize = 13.5.sp,
            color = Color.White,
        ),
        cursorBrush = androidx.compose.ui.graphics.SolidColor(Color.White),
        decorationBox = { inner ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.White.copy(alpha = 0.08f))
                    .padding(horizontal = 12.dp, vertical = 9.dp),
            ) {
                if (value.isEmpty()) {
                    Text(
                        text = "Search",
                        color = Color.White.copy(alpha = 0.4f),
                        style = TextStyle(
                            fontFamily = IslandSans,
                            fontWeight = FontWeight.Normal,
                            fontSize = 13.5.sp,
                        ),
                    )
                }
                inner()
            }
        },
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun FilterChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (selected) Color.White else Color.White.copy(alpha = 0.10f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { onClick() }
            .padding(horizontal = 11.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (selected) Color.Black else Color.White.copy(alpha = 0.75f),
            maxLines = 1,
            style = TextStyle(
                fontFamily = IslandSans,
                fontWeight = FontWeight.SemiBold,
                fontSize = 12.sp,
            ),
        )
    }
}

/** One label/value line inside an expanded detail row. */
@Composable
private fun DetailKV(label: String, value: String) {
    if (value.isEmpty()) return
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = Color.White.copy(alpha = 0.45f),
            style = TextStyle(
                fontFamily = IslandSans,
                fontWeight = FontWeight.Normal,
                fontSize = 11.5.sp,
            ),
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            color = Color.White.copy(alpha = 0.85f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            style = TextStyle(
                fontFamily = IslandMono,
                fontWeight = FontWeight.Normal,
                fontSize = 11.5.sp,
                fontFeatureSettings = "tnum",
            ),
        )
    }
}

/** CoinGecko token-info authority flag: "yes" = still active, "no" = revoked. */
private fun authorityText(value: String?): String = when {
    value?.equals("yes", ignoreCase = true) == true -> "Active"
    value?.equals("no", ignoreCase = true) == true -> "Revoked"
    else -> ""
}

/** Pool age from its CoinGecko creation timestamp ("342d", "8mo", "1.7y"). */
private fun poolAgeText(iso: String): String {
    val fmt = java.text.SimpleDateFormat(
        "yyyy-MM-dd'T'HH:mm:ss'Z'",
        java.util.Locale.US,
    ).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
    val created = runCatching { fmt.parse(iso) }.getOrNull() ?: return ""
    val days = ((System.currentTimeMillis() - created.time) / 86_400_000L)
        .coerceAtLeast(0)
    return when {
        days < 1 -> "<1d"
        days < 30 -> "${days}d"
        days < 365 -> "${days / 30}mo"
        else -> String.format(java.util.Locale.US, "%.1fy", days / 365.0)
    }
}

@Composable
private fun HoldingRow(
    holding: Holding,
    network: String = "solana",
    expanded: Boolean = false,
    sharePct: Double? = null,
    onToggle: () -> Unit = {},
    onCopyMint: () -> Unit = {},
    onViewCoin: () -> Unit = {},
) {
    // Token security checks (CoinGecko OnChain token info + top
    // pool), fetched lazily the first time this row expands.
    var checks by remember(holding.address) {
        mutableStateOf<MarketData.TokenChecks?>(null)
    }
    var topPool by remember(holding.address) {
        mutableStateOf<MarketData.TopPool?>(null)
    }
    var checksDone by remember(holding.address) { mutableStateOf(false) }
    LaunchedEffect(expanded, holding.address) {
        if (expanded && !checksDone) {
            checks = MarketData.tokenChecks(holding.address)
            topPool = MarketData.topPool(holding.address)
            checksDone = true
        }
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { onToggle() }
            .padding(vertical = 7.dp),
    ) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoinBadge(
            holding.symbol, holding.name, 28.dp,
            mint = if (network == "bitcoin") null else holding.address,
            network = if (network == "ethereum") "eth" else network,
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = holding.symbol.ifEmpty { "?" },
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = TextStyle(
                    fontFamily = IslandSans,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.5.sp,
                ),
            )
            Text(
                text = holding.name,
                color = Color.White.copy(alpha = 0.45f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = TextStyle(
                    fontFamily = IslandSans,
                    fontWeight = FontWeight.Normal,
                    fontSize = 11.5.sp,
                ),
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = holding.valueUsd?.let { SolPrice.formatUsd(it) } ?: "—",
                color = Color.White.copy(alpha = 0.9f),
                style = TextStyle(
                    fontFamily = IslandMono,
                    fontWeight = FontWeight.Medium,
                    fontSize = 13.sp,
                    fontFeatureSettings = "tnum",
                ),
            )
            Text(
                text = listOfNotNull(
                    holding.balance?.let { trimNum(it) },
                    holding.change24h?.let {
                        (if (it >= 0) "+" else "") + String.format(java.util.Locale.US, "%.1f%%", it)
                    },
                ).joinToString(" · "),
                color = holding.change24h?.let { if (it >= 0) DetailGreen else DetailRed }
                    ?: Color.White.copy(alpha = 0.45f),
                style = TextStyle(
                    fontFamily = IslandMono,
                    fontWeight = FontWeight.Normal,
                    fontSize = 11.sp,
                    fontFeatureSettings = "tnum",
                ),
            )
        }
    }
    if (expanded) {
        DetailKV(
            "Balance",
            listOfNotNull(holding.balance?.let { trimNum(it) }, holding.symbol.ifEmpty { null })
                .joinToString(" "),
        )
        DetailKV("Price", holding.priceUsd?.let { SolPrice.formatUsd(it) } ?: "")
        DetailKV("Value", holding.valueUsd?.let { SolPrice.formatUsd(it) } ?: "")
        DetailKV(
            "Share",
            sharePct?.let { if (it < 1) "<1%" else String.format(java.util.Locale.US, "%.1f%%", it) } ?: "",
        )
        DetailKV(
            "24h",
            holding.change24h?.let {
                (if (it >= 0) "+" else "") + String.format(java.util.Locale.US, "%.2f%%", it)
            } ?: "",
        )
        DetailKV("Type", holding.tokenType)
        DetailKV("Mint", shortAddr(holding.address))
        // Token security checks + top pool (CoinGecko OnChain).
        if (!checksDone) {
            DetailKV("Token checks", "Loading…")
        } else if (checks == null && topPool == null) {
            DetailKV("Token checks", "Unavailable")
        }
        checks?.let { c ->
            DetailKV("Mint authority", authorityText(c.mintAuthority))
            DetailKV("Freeze authority", authorityText(c.freezeAuthority))
            if (c.honeypot == true) {
                DetailKV("Honeypot", "Yes — danger")
            }
            c.top10Pct?.let {
                DetailKV(
                    "Top 10 holders",
                    String.format(java.util.Locale.US, "%.1f%%", it),
                )
            }
            c.holdersCount?.takeIf { it > 0 }?.let {
                DetailKV(
                    "Holders",
                    String.format(java.util.Locale.US, "%,d", it),
                )
            }
            c.devHoldingPct?.let {
                DetailKV(
                    "Dev holding",
                    String.format(java.util.Locale.US, "%.1f%%", it),
                )
            }
            c.gtScore?.let {
                DetailKV(
                    "GT score",
                    String.format(java.util.Locale.US, "%.0f", it),
                )
            }
        }
        topPool?.let { p ->
            p.reserveUsd?.let {
                DetailKV("Top pool liquidity", SolPrice.formatUsd(it))
            }
            p.name?.let { DetailKV("Top pool", it) }
            p.createdAt?.let { DetailKV("Pool age", poolAgeText(it)) }
            if (p.buys24h != null && p.sells24h != null) {
                DetailKV("24h buys/sells", "${p.buys24h}/${p.sells24h}")
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FooterLink("Copy mint") { onCopyMint() }
            FooterLink("View coin") { onViewCoin() }
        }
    }
    }
}

@Composable
private fun EmptyRow(text: String) {
    Text(
        text = text,
        color = Color.White.copy(alpha = 0.45f),
        style = TextStyle(
            fontFamily = IslandSans,
            fontWeight = FontWeight.Normal,
            fontSize = 13.sp,
        ),
        modifier = Modifier.padding(vertical = 10.dp),
    )
}

@Composable
private fun FooterLink(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(Color.White.copy(alpha = 0.10f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { onClick() }
            .padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Text(
            text = label,
            color = Color.White,
            style = TextStyle(
                fontFamily = IslandSans,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp,
            ),
        )
    }
}

private fun filteredHoldings(
    holdings: List<Holding>,
    query: String,
    filter: String,
    sort: String,
): List<Holding> {
    val q = query.trim().lowercase()
    val filtered = holdings.filter { holding ->
        if (q.isNotEmpty()) {
            val haystack = (holding.symbol + " " + holding.name + " " + holding.address).lowercase()
            if (!haystack.contains(q)) return@filter false
        }
        when (filter) {
            "priced" -> holding.priceUsd != null && holding.priceUsd > 0
            "unpriced" -> holding.priceUsd == null || holding.priceUsd <= 0
            "dust" -> holding.valueUsd != null && holding.valueUsd < 1
            "stable" -> isStableSymbol(holding.symbol)
            else -> true
        }
    }
    return when (sort) {
        "change" -> filtered.sortedByDescending { it.change24h ?: Double.NEGATIVE_INFINITY }
        "balance" -> filtered.sortedByDescending { it.balance ?: 0.0 }
        "name" -> filtered.sortedBy { it.symbol.lowercase() }
        else -> filtered.sortedByDescending { it.valueUsd ?: 0.0 }
    }
}

internal fun signedUsd(value: Double): String =
    (if (value >= 0) "+" else "-") + SolPrice.formatUsd(kotlin.math.abs(value))
