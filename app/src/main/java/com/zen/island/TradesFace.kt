package com.zen.island

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zen.R

/**
 * Jupiter trades monitor page (page 2, between Chart and News):
 * the connected wallet's recent Jupiter swaps, kept current by
 * the monitor loop in ZenIsland (signature poll every ~20s while
 * the island is alive). Tap a trade to open it on Solscan.
 * Swipe up (header) or scroll past the end → News; pull down at
 * the top or swipe down on the header → Chart.
 */
@Composable
internal fun TradesFace(
    trades: List<JupiterTrade>,
    walletAddress: String?,
    dataProvidedByCoinGecko: Boolean,
    jupiterConnected: Boolean,
    loadFailed: Boolean = false,
    checkedAtMillis: Long,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    onConnectJupiter: () -> Unit,
    onDisconnectJupiter: () -> Unit,
    onSwipeUp: () -> Unit,
    onSwipeDown: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val uriHandler = LocalUriHandler.current
    val density = LocalDensity.current
    val listState = rememberLazyListState()

    // Pull-down at the top of the list flips back to the chart
    // (same pattern as the news list pull).
    val pullConnection = remember {
        var pulledPx = 0f
        var flipped = false
        object : NestedScrollConnection {
            override fun onPreScroll(
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (available.y > 0f) {
                    pulledPx = 0f
                    flipped = false
                }
                return Offset.Zero
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (consumed.y != 0f) {
                    pulledPx = 0f
                    flipped = false
                }
                val atTop = listState.firstVisibleItemIndex == 0 &&
                    listState.firstVisibleItemScrollOffset == 0
                if (atTop && available.y < 0f) {
                    pulledPx += -available.y
                    if (!flipped && pulledPx > with(density) { 56.dp.toPx() }) {
                        flipped = true
                        onSwipeDown()
                    }
                }
                return Offset.Zero
            }
        }
    }

    Column(
        modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Column(
            Modifier.pointerInput(Unit) {
                var total = 0f
                detectVerticalDragGestures(
                    onDragStart = { total = 0f },
                    onDragEnd = {
                        val threshold = 48.dp.toPx()
                        if (total < -threshold) onSwipeUp()
                        else if (total > threshold) onSwipeDown()
                        total = 0f
                    },
                    onDragCancel = { total = 0f },
                ) { change, amount ->
                    total += amount
                    if (kotlin.math.abs(total) > 24.dp.toPx()) change.consume()
                }
            },
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_swap),
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(7.dp))
                Text(
                    text = "Trades",
                    color = Color.White,
                    style = TextStyle(
                        fontFamily = IslandSans,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                    ),
                )
                Spacer(Modifier.weight(1f))
                if (jupiterConnected) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color.White.copy(alpha = 0.10f))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) { onDisconnectJupiter() }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text = "Disconnect",
                            color = Color.White.copy(alpha = 0.85f),
                            style = TextStyle(
                                fontFamily = IslandSans,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.sp,
                            ),
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                }
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.10f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { if (!refreshing) onRefresh() },
                    contentAlignment = Alignment.Center,
                ) {
                    if (refreshing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            color = Color.White,
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Icon(
                            painter = painterResource(R.drawable.ic_refresh),
                            contentDescription = "Refresh trades",
                            tint = Color.White.copy(alpha = 0.85f),
                            modifier = Modifier.size(15.dp),
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(
                            if (walletAddress != null && jupiterConnected) {
                                Color(0xFF30D158)
                            } else {
                                Color.White.copy(alpha = 0.35f)
                            },
                        ),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = when {
                        walletAddress == null -> "Connect a wallet to monitor its swaps"
                        !jupiterConnected -> "Not connected"
                        loadFailed && trades.isEmpty() ->
                            "Couldn't reach the network · tap refresh"
                        trades.isEmpty() && refreshing -> "Scanning your wallet…"
                        trades.isEmpty() -> "No swaps found yet"
                        checkedAtMillis > 0 ->
                            "Monitoring · checked " + timeAgoText(checkedAtMillis / 1000)
                        else -> "Monitoring"
                    },
                    color = Color.White.copy(alpha = 0.55f),
                    style = TextStyle(
                        fontFamily = IslandSans,
                        fontWeight = FontWeight.Normal,
                        fontSize = 11.5.sp,
                    ),
                    modifier = Modifier.weight(1f),
                )
                if (walletAddress != null) {
                    Text(
                        text = walletAddress.take(4) + "…" + walletAddress.takeLast(4),
                        color = Color.White.copy(alpha = 0.45f),
                        style = TextStyle(
                            fontFamily = IslandMono,
                            fontWeight = FontWeight.Normal,
                            fontSize = 11.sp,
                        ),
                    )
                }
            }
        }

        if (walletAddress != null && dataProvidedByCoinGecko) {
            DataAttribution(
                text = "Data provided by CoinGecko",
                modifier = Modifier.padding(top = 4.dp),
            )
        }

        Spacer(Modifier.height(10.dp))

        Box(Modifier.fillMaxWidth().weight(1f)) {
            when {
                walletAddress == null -> {
                    Text(
                        text = "Connect your wallet to see its swaps here.",
                        color = Color.White.copy(alpha = 0.6f),
                        style = TextStyle(
                            fontFamily = IslandSans,
                            fontWeight = FontWeight.Normal,
                            fontSize = 13.5.sp,
                            lineHeight = 19.sp,
                        ),
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(horizontal = 24.dp),
                    )
                }
                !jupiterConnected -> {
                    Column(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(horizontal = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_swap),
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.6f),
                            modifier = Modifier.size(40.dp),
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = "Connect wallet monitoring",
                            color = Color.White,
                            style = TextStyle(
                                fontFamily = IslandSans,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 16.sp,
                            ),
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "See your wallet swaps monitored right on the island.",
                            color = Color.White.copy(alpha = 0.55f),
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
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
                                .clip(RoundedCornerShape(999.dp))
                                .background(Color.White)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                ) { onConnectJupiter() }
                                .padding(horizontal = 20.dp, vertical = 11.dp),
                        ) {
                            Text(
                                text = "Connect",
                                color = Color.Black,
                                style = TextStyle(
                                    fontFamily = IslandSans,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 14.5.sp,
                                ),
                            )
                        }
                    }
                }
                trades.isEmpty() -> {
                    Text(
                        text = when {
                            loadFailed ->
                                "Could not load trades.\nCheck your connection, then tap refresh."
                            refreshing -> "Loading trades…"
                            else ->
                                "No swaps found for this wallet yet.\nSwaps you make will appear here."
                        },
                        color = Color.White.copy(alpha = 0.6f),
                        style = TextStyle(
                            fontFamily = IslandSans,
                            fontWeight = FontWeight.Normal,
                            fontSize = 13.5.sp,
                            lineHeight = 19.sp,
                        ),
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(horizontal = 24.dp),
                    )
                }
                else -> {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .nestedScroll(pullConnection),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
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
                                    .padding(horizontal = 8.dp, vertical = 8.dp),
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
                                        tint = Color.White,
                                        modifier = Modifier.size(17.dp),
                                    )
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = title,
                                        color = Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = TextStyle(
                                            fontFamily = IslandSans,
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 14.5.sp,
                                        ),
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = subtitle,
                                        color = Color.White.copy(alpha = 0.55f),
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
                                        color = Color.White.copy(alpha = 0.45f),
                                        style = TextStyle(
                                            fontFamily = IslandSans,
                                            fontWeight = FontWeight.Normal,
                                            fontSize = 11.sp,
                                        ),
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = trade.signature.take(8) + "…",
                                        color = Color.White.copy(alpha = 0.35f),
                                        style = TextStyle(
                                            fontFamily = IslandMono,
                                            fontWeight = FontWeight.Normal,
                                            fontSize = 11.sp,
                                        ),
                                    )
                                }
                            }
                        }
                        item(key = "trades-note") {
                            Text(
                                text = "Monitoring every ~20s while the island is open · tap a trade for Solscan",
                                color = Color.White.copy(alpha = 0.4f),
                                style = TextStyle(
                                    fontFamily = IslandSans,
                                    fontWeight = FontWeight.Normal,
                                    fontSize = 11.sp,
                                ),
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
