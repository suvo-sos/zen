package com.zen.island

import com.zen.R

import androidx.compose.foundation.Canvas
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private val ChartGreen = Color(0xFF30D158)
private val ChartRed = Color(0xFFFF453A)

/**
 * The real logo image for a cache key (CoinGecko id, or a mint
 * when [mint] is set), loaded from the persistent disk cache;
 * the drawn [NetworkLogo] is only the pre-download fallback.
 * Downloads happen once ever — see MarketData.ensureCoinLogos /
 * ensureMintLogo.
 */
@Composable
internal fun CachedCoinImage(
    key: String?,
    mint: String?,
    fallbackName: String,
    modifier: Modifier = Modifier,
    // Wallet API network segment for mint lookups ("solana"
    // default; Detail passes "eth" for EVM holdings).
    network: String = "solana",
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val ready = key?.let { MarketData.isLogoReady(it) } ?: false
    // CoinGecko logos are fetched once by the startup batch in
    // ZenIsland (badges must not race it into single-coin calls);
    // mint logos fetch lazily here, once per token ever.
    LaunchedEffect(key, network) {
        if (mint != null) {
            MarketData.ensureMintLogo(context, mint, network)
        }
    }
    var bitmap by remember(key, ready) {
        mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null)
    }
    LaunchedEffect(key, ready) {
        if (key != null) {
            bitmap = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    val file = MarketData.logoFile(context, key)
                    if (file.exists() && file.length() > 0) {
                        android.graphics.BitmapFactory.decodeFile(file.path)?.asImageBitmap()
                    } else {
                        null
                    }
                }.getOrNull()
            }
        }
    }
    val bmp = bitmap
    if (bmp != null) {
        androidx.compose.foundation.Image(
            bitmap = bmp,
            contentDescription = null,
            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
            modifier = modifier,
        )
    } else {
        NetworkLogo(fallbackName, modifier)
    }
}

/**
 * Small coin badge: the real logo from the persistent disk cache
 * (CoinGecko by coin id, CoinGecko OnChain by mint for holdings), else the
 * drawn network logo / letter disc.
 */
@Composable
internal fun CoinBadge(
    symbol: String,
    name: String,
    size: androidx.compose.ui.unit.Dp,
    mint: String? = null,
    network: String = "solana",
) {
    val cgId = remember(symbol, MorePrefs.customCoins.value) {
        (ChartCoins + SendCoins)
            .firstOrNull { it.symbol.equals(symbol, ignoreCase = true) }
            ?.cg?.takeIf { it.isNotEmpty() }
            ?: MorePrefs.customCoins.value
                .firstOrNull { it.coin.symbol.equals(symbol, ignoreCase = true) }
                ?.coin?.cg?.takeIf { it.isNotEmpty() }
    }
    // Coins with no CoinGecko id in our lists (EURC, USDG) get their
    // logo from CoinGecko OnChain by mint instead of the drawn fallback.
    val logoMint = remember(symbol, mint) {
        mint ?: if (cgId == null) sendMint(symbol) else null
    }
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        CachedCoinImage(
            key = logoMint ?: cgId,
            mint = logoMint,
            fallbackName = name,
            modifier = Modifier.fillMaxSize(),
            network = network,
        )
    }
}

internal fun formatChartPrice(value: Double): String {
    val pattern = when {
        value >= 1000 -> "#,##0.00"
        value >= 1 -> "#,##0.00"
        value >= 0.01 -> "0.0000"
        else -> "0.000000"
    }
    return DecimalFormat(pattern, DecimalFormatSymbols(Locale.US)).format(value)
}

/**
 * Compact-island price: fewer decimals as the number grows
 * (567.677 → "567.7", 1234.56 → "1,235") so the closed pill
 * never has to ellipsize the amount.
 */
internal fun formatCompactPrice(value: Double): String {
    val pattern = when {
        value >= 1000 -> "#,##0"
        value >= 100 -> "#,##0.0"
        value >= 1 -> "#,##0.00"
        value >= 0.01 -> "0.0000"
        else -> "0.000000"
    }
    return DecimalFormat(pattern, DecimalFormatSymbols(Locale.US)).format(value)
}

internal fun formatChartTime(millis: Long, range: ChartRange): String {
    val pattern = when (range) {
        ChartRange.LIVE, ChartRange.D1 -> "HH:mm"
        ChartRange.W1, ChartRange.M1 -> "MMM d"
        else -> "MMM yyyy"
    }
    return SimpleDateFormat(pattern, Locale.US).format(Date(millis))
}

/**
 * The checked point's timestamp, ported from the HTML's
 * fmtScrubTime: "12 Dec · 2:35 pm" on the shorter ranges, the
 * full date alone ("12 Dec 2026") on 1Y / 5Y / ALL, where each
 * point is a day or week or month. Shown in the pill on top of the crosshair
 * while scrubbing, and under the price in the header.
 */
internal fun formatScrubTime(millis: Long, range: ChartRange): String {
    if (range == ChartRange.Y1 || range == ChartRange.Y5 || range == ChartRange.ALL) {
        return SimpleDateFormat("d MMM yyyy", Locale.US).format(Date(millis))
    }
    val date = SimpleDateFormat("d MMM", Locale.US).format(Date(millis))
    val cal = Calendar.getInstance().apply { timeInMillis = millis }
    val hour24 = cal.get(Calendar.HOUR_OF_DAY)
    val ampm = if (hour24 < 12) "am" else "pm"
    var hour = hour24 % 12
    if (hour == 0) hour = 12
    val minute = cal.get(Calendar.MINUTE)
    return date + " \u00b7 " + hour + ":" +
        (if (minute < 10) "0" else "") + minute + " " + ampm
}

/**
 * The live chart face, ported from the HTML: coin head with price
 * and change, the plot (line or candles) with tap/drag scrubbing,
 * time labels, and the range row with the candlestick toggle.
 * Data is CoinGecko OHLC for the coin; the selected
 * range refreshes on its own cadence while the face is showing.
 */
@Composable
internal fun ChartFace(
    coin: ChartCoin,
    active: Boolean,
    onCoinClick: () -> Unit,
    // Vertical page swipes (HTML island gesture): up flips to news,
    // down flips back to the wallet. The caller guards by page, so a
    // second detector firing for the same drag is a no-op.
    onSwipeUp: () -> Unit = {},
    onSwipeDown: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var range by remember { mutableStateOf(ChartRange.LIVE) }
    var candles by remember { mutableStateOf(false) }
    var points by remember { mutableStateOf<List<MarketData.Candle>>(emptyList()) }
    var ticker by remember { mutableStateOf<MarketData.Ticker?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var scrubIndex by remember { mutableStateOf<Int?>(null) }
    var scrubPillWidth by remember { mutableStateOf(0f) }
    var plotWidth by remember { mutableStateOf(0f) }
    var plotHeight by remember { mutableStateOf(0f) }

    var pointsKey by remember { mutableStateOf("") }
    LaunchedEffect(coin, range, active) {
        scrubIndex = null
        if (!active) return@LaunchedEffect
        // Clear the previous coin/range's plot the moment the coin
        // or range changes: keeping it made a failed fetch (e.g.
        // CoinGecko 429 while switching coins quickly) silently
        // show the OLD coin's chart under the new coin's header.
        val myKey = coin.id + "|" + range.name
        if (pointsKey != myKey) {
            points = emptyList()
            ticker = null
            pointsKey = myKey
        }
        while (true) {
            val fresh = MarketData.klines(coin.pair, range.interval, range.limit)
            val loaded = fresh.size >= 2
            if (loaded) {
                points = fresh
                status = null
            } else if (points.isEmpty()) {
                status = "Could not load the ${coin.name} chart. Trying again…"
            }
            ticker = MarketData.ticker24h(coin.pair)
            // Back off while CoinGecko is rate-limiting instead of
            // hammering every liveMs tick and extending the ban.
            delay(if (loaded) range.liveMs else maxOf(range.liveMs, 15_000))
        }
    }

    val scrubbed = scrubIndex?.let { points.getOrNull(it) }
    val headPrice = scrubbed?.close ?: ticker?.price ?: points.lastOrNull()?.close
    val rangeChange = remember(points) {
        val first = points.firstOrNull()
        val last = points.lastOrNull()
        if (first != null && last != null && first.open > 0) {
            (last.close - first.open) / first.open * 100.0
        } else {
            null
        }
    }
    val changePct = if (scrubbed != null) null else (rangeChange ?: ticker?.changePct)
    val up = (changePct ?: ticker?.changePct ?: 0.0) >= 0

    Column(
        modifier
            .fillMaxSize()
            // Page swipe on the non-plot parts (header, range row):
            // same gesture as the wallet face, flipping on release
            // past ~48dp. Drags starting on the plot belong to the
            // plot's own detector below and only scrub.
            .pointerInput(Unit) {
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
            }
            .padding(horizontal = 18.dp, vertical = 14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Coin selector button on its own raised pill bg
            // (50% corners: fully rounded stadium shape).
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Color(0xFF1E1E20), RoundedCornerShape(50))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { onCoinClick() }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CoinBadge(coin.symbol, coin.name, 28.dp)
                Spacer(Modifier.width(8.dp))
                Column {
                    Text(
                        text = coin.symbol,
                        color = Color.White,
                        maxLines = 1,
                        style = TextStyle(
                            fontFamily = IslandSans,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 15.sp,
                        ),
                    )
                    Text(
                        text = coin.name,
                        color = Color.White.copy(alpha = 0.5f),
                        maxLines = 1,
                        style = TextStyle(
                            fontFamily = IslandSans,
                            fontWeight = FontWeight.Normal,
                            fontSize = 11.5.sp,
                        ),
                    )
                }
                Spacer(Modifier.width(4.dp))
                Icon(
                    painter = painterResource(R.drawable.ic_chevron_down),
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.6f),
                    modifier = Modifier.size(16.dp),
                )
            }
            Spacer(Modifier.weight(1f))
            // Price stays plain on the island black (no bg pill).
            Column(horizontalAlignment = Alignment.End) {
                    RollingText(
                        text = headPrice?.let { "$" + formatChartPrice(it) } ?: "—",
                        color = Color.White,
                        maxLines = 1,
                        style = TextStyle(
                            fontFamily = IslandMono,
                            fontWeight = FontWeight.Medium,
                            fontSize = 17.sp,
                            fontFeatureSettings = "tnum",
                        ),
                    )
                    RollingText(
                        text = when {
                            scrubbed != null -> formatScrubTime(scrubbed.time, range)
                            changePct == null -> "Loading…"
                            else -> (if (changePct >= 0) "+" else "") +
                                String.format(Locale.US, "%.2f%%", changePct)
                        },
                        color = if (scrubbed != null) {
                            Color.White.copy(alpha = 0.55f)
                        } else if (up) {
                            ChartGreen
                        } else {
                            ChartRed
                        },
                        maxLines = 1,
                        style = TextStyle(
                            fontFamily = IslandMono,
                            fontWeight = FontWeight.Medium,
                            // Scrub date/time sits smaller than the
                            // change % it replaces.
                            fontSize = if (scrubbed != null) 8.sp else 12.sp,
                            fontFeatureSettings = "tnum",
                        ),
                    )
            }
        }

        Spacer(Modifier.height(10.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .onGloballyPositioned { coords ->
                    plotWidth = coords.size.width.toFloat()
                    plotHeight = coords.size.height.toFloat()
                }
                .pointerInput(points.size) {
                    detectTapGestures { offset ->
                        scrubIndex = indexAt(offset.x, plotWidth, points.size)
                    }
                }
                .pointerInput(points.size) {
                    // Every drag that starts on the plot scrubs —
                    // horizontal or vertical drift included — and
                    // never flips the page. This is the HTML rule
                    // (the plot owns its touches instead of starting
                    // a page swipe); page swipes live on the header
                    // and range row above/below the plot. (Owner
                    // asked for this after the earlier Android flip
                    // rule kept stealing scrubs.)
                    detectDragGestures(
                        onDragStart = { offset ->
                            scrubIndex = indexAt(offset.x, plotWidth, points.size)
                        },
                        onDragEnd = { scrubIndex = null },
                        onDragCancel = { scrubIndex = null },
                    ) { change, _ ->
                        change.consume()
                        scrubIndex = indexAt(change.position.x, plotWidth, points.size)
                    }
                },
        ) {
            if (points.size >= 2) {
                ChartPlot(
                    points = points,
                    candles = candles,
                    scrubIndex = scrubIndex,
                    up = up,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            // Scrub time pill (HTML .chart-scrub-time): "12 Dec ·
            // 2:35 pm" riding on top of the crosshair, following the
            // finger and clamped inside the plot at both edges.
            val scrubCandle = scrubbed
            val scrubIdx = scrubIndex
            if (scrubCandle != null && scrubIdx != null && points.size >= 2 && plotWidth > 0f) {
                val fraction = if (candles) {
                    (scrubIdx + 0.5f) / points.size
                } else if (points.size == 1) {
                    0.5f
                } else {
                    scrubIdx.toFloat() / (points.size - 1)
                }
                val centerPx = fraction * plotWidth
                val xPx = (centerPx - scrubPillWidth / 2f)
                    .coerceIn(0f, (plotWidth - scrubPillWidth).coerceAtLeast(0f))
                val pillShape = RoundedCornerShape(999.dp)
                Box(
                    Modifier
                        .align(Alignment.TopStart)
                        .offset { IntOffset(xPx.roundToInt(), 0) }
                        .onGloballyPositioned { scrubPillWidth = it.size.width.toFloat() }
                        .shadow(6.dp, pillShape)
                        .clip(pillShape)
                        .background(Color(0xFF2C2C2E).copy(alpha = 0.94f))
                        .border(1.dp, Color.White.copy(alpha = 0.16f), pillShape)
                        .padding(horizontal = 5.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = formatScrubTime(scrubCandle.time, range),
                        color = Color.White,
                        maxLines = 1,
                        style = TextStyle(
                            fontFamily = IslandMono,
                            fontWeight = FontWeight.Medium,
                            fontSize = 7.5.sp,
                            fontFeatureSettings = "tnum",
                            lineHeight = 9.sp,
                        ),
                    )
                }
            }
            if (status != null) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Color(0xFF0A0A0C).copy(alpha = 0.88f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = status ?: "",
                        color = Color.White.copy(alpha = 0.7f),
                        textAlign = TextAlign.Center,
                        style = TextStyle(
                            fontFamily = IslandSans,
                            fontWeight = FontWeight.Normal,
                            fontSize = 13.5.sp,
                            lineHeight = 19.sp,
                        ),
                        modifier = Modifier.padding(horizontal = 24.dp),
                    )
                }
            }
        }

        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            val first = points.firstOrNull()
            val mid = points.getOrNull(points.size / 2)
            val last = points.lastOrNull()
            listOf(first, mid, last).forEach { candle ->
                Text(
                    text = candle?.let { formatChartTime(it.time, range) } ?: "",
                    color = Color.White.copy(alpha = 0.45f),
                    style = TextStyle(
                        fontFamily = IslandMono,
                        fontWeight = FontWeight.Medium,
                        fontSize = 10.sp,
                        fontFeatureSettings = "tnum",
                    ),
                )
            }
        }

        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Range pills scroll sideways on narrow islands instead
            // of overflowing/clipping the candle toggle.
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
            ChartRange.entries.forEach { item ->
                val selected = item == range
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (selected) Color.White else Color.White.copy(alpha = 0.10f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { range = item }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = item.label,
                        color = if (selected) Color.Black else Color.White.copy(alpha = 0.75f),
                        style = TextStyle(
                            fontFamily = IslandSans,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.sp,
                        ),
                    )
                }
            }
            }
            Spacer(Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(999.dp))
                    // Same dark bg in both modes (no white flip).
                    .background(Color.White.copy(alpha = 0.10f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { candles = !candles },
                contentAlignment = Alignment.Center,
            ) {
                // Icon names the other mode: candles glyph (owner's
                // SVG) in line mode, line-chart glyph in candle mode.
                Icon(
                    painter = painterResource(
                        if (candles) R.drawable.ic_chart_line else R.drawable.ic_candles,
                    ),
                    contentDescription = if (candles) "Line chart" else "Candlestick chart",
                    tint = Color.White,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        DataAttribution(
            text = "Price data by CoinGecko",
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
    }
}

private fun indexAt(x: Float, width: Float, count: Int): Int? {
    if (count < 2 || width <= 0f) return null
    val ratio = (x / width).coerceIn(0f, 1f)
    return (ratio * (count - 1)).toInt().coerceIn(0, count - 1)
}

@Composable
private fun ChartPlot(
    points: List<MarketData.Candle>,
    candles: Boolean,
    scrubIndex: Int?,
    up: Boolean,
    modifier: Modifier = Modifier,
) {
    val lineColor = if (up) ChartGreen else ChartRed
    Canvas(modifier) {
        if (points.size < 2) return@Canvas
        var min = Double.POSITIVE_INFINITY
        var max = Double.NEGATIVE_INFINITY
        points.forEach { candle ->
            min = minOf(min, candle.low)
            max = maxOf(max, candle.high)
        }
        val pad = (max - min) * 0.08
        min -= pad
        max += pad
        val span = (max - min).takeIf { it > 0 } ?: 1.0
        fun x(index: Int): Float =
            if (points.size == 1) size.width / 2f else size.width * index / (points.size - 1)
        fun y(value: Double): Float =
            (size.height * (1.0 - (value - min) / span)).toFloat()

        if (candles) {
            val step = size.width / points.size
            val bodyWidth = (step * 0.62f).coerceAtLeast(1f)
            points.forEachIndexed { index, candle ->
                val cx = step * index + step / 2f
                val color = if (candle.close >= candle.open) ChartGreen else ChartRed
                drawLine(
                    color = color,
                    start = Offset(cx, y(candle.high)),
                    end = Offset(cx, y(candle.low)),
                    strokeWidth = 1.2.dp.toPx(),
                )
                val top = y(maxOf(candle.open, candle.close))
                val bottom = y(minOf(candle.open, candle.close))
                drawRect(
                    color = color,
                    topLeft = Offset(cx - bodyWidth / 2f, top),
                    size = Size(bodyWidth, (bottom - top).coerceAtLeast(1f)),
                )
            }
        } else {
            val line = Path()
            points.forEachIndexed { index, candle ->
                val px = x(index)
                val py = y(candle.close)
                if (index == 0) line.moveTo(px, py) else line.lineTo(px, py)
            }
            drawPath(line, color = lineColor, style = Stroke(width = 2.dp.toPx()))
            // Soft fill under the line.
            val fill = Path()
            fill.addPath(line)
            linePathTo(fill, points, ::x, ::y)
            val gradient = androidx.compose.ui.graphics.Brush.verticalGradient(
                colors = listOf(lineColor.copy(alpha = 0.22f), lineColor.copy(alpha = 0f)),
                startY = 0f,
                endY = size.height,
            )
            drawPath(fill, brush = gradient)
        }

        val scrub = scrubIndex
        if (scrub != null && scrub in points.indices) {
            val px = if (candles) {
                val step = size.width / points.size
                step * scrub + step / 2f
            } else {
                x(scrub)
            }
            val py = y(points[scrub].close)
            drawLine(
                color = Color.White.copy(alpha = 0.45f),
                start = Offset(px, 0f),
                end = Offset(px, size.height),
                strokeWidth = 1.dp.toPx(),
            )
            drawCircle(color = Color.White, radius = 4.5.dp.toPx(), center = Offset(px, py))
            drawCircle(
                color = lineColor,
                radius = 3.dp.toPx(),
                center = Offset(px, py),
            )
        }
    }
}

private fun linePathTo(
    path: Path,
    points: List<MarketData.Candle>,
    x: (Int) -> Float,
    y: (Double) -> Float,
) {
    for (index in points.indices.reversed()) {
        path.lineTo(x(index), y(points[index].close))
    }
    path.close()
}
