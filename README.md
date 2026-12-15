# Zen

Your everyday tracking island for your phone: wallet balance, holdings, charts, trades, news and alerts, all in one floating pill, in-app and over every other app.

[![Download APK](download-button.svg)](https://github.com/suvo-sos/zen/releases/latest)

> [!CAUTION]
> 🔴 **If Play Protect blocks the install, turn off scanning temporarily: Play Store → profile icon → Play Protect → gear/settings → turn OFF “Scan apps with Play Protect” → install, then turn it back ON.**

## Screenshots

| | |
|---|---|
| ![Zen wallet island](screenshots/01-wallet.jpg)<br>*Wallet island expanded over the home screen — balance, Send and Receive* | ![Zen chart](screenshots/02-chart.jpg)<br>*CoinGecko chart with scrubbing across ranges up to 5Y/ALL* |
| ![Zen Check safety score](screenshots/03-zen-check.jpg)<br>*Zen Check: selected address in another app opens with safety score and signals* | ![Zen sent confirmation](screenshots/04-sent.jpg)<br>*Sent — only after the wallet signs and a real signature returns* |

**Demo video:** [Watch Zen on YouTube (1:41)](https://youtu.be/oHWs93DHILk)

## Features

- **Floating island, everywhere** — a Dynamic-Island-style pill in-app and over every other app (accessibility overlay), docked at the top of the screen. Closed pill shows a coin price, your balance, last-trade status, or rotates through all of them.
- **Wallet** — real balance and day change, holdings, history, and a Receive QR.
- **Send, safely** — scan a QR with the camera or paste an address (Solana Pay links prefill amount/label/message). Every recipient is checked in-island first, the transfer is simulated, then signed in your wallet; "Sent" only appears after a real signature. Sends SOL, USDC, USDT, EURC and USDG, plus custom coins whose Solana mint resolves.
- **Zen Check** — select or share an address, mint or transaction signature in any other app (WhatsApp, X, a browser…) and Zen opens it in the island: Solana, Bitcoin and EVM addresses (checksum-verified), safety score 0–100 with the signals behind it, plus balances, PnL, trades, transfers and top counterparties. Expanded token rows show mint/freeze authority, honeypot flag, holder concentration, dev holding and the top pool's liquidity, age and 24h buys/sells.
- **Charts** — 19 built-in coins plus your own from CoinGecko search; line/candles, LIVE to ALL ranges (including 5Y), scrub crosshair with time pill.
- **News** — CoinGecko headlines filtered by coin, Crypto, Bitcoin, Ethereum or topics; top-5 slideshow, paging, refresh and a 5-minute cache.
- **Price alerts** — per-coin price alerts and a total-wallet-value alert with ±50% slider and quick-% targets, enable/disable/edit/delete, alert sounds, vibration and system notifications.
- **Jupiter trades** — opt-in swap monitoring for your connected wallet (CoinGecko wallet trades on mainnet, Jupiter-program detection on Devnet), tap a trade to view it on Solscan.
- **Make it yours** — island position/size/corner-radius adjusters with presets, an optional photo background for the wallet page, hide-balance, custom wallet name, and Mainnet/Devnet switching.

## How CoinGecko API is used

CoinGecko is the data core of Zen:

- **Prices & changes** (`simple/price`) — closed pill, chart headers, alerts and send-sheet conversions.
- **Charts** (`coins/<id>/market_chart`) — OHLC candles for line/candle views from LIVE through 5Y and ALL, with scrubbing.
- **Wallet data** (`/onchain/wallets/.../balances`, `/pnl`, `/trades`, `/transfers`) — mainnet balance, holdings, PnL, history, address detail and the safety scoring behind Zen Check.
- **News** (`/news`) — coin-filtered headlines for the news page.
- **Search, logos & coin detail** (`/search`, `/coins/<id>`) — add-your-own-coin, real token logos, and resolving a searched coin's Solana mint + decimals so suitable coins become sendable.
- **OnChain token endpoints** — price/info/symbol/logo by Solana mint for tokens without a CoinGecko coin listing, token security checks (mint/freeze authority, honeypot, holders, dev holding, GT score) and top-pool data.

All CoinGecko calls go through our own `zen-prices` Cloudflare proxy worker (`proxy/`), which holds the API key server-side — **no API key ships in the APK or this repo** (see `.env.example`). CoinGecko attribution ("Price data by CoinGecko" / "Provided by CoinGecko") is shown wherever its data appears. On-chain reads and sends (balances on Devnet, signing submission, transaction parsing, Jupiter swap detection) go to Solana RPC, which CoinGecko does not replace.

## How Solana Mobile is used

Zen is a native Android app (Kotlin / Jetpack Compose) built for Seeker:

- **Seeker Connect / Mobile Wallet Adapter** — connect and sign through Seed Vault on Seeker (or any MWA wallet). The dapp identity is an https URL verified via Digital Asset Links (`assetlinks-worker/`), and the authorization token is cached securely across launches.
- **Real signing flow** — every transfer is simulated first (`simulateTransaction`), then signed in the wallet. Seeker Wallet doesn't support `signAndSendTransactions`, so Zen signs with `signTransactions` and submits the signed payload itself over Solana RPC (it uses sign-and-send automatically when a wallet offers it). Nothing shows "Sent" without a returning signature.
- **Solana backbone** — Mainnet/Devnet switching, SOL and SPL transfers (SOL, USDC, USDT, EURC, USDG and mint-resolved custom coins, with ATA creation), Devnet balance reads, and on-chain parsing of Jupiter-family swaps for the Trades page.

## Setup / build from source

Prerequisites: JDK 17 and the Android SDK (compile/target 37, min 26).

```bash
git clone https://github.com/suvo-sos/zen.git
cd zen
./gradlew :app:assembleDebug
# APK: app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Then open Zen and connect a Mobile Wallet Adapter wallet (Seed Vault on Seeker). Start with a small test transfer!

CoinGecko access is via the included proxy worker — the app calls the live `zen-prices` worker and needs no key. To deploy your own:

```bash
cd proxy
npx wrangler secret put COINGECKO_API_KEY   # Analyst plan key, server-side only
npx wrangler deploy
```

`.env.example` lists the placeholder secret name — never commit a real key to the app, the APK, or this repo.

## Built for the Long Tail hackathon

Zen was built and shipped during the Dec 2026 Long Tail hackathon (CoinGecko × Superteam, Seeker Mobile track). The v1.0.4 release linked above includes the everywhere island, Zen Check multi-chain address/transaction checks, CoinGecko-powered charts/news/wallet data, price alerts, Jupiter trade monitoring, and the scan-to-send flow with signing through Seeker Connect.
