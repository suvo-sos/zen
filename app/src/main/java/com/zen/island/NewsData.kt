package com.zen.island

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * Headlines from the CoinGecko News API, through the owner's
 * zen-prices proxy worker (this repo's proxy/ —
 * /news is on its allowlist; the key never touches the app).
 * CoinGecko's /news endpoint is Analyst-plan-and-above only and
 * lives on the Pro API host; the worker calls it server-side
 * with the secret key and passes the JSON array through:
 *   GET https://zen-prices.suvo-uio.workers.dev/news
 *       ?page=1&per_page=20&type=news&language=en&coin_id=solana
 * Array items: { title, url, image, author, posted_at, type,
 * source_name, related_coin_ids }.
 *
 * Divergence from the HTML spec (owner's call): the HTML reads
 * Google News RSS + Cointelegraph via rss2json with 33 topic
 * feeds. CoinGecko news is crypto-only and filters only by
 * coin_id, so the non-crypto topics (Tech, Jobs, Oil, World...)
 * are dropped and the remaining topics are coins. CoinGecko
 * carries no summary text, so [NewsItem.summary] is always empty.
 */
internal data class NewsItem(
    val title: String,
    val source: String,
    val link: String,
    val atMillis: Long,
    val summary: String,
    val thumbnail: String = "",
)

/** A news filter that CoinGecko can answer: one coin_id. */
internal data class NewsTopic(
    val id: String,
    val label: String,
    val coinId: String,
)

// CoinGecko coin ids (the same ids as ChartCoin.cg / /coins/list).
internal val NewsTopics: List<NewsTopic> = listOf(
    NewsTopic("bitcoin", "Bitcoin", "bitcoin"),
    NewsTopic("ethereum", "Ethereum", "ethereum"),
    NewsTopic("solana", "Solana", "solana"),
    NewsTopic("ripple", "XRP", "ripple"),
    NewsTopic("binancecoin", "BNB", "binancecoin"),
    NewsTopic("dogecoin", "Dogecoin", "dogecoin"),
    NewsTopic("cardano", "Cardano", "cardano"),
    NewsTopic("tron", "TRON", "tron"),
    NewsTopic("avalanche-2", "Avalanche", "avalanche-2"),
    NewsTopic("the-open-network", "Toncoin", "the-open-network"),
    NewsTopic("sui", "Sui", "sui"),
    NewsTopic("near", "NEAR", "near"),
    NewsTopic("aptos", "Aptos", "aptos"),
    NewsTopic("litecoin", "Litecoin", "litecoin"),
    NewsTopic("polkadot", "Polkadot", "polkadot"),
    NewsTopic("arbitrum", "Arbitrum", "arbitrum"),
    NewsTopic("optimism", "Optimism", "optimism"),
    NewsTopic("polygon-ecosystem-token", "POL", "polygon-ecosystem-token"),
)

internal val NewsTopicGroups: List<Pair<String, List<String>>> = listOf(
    "Major coins" to listOf("bitcoin", "ethereum", "solana", "ripple", "binancecoin", "dogecoin"),
    "More coins" to listOf(
        "cardano", "tron", "avalanche-2", "the-open-network", "sui", "near",
        "aptos", "litecoin", "polkadot", "arbitrum", "optimism", "polygon-ecosystem-token",
    ),
)

internal fun newsTopic(id: String): NewsTopic? = NewsTopics.firstOrNull { it.id == id }

internal object NewsData {

    private const val PROXY_NEWS =
        "https://zen-prices.suvo-uio.workers.dev/news"

    // CoinGecko paginates /news at page 1..20, per_page 1..20.
    private const val PAGE_SIZE = 20
    const val MAX_PAGE = 20

    /**
     * Cache: every (filter, coin, page) response is kept in memory
     * and on disk (filesDir/news_cache) for [FRESH_MS]. Opening
     * News, coming back to it, or switching filters within that
     * window costs **zero** CoinGecko credits — the worker's own
     * 60s cache is only the second layer. The refresh button is
     * the only forced refetch ([force]). If a fetch fails, the
     * stale cached copy (even expired) is served instead of an
     * empty/error list.
     */
    private const val FRESH_MS = 5 * 60 * 1000L

    private data class CacheEntry(val items: List<NewsItem>, val fetchedAt: Long)

    private val memoryCache = HashMap<String, CacheEntry>()
    private val cacheLock = Any()

    private fun cacheKey(filter: String, coin: ChartCoin, page: Int): String =
        "$filter|${coin.cg}|$page"

    private fun cacheFile(context: Context, key: String): File {
        val dir = File(context.applicationContext.filesDir, "news_cache").apply { mkdirs() }
        return File(dir, key.replace(Regex("[^A-Za-z0-9._-]"), "_") + ".json")
    }

    private fun readDiskCache(context: Context, key: String): CacheEntry? = runCatching {
        val file = cacheFile(context, key)
        if (!file.exists() || file.length() == 0L) return null
        val root = JSONObject(file.readText())
        val arr = root.optJSONArray("items") ?: return null
        val items = ArrayList<NewsItem>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            items.add(
                NewsItem(
                    title = o.optString("title"),
                    source = o.optString("source"),
                    link = o.optString("link"),
                    atMillis = o.optLong("atMillis"),
                    summary = o.optString("summary"),
                    thumbnail = o.optString("thumbnail"),
                ),
            )
        }
        if (items.isEmpty()) null else CacheEntry(items, root.optLong("fetchedAt"))
    }.getOrNull()

    private fun writeDiskCache(context: Context, key: String, entry: CacheEntry) {
        runCatching {
            val arr = JSONArray()
            entry.items.forEach { item ->
                arr.put(
                    JSONObject()
                        .put("title", item.title)
                        .put("source", item.source)
                        .put("link", item.link)
                        .put("atMillis", item.atMillis)
                        .put("summary", item.summary)
                        .put("thumbnail", item.thumbnail),
                )
            }
            val text = JSONObject()
                .put("fetchedAt", entry.fetchedAt)
                .put("items", arr)
                .toString()
            val file = cacheFile(context, key)
            val tmp = File(file.parentFile, file.name + "." + System.nanoTime() + ".tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(file)) {
                file.writeText(text)
                tmp.delete()
            }
        }
    }

    suspend fun load(
        filter: String,
        coin: ChartCoin,
        context: Context,
        force: Boolean = false,
    ): List<NewsItem> = fetchPage(filter, coin, page = 1, context, force)

    /**
     * The next CoinGecko page, filtered to strictly older items
     * than [beforeMillis] (the face's infinite-scroll contract).
     */
    suspend fun loadOlder(
        filter: String,
        coin: ChartCoin,
        beforeMillis: Long,
        page: Int,
        context: Context,
    ): List<NewsItem> {
        if (page !in 2..MAX_PAGE) return emptyList()
        return fetchPage(filter, coin, page, context, force = false)
            .filter { it.atMillis < beforeMillis }
    }

    // Newest first, de-duped on the normalized title.
    private fun dedupe(raw: List<NewsItem>): List<NewsItem> {
        val seen = HashSet<String>()
        return raw.sortedByDescending { it.atMillis }
            .filter { seen.add(it.title.lowercase().replace(Regex("[^a-z0-9]"), "")) }
    }

    /** "coin" = the selected coin, "crypto" = all news, else a topic id. */
    private fun coinIdFor(filter: String, coin: ChartCoin): String? = when (filter) {
        "coin" -> coin.cg
        "crypto" -> null
        else -> newsTopic(filter)?.coinId ?: coin.cg
    }

    private suspend fun fetchPage(
        filter: String,
        coin: ChartCoin,
        page: Int,
        context: Context,
        force: Boolean,
    ): List<NewsItem> = withContext(Dispatchers.IO) {
        val key = cacheKey(filter, coin, page)
        val now = System.currentTimeMillis()
        if (!force) {
            synchronized(cacheLock) { memoryCache[key] }?.let { entry ->
                if (now - entry.fetchedAt < FRESH_MS) return@withContext entry.items
            }
            readDiskCache(context, key)?.let { entry ->
                if (now - entry.fetchedAt < FRESH_MS) {
                    synchronized(cacheLock) { memoryCache[key] = entry }
                    return@withContext entry.items
                }
            }
        }
        val fresh = fetchPageNetwork(filter, coin, page)
        if (fresh.isNotEmpty()) {
            val entry = CacheEntry(fresh, System.currentTimeMillis())
            synchronized(cacheLock) { memoryCache[key] = entry }
            writeDiskCache(context, key, entry)
            return@withContext fresh
        }
        // Network failed/empty: serve the stale copy if we have one.
        synchronized(cacheLock) { memoryCache[key] }?.let { return@withContext it.items }
        readDiskCache(context, key)?.let { entry ->
            synchronized(cacheLock) { memoryCache[key] = entry }
            return@withContext entry.items
        }
        emptyList()
    }

    private suspend fun fetchPageNetwork(
        filter: String,
        coin: ChartCoin,
        page: Int,
    ): List<NewsItem> = withContext(Dispatchers.IO) {
        val params = buildList {
            add("page=$page")
            add("per_page=$PAGE_SIZE")
            add("type=news")
            add("language=en")
            coinIdFor(filter, coin)?.let {
                add("coin_id=" + URLEncoder.encode(it, "UTF-8"))
            }
        }
        val json: JSONArray = try {
            val text = httpGet("$PROXY_NEWS?" + params.joinToString("&")).trim()
            itemsArray(text) ?: return@withContext emptyList()
        } catch (e: Exception) {
            // Proxy down, key missing/invalid, rate limited: the
            // cache wrapper falls back to the stale copy, or the
            // face shows its "Could not load headlines" retry row.
            return@withContext emptyList()
        }
        val out = ArrayList<NewsItem>()
        for (index in 0 until json.length()) {
            normalize(json.optJSONObject(index) ?: continue)?.let(out::add)
        }
        dedupe(out)
    }

    /**
     * CoinGecko returns a bare JSON array; accept a wrapped
     * { data/items/news: [...] } too, so a proxy shape change
     * does not silently empty the face.
     */
    private fun itemsArray(text: String): JSONArray? {
        if (text.startsWith("[")) return runCatching { JSONArray(text) }.getOrNull()
        val obj = runCatching { JSONObject(text) }.getOrNull() ?: return null
        return obj.optJSONArray("data")
            ?: obj.optJSONArray("items")
            ?: obj.optJSONArray("news")
            ?: obj.optJSONArray("results")
    }

    private fun normalize(item: JSONObject): NewsItem? {
        // Guides (CoinGecko Learn articles) are type=guide; the
        // face is news only (we also ask type=news upstream).
        if (item.optString("type") == "guide") return null
        val title = decode(item.optString("title"))
        val link = item.optString("url").ifEmpty { item.optString("link") }
        if (title.isEmpty() || !link.startsWith("https://")) return null
        val at = parsePubDate(item.optString("posted_at")) ?: return null
        val source = item.optString("source_name").ifEmpty {
            item.optString("author").ifEmpty { "CoinGecko" }
        }
        // No image in the CoinGecko item: leave the thumbnail
        // empty and let the row draw its fallback — every fetch
        // stays on CoinGecko, no third-party favicon service.
        val thumbnail = item.optString("image").takeIf { it.startsWith("https://") } ?: ""
        // CoinGecko news items carry no summary/description text.
        return NewsItem(title, source, link, at, summary = "", thumbnail)
    }

    private fun decode(text: String): String = text
        .replace("&amp;", "&")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&apos;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace(Regex("\\s+"), " ")
        .trim()

    private fun parsePubDate(text: String): Long? {
        if (text.isEmpty()) return null
        val variants = listOf(text, text.replace(' ', 'T'))
        val patterns = listOf(
            "yyyy-MM-dd'T'HH:mm:ss.SSSSSSXXX",
            "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd HH:mm:ss",
            "EEE, dd MMM yyyy HH:mm:ss Z",
            "yyyy-MM-dd HH:mm:ss Z",
        )
        for (candidate in variants) {
            for (pattern in patterns) {
                try {
                    val format = SimpleDateFormat(pattern, Locale.US)
                    format.timeZone = TimeZone.getTimeZone("UTC")
                    format.parse(candidate)?.let { return it.time }
                } catch (e: Exception) {
                    // try next pattern
                }
            }
        }
        return null
    }

    private fun httpGet(url: String): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 12_000
            connection.readTimeout = 12_000
            connection.setRequestProperty("Accept", "application/json")
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw IllegalStateException("http $code")
            return text
        } finally {
            connection.disconnect()
        }
    }
}
