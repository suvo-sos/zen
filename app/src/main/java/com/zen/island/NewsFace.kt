package com.zen.island

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zen.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * The news face: "News" label with the filter pills (coin,
 * Crypto, Bitcoin, Ethereum, More) in the same top row — no
 * separate coin-picker button (owner's call, saves a row) — a
 * slideshow of the top 5 headlines at the top (auto-advancing in
 * a loop, swipe left/right to move, tap opens the article), and
 * the remaining CoinGecko headlines (via the proxy worker, see
 * NewsData) scrolling below it. Tapping any headline opens it in
 * the browser. (The HTML read Google News/Cointelegraph RSS;
 * CoinGecko-only is the owner's call — see NewsData.)
 */
@Composable
internal fun NewsFace(
    coin: ChartCoin,
    active: Boolean,
    onMoreTopics: () -> Unit,
    // Swipe down past the top flips back to the chart page (the
    // HTML news-list pull). The caller guards by page.
    onSwipeDown: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var filter by remember { mutableStateOf("coin") }
    var requestedTopic by remember { mutableStateOf<String?>(null) }
    var items by remember { mutableStateOf<List<NewsItem>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    // Pagination: reveal 12 at a time, fetch the next CoinGecko
    // page (20 per page, page 1..20) at the end.
    var shownCount by remember { mutableIntStateOf(12) }
    var nextPage by remember { mutableIntStateOf(2) }
    var loadingOlder by remember { mutableStateOf(false) }
    var endReached by remember { mutableStateOf(false) }
    var emptyOlderTries by remember { mutableIntStateOf(0) }
    var reloadKey by remember { mutableIntStateOf(0) }
    var lastReloadKey by remember { mutableIntStateOf(0) }
    val uriHandler = LocalUriHandler.current
    val appContext = LocalContext.current

    // The More topics sheet sets the filter through this holder.
    NewsFilterBus.topicRequest?.let { topic ->
        LaunchedEffect(topic) {
            filter = topic
            requestedTopic = topic
        }
    }

    LaunchedEffect(filter, coin, active, reloadKey) {
        if (!active) return@LaunchedEffect
        loading = true
        failed = false
        shownCount = 12
        nextPage = 2
        endReached = false
        emptyOlderTries = 0
        loadingOlder = false
        // Only a tap on the refresh button forces a network fetch;
        // page opens/filter switches serve the 5-minute cache.
        val forceReload = reloadKey != lastReloadKey
        lastReloadKey = reloadKey
        val fresh = NewsData.load(filter, coin, appContext, forceReload)
        items = fresh
        loading = false
        failed = fresh.isEmpty()
    }

    val moreLabel = newsTopic(filter)?.label ?: "More"
    val rowFilters = listOf(
        "coin" to coin.symbol,
        "crypto" to "Crypto",
        "bitcoin" to "Bitcoin",
        "ethereum" to "Ethereum",
    )

    val listState = rememberLazyListState()
    val density = LocalDensity.current

    // Top-5 slideshow: a looping pager (pageCount = Int.MAX_VALUE,
    // story = page % stories.size) that auto-advances while the
    // news page is showing and wraps seamlessly in both swipe
    // directions. Keyed by filter+coin so a new filter restarts
    // at the first story. The list below starts after these five.
    val stories = items.take(5)
    val pagerState = key(filter, coin) {
        rememberPagerState(initialPage = 10_000) { Int.MAX_VALUE }
    }
    // Auto-advance loop (owner: "news slideshow is stucking").
    // The old one-shot timer died permanently if it fired while
    // the slideshow was scrolled off the top or mid-swipe: it
    // skipped the advance and nothing ever restarted it until a
    // manual swipe. This loop instead re-checks every 4.5s:
    // a manual swipe during the wait restarts the countdown (so
    // it never fights the finger), and a skipped tick (scrolled
    // away / still settling) simply retries on the next tick.
    // Keyed on pagerState too: a filter change recreates the
    // pager state, and the loop must follow the new one.
    LaunchedEffect(active, stories.size, pagerState) {
        if (!active || stories.size < 2) return@LaunchedEffect
        while (true) {
            val pageAtWait = pagerState.currentPage
            delay(4_500)
            if (pagerState.currentPage != pageAtWait) continue
            // The slideshow scrolls away with the list; don't
            // advance it unseen while it's scrolled off the top.
            if (pagerState.isScrollInProgress ||
                listState.firstVisibleItemIndex != 0
            ) {
                continue
            }
            pagerState.animateScrollToPage(pagerState.currentPage + 1)
        }
    }

    // A new filter (or retry) starts back at the top of the list.
    LaunchedEffect(filter, coin, reloadKey) {
        listState.scrollToItem(0)
    }

    // Reveal the next batch near the end of the list; when every
    // loaded headline is showing, fetch older ones (max 3 empty
    // tries, like the HTML) and stop at "No more headlines".
    LaunchedEffect(listState, filter, coin, active) {
        if (!active) return@LaunchedEffect
        snapshotFlow {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            last to info.totalItemsCount
        }.collect { (last, total) ->
            if (last < 0 || last < total - 4 || loadingOlder || endReached) return@collect
            // The top 5 live in the slideshow; the list shows the rest.
            val remaining = items.size - minOf(5, items.size)
            if (shownCount < remaining) {
                shownCount = minOf(shownCount + 12, remaining)
            } else if (items.isNotEmpty()) {
                loadingOlder = true
                val page = nextPage
                nextPage++
                val older = NewsData.loadOlder(filter, coin, items.last().atMillis, page, appContext)
                val existing = items.map { it.title.lowercase() }.toSet()
                val fresh = older.filter { it.title.lowercase() !in existing }
                if (fresh.isEmpty()) {
                    emptyOlderTries++
                    if (emptyOlderTries >= 3 || nextPage > NewsData.MAX_PAGE) endReached = true
                } else {
                    items = items + fresh
                    emptyOlderTries = 0
                    shownCount = minOf(shownCount + 12, items.size - minOf(5, items.size))
                }
                loadingOlder = false
            }
        }
    }
    // Pull-down at the top of the list flips back to the chart: the
    // leftover downward delta the list cannot scroll becomes
    // available here (negative y), and past ~56dp it flips once,
    // like the HTML news-list pull. Any real scroll or upward drag
    // resets the accumulation. The captured onSwipeDown reads the
    // caller's current page state, so a stale lambda is harmless.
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
            // Page swipe on the non-list parts (header, filter row),
            // flipping back to the chart on a downward drag. Drags
            // on the list itself are handled by pullConnection above.
            .pointerInput(Unit) {
                var total = 0f
                detectVerticalDragGestures(
                    onDragStart = { total = 0f },
                    onDragEnd = {
                        if (total > 48.dp.toPx()) onSwipeDown()
                        total = 0f
                    },
                    onDragCancel = { total = 0f },
                ) { change, amount ->
                    total += amount
                    if (total > 24.dp.toPx()) change.consume()
                }
            }
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painter = painterResource(R.drawable.ic_news),
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "News",
                    color = Color.White,
                    style = TextStyle(
                        fontFamily = IslandSans,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                    ),
                )
            }
            // Filter pills live in the header row (the old coin-
            // picker button was a duplicate: the coin pill follows
            // the selected coin, changeable from Chart/Wallet).
            // Scrolls sideways on narrow islands so no pill clips.
            Spacer(Modifier.width(10.dp))
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
            ) {
                rowFilters.forEach { (id, label) ->
                    NewsFilterPill(
                        label = label,
                        selected = filter == id,
                        onClick = { filter = id },
                    )
                }
                NewsFilterPill(
                    label = moreLabel,
                    selected = newsTopic(filter) != null &&
                        filter != "bitcoin" && filter != "ethereum",
                    onClick = onMoreTopics,
                )
            }
            Spacer(Modifier.width(8.dp))
            // Manual refresh (spinner replaces the icon while loading).
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.10f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { if (!loading) reloadKey++ },
                contentAlignment = Alignment.Center,
            ) {
                if (loading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        color = Color.White,
                        strokeWidth = 2.dp,
                    )
                } else {
                    Icon(
                        painter = painterResource(R.drawable.ic_refresh),
                        contentDescription = "Refresh headlines",
                        tint = Color.White.copy(alpha = 0.85f),
                        modifier = Modifier.size(15.dp),
                    )
                }
            }
        }

        Spacer(Modifier.height(9.dp))

        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .nestedScroll(pullConnection),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            when {
                loading && items.isEmpty() -> {
                    // Skeleton loading: pulsing slideshow + row
                    // placeholders in the final layout's shapes.
                    item {
                        val pulseTransition =
                            rememberInfiniteTransition(label = "news-skeleton")
                        val pulse by pulseTransition.animateFloat(
                            initialValue = 0.5f,
                            targetValue = 1f,
                            animationSpec = infiniteRepeatable(tween(650), RepeatMode.Reverse),
                            label = "news-skeleton-pulse",
                        )
                        val skeletonColor = Color.White.copy(alpha = 0.04f + pulse * 0.07f)
                        Column(Modifier.padding(vertical = 2.dp)) {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .height(150.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(skeletonColor),
                            )
                            Spacer(Modifier.height(12.dp))
                            repeat(4) { rowIndex ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        Modifier
                                            .size(42.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(skeletonColor),
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f)) {
                                        Box(
                                            Modifier
                                                .fillMaxWidth(0.85f)
                                                .height(10.dp)
                                                .clip(RoundedCornerShape(5.dp))
                                                .background(skeletonColor),
                                        )
                                        Spacer(Modifier.height(6.dp))
                                        Box(
                                            Modifier
                                                .fillMaxWidth(0.5f)
                                                .height(8.dp)
                                                .clip(RoundedCornerShape(4.dp))
                                                .background(skeletonColor),
                                        )
                                    }
                                }
                                if (rowIndex < 3) Spacer(Modifier.height(12.dp))
                            }
                        }
                    }
                }
                failed && items.isEmpty() -> {
                    item {
                        Column(Modifier.padding(vertical = 18.dp)) {
                            Text(
                                text = "Could not load headlines.",
                                color = Color.White.copy(alpha = 0.7f),
                                style = TextStyle(
                                    fontFamily = IslandSans,
                                    fontWeight = FontWeight.Normal,
                                    fontSize = 13.5.sp,
                                ),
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
                }
                else -> {
                    item(key = "news-slideshow") {
                    // Top-5 slideshow: loops forever, swipe/swipe-back moves
                    // between stories, tap opens the article.
                    if (stories.isNotEmpty()) {
                        HorizontalPager(
                            state = pagerState,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(152.dp),
                        ) { page ->
                            val story = stories[
                                ((page % stories.size) + stories.size) % stories.size
                            ]
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                    ) {
                                        runCatching { uriHandler.openUri(story.link) }
                                    }
                                    .padding(horizontal = 2.dp),
                            ) {
                                NewsThumbnail(story, Modifier.fillMaxWidth().height(94.dp))
                                Spacer(Modifier.height(5.dp))
                                Text(
                                    text = story.title,
                                    color = Color.White,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    style = TextStyle(
                                        fontFamily = IslandSans,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 14.sp,
                                        lineHeight = 18.sp,
                                    ),
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = story.source + " \u00b7 " + timeAgoText(story.atMillis / 1000),
                                    color = Color.White.copy(alpha = 0.45f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = TextStyle(
                                        fontFamily = IslandSans,
                                        fontWeight = FontWeight.Normal,
                                        fontSize = 10.5.sp,
                                    ),
                                )
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        if (stories.size > 1) {
                            val selectedStory =
                                ((pagerState.currentPage % stories.size) + stories.size) % stories.size
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.Center,
                            ) {
                                stories.forEachIndexed { index, _ ->
                                    val selected = index == selectedStory
                                    Box(
                                        Modifier
                                            .width(if (selected) 14.dp else 5.dp)
                                            .height(5.dp)
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(
                                                Color.White.copy(alpha = if (selected) 0.9f else 0.35f),
                                            ),
                                    )
                                    if (index < stories.lastIndex) Spacer(Modifier.width(5.dp))
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                        }
                    }
                    }

                    itemsIndexed(
                        items.drop(stories.size).take(shownCount),
                        key = { _, item -> item.link + item.title },
                    ) { _, item ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                ) {
                                    runCatching { uriHandler.openUri(item.link) }
                                }
                                .padding(horizontal = 6.dp, vertical = 5.dp),
                        ) {
                            // Standard row (top 5 stories are in the
                            // slideshow above, not duplicated here).
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    NewsThumbnail(item, Modifier.size(44.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            text = item.title,
                                            color = Color.White,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            style = TextStyle(
                                                fontFamily = IslandSans,
                                                fontWeight = FontWeight.Medium,
                                                fontSize = 12.5.sp,
                                                lineHeight = 16.sp,
                                            ),
                                        )
                                        Spacer(Modifier.height(2.dp))
                                        Text(
                                            text = item.source + " \u00b7 " + timeAgoText(item.atMillis / 1000),
                                            color = Color.White.copy(alpha = 0.45f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            style = TextStyle(
                                                fontFamily = IslandSans,
                                                fontWeight = FontWeight.Normal,
                                                fontSize = 10.5.sp,
                                            ),
                                        )
                                        if (item.summary.isNotEmpty()) {
                                            Spacer(Modifier.height(2.dp))
                                            Text(
                                                text = item.summary,
                                                color = Color.White.copy(alpha = 0.55f),
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                                style = TextStyle(
                                                    fontFamily = IslandSans,
                                                    fontWeight = FontWeight.Normal,
                                                    fontSize = 11.5.sp,
                                                    lineHeight = 15.sp,
                                                ),
                                            )
                                        }
                                    }
                                }
                        }
                    }
                    item(key = "news-footer") {
                        val footerText = when {
                            loadingOlder -> "Loading more…"
                            endReached && items.isNotEmpty() -> "No more headlines"
                            else -> ""
                        }
                        if (footerText.isNotEmpty()) {
                            Text(
                                text = footerText,
                                color = Color.White.copy(alpha = 0.45f),
                                style = TextStyle(
                                    fontFamily = IslandSans,
                                    fontWeight = FontWeight.Normal,
                                    fontSize = 12.sp,
                                ),
                                modifier = Modifier.padding(vertical = 10.dp),
                            )
                        }
                    }
                }
            }
        }

        if (items.isNotEmpty()) {
            // Attribution at the island's bottom center (owner
            // request): new text, moved from under the header.
            DataAttribution(
                text = "Provided by CoinGecko",
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .padding(top = 6.dp),
            )
        }
    }
}

/**
 * Thumbnail cache: memory first, then disk (filesDir/news_thumbs,
 * named by the SHA-256 of the URL), and only then the network.
 * Without this the LazyColumn disposed every off-screen row's
 * [remember]ed bitmap, so scrolling away and back re-downloaded
 * every image and rows flickered between image and initial.
 * Same on-disk pattern as the coin logos in MarketData.
 */
private object NewsImageCache {

    private val memory = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun peek(url: String): ImageBitmap? = memory.get(url)?.asImageBitmap()

    suspend fun load(context: Context, url: String): ImageBitmap? =
        withContext(Dispatchers.IO) {
            memory.get(url)?.let { return@withContext it.asImageBitmap() }
            runCatching {
                val dir = File(context.filesDir, "news_thumbs").apply { mkdirs() }
                val file = File(dir, sha256(url) + ".img")
                val bytes = if (file.exists() && file.length() > 0) {
                    file.readBytes()
                } else {
                    val conn = URL(url).openConnection() as HttpURLConnection
                    conn.connectTimeout = 8_000
                    conn.readTimeout = 8_000
                    val code = conn.responseCode
                    if (code !in 200..299) {
                        conn.disconnect()
                        return@runCatching null
                    }
                    val downloaded = conn.inputStream.use { it.readBytes() }
                    conn.disconnect()
                    if (downloaded.isEmpty() || downloaded.size > 8 * 1024 * 1024) {
                        return@runCatching null
                    }
                    // Write via a temp file so a cancelled/failed
                    // download never leaves a corrupt cached image.
                    val tmp = File(dir, sha256(url) + "." + System.nanoTime() + ".tmp")
                    tmp.writeBytes(downloaded)
                    if (!tmp.renameTo(file)) {
                        file.writeBytes(downloaded)
                        tmp.delete()
                    }
                    downloaded
                }
                decodeSampled(bytes)?.also { memory.put(url, it) }?.asImageBitmap()
            }.getOrNull()
        }

    private fun sha256(url: String): String =
        MessageDigest.getInstance("SHA-256").digest(url.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    /** Decode downsampled to ~600px: rows only show 44dp / 110dp. */
    private fun decodeSampled(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 600) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }
}

/**
 * Headline thumbnail: the feed image when it loads, otherwise the
 * source initial on a disc (the HTML's fallback, minus its removal
 * on error — a failed load just keeps the initial). The bitmap
 * comes from [NewsImageCache], so a row scrolled off-screen and
 * back shows its image instantly instead of re-downloading.
 */
@Composable
private fun NewsThumbnail(item: NewsItem, modifier: Modifier) {
    val context = LocalContext.current
    var bitmap by remember(item.thumbnail) {
        mutableStateOf<ImageBitmap?>(NewsImageCache.peek(item.thumbnail))
    }
    LaunchedEffect(item.thumbnail) {
        if (bitmap == null && item.thumbnail.isNotEmpty()) {
            bitmap = NewsImageCache.load(context.applicationContext, item.thumbnail)
        }
    }
    Box(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Color.White.copy(alpha = 0.12f)),
        contentAlignment = Alignment.Center,
    ) {
        val bmp = bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text(
                text = item.source.take(1).uppercase(),
                color = Color.White.copy(alpha = 0.6f),
                style = TextStyle(
                    fontFamily = IslandSans,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp,
                ),
            )
        }
    }
}

@Composable
private fun NewsFilterPill(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (selected) Color.White else Color.White.copy(alpha = 0.12f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { onClick() }
            .padding(horizontal = 8.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (selected) Color.Black else Color.White.copy(alpha = 0.8f),
            maxLines = 1,
            style = TextStyle(
                fontFamily = IslandSans,
                fontWeight = FontWeight.SemiBold,
                fontSize = 11.5.sp,
            ),
        )
    }
}

/**
 * One-slot request channel from the news-topics sheet to the news
 * face: the sheet sets the wanted topic, the face consumes it.
 */
internal object NewsFilterBus {
    var topicRequest: String? by mutableStateOf(null)
}
