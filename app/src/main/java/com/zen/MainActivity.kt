package com.zen

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.zen.island.IslandSans
import com.zen.island.ZenIsland
import com.zen.overlay.OverlayController
import com.zen.ui.theme.ZenTheme
import com.zen.island.AlertStore
import com.zen.island.IslandPrefs
import com.zen.island.MorePrefs
import com.zen.wallet.NetworkPrefs
import com.zen.wallet.SendController
import com.solanamobile.seekerconnect.compose.SeekerConnectDialogs

internal val ZenBlue = Color(0xFF2391FF)
internal val ZenBg = Color(0xFFF7F7F7)
internal val ZenInk = Color(0xFF0A0A0A)

/**
 * Top padding equal to the status-bar height, kept stable while
 * the island hides the status bar in-app (owner request: the bar
 * — network label included — must never sit over the island,
 * closed or open, but hiding it must not shift page content up).
 * Pages pad by this value instead of the live top inset, so the
 * layout does not move when the bar hides or transiently returns.
 * Seeded from the system `status_bar_height` dimen so it is right
 * even on a screen first composed while the bar is already hidden.
 */
@Composable
internal fun stableStatusBarTopPadding(): Dp {
    val density = LocalDensity.current
    val context = LocalContext.current
    val currentPx = WindowInsets.statusBars.getTop(density)
    val dimenPx = remember(context) {
        val resId = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        if (resId > 0) {
            context.resources.getDimensionPixelSize(resId)
        } else {
            (24f * density.density).toInt()
        }
    }
    var maxPx by remember { mutableIntStateOf(maxOf(currentPx, dimenPx)) }
    LaunchedEffect(currentPx) {
        if (currentPx > maxPx) maxPx = currentPx
    }
    return with(density) { maxPx.toDp() }
}

/**
 * Hides the status bar's network icons system-wide via the
 * `icon_blacklist` secure setting (owner request: clock and
 * battery always visible, network stuff gone). Slot names vary
 * by device; unknown entries are simply ignored by SystemUI.
 * Existing blacklist entries are preserved, except clock/battery
 * which are always un-hidden. Needs WRITE_SECURE_SETTINGS granted
 * once via adb (`pm grant`) — without it the write fails quietly
 * and the status bar is left exactly as it was. Note this affects
 * every app's status bar, not just Zen's.
 */
internal object StatusBarIcons {

    private val NETWORK_SLOTS = listOf("mobile", "wifi", "volte", "vowifi", "ims")

    fun applyNetworkHidden(context: android.content.Context) {
        try {
            val resolver = context.contentResolver
            val existing = Settings.Secure.getString(resolver, "icon_blacklist")
            val kept = existing
                ?.split(',')
                ?.map { it.trim() }
                ?.filter { entry ->
                    entry.isNotEmpty() && entry != "clock" && entry != "battery" &&
                        entry !in NETWORK_SLOTS
                }
                .orEmpty()
            val merged = (kept + NETWORK_SLOTS).distinct()
            if (merged.joinToString(",") != existing) {
                Settings.Secure.putString(
                    resolver,
                    "icon_blacklist",
                    merged.joinToString(","),
                )
            }
        } catch (e: Exception) {
            // Permission not granted yet (or OEM blocked the read):
            // leave the status bar untouched.
        }
    }
}

private enum class AppScreen { Wallet, EverywherePrompt, Home }

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Light page background, so system bar icons must be dark.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )

        // Hide the network icons in the status bar (clock/battery
        // stay). No-ops until WRITE_SECURE_SETTINGS is adb-granted.
        StatusBarIcons.applyNetworkHidden(this)

        // The island always lives in the overlay window when the
        // Display-over-apps permission is granted (owner request:
        // island above the status bar, so network/status labels can
        // never cover it). The overlay window is the one island on
        // screen; the in-app copy stands down while it runs. Turning
        // the Island-everywhere toggle off stops it for this session
        // only — next launch brings it back. Without the permission
        // the in-app island takes over as before.
        if (Settings.canDrawOverlays(this)) {
            runCatching { OverlayController.start(this) }
        }

        NetworkPrefs.load(this)
        IslandPrefs.load(this)
        MorePrefs.load(this)
        AlertStore.load(this)

        // The wallet launches from this activity when a transfer has
        // to be signed.
        SendController.host = this

        setContent {
            ZenTheme {
                val viewModel: MainViewModel = viewModel()
                val state by viewModel.uiState.collectAsStateWithLifecycle()
                var screen by rememberSaveable { mutableStateOf(AppScreen.Wallet) }
                // One-time Island-everywhere ask right after the
                // first wallet connect (Turn on / Skip).
                var everywherePromptSeen by remember {
                    mutableStateOf(
                        this@MainActivity.getSharedPreferences("zen_onboarding", MODE_PRIVATE)
                            .getBoolean("everywhereSeen", false),
                    )
                }
                fun markEverywherePromptSeen() {
                    this@MainActivity.getSharedPreferences("zen_onboarding", MODE_PRIVATE)
                        .edit().putBoolean("everywhereSeen", true).commit()
                    everywherePromptSeen = true
                }

                // Connecting (or a restored session) opens the main
                // page straight away; disconnecting leaves you there.
                // First connect detours via the everywhere prompt.
                LaunchedEffect(state.address) {
                    if (state.address != null && screen == AppScreen.Wallet) {
                        screen = if (everywherePromptSeen) {
                            AppScreen.Home
                        } else {
                            AppScreen.EverywherePrompt
                        }
                    }
                }

                val context = this@MainActivity
                // Stand the in-app island down from the FIRST frame
                // when the overlay will run (permission granted ->
                // service started in onCreate, above): waiting for
                // the service to report running composed BOTH
                // islands for a few frames, overlapping offset
                // copies whose contents spilled outside the pill
                // (owner screenshot). The flow takes over only once
                // it has reported true at least once this process,
                // so a later stop still hands back to the in-app copy.
                var overlayRunning by remember {
                    mutableStateOf(OverlayController.canDrawOverlays(context))
                }
                var overlaySawRunning by remember { mutableStateOf(false) }
                LaunchedEffect(Unit) {
                    OverlayController.running.collect { running ->
                        if (running) {
                            overlaySawRunning = true
                            overlayRunning = true
                        } else if (overlaySawRunning) {
                            overlayRunning = false
                        }
                    }
                }
                val overlayPermissionLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.StartActivityForResult(),
                ) {
                    if (Settings.canDrawOverlays(context)) {
                        OverlayController.start(context)
                    }
                }
                val toggleOverlay: (Boolean) -> Unit = remember(context) {
                    { enabled ->
                        if (enabled) {
                            if (Settings.canDrawOverlays(context)) {
                                OverlayController.start(context)
                            } else {
                                overlayPermissionLauncher.launch(
                                    Intent(
                                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                        Uri.parse("package:${context.packageName}"),
                                    ),
                                )
                            }
                        } else {
                            OverlayController.stop(context)
                        }
                    }
                }

                Box(modifier = Modifier.fillMaxSize()) {
                    when (screen) {
                        AppScreen.Wallet -> WalletScreen(
                            state = state,
                            onConnect = { viewModel.connect(this@MainActivity) },
                            modifier = Modifier.fillMaxSize(),
                        )

                        AppScreen.EverywherePrompt -> EverywherePromptScreen(
                            onTurnOn = {
                                toggleOverlay(true)
                                markEverywherePromptSeen()
                                screen = AppScreen.Home
                            },
                            onSkip = {
                                markEverywherePromptSeen()
                                screen = AppScreen.Home
                            },
                            modifier = Modifier.fillMaxSize(),
                        )

                        AppScreen.Home -> HomeScreen(
                            state = state,
                            onConnect = { viewModel.connect(this@MainActivity) },
                            onDisconnect = { viewModel.disconnect() },
                            modifier = Modifier.fillMaxSize(),
                            overlayEnabled = overlayRunning,
                            onToggleOverlay = toggleOverlay,
                        )
                    }
                    // When the overlay is alive it is the one island on
                    // screen; otherwise the in-app copy takes over.
                    if (!overlayRunning) {
                        ZenIsland(modifier = Modifier.fillMaxSize())
                    }
                    SeekerConnectDialogs(viewModel.dialogs)
                }
            }
        }
    }

    override fun onDestroy() {
        if (SendController.host === this) SendController.host = null
        super.onDestroy()
    }
}

/**
 * The gate: nothing but connect, until a wallet is attached.
 * Everything else (status, disconnect, island-everywhere) lives on
 * the main page, which opens the moment a wallet connects.
 *
 * Minimal by design: one huge lowercase wordmark centered on
 * the screen, no subtitle, no network toggle (owner request) —
 * the chain is whatever [NetworkPrefs] holds (Mainnet default,
 * switchable from the home header after connecting) — and the
 * connect button sitting under the wordmark in the same
 * centered group (equal flexible space above and below).
 */
@Composable
fun WalletScreen(
    state: WalletUiState,
    onConnect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Width-driven wordmark: the font size is derived from the
    // screen width (minus the 24dp page padding on both sides)
    // so "zen" always fills the maximum available width on any
    // device. Its height follows the size — the text's
    // lineHeight below equals the font size, so a wider screen
    // gets a proportionally taller wordmark. The three letters
    // are roughly 1.62em wide in Inter at the tight tracking
    // below, hence the divisor.
    val wordmarkSize = ((LocalConfiguration.current.screenWidthDp - 48f) / 1.62f)
        .coerceIn(120f, 520f)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ZenBg),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = stableStatusBarTopPadding())
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(horizontal = 24.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.weight(0.6f))
            Text(
                text = "zen",
                maxLines = 1,
                softWrap = false,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
                style = androidx.compose.ui.text.TextStyle(
                    fontFamily = IslandSans,
                    fontSize = wordmarkSize.sp,
                    lineHeight = wordmarkSize.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-wordmarkSize * 0.04f).sp,
                ),
                color = ZenInk,
            )
            state.message?.let {
                Spacer(Modifier.height(16.dp))
                Text(
                    text = it,
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodySmall,
                    color = ZenInk.copy(alpha = 0.6f),
                )
            }
            // Large empty gap between the wordmark and the button,
            // proportional to the screen (weight 3 of the 4.2 total
            // flexible space) so it grows on tall phones but can
            // never push the button off-screen on short ones.
            Spacer(Modifier.weight(3f))

            // No chain toggle here (owner request): no toggle on
            // the gate; chain is picked on the home header after
            // connecting.
            ZenConnectButton(
                onClick = onConnect,
                enabled = !state.isLoading,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.weight(0.6f))
        }
    }
}

/**
 * Shown once, right after the first wallet connect: offer the
 * everywhere island (Turn on) or skip it for good.
 */
@Composable
fun EverywherePromptScreen(
    onTurnOn: () -> Unit,
    onSkip: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ZenBg),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = stableStatusBarTopPadding())
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.weight(1f))
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .clip(CircleShape)
                    .background(Color.Black),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_island_pill),
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(36.dp),
                )
            }
            Spacer(Modifier.height(20.dp))
            Text(
                text = "Island everywhere",
                textAlign = TextAlign.Center,
                style = androidx.compose.ui.text.TextStyle(
                    fontFamily = IslandSans,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 26.sp,
                ),
                color = ZenInk,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = "Show your Zen island over other apps —\nbalance, chart, trades and news,\nalways up top.",
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodyMedium,
                color = ZenInk.copy(alpha = 0.6f),
            )
            Spacer(Modifier.height(24.dp))
            // Three steps to turn it on.
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                listOf(
                    "Tap “Turn on” below",
                    "Allow “Display over other apps” when Android asks",
                    "Your island now shows at the top of any app",
                ).forEachIndexed { index, step ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(26.dp)
                                .clip(CircleShape)
                                .background(Color.Black),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "${index + 1}",
                                color = Color.White,
                                style = TextStyle(
                                    fontFamily = IslandSans,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.sp,
                                ),
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = step,
                            style = MaterialTheme.typography.bodyMedium,
                            color = ZenInk.copy(alpha = 0.8f),
                        )
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .clip(RoundedCornerShape(27.dp))
                    .background(Color.Black)
                    .clickable { onTurnOn() },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "Turn on",
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = onSkip) {
                Text(
                    text = "Skip",
                    color = ZenInk.copy(alpha = 0.55f),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
fun ZenConnectButton(
    onClick: () -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(56.dp),
        shape = RoundedCornerShape(28.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = Color.Black,
            contentColor = Color.White,
            disabledContainerColor = Color.Black.copy(alpha = 0.35f),
            disabledContentColor = Color.White.copy(alpha = 0.7f),
        ),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                painter = painterResource(R.drawable.ic_zen_mark),
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(22.dp),
            )
            Spacer(Modifier.width(12.dp))
            Text(
                text = "Connect wallet",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
fun WalletScreenDisconnectedPreview() {
    ZenTheme {
        WalletScreen(
            state = WalletUiState(),
            onConnect = {},
        )
    }
}

@Preview(showBackground = true)
@Composable
fun WalletScreenConnectedPreview() {
    ZenTheme {
        WalletScreen(
            state = WalletUiState(address = "Ho5vmods3ZvjAegHJ8mZTnDa1zbp2Rw4HDNy8Ni2bjfU"),
            onConnect = {},
        )
    }
}
