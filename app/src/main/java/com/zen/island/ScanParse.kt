package com.zen.island

import com.funkatronics.encoders.Base58

/**
 * What a QR code or a pasted chunk of text turned out to hold,
 * ported from the HTML's parseScanned().
 *
 * A plain Solana address, a Solana Pay link (which also brings the
 * amount, label and message for the sheet), an explorer link, or a
 * sentence with the address somewhere in it all end up here. Every
 * base58 run is checked by actually decoding it to 32 bytes, so
 * random words never pass.
 */
internal data class ScanResult(
    val raw: String,
    val address: String?,
    val amount: String = "",
    val token: String = "",
    val label: String = "",
    val message: String = "",
    // CoinGecko Wallet API network segment for the Detail fetch
    // ("solana" | "bitcoin" | "ethereum"). The QR scanner and the
    // paste field only ever produce Solana; Zen Check sets this
    // from the chain it detected in the selected text.
    val network: String = "solana",
) {
    val hasAddress: Boolean get() = address != null
}

private val base58Runs = Regex("[1-9A-HJ-NP-Za-km-z]+")
private val payLink = Regex(
    "solana:/*([1-9A-HJ-NP-Za-km-z]{32,44})(\\?[^\\s\"'<>]*)?",
    RegexOption.IGNORE_CASE,
)
private val explorerLink = Regex(
    "/(?:account|address)/([1-9A-HJ-NP-Za-km-z]{32,44})",
    RegexOption.IGNORE_CASE,
)
private val shortishAddress = Regex("^[1-9A-HJ-NP-Za-km-z]+$")

/** Exactly 32 decoded bytes: the only thing a Solana key can be. */
internal fun isSolanaAddress(value: String): Boolean {
    if (!Regex("^[1-9A-HJ-NP-Za-km-z]{32,44}$").matches(value)) return false
    val bytes = runCatching { Base58.decode(value) }.getOrNull() ?: return false
    return bytes.size == 32
}

/** The first real address anywhere in the text. */
private fun findAddressIn(text: String): String? {
    for (run in base58Runs.findAll(text)) {
        val candidate = run.value
        if (candidate.length in 32..44 && isSolanaAddress(candidate)) return candidate
    }
    return null
}

internal fun parseScanned(raw: String): ScanResult {
    val value = raw
        .replace("\u200B", "")
        .replace("\u200C", "")
        .replace("\u200D", "")
        .replace("\uFEFF", "")
        .trim()
    if (value.isEmpty()) return ScanResult(raw = value, address = null)

    val decoded = runCatching { java.net.URLDecoder.decode(value, "UTF-8") }
        .getOrDefault(value)

    // Solana Pay link first: it carries the amount / token / label
    // / message the sheet fills in. Matched on the raw text first so
    // %20 in a label is decoded by the query parser, not the space.
    val pay = payLink.find(value) ?: payLink.find(decoded)
    if (pay != null) {
        val address = pay.groupValues[1]
        if (isSolanaAddress(address)) {
            var amount = ""
            var token = ""
            var label = ""
            var message = ""
            val query = pay.groupValues.getOrNull(2).orEmpty().removePrefix("?")
            if (query.isNotEmpty()) {
                for (pair in query.split('&')) {
                    if (pair.isEmpty()) continue
                    val key = pair.substringBefore('=', "")
                    val rawValue = pair.substringAfter('=', "")
                    val decodedValue = runCatching {
                        java.net.URLDecoder.decode(rawValue, "UTF-8")
                    }.getOrDefault(rawValue)
                    when (key) {
                        "amount" -> amount = decodedValue
                        "spl-token" -> token = decodedValue
                        "label" -> label = decodedValue
                        "message" -> message = decodedValue
                    }
                }
            }
            return ScanResult(
                raw = value,
                address = address,
                amount = amount,
                token = token,
                label = label,
                message = message,
            )
        }
    }

    // Explorer link: the address is the path segment after
    // /account/ or /address/.
    val explorer = explorerLink.find(decoded)
    if (explorer != null) {
        val address = explorer.groupValues[1]
        if (isSolanaAddress(address)) {
            return ScanResult(raw = value, address = address)
        }
    }

    // Address split by spaces or line breaks when copied.
    val joined = decoded.replace(Regex("\\s+"), "")
    if (isSolanaAddress(joined)) {
        return ScanResult(raw = value, address = joined)
    }

    return ScanResult(raw = value, address = findAddressIn(decoded))
}

/**
 * The live status under the paste field, as in the HTML:
 * waiting, detected (green), short, or no address at all.
 */
internal enum class PasteStatus { Waiting, Detected, Short, Invalid }

internal fun pasteStatusFor(value: String): PasteStatus {
    if (value.isEmpty()) return PasteStatus.Waiting
    if (parseScanned(value).hasAddress) return PasteStatus.Detected
    val compact = value.replace(Regex("\\s+"), "")
    if (compact.isEmpty()) return PasteStatus.Waiting
    if (shortishAddress.matches(compact) && compact.length < 32) return PasteStatus.Short
    return PasteStatus.Invalid
}

internal fun shortAddr(address: String): String =
    if (address.length > 12) {
        address.take(6) + "\u2026" + address.takeLast(6)
    } else {
        address
    }
