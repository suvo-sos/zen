package com.zen.island

import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zen.R
import com.zen.wallet.SolPrice
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Own-wallet coin holdings (owner request: a separate view for
 * coin holdings instead of reusing the scanned-address Detail
 * face). Data comes from the same wallet API/store as Detail;
 * rows are badge, name, balance, USD value and 24h change.
 */
@Composable
internal fun HoldingsFace(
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
            text = "Holdings",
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
                    text = "Connect a wallet to see its holdings.",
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
                    text = "Could not load holdings.",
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
            else -> {
                Text(
                    text = "Total value",
                    color = Color.White.copy(alpha = 0.55f),
                    style = TextStyle(
                        fontFamily = IslandSans,
                        fontWeight = FontWeight.Normal,
                        fontSize = 12.5.sp,
                    ),
                )
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.12f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "$",
                            color = Color.White,
                            style = TextStyle(
                                fontFamily = IslandSans,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 17.sp,
                            ),
                        )
                    }
                    Spacer(Modifier.width(9.dp))
                    RollingText(
                        text = wallet.totalValue?.let { SolPrice.formatUsd(it) } ?: "—",
                        color = Color.White,
                        maxLines = 1,
                        style = TextStyle(
                            fontFamily = IslandMono,
                            fontWeight = FontWeight.Medium,
                            fontSize = 24.sp,
                            lineHeight = 26.sp,
                            fontFeatureSettings = "tnum",
                        ),
                    )
                }
                Text(
                    text = "${wallet.holdings.size} coins",
                    color = Color.White.copy(alpha = 0.5f),
                    style = TextStyle(
                        fontFamily = IslandSans,
                        fontWeight = FontWeight.Normal,
                        fontSize = 12.sp,
                    ),
                )
                Spacer(Modifier.height(12.dp))
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (wallet.holdings.isEmpty()) {
                        item(key = "holdings-empty") {
                            Text(
                                text = "No coins held yet.",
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
                    items(wallet.holdings, key = { "h-" + it.address + it.symbol }) { holding ->
                        HoldingRow(holding)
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
            DetailIconButton(R.drawable.ic_refresh, "Refresh holdings") {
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

@Composable
private fun HoldingRow(holding: Holding) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoinBadge(
            symbol = holding.symbol,
            name = holding.name,
            size = 36.dp,
            mint = holding.address.ifEmpty { null },
        )
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = holding.name.ifEmpty { holding.symbol }.ifEmpty { "?" },
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = TextStyle(
                    fontFamily = IslandSans,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp,
                ),
            )
            Spacer(Modifier.height(1.dp))
            Text(
                text = listOfNotNull(
                    holding.symbol.takeIf { it.isNotEmpty() },
                    holding.balance?.let { trimNum(it) },
                ).joinToString(" · ").ifEmpty { "—" },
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
        Column(horizontalAlignment = Alignment.End) {
            RollingText(
                text = holding.valueUsd?.let { "$" + formatChartPrice(it) } ?: "—",
                color = Color.White,
                maxLines = 1,
                style = TextStyle(
                    fontFamily = IslandMono,
                    fontWeight = FontWeight.Medium,
                    fontSize = 13.5.sp,
                    fontFeatureSettings = "tnum",
                ),
            )
            val change = holding.change24h
            if (change != null) {
                Spacer(Modifier.height(1.dp))
                RollingText(
                    text = (if (change >= 0) "+" else "") +
                        String.format(Locale.US, "%.2f%%", change),
                    color = if (change >= 0) Color(0xFF30D158) else Color(0xFFFF453A),
                    maxLines = 1,
                    style = TextStyle(
                        fontFamily = IslandMono,
                        fontWeight = FontWeight.Normal,
                        fontSize = 11.sp,
                        fontFeatureSettings = "tnum",
                    ),
                )
            }
        }
    }
}

/** Pulsing placeholder blocks shared by Holdings/History loading. */
@Composable
internal fun WalletListSkeleton() {
    val pulse = rememberInfiniteTransition(label = "wallet-skeleton")
    val alpha by pulse.animateFloat(
        initialValue = 0.06f,
        targetValue = 0.16f,
        animationSpec = infiniteRepeatable(
            animation = tween(900),
            repeatMode = androidx.compose.animation.core.RepeatMode.Reverse,
        ),
        label = "wallet-skeleton-alpha",
    )
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SkeletonBlock(alpha, height = 84.dp, radius = 18.dp)
        repeat(3) {
            SkeletonBlock(alpha, height = 54.dp, radius = 14.dp)
        }
        Text(
            text = "Loading…",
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
