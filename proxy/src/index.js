/**
 * Zen price proxy (worker: zen-prices).
 *
 * The app never talks to CoinGecko directly and never holds the API key.
 * This worker forwards only these paths and caches them:
 *   GET /simple/price?ids=solana&vs_currencies=usd&include_24hr_change=true
 *   GET /onchain/networks/solana/tokens/<mint>
 *   GET /onchain/networks/solana/tokens/<mint>/info
 *   GET /onchain/wallets/<address>/balances?networks=solana
 *   GET /onchain/wallets/<address>/pnl?networks=solana
 *   GET /onchain/networks/solana/wallets/<address>/trades?from=...&to=...
 *   GET /onchain/networks/solana/wallets/<address>/transfers?from=...&to=...
 *   GET /news?page=1&per_page=20&type=news&coin_id=solana
 *     (CoinGecko headlines for the Zen wallet app's news face)
 *   GET /coins/<id>/market_chart?vs_currency=usd&days=7
 *     (chart candles for the Zen wallet app's chart face)
 *   GET /coins/<id>
 *     (coin detail — platforms/detail_platforms, for resolving a
 *      searched coin's Solana mint + decimals in the Zen app)
 *   GET /coins/markets?vs_currency=usd&per_page=100&ids=...
 *     (coin logos for the Zen app's coin badges)
 *   GET /search?query=link
 *     (coin search for the Zen wallet app's add-a-coin search)
 */

const ALLOWED_PREFIXES = ["/simple/price", "/onchain/networks/", "/onchain/wallets/", "/news", "/search", "/coins/markets"];

// Only market_chart and the coin detail itself are forwarded
// under /coins/<id>/ — nothing else under /coins/ is exposed
// with the key.
function isAllowed(pathname) {
  if (ALLOWED_PREFIXES.some((prefix) => pathname.startsWith(prefix))) {
    return true;
  }
  return (
    /^\/coins\/[a-z0-9][a-z0-9-]*\/market_chart$/.test(pathname) ||
    /^\/coins\/[a-z0-9][a-z0-9-]*$/.test(pathname)
  );
}

export default {
  async fetch(request, env, ctx) {
    const url = new URL(request.url);

    if (request.method !== "GET") {
      return json({ error: "method not allowed" }, 405);
    }

    if (!isAllowed(url.pathname)) {
      return json({ error: "not found" }, 404);
    }

    if (!env.COINGECKO_API_KEY) {
      return json({ error: "proxy is missing COINGECKO_API_KEY" }, 500);
    }

    const cache = caches.default;
    const cacheKey = new Request(url.toString(), { method: "GET" });
    const hit = await cache.match(cacheKey);
    if (hit) return hit;

    const base = (env.API_BASE || "https://pro-api.coingecko.com/api/v3").replace(/\/+$/, "");
    const upstream = `${base}${url.pathname}${url.search}`;

    const headers = { accept: "application/json" };
    headers[env.KEY_HEADER || "x-cg-pro-api-key"] = env.COINGECKO_API_KEY;

    let upstreamResponse;
    try {
      upstreamResponse = await fetch(upstream, { headers });
    } catch (error) {
      return json({ error: "coinGecko unreachable" }, 502);
    }

    const body = await upstreamResponse.text();
    const ttl = Number(env.CACHE_SECONDS || 60);

    const response = new Response(body, {
      status: upstreamResponse.status,
      headers: {
        "content-type": "application/json; charset=utf-8",
        "cache-control": `public, max-age=${ttl}`,
      },
    });

    // Only cache good answers, so a rate limit is not cached for a minute.
    if (upstreamResponse.ok) {
      ctx.waitUntil(cache.put(cacheKey, response.clone()));
    }

    return response;
  },
};

function json(value, status) {
  return new Response(JSON.stringify(value), {
    status,
    headers: { "content-type": "application/json; charset=utf-8" },
  });
}
