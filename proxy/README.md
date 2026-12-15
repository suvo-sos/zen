# Zen price proxy

Small Cloudflare Worker (`zen-prices`) that keeps the CoinGecko API key
server-side. The Zen app only calls this worker; the key never ships in
the APK or this repo.

It forwards a fixed allowlist of read-only CoinGecko routes and caches
good answers for 60 seconds. Everything else returns 404, so the key
cannot be used to hit the whole CoinGecko API.

| Route family | Used by the Zen app for |
| --- | --- |
| `/simple/price` | SOL price, coin tickers + 24h change (chart, alerts, closed pill) |
| `/coins/<id>/market_chart`, `/coins/<id>` | chart candles; coin detail `platforms`/`detail_platforms` (mint + decimals for added coins) |
| `/coins/markets`, `/search` | coin logos; add-a-coin search |
| `/onchain/networks/solana/tokens/<mint>` (+ `/info`) | token price, symbol, logo by mint (EURC/USDT fallback pricing) |
| `/onchain/wallets/<address>/balances`, `/pnl` | wallet holdings/PnL for scanned addresses; native SOL balance |
| `/onchain/networks/solana/wallets/<address>/trades`, `/transfers` | wallet trades/transfers (Detail, History, Trades page) |
| `/news` | CoinGecko headlines for the news face (Analyst plan and up) |

## Deploy

```bash
cd proxy
npx wrangler secret put COINGECKO_API_KEY   # once; Analyst plan -> Pro API
npx wrangler deploy
```

Live at `https://zen-prices.suvo-uio.workers.dev`. The app and
`index.html` call that URL directly (hardcoded), so redeploying under
the same worker name needs no app change.

## Notes

- Demo-key fallback: set `API_BASE = "https://api.coingecko.com/api/v3"`
  and `KEY_HEADER = "x-cg-demo-api-key"` in `wrangler.toml`, then deploy.
- `CACHE_SECONDS` controls the edge cache TTL (default 60). Only 2xx
  upstream answers are cached, so a rate limit is never cached.
- This source previously lived in ZenLauncher's `proxy/`; `zen/proxy/`
  is now the canonical copy. Deploy from here.
