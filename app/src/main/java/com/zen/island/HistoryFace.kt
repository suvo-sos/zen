package com.zen.island

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zen.R
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Own-wallet transaction history (owner request: a separate view
 * for transaction history instead of reusing the scanned-address
 * Detail face). Transfers and Jupiter trades merged newest-first
 * from the same wallet API/store as Detail; tap a transfer to
 * open its transaction on Solscan.
 */
@Composable
internal fun HistoryFace(
    address: String?,
    active: Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val state by WalletDetailStore.state.collectAsStateWithLifecycle()
    LaunchedEffect(address, active) {
        if (active && address != null) WalletDetailStore.load(address)
    }
    val wallet = (state as? WalletDetailState.Loaded)?.wallet?.takeIf {
        address != null && it.address == address
    }
    val error = state as? WalletDetailState.Error
    val isError = error != null && (address == null || error.address == address)

    val entries = remember(wallet) {
        if (wallet == null) {
            emptyList()
        } else {
            (wallet.transfers.map { HistoryEntry.Transfer(it) } +
                wallet.trades.map { HistoryEntry.Trade(it) })
                .sortedByDescending { it.timeSec ?: 0L }
        }
    }

    Column(
        modifier
            .fillMaxSize()
            .padding(horizontal = 18.dp)
            .padding(top = 14.dp, bottom = 12.dp),
    ) {
        // Back/refresh live in the footer row at the bottom
        // (owner request: thumb-friendly on the phone — reload
        // bottom-left, back bottom-right).
        Spacer(Modifier.height(2.dp))
        Text(
            text = "History",
            color = Color.White,
            style = TextStyle(
                fontFamily = IslandSans,
                fontWeight = FontWeight.SemiBold,
                fontSize = 17.sp,
            ),
        )
        if (address != null) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = if (address.length <= 20) {
                    address
                } else {
                    address.take(8) + "…" + address.takeLast(8)
                },
                color = Color.White.copy(alpha = 0.5f),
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
        Spacer(Modifier.height(12.dp))

        when {
            address == null -> {
                Text(
                    text = "Connect a wallet to see its transaction history.",
                    color = Color.White.copy(alpha = 0.6f),
                    style = TextStyle(
                        fontFamily = IslandSans,
                        fontWeight = FontWeight.Normal,
                        fontSize = 13.5.sp,
                        lineHeight = 19.sp,
                    ),
                )
                Spacer(Modifier.weight(1f))
            }
            isError && wallet == null -> {
                Text(
                    text = "Could not load history.",
                    color = Color(0xFFFFD60A),
                    style = TextStyle(
                        fontFamily = IslandSans,
                        fontWeight = FontWeight.Normal,
                        fontSize = 13.5.sp,
                    ),
                )
                Spacer(Modifier.height(10.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color.White)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) {
                            scope.launch { WalletDetailStore.load(address, force = true) }
                        }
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
                Spacer(Modifier.weight(1f))
            }
            wallet == null -> {
                WalletListSkeleton()
                Spacer(Modifier.weight(1f))
            }
            else -> LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (entries.isEmpty()) {
                    item(key = "history-empty") {
                        Text(
                            text = "No transactions yet.",
                            color = Color.White.copy(alpha = 0.5f),
                            style = TextStyle(
                                fontFamily = IslandSans,
                                fontWeight = FontWeight.Normal,
                                fontSize = 13.sp,
                            ),
                            modifier = Modifier.padding(vertical = 8.dp),
                        )
                    }
                }
                items(entries, key = { it.key }) { entry ->
                    when (entry) {
                        is HistoryEntry.Transfer -> TransferRow(entry.item)
                        is HistoryEntry.Trade -> TradeRow(entry.item)
                    }
                }
            }
        }

        // Footer actions (owner request: thumb-friendly on the
        // phone): reload bottom-left, back bottom-right as a
        // filled disc.
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DetailIconButton(R.drawable.ic_refresh, "Refresh history") {
                scope.launch { address?.let { WalletDetailStore.load(it, force = true) } }
            }
            Box(
                Modifier.weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "Data provided by CoinGecko",
                    color = Color.White.copy(alpha = 0.35f),
                    style = TextStyle(
                        fontFamily = IslandSans,
                        fontWeight = FontWeight.Normal,
                        fontSize = 10.sp,
                    ),
                )
            }
            Box(
                Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(Color.White)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { onBack() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_arrow_left),
                    contentDescription = "Back to wallet",
                    tint = Color.Black,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}

private sealed interface HistoryEntry {
    val timeSec: Long?
    val key: String

    data class Transfer(val item: TransferItem) : HistoryEntry {
        override val timeSec: Long? get() = item.timeSec
        override val key: String
            get() = "t-" + item.signature.ifEmpty {
                item.from + item.to + (item.timeSec ?: 0) + item.symbol
            }
    }

    data class Trade(val item: TradeItem) : HistoryEntry {
        override val timeSec: Long? get() = item.timeSec
        override val key: String
            get() = "s-" + (item.timeSec ?: 0) + item.symbolIn + item.symbolOut +
                (item.volumeUsd ?: 0.0)
    }
}

@Composable
private fun TransferRow(item: TransferItem) {
    val uriHandler = LocalUriHandler.current
    val incoming = item.direction.equals("in", ignoreCase = true)
    val symbol = item.symbol.ifEmpty { "Token" }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (item.signature.isNotEmpty()) {
                    Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) {
                        runCatching {
                            uriHandler.openUri("https://solscan.io/tx/" + item.signature)
                        }
                    }
                } else {
                    Modifier
                },
            )
            .padding(vertical = 7.dp),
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
                painter = painterResource(
                    if (incoming) R.drawable.ic_arrow_down else R.drawable.ic_arrow_up,
                ),
                contentDescription = null,
                tint = if (incoming) Color(0xFF30D158) else Color(0xFFFF453A),
                modifier = Modifier.size(17.dp),
            )
        }
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = (if (incoming) "Received " else "Sent ") + symbol,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = TextStyle(
                    fontFamily = IslandSans,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.5.sp,
                ),
            )
            Spacer(Modifier.height(1.dp))
            Text(
                text = listOfNotNull(
                    item.amount?.let { transferAmountText(it) + " " + symbol },
                    item.valueUsd?.let { "$" + formatChartPrice(it) },
                ).joinToString(" · ").ifEmpty { "—" },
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
        Text(
            text = timeAgoText(item.timeSec),
            color = Color.White.copy(alpha = 0.45f),
            style = TextStyle(
                fontFamily = IslandSans,
                fontWeight = FontWeight.Normal,
                fontSize = 11.5.sp,
            ),
        )
    }
}

@Composable
private fun TradeRow(item: TradeItem) {
    val title = listOf(item.symbolIn, item.symbolOut)
        .filter { it.isNotEmpty() }
        .joinToString(" → ")
        .ifEmpty { item.kind.replaceFirstChar { it.uppercase() }.ifEmpty { "Swap" } }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 7.dp),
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
        Spacer(Modifier.width(11.dp))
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
            Spacer(Modifier.height(1.dp))
            Text(
                text = listOfNotNull(
                    item.kind.takeIf { it.isNotEmpty() }
                        ?.replaceFirstChar { c -> c.uppercase() },
                    item.dex.takeIf { it.isNotEmpty() },
                    item.volumeUsd?.let { "$" + formatChartPrice(it) },
                ).joinToString(" · ").ifEmpty { "—" },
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
        Text(
            text = timeAgoText(item.timeSec),
            color = Color.White.copy(alpha = 0.45f),
            style = TextStyle(
                fontFamily = IslandSans,
                fontWeight = FontWeight.Normal,
                fontSize = 11.5.sp,
            ),
        )
    }
}

/** Six-decimal trimmed amount (transfer fees can be tiny). */
private fun transferAmountText(value: Double): String =
    String.format(Locale.US, "%.6f", value).trimEnd('0').trimEnd('.')
