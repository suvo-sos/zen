package com.zen.island

import androidx.activity.ComponentActivity
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.focus.focusRequester
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.funkatronics.encoders.Base58
import com.zen.R
import com.zen.wallet.SendController
import com.zen.wallet.SolanaBalance
import com.zen.wallet.SolanaNetwork
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale
import kotlin.math.min
import kotlin.math.sin

private val SheetGreen = Color(0xFF30D158)
private val SheetWarn = Color(0xFFFFD60A)
private val SheetWhite = Color.White
private val SheetBlack = Color.Black

/** What the closed pill shows after a send. */
internal data class SentReceipt(
    val address: String,
    val amountText: String,
)

private enum class SendStage { Form, Sending, Sent }

private val slideEase = CubicBezierEasing(0.32f, 0.72f, 0f, 1f)

/**
 * The Send sheet, ported from index.html.
 *
 * A black sheet sliding up over a light dim: grabber, recipient row,
 * the big amount with the coin pill, the conversion line with the
 * coin / dollar swap, then the back arrow and the white Send pill.
 *
 * Tapping Send crossfades the form into the sending stage, the coins
 * flow up into the retracted island, and it lands on Sent with the
 * tick, rings, burst and the Done button. The transfer itself is
 * real: the wallet signs and broadcasts it, and the sheet only says
 * "Sent" once a signature came back.
 */
@Composable
internal fun SendSheet(
    visible: Boolean,
    network: SolanaNetwork,
    recipient: ScanResult?,
    balanceLamports: Long?,
    solUsd: Double?,
    islandCenterY: Dp,
    onSendingStart: () -> Unit,
    onClose: () -> Unit,
    safety: SafetyAssessment? = null,
    sendCoin: ChartCoin = ChartCoins[0],
    tokenBalanceBaseUnits: Long? = null,
    onCoinClick: () -> Unit = {},
    safetyChecking: Boolean = false,
    onSafetyClick: () -> Unit = {},
    onSent: (SentReceipt) -> Unit,
    onDone: (SentReceipt) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    // Display metrics, not LocalConfiguration (window-bound in the
    // overlay — see BottomSheetScaffold for why that matters).
    val displayMetrics = LocalContext.current.resources.displayMetrics
    val sheetWidth = min(432f, displayMetrics.widthPixels / displayMetrics.density - 16f).dp

    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current

    var stage by remember { mutableStateOf(SendStage.Form) }
    // The recipient came from the scanner (or the paste field): the
    // sheet shows its label and short address, it is not typed here.
    val recipientAddress = recipient?.address.orEmpty()
    val recipientName = recipient?.label?.takeIf { it.isNotBlank() } ?: "Recipient"
    val recipientMessage = recipient?.message.orEmpty()
    var amount by remember { mutableStateOf("") }
    var usdMode by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }
    var confirming by remember { mutableStateOf(false) }
    var detailText by remember { mutableStateOf("") }
    var sentAddress by remember { mutableStateOf("") }
    var receipt by remember { mutableStateOf<SentReceipt?>(null) }
    var badgeCenter by remember { mutableStateOf(Offset.Zero) }

    // Form out / stage in.
    val formAlpha = remember { Animatable(1f) }
    val formShift = remember { Animatable(0f) }
    val formScale = remember { Animatable(1f) }
    val stageAlpha = remember { Animatable(0f) }
    val stageShift = remember { Animatable(14f) }
    val stageScale = remember { Animatable(0.97f) }
    val shake = remember { Animatable(0f) }

    // Success moment.
    val checkPop = remember { Animatable(0f) }
    val ringOne = remember { Animatable(0f) }
    val ringTwo = remember { Animatable(0f) }
    val burst = remember { Animatable(0f) }
    val doneIn = remember { Animatable(0f) }

    // SOL price comes from the caller; token prices are fetched
    // here (USDC/USDT pairs) only while the sheet is showing them.
    var tokenPrice by remember { mutableStateOf<Double?>(null) }
    LaunchedEffect(sendCoin.symbol, visible) {
        if (sendCoin.symbol != "SOL" && visible) {
            tokenPrice = MarketData.ticker24h(sendCoin.pair)?.price
                ?: sendMint(sendCoin.symbol)
                    ?.let { MarketData.onchainPrice(it)?.price }
        }
    }
    var lastCoinSymbol by remember { mutableStateOf(sendCoin.symbol) }
    LaunchedEffect(sendCoin.symbol) {
        if (lastCoinSymbol != sendCoin.symbol) {
            lastCoinSymbol = sendCoin.symbol
            if (visible) {
                amount = ""
                usdMode = false
                note = null
            }
        }
    }

    val price = if (sendCoin.symbol == "SOL") solUsd else tokenPrice
    val amountValue = amount.toDoubleOrNull()?.takeIf { it > 0 }
    val amountSol = when {
        amountValue == null -> null
        usdMode -> price?.let { amountValue / it }
        else -> amountValue
    }
    val validRecipient = isSolanaAddress(recipientAddress)

    val convertText = when {
        price == null -> "Price loading\u2026"
        amountSol == null -> "1 " + sendCoin.symbol + " = " + moneyText(price)
        usdMode -> "\u2248 " + trimAmount(amountSol, 6) + " " + sendCoin.symbol
        else -> "\u2248 " + moneyText(amountSol * price)
    }

    LaunchedEffect(visible, recipientAddress, recipient?.amount) {
        if (visible) {
            stage = SendStage.Form
            note = null
            sending = false
            confirming = false
            receipt = null
            // A Solana Pay link can name the amount: it starts filled.
            amount = recipient?.amount?.filter { it.isDigit() || it == '.' }.orEmpty()
            if (amount.count { it == '.' } > 1) {
                amount = amount.substringBeforeLast('.').replace(".", "") +
                    "." + amount.substringAfterLast('.')
            }
            usdMode = false
            formAlpha.snapTo(1f)
            formShift.snapTo(0f)
            formScale.snapTo(1f)
            stageAlpha.snapTo(0f)
            stageShift.snapTo(14f)
            stageScale.snapTo(0.97f)
            checkPop.snapTo(0f)
            ringOne.snapTo(0f)
            ringTwo.snapTo(0f)
            burst.snapTo(0f)
            doneIn.snapTo(0f)
            shake.snapTo(0f)
        }
    }

    fun playSuccess() {
        // Landing buzz (HTML: [40, 60, 40] as the last coins land).
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        stage = SendStage.Sent
        sending = false
        scope.launch {
            launch {
                checkPop.animateTo(
                    targetValue = 1f,
                    animationSpec = keyframes {
                        durationMillis = 720
                        0f at 0
                        0.45f at 324
                        0.68f at 490
                        0.84f at 605
                        1f at 720
                    },
                )
            }
            launch {
                ringOne.animateTo(
                    1f,
                    tween(720, easing = CubicBezierEasing(0.22f, 0.61f, 0.36f, 1f)),
                )
            }
            launch {
                delay(140)
                ringTwo.animateTo(
                    1f,
                    tween(840, easing = CubicBezierEasing(0.22f, 0.61f, 0.36f, 1f)),
                )
            }
            launch {
                burst.animateTo(
                    1f,
                    tween(620, easing = CubicBezierEasing(0.22f, 0.61f, 0.36f, 1f)),
                )
            }
            delay(200)
            doneIn.animateTo(1f, tween(340, easing = slideEase))
        }
    }

    fun kick(shake: Animatable<Float, *>) {
        scope.launch {
            shake.snapTo(0f)
            shake.animateTo(1f, tween(400))
        }
    }

    fun submit() {
        if (sending) return
        val sol = amountSol
        if (sol == null) {
            note = "Enter an amount first."
            kick(shake)
            return
        }
        if (usdMode && price == null) {
            note = "Price is still loading. Try again in a moment."
            return
        }
        if (!validRecipient) {
            note = "Enter a valid Solana address."
            return
        }
        val isSol = sendCoin.symbol == "SOL"
        val decimals = if (isSol) 9 else sendDecimals(sendCoin.symbol)
        val scale = if (isSol) SendController.LAMPORTS_PER_SOL else
            Math.pow(10.0, decimals.toDouble()).toLong()
        // BigDecimal so fractional base units are not truncated by
        // binary floating point the way (sol * scale).toLong() did.
        val lamports = runCatching {
            java.math.BigDecimal.valueOf(sol)
                .multiply(java.math.BigDecimal.valueOf(scale))
                .toBigInteger()
                .toLong()
        }.getOrElse { (sol * scale).toLong() }
        if (lamports <= 0L) {
            note = "Enter an amount first."
            kick(shake)
            return
        }
        if (isSol) {
            if (balanceLamports != null && lamports + 5_000 > balanceLamports) {
                note = "More than your " + SolanaBalance.formatSol(balanceLamports) + " balance."
                kick(shake)
                return
            }
        } else if (tokenBalanceBaseUnits != null && lamports > tokenBalanceBaseUnits) {
            note = "More than your " +
                trimAmount(tokenBalanceBaseUnits / scale.toDouble(), 6) +
                " " + sendCoin.symbol + " balance."
            kick(shake)
            return
        }

        note = null
        sending = true
        // Launch buzz as the flight starts (HTML: 30ms).
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        // The island retracts first, all the way back to its pill,
        // so the coins can flow into it.
        onSendingStart()
        val amountText = if (isSol) {
            SolanaBalance.formatSol(lamports)
        } else {
            trimAmount(sol, 6) + " " + sendCoin.symbol
        }
        detailText = if (price != null) {
            amountText + " \u00B7 " + moneyText(sol * price)
        } else {
            amountText
        }
        sentAddress = recipientAddress
        val sent = SentReceipt(address = recipientAddress, amountText = amountText)
        receipt = sent

        // Form eases out first, the stage eases in behind it.
        scope.launch {
            launch { formAlpha.animateTo(0f, tween(200)) }
            launch { formShift.animateTo(8f, tween(260, easing = slideEase)) }
            formScale.animateTo(0.985f, tween(260, easing = slideEase))
        }
        scope.launch {
            delay(110)
            stage = SendStage.Sending
            launch { stageAlpha.animateTo(1f, tween(260)) }
            launch { stageShift.animateTo(0f, tween(340, easing = slideEase)) }
            stageScale.animateTo(1f, tween(340, easing = slideEase))
        }

        // The real transfer. Nothing says "Sent" until the wallet has
        // signed it and handed back a signature.
        scope.launch {
            val started = System.currentTimeMillis()
            val result = runCatching {
                if (isSol) {
                    SendController.send(recipientAddress, lamports, network)
                } else {
                    val mint = sendMint(sendCoin.symbol)
                        ?: throw IllegalStateException("This coin cannot be sent yet.")
                    SendController.sendToken(
                        recipientAddress, lamports, mint,
                        if (sendCoin.symbol == "SOL") 9 else sendDecimals(sendCoin.symbol),
                        network,
                    )
                }
            }
            val elapsed = System.currentTimeMillis() - started
            if (elapsed < 1_500) delay(1_500 - elapsed)

            val error = result.exceptionOrNull()
            if (error != null) {
                sending = false
                stage = SendStage.Form
                stageAlpha.snapTo(0f)
                formAlpha.snapTo(1f)
                formShift.snapTo(0f)
                formScale.snapTo(1f)
                note = error.message ?: "The transfer failed."
                return@launch
            }
            onSent(sent)
            playSuccess()
        }
    }

    var sheetContentVisible by remember { mutableStateOf(false) }
    val backdropAlpha by animateFloatAsState(
            // No visual dim (owner request): transparent catcher only.
            targetValue = 0f,
            animationSpec = tween(350),
            label = "send-backdrop",
        )

    Box(modifier.fillMaxSize()) {
        // The light dim. The island draws above it, like the HTML.
        if (sheetContentVisible) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(SheetBlack.copy(alpha = backdropAlpha))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) {
                        if (!sending) onClose()
                    },
            )
        }

        // Slide up from the bottom: 500ms in, 320ms out.
        val screenHeightPx = displayMetrics.heightPixels.toFloat()
        val offset = remember { Animatable(screenHeightPx) }
        var heightPx by remember { mutableStateOf(0f) }
        // Grab-and-pull, like the HTML: while dragging, the sheet
        // follows the finger 1:1 (never upward); letting go past
        // 90dp dismisses it, anything less springs it back up.
        // `dragY` carries the finger distance so the in/out
        // animation in `offset` can hand over mid-flight.
        var dragY by remember { mutableStateOf(0f) }
        var dragActive by remember { mutableStateOf(false) }
        var slideJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
        val dismissThresholdPx = with(density) { 90.dp.toPx() }

        fun endDrag(dismiss: Boolean) {
            dragActive = false
            val from = dragY
            slideJob?.cancel()
            slideJob = scope.launch {
                offset.snapTo(from)
                dragY = 0f
                if (dismiss) {
                    // The close animation continues from here.
                    onClose()
                } else {
                    offset.animateTo(0f, tween(500, easing = slideEase))
                }
            }
        }

        LaunchedEffect(visible) {
            slideJob?.cancel()
            slideJob = launch {
                if (visible) {
                    sheetContentVisible = true
                    // Rise from exactly one sheet-height below the
                    // bottom edge (see BottomSheetScaffold).
                    val startPx = withTimeoutOrNull(300) {
                        snapshotFlow { heightPx }.first { it > 0f }
                    } ?: screenHeightPx
                    offset.snapTo(minOf(startPx, screenHeightPx))
                    offset.animateTo(0f, tween(500, easing = slideEase))
                } else {
                    offset.animateTo(
                        targetValue = if (heightPx > 0f) heightPx else screenHeightPx,
                        animationSpec = tween(320, easing = slideEase),
                    )
                    sheetContentVisible = false
                }
            }
        }

        if (sheetContentVisible) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .width(sheetWidth)
                    .graphicsLayer { translationY = offset.value + dragY }
                    .onGloballyPositioned { heightPx = it.size.height.toFloat() }
                    .clip(RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp))
                    .background(SheetBlack)
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 18.dp),
            ) {
                // The grabber: a full-width strip (a taller target
                // than the HTML's, so it is easy to catch) that the
                // sheet is pulled down by, like iOS. It follows the
                // finger only downward; past 90dp it lets go and
                // the sheet slides away, otherwise it springs back.
                // Disabled while a transfer is sending, as in the HTML.
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(28.dp)
                        .pointerInput(visible, sending) {
                            // Flick tracking: a short but fast pull
                            // dismisses too, not only the 90dp travel.
                            var velocityY = 0f
                            var lastUpTime = 0L
                            var lastDragY = 0f
                            val flickMinPx = 24.dp.toPx()
                            fun shouldDismiss(): Boolean =
                                dragY > dismissThresholdPx ||
                                    (dragY > flickMinPx && velocityY > 900f)
                            detectVerticalDragGestures(
                                onDragStart = {
                                    if (visible && !sending) {
                                        slideJob?.cancel()
                                        dragActive = true
                                        dragY = offset.value
                                        velocityY = 0f
                                        lastUpTime = 0L
                                        lastDragY = dragY
                                        scope.launch { offset.snapTo(0f) }
                                    }
                                },
                                onDragEnd = {
                                    if (dragActive) endDrag(shouldDismiss())
                                },
                                onDragCancel = {
                                    if (dragActive) endDrag(shouldDismiss())
                                },
                                onVerticalDrag = { change, dragAmount ->
                                    if (dragActive) {
                                        change.consume()
                                        dragY = (dragY + dragAmount).coerceAtLeast(0f)
                                        val now = change.uptimeMillis
                                        if (lastUpTime > 0 && now > lastUpTime) {
                                            val instant = (dragY - lastDragY) /
                                                (now - lastUpTime) * 1000f
                                            velocityY = velocityY * 0.7f + instant * 0.3f
                                        }
                                        lastUpTime = now
                                        lastDragY = dragY
                                    }
                                },
                            )
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .size(width = 40.dp, height = 5.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(SheetWhite.copy(alpha = 0.32f)),
                    )
                }
                Spacer(Modifier.height(2.dp))

                if (stage == SendStage.Form) {
                    FormContent(
                        coinSymbol = sendCoin.symbol,
                        coinName = sendCoin.name,
                        onCoinClick = onCoinClick,
                        safety = safety,
                        safetyChecking = safetyChecking,
                        onSafetyClick = onSafetyClick,
                        recipientName = recipientName,
                        recipientAddress = recipientAddress,
                        recipientMessage = recipientMessage,
                        validRecipient = validRecipient,
                        amount = amount,
                        onAmount = {
                            amount = it
                            note = null
                        },
                        usdMode = usdMode,
                        convertText = convertText,
                        onSwap = {
                            val value = amount.toDoubleOrNull()
                            if (value != null && value > 0) {
                                if (usdMode) {
                                    amount = trimAmount(value * (price ?: 1.0), 6)
                                } else if (price != null) {
                                    amount = trimAmount(value / price, 2)
                                }
                            }
                            usdMode = !usdMode
                        },
                        note = note,
                        shake = shake.value,
                        onClose = onClose,
                        onSend = { submit() },
                        modifier = Modifier.graphicsLayer {
                            alpha = formAlpha.value
                            translationY = formShift.value
                            scaleX = formScale.value
                            scaleY = formScale.value
                        },
                    )
                } else {
                    StageContent(
                        stage = stage,
                        coinSymbol = sendCoin.symbol,
                        coinName = sendCoin.name,
                        detail = detailText,
                        confirming = confirming,
                        checkPop = checkPop.value,
                        ringOne = ringOne.value,
                        ringTwo = ringTwo.value,
                        burst = burst.value,
                        doneIn = doneIn.value,
                        onDone = {
                            if (!confirming) {
                                confirming = true
                                scope.launch {
                                    delay(210)
                                    receipt?.let(onDone)
                                    onClose()
                                }
                            }
                        },
                        onBadgeCenter = { badgeCenter = it },
                        modifier = Modifier.graphicsLayer {
                            alpha = stageAlpha.value
                            translationY = stageShift.value
                            scaleX = stageScale.value
                            scaleY = stageScale.value
                        },
                    )
                }
            }
        }

        // Coins flowing up into the retracted island.
        if (stage == SendStage.Sending && badgeCenter != Offset.Zero) {
            FlyingCoins(
                start = badgeCenter,
                endY = with(density) { islandCenterY.toPx() },
                coinSymbol = sendCoin.symbol,
                coinName = sendCoin.name,
            )
        }
    }
}

private fun moneyText(value: Double): String =
    DecimalFormat("$#,##0.00", DecimalFormatSymbols(Locale.US)).format(value)

private fun trimAmount(value: Double, maxDecimals: Int): String {
    val text = DecimalFormat(
        "0." + "0".repeat(maxDecimals),
        DecimalFormatSymbols(Locale.US),
    ).format(value)
    return if (text.contains('.')) text.trimEnd('0').trimEnd('.') else text
}

@Composable
private fun FormContent(
    coinSymbol: String,
    coinName: String,
    onCoinClick: () -> Unit,
    safety: SafetyAssessment?,
    safetyChecking: Boolean,
    onSafetyClick: () -> Unit,
    recipientName: String,
    recipientAddress: String,
    recipientMessage: String,
    validRecipient: Boolean,
    amount: String,
    onAmount: (String) -> Unit,
    usdMode: Boolean,
    convertText: String,
    onSwap: () -> Unit,
    note: String?,
    shake: Float,
    onClose: () -> Unit,
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth()) {
        // Recipient from the scan: label over the short address,
        // exactly like .sheet-recipient in the HTML.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp, start = 2.dp, end = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_wallet),
                contentDescription = null,
                tint = SheetWhite,
                modifier = Modifier.size(30.dp),
            )
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = recipientName,
                    color = SheetWhite,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = TextStyle(
                        fontFamily = IslandSans,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 16.sp,
                    ),
                )
                Spacer(Modifier.height(1.dp))
                Text(
                    text = if (recipientAddress.isEmpty()) "\u2014" else shortAddr(recipientAddress),
                    color = SheetWhite.copy(alpha = 0.5f),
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

            // Wallet safety verdict for this recipient, from the same
            // check the detail face shows, as a chip on the right
            // side of the recipient row (owner request: it used to
            // be its own row below, shield before the label).
            // Tapping it puts the sheet away and shows the full check.
            if (safetyChecking || safety != null) {
                val toneColor = when (safety?.tone) {
                    "good" -> Color(0xFF7EE2A0)
                    "warn" -> Color(0xFFFFD60A)
                    "bad" -> Color(0xFFFF8A80)
                    else -> Color(0xFF8FDCFF)
                }
                val safetyText = when {
                    safety == null -> "Checking\u2026"
                    else -> {
                        val warnText = when {
                            safety.tone == "bad" -> " \u00B7 check carefully"
                            safety.verdict == "Very New" ||
                                safety.verdict == "Weak signals" ||
                                safety.verdict == "Empty" -> " \u00B7 check before sending"
                            else -> ""
                        }
                        safety.verdict + " \u00B7 " + safety.score + "/100" + warnText
                    }
                }
                Spacer(Modifier.width(10.dp))
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(toneColor.copy(alpha = 0.14f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { onSafetyClick() }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_shield),
                        contentDescription = null,
                        tint = toneColor,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = safetyText,
                        color = toneColor,
                        maxLines = 2,
                        style = TextStyle(
                            fontFamily = IslandSans,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.sp,
                            lineHeight = 15.sp,
                        ),
                        modifier = Modifier.widthIn(max = 168.dp),
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 18.dp)
                .graphicsLayer {
                    translationX = if (shake > 0f) {
                        when {
                            shake < 0.25f -> -6f * (shake / 0.25f)
                            shake < 0.5f -> -6f + 12f * ((shake - 0.25f) / 0.25f)
                            shake < 0.75f -> 6f - 9f * ((shake - 0.5f) / 0.25f)
                            else -> -3f + 3f * ((shake - 0.75f) / 0.25f)
                        }
                    } else {
                        0f
                    }
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (usdMode) {
                Text(
                    text = "$",
                    color = SheetWhite.copy(alpha = 0.55f),
                    style = TextStyle(
                        fontFamily = IslandMono,
                        fontWeight = FontWeight.Medium,
                        fontSize = 38.sp,
                        lineHeight = 38.sp,
                    ),
                )
                Spacer(Modifier.width(6.dp))
            }
            BasicTextField(
                value = amount,
                onValueChange = { input ->
                    val filtered = input.filter { it.isDigit() || it == '.' }
                    if (filtered.count { it == '.' } <= 1) onAmount(filtered)
                },
                singleLine = true,
                textStyle = TextStyle(
                    fontFamily = IslandMono,
                    fontWeight = FontWeight.Medium,
                    fontSize = 38.sp,
                    color = SheetWhite,
                    fontFeatureSettings = "tnum",
                ),
                cursorBrush = SolidColor(SheetWhite),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                decorationBox = { inner ->
                    Box {
                        if (amount.isEmpty()) {
                            Text(
                                text = "0.00",
                                color = SheetWhite.copy(alpha = 0.3f),
                                style = TextStyle(
                                    fontFamily = IslandMono,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 38.sp,
                                    fontFeatureSettings = "tnum",
                                ),
                            )
                        }
                        inner()
                    }
                },
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(12.dp))
            CoinPill(coinSymbol, coinName, onCoinClick)
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 10.dp)
                .height(34.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = convertText,
                color = SheetWhite.copy(alpha = 0.55f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = TextStyle(
                    fontFamily = IslandMono,
                    fontWeight = FontWeight.Medium,
                    fontSize = 14.5.sp,
                    fontFeatureSettings = "tnum",
                ),
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(12.dp))
            Row(
                modifier = Modifier
                    .height(34.dp)
                    .clip(RoundedCornerShape(17.dp))
                    .background(SheetWhite.copy(alpha = 0.14f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { onSwap() }
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_swap),
                    contentDescription = "Send by value instead",
                    tint = SheetWhite,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = if (usdMode) coinSymbol else "USD",
                    color = SheetWhite,
                    style = TextStyle(
                        fontFamily = IslandSans,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                    ),
                )
            }
        }

        // Payment message from a Solana Pay link, if there is one.
        if (recipientMessage.isNotBlank()) {
            Text(
                text = recipientMessage,
                color = SheetWhite.copy(alpha = 0.55f),
                style = TextStyle(
                    fontFamily = IslandSans,
                    fontWeight = FontWeight.Normal,
                    fontSize = 13.5.sp,
                    lineHeight = 20.sp,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
            )
        }

        if (note != null) {
            Text(
                text = note,
                color = SheetWarn,
                style = TextStyle(
                    fontFamily = IslandSans,
                    fontWeight = FontWeight.Normal,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                ),
                modifier = Modifier.padding(top = 10.dp),
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(width = 44.dp, height = 50.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { onClose() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_arrow_left),
                    contentDescription = "Cancel and go back",
                    tint = SheetWhite,
                    modifier = Modifier.size(28.dp),
                )
            }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(50.dp)
                    .clip(RoundedCornerShape(25.dp))
                    .background(SheetWhite)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { onSend() },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = "Send",
                    color = SheetBlack,
                    style = TextStyle(
                        fontFamily = IslandSans,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 16.sp,
                    ),
                )
                Spacer(Modifier.width(8.dp))
                Icon(
                    painter = painterResource(R.drawable.ic_send),
                    contentDescription = null,
                    tint = SheetBlack,
                    modifier = Modifier.size(25.dp),
                )
            }
        }
    }
}

@Composable
private fun CoinPill(symbol: String, name: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(SheetWhite.copy(alpha = 0.14f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { onClick() }
            .padding(start = 7.dp, end = 13.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        CoinBadge(symbol, name, 26.dp)
        Text(
            text = symbol,
            color = SheetWhite,
            style = TextStyle(
                fontFamily = IslandSans,
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.5.sp,
            ),
        )
    }
}

@Composable
private fun StageContent(
    stage: SendStage,
    coinSymbol: String,
    coinName: String,
    detail: String,
    confirming: Boolean,
    checkPop: Float,
    ringOne: Float,
    ringTwo: Float,
    burst: Float,
    doneIn: Float,
    onDone: () -> Unit,
    onBadgeCenter: (Offset) -> Unit,
    modifier: Modifier = Modifier,
) {
    val pulse by rememberInfiniteTransition(label = "coin-pulse").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            tween(900, easing = FastOutSlowInEasing),
            RepeatMode.Reverse,
        ),
        label = "coin-pulse",
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .height(292.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                // Bigger disc while sending (owner request: the
                // coins need to be big when sending); the Sent
                // check keeps the HTML's 76dp.
                .size(if (stage == SendStage.Sending) 92.dp else 76.dp)
                .onGloballyPositioned { coords ->
                    val pos = coords.positionInRoot()
                    onBadgeCenter(
                        Offset(
                            pos.x + coords.size.width / 2f,
                            pos.y + coords.size.height / 2f,
                        ),
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            if (ringOne > 0f) {
                Canvas(Modifier.fillMaxSize()) {
                    val scale = 0.78f + 0.84f * ringOne
                    drawCircle(
                        color = Color(0xFF30D158).copy(alpha = 0.65f * (1f - ringOne)),
                        radius = size.minDimension / 2f * scale,
                        style = Stroke(width = 2.dp.toPx()),
                    )
                }
            }
            if (ringTwo > 0f) {
                Canvas(Modifier.fillMaxSize()) {
                    val scale = 0.78f + 0.84f * ringTwo
                    drawCircle(
                        color = SheetWhite.copy(alpha = 0.4f * (1f - ringTwo)),
                        radius = size.minDimension / 2f * scale,
                        style = Stroke(width = 2.dp.toPx()),
                    )
                }
            }
            if (burst > 0f) {
                Burst(progress = burst)
            }

            if (stage == SendStage.Sending) {
                val scale = 0.97f + 0.07f * pulse
                Box(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            rotationZ = -3f + 6f * pulse
                        }
                        .clip(CircleShape)
                        .background(SheetWhite.copy(alpha = 0.08f)),
                    contentAlignment = Alignment.Center,
                ) {
                    // The real logo of the coin being sent (owner
                    // request), not a hardcoded Solana mark; the
                    // drawn fallback shows only until it downloads.
                    CoinBadge(coinSymbol, coinName, 92.dp)
                }
            }

            if (checkPop > 0f) {
                val checkScale = when {
                    checkPop < 0.45f -> 0.3f + 0.84f * (checkPop / 0.45f)
                    checkPop < 0.68f -> 1.14f - 0.19f * ((checkPop - 0.45f) / 0.23f)
                    checkPop < 0.84f -> 0.95f + 0.09f * ((checkPop - 0.68f) / 0.16f)
                    else -> 1.04f - 0.04f * ((checkPop - 0.84f) / 0.16f)
                }
                val rotation = when {
                    checkPop < 0.45f -> -14f + 18f * (checkPop / 0.45f)
                    checkPop < 0.68f -> 4f - 6f * ((checkPop - 0.45f) / 0.23f)
                    checkPop < 0.84f -> -2f + 3f * ((checkPop - 0.68f) / 0.16f)
                    else -> 1f - 1f * ((checkPop - 0.84f) / 0.16f)
                }
                Box(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = checkScale
                            scaleY = checkScale
                            rotationZ = rotation
                            alpha = min(1f, checkPop / 0.45f)
                        }
                        .clip(CircleShape)
                        .background(SheetGreen),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_tick),
                        contentDescription = null,
                        tint = SheetBlack,
                        modifier = Modifier.size(38.dp),
                    )
                }
            }
        }

        Text(
            text = if (stage == SendStage.Sent) "Sent" else "Sending",
            color = SheetWhite,
            style = TextStyle(
                fontFamily = IslandSans,
                fontWeight = FontWeight.SemiBold,
                fontSize = 20.sp,
                lineHeight = 26.sp,
            ),
            modifier = Modifier.padding(top = 16.dp),
        )
        Text(
            text = detail,
            color = SheetWhite.copy(alpha = 0.6f),
            textAlign = TextAlign.Center,
            style = TextStyle(
                fontFamily = IslandSans,
                fontWeight = FontWeight.Normal,
                fontSize = 14.5.sp,
                lineHeight = 20.sp,
            ),
            modifier = Modifier.padding(top = 5.dp),
        )

        if (stage == SendStage.Sent) {
            Row(
                modifier = Modifier
                    .padding(top = 20.dp)
                    .fillMaxWidth()
                    .height(50.dp)
                    .graphicsLayer {
                        alpha = doneIn
                        translationY = (1f - doneIn) * 14f
                        val target = 0.965f + 0.035f * doneIn
                        scaleX = target
                        scaleY = target
                    }
                    .clip(RoundedCornerShape(25.dp))
                    .background(if (confirming) SheetGreen else SheetWhite)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { onDone() },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = "Done",
                    color = SheetBlack,
                    style = TextStyle(
                        fontFamily = IslandSans,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 16.sp,
                    ),
                )
                Spacer(Modifier.width(8.dp))
                Icon(
                    painter = painterResource(R.drawable.ic_check_circle),
                    contentDescription = null,
                    tint = SheetBlack,
                    modifier = Modifier.size(26.dp),
                )
            }
        }
    }
}

@Composable
private fun Burst(progress: Float) {
    Canvas(Modifier.size(76.dp)) {
        val distances = listOf(64f, 56f, 66f, 57f, 65f, 58f, 66f, 56f, 64f, 57f)
        val delays = listOf(0f, 0.03f, 0.06f, 0.02f, 0.05f, 0.01f, 0.04f, 0.07f, 0.03f, 0.06f)
        val center = Offset(size.width / 2f, size.height / 2f)
        for (index in 0 until 10) {
            val angle = index * 36f
            val local = ((progress - delays[index] * 0.16f) / 0.94f).coerceIn(0f, 1f)
            if (local <= 0f) continue
            val eased = 1f - (1f - local) * (1f - local)
            val distance = 30f + (distances[index] - 30f) * eased
            val alpha = if (local < 0.22f) local / 0.22f else 1f - (local - 0.22f) / 0.78f
            val rad = Math.toRadians(angle.toDouble())
            val x = center.x + sin(rad).toFloat() * distance
            val y = center.y - Math.cos(rad).toFloat() * distance
            val color = when {
                index % 3 == 2 -> Color.White
                index % 3 == 0 -> Color(0xFF7EE2A8)
                else -> SheetGreen
            }
            drawRoundRect(
                color = color.copy(alpha = (alpha * 0.9f).coerceIn(0f, 1f)),
                topLeft = Offset(x - 2.5f, y - 5.5f),
                size = Size(5f, 11f),
                cornerRadius = CornerRadius(3f, 3f),
            )
        }
    }
}

/**
 * The coins flowing up from the sheet into the retracted pill, in a
 * river wave: left, right, left, right. Each coin is the real logo
 * of the coin being sent (owner request: big coins, real logo),
 * via [CoinBadge]; the drawn mark shows only until the logo has
 * downloaded. Diverges from the HTML's drawn discs.
 */
@Composable
private fun FlyingCoins(start: Offset, endY: Float, coinSymbol: String, coinName: String) {
    val journey = remember { Animatable(0f) }
    LaunchedEffect(start, endY) {
        journey.snapTo(0f)
        journey.animateTo(1f, tween(durationMillis = 1_100, easing = LinearEasing))
    }
    val density = LocalDensity.current
    val startXDp = with(density) { start.x.toDp().value }
    val startYDp = with(density) { start.y.toDp().value }
    val endYDp = with(density) { endY.toDp().value }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val endXDp = maxWidth.value / 2f
        val ampDp = min(80f, maxWidth.value * 0.22f)
        for (i in 0 until 9) {
            val lag = i * 0.045f
            val p = ((journey.value - lag) / 0.64f).coerceIn(0f, 1f)
            if (p <= 0f || p >= 1f) continue
            val side = if (i % 2 == 0) 1f else -1f
            val wave = sin(p * Math.PI).toFloat()
            val x = startXDp + (endXDp - startXDp) * p + wave * ampDp * side
            val y = startYDp + (endYDp - startYDp) * p - wave * ampDp * 0.35f
            // Big logo coins in flight (owner request): a wide disc
            // that only shrinks a little as it lands in the pill.
            val diameterDp = 38f * (1f - p * 0.30f)
            Box(
                Modifier
                    .offset(x = (x - diameterDp / 2f).dp, y = (y - diameterDp / 2f).dp)
                    .graphicsLayer { rotationZ = wave * 24f * side },
            ) {
                CoinBadge(coinSymbol, coinName, diameterDp.dp)
            }
        }
    }
}
