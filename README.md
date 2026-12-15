# Zen

Your everyday tracking island for your phone: wallet balance, holdings, charts, trades, news and alerts, all in one floating pill, in-app and over every other app.

[![Download APK](download-button.svg)](https://github.com/suvo-sos/zen/releases/tag/v1.0.0)

## Features

- Wallet: balance, holdings, history and transfers
- News
- Trades
- And many more everyday tools, all in one island

## CoinGecko API

All market data is powered by CoinGecko: prices and 24h changes, chart candles, wallet holdings/PnL/trades/transfers, news, coin search, logos, and token symbols/prices by mint (OnChain API) — fetched through a proxy worker that holds the API key server-side. On-chain reads and sends (balance, signing submission, transaction parsing) go to Solana RPC, which CoinGecko does not replace.
