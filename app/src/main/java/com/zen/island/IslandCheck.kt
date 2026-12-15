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
 */
internal sealed interface IslandCheckRequest {
    val nonce: Long
    val raw: String

    /** Wallet address or token mint: opens the Detail face. */
    data class Address(
        val address: String,
        override val raw: String,
        override val nonce: Long,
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
    data class Address(val address: String) : ParsedCheck
    data class Transaction(val signature: String) : ParsedCheck
}

internal object IslandCheckStore {

    private val counter = AtomicLong(0)

    private val _current = MutableStateFlow<IslandCheckRequest?>(null)
    val current: StateFlow<IslandCheckRequest?> = _current.asStateFlow()

    fun submit(parsed: ParsedCheck, raw: String) {
        val nonce = counter.incrementAndGet()
        _current.value = when (parsed) {
            is ParsedCheck.Address -> IslandCheckRequest.Address(parsed.address, raw, nonce)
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

/** Exactly 64 decoded bytes: the only thing a Solana signature can be. */
internal fun isTransactionSignature(value: String): Boolean {
    if (!Regex("^[1-9A-HJ-NP-Za-km-z]{87,88}$").matches(value)) return false
    val bytes = runCatching { Base58.decode(value) }.getOrNull() ?: return false
    return bytes.size == 64
}

/**
 * Parse selected text into a checkable thing: an explorer tx link
 * or bare signature first, then anything [parseScanned] accepts as
 * an address (bare address, Solana Pay link, explorer account
 * link, an address inside a sentence), then a signature anywhere
 * in the text.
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
