package com.zen.island

import com.funkatronics.encoders.Base58
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong

/**
 * "Zen Check": text the user selected in another app (a wallet
 * address in WhatsApp/Twitter, a token mint, a tx signature) handed
 * to the island. The PROCESS_TEXT trampoline parses the selection
 * and submits it here; whichever ZenIsland instance is on screen
 * (in-app or the everywhere overlay) collects [current] and opens
 * the matching face. A StateFlow, not a SharedFlow, so a request
 * fired just before the overlay window composes is not lost.
 *
 * A wallet address and a token mint are both plain 32-byte Solana
 * addresses, so both take the address path — the same Detail face
 * and CoinGecko wallet API the paste-in-Send flow uses. A 64-byte
 * transaction signature cannot go through that API, so it opens
 * the Tx face instead.
 *
 * Non-Solana addresses (Bitcoin, Ethereum/EVM incl. Polygon) take
 * the same address path: the detected chain rides along as a
 * Wallet API network segment ("bitcoin" / "ethereum") and the
 * Detail face fetches that network's data through the same
 * endpoints. Sending stays Solana-only — detailFromCheck already
 * suppresses the auto-opening Send sheet for checks.
 */
internal sealed interface IslandCheckRequest {
    val nonce: Long
    val raw: String

    /** Wallet address or token mint: opens the Detail face. */
    data class Address(
        val address: String,
        override val raw: String,
        override val nonce: Long,
        // Wallet API network segment: solana | bitcoin | ethereum.
        val network: String = "solana",
    ) : IslandCheckRequest

    /** Transaction signature: opens the Tx face. */
    data class Transaction(
        val signature: String,
        override val raw: String,
        override val nonce: Long,
    ) : IslandCheckRequest
}

/** What a piece of selected text turned out to hold, before a nonce is assigned. */
internal sealed interface ParsedCheck {
    data class Address(
        val address: String,
        val network: String = "solana",
    ) : ParsedCheck

    data class Transaction(val signature: String) : ParsedCheck
}

internal object IslandCheckStore {

    private val counter = AtomicLong(0)

    private val _current = MutableStateFlow<IslandCheckRequest?>(null)
    val current: StateFlow<IslandCheckRequest?> = _current.asStateFlow()

    fun submit(parsed: ParsedCheck, raw: String) {
        val nonce = counter.incrementAndGet()
        _current.value = when (parsed) {
            is ParsedCheck.Address -> IslandCheckRequest.Address(
                parsed.address, raw, nonce, parsed.network,
            )
            is ParsedCheck.Transaction -> IslandCheckRequest.Transaction(parsed.signature, raw, nonce)
        }
    }

    /** Forget a request once its face has been left, so a fresh island never re-opens it. */
    fun clear(nonce: Long) {
        if (nonce != 0L && _current.value?.nonce == nonce) {
            _current.value = null
        }
    }
}

private val txLink = Regex(
    "/tx/([1-9A-HJ-NP-Za-km-z]{87,88})",
    RegexOption.IGNORE_CASE,
)
private val base58LongRuns = Regex("[1-9A-HJ-NP-Za-km-z]+")

// Non-Solana address shapes. Every candidate is checksum-verified
// before it counts, so ordinary words never trigger a check.
private val segwitRuns = Regex(
    "bc1[qpzry9x8gf2tvdw0s3jn54khce6mua7l]{39,59}",
    RegexOption.IGNORE_CASE,
)
private val btcLegacyRuns = Regex("[13][1-9A-HJ-NP-Za-km-z]{25,34}")
private val evmAddress = Regex("(?<![0-9a-fA-F])0x[0-9a-fA-F]{40}(?![0-9a-fA-F])")

/** Base58Check: 25 bytes, version 0x00 (1…) / 0x05 (3…), valid double-SHA256 checksum. */
internal fun isBitcoinLegacyAddress(value: String): Boolean {
    if (!Regex("^[13][1-9A-HJ-NP-Za-km-z]{25,34}$").matches(value)) return false
    val bytes = runCatching { Base58.decode(value) }.getOrNull() ?: return false
    if (bytes.size != 25) return false
    if (bytes[0] != 0x00.toByte() && bytes[0] != 0x05.toByte()) return false
    val digest = java.security.MessageDigest.getInstance("SHA-256")
    val hash = digest.digest(digest.digest(bytes.copyOfRange(0, 21)))
    return hash.copyOfRange(0, 4).contentEquals(bytes.copyOfRange(21, 25))
}

private val BECH32_CHARSET = "qpzry9x8gf2tvdw0s3jn54khce6mua7l"
private val BECH32_GEN = intArrayOf(
    0x3b6a57b2, 0x26508e6d, 0x1ea119fa, 0x3d4233dd, 0x2a1462b3,
)

private fun bech32Polymod(values: List<Int>): Int {
    var chk = 1
    for (value in values) {
        val top = chk ushr 25
        chk = (chk and 0x1ffffff shl 5) xor value
        for (i in 0..4) {
            if (top shr i and 1 != 0) chk = chk xor BECH32_GEN[i]
        }
    }
    return chk
}

/** 5-bit groups back to bytes, strict (no excess/non-zero padding). */
private fun convertBits(data: List<Int>, from: Int, to: Int): ByteArray? {
    var acc = 0
    var bits = 0
    val out = ArrayList<Byte>()
    val maxv = (1 shl to) - 1
    for (value in data) {
        if (value < 0 || (value shr from) != 0) return null
        acc = (acc shl from) or value
        bits += from
        while (bits >= to) {
            bits -= to
            out += ((acc shr bits) and maxv).toByte()
        }
    }
    if (bits >= from || (acc shl (to - bits) and maxv) != 0) return null
    return out.toByteArray()
}

/**
 * SegWit address (bc1q… P2WPKH/P2WSH, bc1p… taproot): bech32/
 * bech32m checksum verified, witness program length sane for its
 * version. Mixed case is invalid per BIP-173; all-upper is fine.
 */
internal fun isSegwitAddress(value: String): Boolean {
    val hasUpper = value.any { it.isUpperCase() }
    val hasLower = value.any { it.isLowerCase() }
    if (hasUpper && hasLower) return false
    val lower = value.lowercase()
    val separator = lower.lastIndexOf('1')
    if (separator < 1) return false
    val hrp = lower.substring(0, separator)
    if (hrp != "bc") return false
    val dataPart = lower.substring(separator + 1)
    if (dataPart.length < 6) return false
    val values = dataPart.map { BECH32_CHARSET.indexOf(it) }
    if (values.any { it < 0 }) return false
    val hrpExpanded = hrp.map { it.code ushr 5 } + 0 + hrp.map { it.code and 31 }
    val polymod = bech32Polymod(hrpExpanded + values)
    // 1 = bech32 (v0), 0x2bc830a3 = bech32m (v1+ taproot).
    if (polymod != 1 && polymod != 0x2bc830a3) return false
    val payload = values.dropLast(6)
    if (payload.isEmpty()) return false
    val version = payload[0]
    if (version > 16) return false
    val program = convertBits(payload.drop(1), 5, 8) ?: return false
    return when (version) {
        0 -> program.size == 20 || program.size == 32
        1 -> program.size == 32
        else -> program.size in 2..40
    }
}

/** Exactly 64 decoded bytes: the only thing a Solana signature can be. */
internal fun isTransactionSignature(value: String): Boolean {
    if (!Regex("^[1-9A-HJ-NP-Za-km-z]{87,88}$").matches(value)) return false
    val bytes = runCatching { Base58.decode(value) }.getOrNull() ?: return false
    return bytes.size == 64
}

/**
 * Parse selected text into a checkable thing: an explorer tx link
 * or bare signature first, then anything [parseScanned] accepts as
 * a Solana address (bare address, Solana Pay link, explorer
 * account link, an address inside a sentence), then a Bitcoin
 * address (bc1… segwit/taproot or 1…/3… legacy, checksum-verified)
 * or an EVM address (0x…40-hex, Ethereum/Polygon/any EVM chain),
 * then a Solana signature anywhere in the text.
 */
internal fun parseCheckText(raw: String): ParsedCheck? {
    val value = raw
        .replace("\u200B", "")
        .replace("\u200C", "")
        .replace("\u200D", "")
        .replace("\uFEFF", "")
        .trim()
    if (value.isEmpty()) return null

    val decoded = runCatching { java.net.URLDecoder.decode(value, "UTF-8") }
        .getOrDefault(value)

    // Explorer tx link: /tx/<signature>.
    val tx = txLink.find(value) ?: txLink.find(decoded)
    if (tx != null && isTransactionSignature(tx.groupValues[1])) {
        return ParsedCheck.Transaction(tx.groupValues[1])
    }

    // Wallet address / token mint, same parsing as paste-in-Send.
    parseScanned(value).address?.let { return ParsedCheck.Address(it) }

    // Bitcoin: segwit/taproot (bc1…), then legacy/P2SH (1…/3…),
    // both checksum-verified. Checked after Solana so a Solana
    // address that merely contains a base58 run never reroutes.
    for (run in segwitRuns.findAll(value)) {
        val candidate = run.value
        if (isSegwitAddress(candidate)) {
            return ParsedCheck.Address(candidate.lowercase(), "bitcoin")
        }
    }
    for (run in btcLegacyRuns.findAll(value)) {
        val candidate = run.value
        if (isBitcoinLegacyAddress(candidate)) {
            return ParsedCheck.Address(candidate, "bitcoin")
        }
    }

    // Ethereum / EVM (incl. Polygon): 0x + 40 hex. The same format
    // serves every EVM chain, so route to "ethereum" and let the
    // Wallet API calls also ask polygon (see WalletDataClient).
    evmAddress.find(value)?.let {
        return ParsedCheck.Address(it.value, "ethereum")
    }

    // Bare signature, possibly split by spaces or line breaks when copied.
    val compact = decoded.replace(Regex("\\s+"), "")
    if (isTransactionSignature(compact)) {
        return ParsedCheck.Transaction(compact)
    }

    // Signature somewhere inside a sentence.
    for (run in base58LongRuns.findAll(decoded)) {
        val candidate = run.value
        if (candidate.length in 87..88 && isTransactionSignature(candidate)) {
            return ParsedCheck.Transaction(candidate)
        }
    }

    return null
}
