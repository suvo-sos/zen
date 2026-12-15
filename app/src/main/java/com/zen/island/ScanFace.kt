package com.zen.island

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.os.SystemClock
import android.view.ViewGroup
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.zen.R
import kotlinx.coroutines.delay
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

private val StageBackground = Color(0xFF101114)
private val ScanGreen = Color(0xFF30D158)
private val ScanWhite = Color.White
private val ScanRed = Color(0xFFFF453A)

/**
 * The Send scanner, the third expanded island face in index.html.
 *
 * The live camera fills the whole island edge to edge; the scan
 * frame with its four corners and the green sweep line sits in the
 * middle. A paste-address pill waits in the bottom-left corner for
 * when there is no QR to point at, and the back arrow sits in the
 * bottom-right.
 *
 * Reading a code (or pasting an address) hands the parsed result up;
 * the island then puts the scanner away and the Send sheet opens.
 */
@Composable
internal fun ScanFace(
    active: Boolean,
    onBack: () -> Unit,
    onScanned: (ScanResult) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var granted by remember { mutableStateOf(context.hasCamera()) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var pasteOpen by remember { mutableStateOf(false) }
    var pasteText by remember { mutableStateOf("") }
    var readingClipboard by remember { mutableStateOf(false) }
    var askedThisOpen by remember { mutableStateOf(false) }

    // Permission can be granted from the system dialog or from
    // Settings while the scan face is up; re-check on every resume.
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) granted = context.hasCamera()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun requestCamera() {
        val activity = context.findActivity()
        if (activity != null) {
            ActivityCompat.requestPermissions(
                activity,
                arrayOf(Manifest.permission.CAMERA),
                CAMERA_REQUEST,
            )
        } else {
            // Overlay island: no activity to ask from, so the
            // transparent permission activity asks instead.
            context.startActivity(
                android.content.Intent(context, com.zen.CameraPermissionActivity::class.java)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    LaunchedEffect(active) {
        if (active) {
            cameraError = null
            granted = context.hasCamera()
            if (!granted && !askedThisOpen) {
                askedThisOpen = true
                requestCamera()
            }
        }
    }

    // In the overlay there is no resume event to notice the grant
    // (the service stays resumed), so keep re-checking while ungranted.
    LaunchedEffect(active, granted) {
        while (active && !granted) {
            delay(800)
            granted = context.hasCamera()
        }
    }

    fun deliver(text: String) {
        val parsed = parseScanned(text)
        if (!parsed.hasAddress) {
            pasteOpen = true
            pasteText = text.take(240)
            return
        }
        haptics.performHapticFeedback(
            androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress,
        )
        onScanned(parsed)
    }

    fun readClipboardAndPaste() {
        if (readingClipboard) return
        readingClipboard = true
        val text = context.readClipboard()
        if (text != null && parseScanned(text).hasAddress) {
            readingClipboard = false
            deliver(text)
        } else {
            readingClipboard = false
            pasteOpen = true
            pasteText = text?.trim()?.take(240).orEmpty()
        }
    }

    val status = if (!pasteOpen) pasteStatusFor(pasteText) else PasteStatus.Waiting

    Box(modifier.fillMaxSize().background(StageBackground)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 16.dp, end = 16.dp, top = 32.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Camera card in the place of Receive's QR card.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(RoundedCornerShape(26.dp))
                    .background(Color(0xFF101114)),
            ) {
                if (granted) {
                    CameraPreview(
                        active = active && !pasteOpen,
                        attempt = attempt,
                        onQr = { text -> deliver(text) },
                        onError = { cameraError = it },
                        modifier = Modifier.fillMaxSize(),
                    )
                }

                // Scan frame + sweep line, only while the preview is live.
                if (granted && cameraError == null && !pasteOpen) {
                    ScanFrame(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .size(196.dp),
                    )
                }

                // Camera status cover: starting, permission, or a failure.
                if (!granted || cameraError != null) {
                    ScanStatus(
                        title = if (!granted) "Starting camera\u2026" else "Camera unavailable",
                        sub = when {
                            !granted -> "Allow camera access if your device asks."
                            else -> cameraError ?: "The camera could not start."
                        },
                        action = if (!granted) "Allow camera" else "Try again",
                        onAction = {
                            if (!granted) {
                                requestCamera()
                            } else {
                                cameraError = null
                                attempt += 1
                            }
                        },
                    )
                }
            }

            if (!pasteOpen) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    // Paste-address pill, styled like Receive's bottom pill.
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .clip(RoundedCornerShape(24.dp))
                            .background(Color.White.copy(alpha = 0.14f))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) { readClipboardAndPaste() }
                            .padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_clipboard),
                            contentDescription = null,
                            tint = ScanWhite,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = if (readingClipboard) "Reading clipboard\u2026" else "Paste address",
                            color = ScanWhite,
                            style = TextStyle(
                                fontFamily = IslandSans,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.5.sp,
                            ),
                        )
                    }

                    // Back to the wallet, same button as Receive.
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF2C2C2E).copy(alpha = 0.9f))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) { onBack() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_arrow_left),
                            contentDescription = "Back to wallet",
                            tint = ScanWhite,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
            }
        }

        if (pasteOpen) {
            PasteOverlay(
                text = pasteText,
                onText = { pasteText = it },
                onCancel = {
                    pasteOpen = false
                    pasteText = ""
                },
                onDetected = { deliver(it) },
            )
        }
    }
}

/**
 * The camera preview with QR decoding.
 *
 * Frames go to ML Kit at most every 200ms; the first code read
 * disarms the decoder so a burst of frames cannot open the sheet
 * twice.
 */
@Composable
private fun CameraPreview(
    active: Boolean,
    attempt: Int,
    onQr: (String) -> Unit,
    onError: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentOnQr by rememberUpdatedState(onQr)
    val currentOnError by rememberUpdatedState(onError)

    val previewView = remember {
        PreviewView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            setBackgroundColor(0xFF101114.toInt())
        }
    }
    val executor = remember { Executors.newSingleThreadExecutor() }
    val scanner = remember {
        BarcodeScanning.getClient(
            BarcodeScannerOptions.Builder()
                .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                .build(),
        )
    }
    val armed = remember { AtomicBoolean(true) }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { scanner.close() }
            executor.shutdown()
        }
    }

    DisposableEffect(active, attempt) {
        if (!active) {
            return@DisposableEffect onDispose { }
        }
        armed.set(true)
        var provider: ProcessCameraProvider? = null
        var cancelled = false

        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            if (cancelled) return@addListener
            try {
                val cameraProvider = future.get()
                provider = cameraProvider
                val preview = Preview.Builder().build().also {
                    it.surfaceProvider = previewView.surfaceProvider
                }
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                analysis.setAnalyzer(
                    executor,
                    QrAnalyzer(scanner, armed) { text -> currentOnQr(text) },
                )
                cameraProvider.unbindAll()
                cameraProvider.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    analysis,
                )
            } catch (e: Exception) {
                currentOnError(e.message ?: "The camera could not start.")
            }
        }, ContextCompat.getMainExecutor(context))

        onDispose {
            cancelled = true
            armed.set(false)
            runCatching { provider?.unbindAll() }
        }
    }

    AndroidView(
        factory = { previewView },
        modifier = modifier,
    )
}

private class QrAnalyzer(
    private val scanner: com.google.mlkit.vision.barcode.BarcodeScanner,
    private val armed: AtomicBoolean,
    private val onQr: (String) -> Unit,
) : ImageAnalysis.Analyzer {

    private var lastAttempt = 0L

    @androidx.camera.core.ExperimentalGetImage
    override fun analyze(image: ImageProxy) {
        val media = image.image
        val now = SystemClock.elapsedRealtime()
        if (media == null || !armed.get() || now - lastAttempt < 200L) {
            image.close()
            return
        }
        lastAttempt = now
        try {
            val input = InputImage.fromMediaImage(media, image.imageInfo.rotationDegrees)
            scanner.process(input)
                .addOnSuccessListener { barcodes ->
                    val text = barcodes.firstOrNull { it.rawValue != null }?.rawValue
                    if (text != null && armed.compareAndSet(true, false)) onQr(text)
                }
                .addOnCompleteListener { image.close() }
        } catch (e: Exception) {
            image.close()
        }
    }
}

@Composable
private fun ScanFrame(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "scan-sweep")
    val sweep by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1_900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "scan-sweep",
    )

    Box(modifier) {
        Box(
            Modifier
                .fillMaxSize()
                .drawBehind {
                    val w = 3.dp.toPx()
                    val corner = 28.dp.toPx()
                    val radius = 12.dp.toPx()
                    val stroke = Stroke(width = w)
                    val paths = listOf(
                        Path().apply {
                            moveTo(0f, corner)
                            lineTo(0f, radius)
                            quadraticTo(0f, 0f, radius, 0f)
                            lineTo(corner, 0f)
                        },
                        Path().apply {
                            moveTo(size.width - corner, 0f)
                            lineTo(size.width - radius, 0f)
                            quadraticTo(size.width, 0f, size.width, radius)
                            lineTo(size.width, corner)
                        },
                        Path().apply {
                            moveTo(0f, size.height - corner)
                            lineTo(0f, size.height - radius)
                            quadraticTo(0f, size.height, radius, size.height)
                            lineTo(corner, size.height)
                        },
                        Path().apply {
                            moveTo(size.width - corner, size.height)
                            lineTo(size.width - radius, size.height)
                            quadraticTo(size.width, size.height, size.width, size.height - radius)
                            lineTo(size.width, size.height - corner)
                        },
                    )
                    paths.forEach { drawPath(it, color = ScanWhite, style = stroke) }
                },
        )
        Box(
            modifier = Modifier
                .offset {
                    IntOffset(
                        x = 10.dp.roundToPx(),
                        y = 10.dp.roundToPx() + (174.dp.roundToPx() * sweep).toInt(),
                    )
                }
                .width(176.dp)
                .height(2.dp)
                .clip(RoundedCornerShape(1.dp))
                .background(ScanGreen),
        )
    }
}

@Composable
private fun ScanStatus(
    title: String,
    sub: String,
    action: String?,
    onAction: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0A0A0C).copy(alpha = 0.88f)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_scan),
                contentDescription = null,
                tint = ScanWhite,
                modifier = Modifier.size(40.dp),
            )
            Text(
                text = title,
                color = ScanWhite,
                textAlign = TextAlign.Center,
                style = TextStyle(
                    fontFamily = IslandSans,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 17.sp,
                ),
            )
            Text(
                text = sub,
                color = ScanWhite.copy(alpha = 0.62f),
                textAlign = TextAlign.Center,
                style = TextStyle(
                    fontFamily = IslandSans,
                    fontWeight = FontWeight.Normal,
                    fontSize = 13.5.sp,
                    lineHeight = 19.sp,
                ),
                modifier = Modifier.width(260.dp),
            )
            if (action != null) {
                Row(
                    modifier = Modifier
                        .padding(top = 4.dp)
                        .height(38.dp)
                        .clip(RoundedCornerShape(19.dp))
                        .background(ScanWhite)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { onAction() }
                        .padding(horizontal = 18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_refresh),
                        contentDescription = null,
                        tint = Color.Black,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = action,
                        color = Color.Black,
                        style = TextStyle(
                            fontFamily = IslandSans,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 15.sp,
                        ),
                    )
                }
            }
        }
    }
}

/**
 * The paste-address fallback, exactly like the HTML: a field that
 * turns green the moment a real address is in it, says why when it
 * is not, and opens the wallet on its own after the short green
 * flash — no confirm button.
 */
@Composable
private fun PasteOverlay(
    text: String,
    onText: (String) -> Unit,
    onCancel: () -> Unit,
    onDetected: (String) -> Unit,
) {
    val status = pasteStatusFor(text)
    val parsed = remember(text) { parseScanned(text) }
    val focusRequester = remember { FocusRequester() }
    val detected = status == PasteStatus.Detected && parsed.address != null

    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    // The green flash is the confirmation; then the wallet opens.
    LaunchedEffect(text) {
        val address = parsed.address
        if (detected && address != null) {
            delay(220)
            onDetected(text)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0A0A0C).copy(alpha = 0.94f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "Paste address",
                color = ScanWhite,
                style = TextStyle(
                    fontFamily = IslandSans,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 17.sp,
                ),
            )
            val border = when (status) {
                PasteStatus.Detected -> ScanGreen.copy(alpha = 0.85f)
                PasteStatus.Invalid -> ScanRed.copy(alpha = 0.7f)
                else -> Color.Transparent
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(
                        if (status == PasteStatus.Detected) {
                            ScanGreen.copy(alpha = 0.12f)
                        } else {
                            ScanWhite.copy(alpha = 0.10f)
                        },
                    )
                    .border(1.5.dp, border, RoundedCornerShape(16.dp))
                    .padding(14.dp),
            ) {
                if (text.isEmpty()) {
                    Text(
                        text = "Solana address or link",
                        color = ScanWhite.copy(alpha = 0.4f),
                        style = TextStyle(
                            fontFamily = IslandMono,
                            fontWeight = FontWeight.Medium,
                            fontSize = 15.sp,
                        ),
                    )
                }
                BasicTextField(
                    value = text,
                    onValueChange = onText,
                    textStyle = TextStyle(
                        fontFamily = IslandMono,
                        fontWeight = FontWeight.Medium,
                        fontSize = 15.sp,
                        color = ScanWhite,
                    ),
                    cursorBrush = SolidColor(ScanWhite),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester),
                )
            }

            Row(
                modifier = Modifier.padding(top = 0.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                if (status == PasteStatus.Detected) {
                    Icon(
                        painter = painterResource(R.drawable.ic_tick),
                        contentDescription = null,
                        tint = ScanGreen,
                        modifier = Modifier.size(17.dp),
                    )
                }
                Text(
                    text = when (status) {
                        PasteStatus.Waiting -> "Waiting for an address\u2026"
                        PasteStatus.Detected ->
                            "Detected " + (parsed.address?.let(::shortAddr) ?: "") +
                                " \u2014 opening wallet\u2026"
                        PasteStatus.Short ->
                            "That looks short \u2014 a Solana address is 32\u201344 characters."
                        PasteStatus.Invalid -> "No Solana address found in that text."
                    },
                    color = when (status) {
                        PasteStatus.Detected -> ScanGreen
                        PasteStatus.Invalid -> Color(0xFFFF6961)
                        else -> ScanWhite.copy(alpha = 0.55f)
                    },
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    style = TextStyle(
                        fontFamily = IslandSans,
                        fontWeight = FontWeight.Normal,
                        fontSize = 13.5.sp,
                        lineHeight = 19.sp,
                    ),
                )
            }

            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { onCancel() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_arrow_left),
                    contentDescription = "Back to scanner",
                    tint = ScanWhite,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
    }
}

private fun Context.hasCamera(): Boolean =
    ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
        PackageManager.PERMISSION_GRANTED

private fun Context.readClipboard(): String? {
    val manager = getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
        ?: return null
    val clip = manager.primaryClip ?: return null
    if (clip.itemCount == 0) return null
    return clip.getItemAt(0).coerceToText(this)?.toString()
}

private fun Context.findActivity(): Activity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return current as? Activity
}

private const val CAMERA_REQUEST = 8123
