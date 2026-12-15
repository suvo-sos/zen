package com.zen.island

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zen.R
import com.zen.wallet.NetworkPrefs
import com.zen.wallet.SolanaBalance
import com.zen.wallet.SolanaNetwork
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.math.BigDecimal
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val TxGreen = Color(0xFF30D158)
private val TxRed = Color(0xFFFF453A)
private val TxWarn = Color(0xFFFFD60A)

/**
 * The transaction-check face: what a selected tx signature holds,
 * read straight from the selected cluster's JSON-RPC
 * (`getTransaction`, jsonParsed). Status, fee, slot, time, the
 * programs it called and the SOL/token balance moves it made —
 * real RPC data only, nothing estimated. Opened from "Zen Check"
 * when the selection is a signature (the wallet API behind the
 * address Detail face cannot answer for a signature).
 */
@Composable
internal fun TxFace(
    signature: String,
    active: Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val scope = rememberCoroutineScope()

    // The checker can fire from a cold process (selection in another
    // app) where MainActivity never loaded the saved cluster.
    LaunchedEffect(Unit) { NetworkPrefs.load(context.applicationContext) }
    val network by NetworkPrefs.network.collectAsStateWithLifecycle()

    var state by remember(signature) { mutableStateOf<TxUiState>(TxUiState.Loading) }
    var reloadKey by remember(signature) { mutableIntStateOf(0) }
    var fullSignature by remember(signature) { mutableStateOf(false) }
    var copied by remember(signature) { mutableStateOf(false) }

    LaunchedEffect(signature, active, network, reloadKey) {
        if (!active || signature.isEmpty()) return@LaunchedEffect
        state = TxUiState.Loading
        state = TxDataClient.fetch(signature, network)
    }

    Column(
        modifier.fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp)
            .padding(top = 14.dp, bottom = 12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TxIconButton(R.drawable.ic_arrow_left, "Back to wallet", onBack)
            Spacer(Modifier.weight(1f))
            TxIconButton(R.drawable.ic_refresh, "Refresh transaction") { reloadKey++ }
        }

        Spacer(Modifier.height(12.dp))

        // Signature card.
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_swap),
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(26.dp),
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = if (fullSignature || signature.length <= 20) {
                    signature
                } else {
                    signature.take(10) + "\u2026" + signature.takeLast(10)
                },
                color = Color.White,
                maxLines = if (fullSignature) 3 else 1,
                overflow = TextOverflow.Ellipsis,
                style = TextStyle(
                    fontFamily = IslandMono,
                    fontWeight = FontWeight.Medium,
                    fontSize = 13.sp,
                    fontFeatureSettings = "tnum",
                ),
                modifier = Modifier
                    .weight(1f)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { fullSignature = !fullSignature },
            )
            Spacer(Modifier.width(10.dp))
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color.White.copy(alpha = 0.12f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) {
                        val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                            as? android.content.ClipboardManager
                        clipboard?.setPrimaryClip(
                            android.content.ClipData.newPlainText("signature", signature),
                        )
                        copied = true
                        scope.launch {
                            delay(1300)
                            copied = false
                        }
                    }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_copy),
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    text = if (copied) "Copied" else "Copy",
                    color = Color.White,
                    style = TextStyle(
                        fontFamily = IslandSans,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                    ),
                )
            }
        }

        Spacer(Modifier.height(14.dp))

        when (val current = state) {
            TxUiState.Loading -> Text(
                text = "Loading\u2026",
                color = Color.White.copy(alpha = 0.55f),
                style = TextStyle(
                    fontFamily = IslandSans,
                    fontWeight = FontWeight.Normal,
                    fontSize = 13.5.sp,
                ),
                modifier = Modifier.padding(vertical = 16.dp),
            )

            TxUiState.NotFound -> Column {
                Text(
                    text = "Not found on ${network.label} yet.",
                    color = TxWarn,
                    style = TextStyle(
                        fontFamily = IslandSans,
                        fontWeight = FontWeight.Normal,
                        fontSize = 13.5.sp,
                    ),
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "It may still be confirming, or it may belong to the other cluster.",
                    color = Color.White.copy(alpha = 0.5f),
                    style = TextStyle(
                        fontFamily = IslandSans,
                        fontWeight = FontWeight.Normal,
                        fontSize = 12.5.sp,
                        lineHeight = 17.sp,
                    ),
                )
            }

            TxUiState.Error -> Column {
                Text(
                    text = "Could not load this transaction.",
                    color = TxWarn,
                    style = TextStyle(
                        fontFamily = IslandSans,
                        fontWeight = FontWeight.Normal,
                        fontSize = 13.5.sp,
                    ),
                )
                Spacer(Modifier.height(10.dp))
                TxRetryPill { reloadKey++ }
            }

            is TxUiState.Loaded -> TxContent(
                info = current.info,
                network = network,
                onSolscan = {
                    runCatching { uriHandler.openUri("https://solscan.io/tx/$signature") }
                },
                onExplorer = {
                    val cluster = if (network == SolanaNetwork.Devnet) "?cluster=devnet" else ""
                    runCatching {
                        uriHandler.openUri("https://explorer.solana.com/tx/$signature$cluster")
                    }
                },
                onCopyAddress = { label, text ->
                    val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                        as? android.content.ClipboardManager
                    clipboard?.setPrimaryClip(android.content.ClipData.newPlainText(label, text))
                },
            )
        }
    }
}

@Composable
private fun TxContent(
    info: TxInfo,
    network: SolanaNetwork,
    onSolscan: () -> Unit,
    onExplorer: () -> Unit,
    onCopyAddress: (String, String) -> Unit,
) {
    val failed = info.errorText != null
    val tone = if (failed) TxRed else TxGreen

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // Status card.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(Color.White.copy(alpha = 0.07f))
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(tone.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(if (failed) R.drawable.ic_shield else R.drawable.ic_tick),
                    contentDescription = null,
                    tint = tone,
                    modifier = Modifier.size(22.dp),
                )
            }
            Spacer(Modifier.width(11.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = if (failed) "Failed" else "Successful",
                    color = Color.White,
                    style = TextStyle(
                        fontFamily = IslandSans,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 16.sp,
                    ),
                )
                Text(
                    text = info.errorText ?: "Confirmed on ${network.label}",
                    color = tone,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    style = TextStyle(
                        fontFamily = IslandSans,
                        fontWeight = FontWeight.Normal,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                    ),
                )
            }
        }

        // Facts.
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TxRow("Fee", SolanaBalance.formatSol(info.feeLamports))
            TxRow("Slot", info.slot.toString())
            TxRow(
                "Time",
                listOfNotNull(
                    info.blockTimeSec?.let { formatTxTime(it) },
                    info.blockTimeSec?.let { timeAgoText(it) },
                ).joinToString(" \u00B7 "),
            )
            info.feePayer?.let { TxRow("Fee payer", shortAddr(it)) }
            TxRow("Signers", info.signers.toString())
        }

        // Programs called.
        if (info.programs.isNotEmpty()) {
            Column {
                TxSectionHeader("Programs", info.programs.size)
                Spacer(Modifier.height(8.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    info.programs.forEach { program ->
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(Color.White.copy(alpha = 0.07f))
                                .clickable(
                                    interactionSource = remember(program) { MutableInteractionSource() },
                                    indication = null,
                                ) { onCopyAddress("program", program) }
                                .padding(horizontal = 11.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = program,
                                color = Color.White.copy(alpha = 0.85f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = TextStyle(
                                    fontFamily = IslandMono,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 11.5.sp,
                                ),
                            )
                        }
                    }
                }
            }
        }

        // SOL balance moves.
        if (info.solChanges.isNotEmpty()) {
            Column {
                TxSectionHeader("SOL moves", info.solChanges.size)
                Spacer(Modifier.height(8.dp))
                info.solChanges.forEach { change ->
                    TxMoveRow(
                        title = shortAddr(change.account),
                        value = (if (change.deltaLamports >= 0) "+" else "\u2212") +
                            SolanaBalance.formatSol(kotlin.math.abs(change.deltaLamports)),
                        positive = change.deltaLamports >= 0,
                        onClick = { onCopyAddress("address", change.account) },
                    )
                }
            }
        }

        // Token balance moves (mint shown short; symbol metadata is not in the RPC reply).
        if (info.tokenChanges.isNotEmpty()) {
            Column {
                TxSectionHeader("Token moves", info.tokenChanges.size)
                Spacer(Modifier.height(8.dp))
                info.tokenChanges.forEach { change ->
                    TxMoveRow(
                        title = shortAddr(change.mint),
                        value = (if (change.delta.signum() >= 0) "+" else "\u2212") +
                            trimDecimal(change.delta.abs()) + " tokens",
                        positive = change.delta.signum() >= 0,
                        onClick = { onCopyAddress("mint", change.mint) },
                    )
                }
            }
        }

        if (info.solChanges.isEmpty() && info.tokenChanges.isEmpty()) {
            Text(
                text = "No balance changes recorded.",
                color = Color.White.copy(alpha = 0.5f),
                style = TextStyle(
                    fontFamily = IslandSans,
                    fontWeight = FontWeight.Normal,
                    fontSize = 12.5.sp,
                ),
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TxFooterLink("Solscan", onSolscan)
            TxFooterLink("Explorer", onExplorer)
        }
    }
}

@Composable
private fun TxIconButton(iconRes: Int, description: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = description,
            tint = Color.White,
            modifier = Modifier.size(23.dp),
        )
    }
}

@Composable
private fun TxRetryPill(onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(Color.White)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { onClick() }
            .padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_refresh),
            contentDescription = null,
            tint = Color.Black,
            modifier = Modifier.size(16.dp),
        )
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

@Composable
private fun TxSectionHeader(title: String, count: Int) {
    Text(
        text = "$title \u00B7 $count",
        color = Color.White.copy(alpha = 0.6f),
        style = TextStyle(
            fontFamily = IslandSans,
            fontWeight = FontWeight.SemiBold,
            fontSize = 13.sp,
        ),
    )
}

@Composable
private fun TxRow(label: String, value: String) {
    if (value.isEmpty()) return
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = label,
            color = Color.White.copy(alpha = 0.55f),
            style = TextStyle(
                fontFamily = IslandSans,
                fontWeight = FontWeight.Normal,
                fontSize = 13.sp,
            ),
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = TextStyle(
                fontFamily = IslandMono,
                fontWeight = FontWeight.Medium,
                fontSize = 12.5.sp,
                fontFeatureSettings = "tnum",
            ),
        )
    }
}

@Composable
private fun TxMoveRow(title: String, value: String, positive: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember(title, value) { MutableInteractionSource() },
                indication = null,
            ) { onClick() }
            .padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = TextStyle(
                fontFamily = IslandMono,
                fontWeight = FontWeight.Medium,
                fontSize = 12.5.sp,
            ),
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            color = if (positive) TxGreen else TxRed,
            maxLines = 1,
            style = TextStyle(
                fontFamily = IslandMono,
                fontWeight = FontWeight.Medium,
                fontSize = 12.5.sp,
                fontFeatureSettings = "tnum",
            ),
        )
    }
}

@Composable
private fun TxFooterLink(label: String, onClick: () -> Unit) {
    Text(
        text = label,
        color = Color.White.copy(alpha = 0.75f),
        style = TextStyle(
            fontFamily = IslandSans,
            fontWeight = FontWeight.SemiBold,
            fontSize = 13.sp,
        ),
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(Color.White.copy(alpha = 0.10f))
            .clickable(
                interactionSource = remember(label) { MutableInteractionSource() },
                indication = null,
            ) { onClick() }
            .padding(horizontal = 13.dp, vertical = 8.dp),
    )
}

private fun formatTxTime(sec: Long): String =
    SimpleDateFormat("d MMM yyyy \u00B7 h:mm a", Locale.US).format(Date(sec * 1000))

private fun trimDecimal(value: BigDecimal): String =
    value.stripTrailingZeros().toPlainString()

internal data class TxSolChange(val account: String, val deltaLamports: Long)

internal data class TxTokenChange(val mint: String, val delta: BigDecimal)

internal data class TxInfo(
    val slot: Long,
    val blockTimeSec: Long?,
    val feeLamports: Long,
    val feePayer: String?,
    val signers: Int,
    val errorText: String?,
    val programs: List<String>,
    val solChanges: List<TxSolChange>,
    val tokenChanges: List<TxTokenChange>,
)

internal sealed interface TxUiState {
    data object Loading : TxUiState
    data object NotFound : TxUiState
    data object Error : TxUiState
    data class Loaded(val info: TxInfo) : TxUiState
}

internal object TxDataClient {

    suspend fun fetch(signature: String, network: SolanaNetwork): TxUiState =
        withContext(Dispatchers.IO) {
            // One retry: public RPC answers 429 under load, and a
            // bare error would read as "this tx does not exist".
            repeat(2) { attempt ->
                try {
                    val body = JSONObject()
                        .put("jsonrpc", "2.0")
                        .put("id", 1)
                        .put("method", "getTransaction")
                        .put(
                            "params",
                            JSONArray()
                                .put(signature)
                                .put(
                                    JSONObject()
                                        .put("encoding", "jsonParsed")
                                        .put("commitment", "finalized")
                                        .put("maxSupportedTransactionVersion", 0),
                                ),
                        )
                        .toString()

                    val connection = URL(network.rpcUrl).openConnection() as HttpURLConnection
                    try {
                        connection.requestMethod = "POST"
                        connection.connectTimeout = 8_000
                        connection.readTimeout = 12_000
                        connection.doOutput = true
                        connection.setRequestProperty("Content-Type", "application/json")
                        connection.outputStream.use { it.write(body.toByteArray()) }

                        val code = connection.responseCode
                        val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                        val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                        if (code !in 200..299) throw IOException("rpc $code")

                        val json = JSONObject(text)
                        if (json.has("error")) throw IOException("rpc error")
                        if (json.isNull("result")) return@withContext TxUiState.NotFound
                        return@withContext TxUiState.Loaded(parse(json.getJSONObject("result")))
                    } finally {
                        connection.disconnect()
                    }
                } catch (e: Exception) {
                    if (attempt == 0) delay(700)
                }
            }
            TxUiState.Error
        }

    private fun parse(result: JSONObject): TxInfo {
        val meta = result.optJSONObject("meta") ?: JSONObject()
        val transaction = result.optJSONObject("transaction") ?: JSONObject()
        val message = transaction.optJSONObject("message") ?: JSONObject()
        val accountKeys = message.optJSONArray("accountKeys") ?: JSONArray()

        // jsonParsed replies carry each key as {pubkey, signer,
        // writable}; plain `json` replies carry bare strings.
        val keys = (0 until accountKeys.length()).map { index ->
            accountKeys.optJSONObject(index)?.optString("pubkey")
                ?: accountKeys.optString(index)
        }
        val feePayer = keys.firstOrNull()

        var signers = 0
        val header = message.optJSONObject("header")
        if (header != null) {
            signers = header.optInt("numRequiredSignatures", 0)
        }
        if (signers == 0) {
            // Fall back to the signer flags on the parsed keys.
            signers = (0 until accountKeys.length()).count { index ->
                accountKeys.optJSONObject(index)?.optBoolean("signer", false) == true
            }
        }

        val errorText = if (!meta.isNull("err") && meta.has("err")) {
            meta.opt("err")?.toString()?.let { raw ->
                // Keep the cluster's own wording, trimmed to one line.
                raw.replace(Regex("\\s+"), " ").take(160)
            }
        } else {
            null
        }

        val programs = LinkedHashSet<String>()
        fun collectInstructions(list: JSONArray?) {
            if (list == null) return
            for (i in 0 until list.length()) {
                val ix = list.optJSONObject(i) ?: continue
                val name = ix.optString("program").ifEmpty { ix.optString("programId") }
                if (name.isNotEmpty()) programs += name
            }
        }
        collectInstructions(message.optJSONArray("instructions"))
        val inner = meta.optJSONArray("innerInstructions")
        if (inner != null) {
            for (i in 0 until inner.length()) {
                collectInstructions(inner.optJSONObject(i)?.optJSONArray("instructions"))
            }
        }

        val preBalances = meta.optJSONArray("preBalances") ?: JSONArray()
        val postBalances = meta.optJSONArray("postBalances") ?: JSONArray()
        val solChanges = mutableListOf<TxSolChange>()
        val count = minOf(keys.size, preBalances.length(), postBalances.length())
        for (i in 0 until count) {
            val delta = postBalances.optLong(i, 0) - preBalances.optLong(i, 0)
            if (delta != 0L) solChanges += TxSolChange(keys[i], delta)
        }
        solChanges.sortByDescending { kotlin.math.abs(it.deltaLamports) }

        fun tokenAmounts(key: String): Map<String, Pair<String, BigDecimal>> {
            val map = LinkedHashMap<String, Pair<String, BigDecimal>>()
            val list = meta.optJSONArray(key) ?: return map
            for (i in 0 until list.length()) {
                val entry = list.optJSONObject(i) ?: continue
                val accountIndex = entry.optInt("accountIndex", -1)
                val mint = entry.optString("mint")
                val amountText = entry.optJSONObject("uiTokenAmount")
                    ?.optString("uiAmountString")
                    .orEmpty()
                val amount = amountText.toBigDecimalOrNull() ?: continue
                if (accountIndex < 0 || mint.isEmpty()) continue
                map["$accountIndex|$mint"] = mint to amount
            }
            return map
        }

        val preTokens = tokenAmounts("preTokenBalances")
        val postTokens = tokenAmounts("postTokenBalances")
        val tokenChanges = mutableListOf<TxTokenChange>()
        (preTokens.keys + postTokens.keys).distinct().forEach { key ->
            val mint = (postTokens[key] ?: preTokens[key])?.first ?: return@forEach
            val delta = (postTokens[key]?.second ?: BigDecimal.ZERO) -
                (preTokens[key]?.second ?: BigDecimal.ZERO)
            if (delta.signum() != 0) tokenChanges += TxTokenChange(mint, delta)
        }
        tokenChanges.sortByDescending { it.delta.abs() }

        return TxInfo(
            slot = result.optLong("slot", 0),
            blockTimeSec = if (result.isNull("blockTime")) {
                null
            } else {
                result.optLong("blockTime", 0).takeIf { it > 0 }
            },
            feeLamports = meta.optLong("fee", 0),
            feePayer = feePayer,
            signers = signers,
            errorText = errorText,
            programs = programs.take(12).toList(),
            solChanges = solChanges.take(10),
            tokenChanges = tokenChanges.take(10),
        )
    }
}
