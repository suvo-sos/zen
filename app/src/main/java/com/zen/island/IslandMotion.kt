package com.zen.island

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import kotlin.math.abs
import kotlin.math.ceil

/**
 * The island's spring engine, ported from the HTML's rAF loop.
 *
 * Width and height share ONE spring spec per direction (owner:
 * different ω for each read as the pill "snaking" open): opening
 * is critically damped (ω 13.5, ζ 1.0, no overshoot), closing a
 * touch quicker (ω 17, ζ 1.0). Content shifts are small (3dp)
 * and near-simultaneous, so nothing slides in sequence. A third
 * spring of the same
 * family — the view spring — flips the expanded face between the
 * wallet and the QR, blending their heights so closing straight
 * from the QR retracts to the pill without passing through the
 * wallet card. Position and velocity carry over when a target
 * flips mid-flight, so a reversal never restarts an easing curve.
 *
 * Integration is in fixed 1/240s substeps, capped at 1/30s per
 * frame, so motion is identical at 60Hz and 120Hz and never goes
 * unstable after a dropped frame.
 */
private class Spring {
    var x = 0f
    var v = 0f
}

private data class SpringSpec(val omega: Float, val zeta: Float)

// Opening and closing are critically damped (no overshoot), and
// width/height share one spec per direction: mismatched springs
// made the morph phase-lag and read as a "snake" on device.
private val OPEN_W = SpringSpec(11.5f, 1.0f)
private val OPEN_H = SpringSpec(11.5f, 1.0f)
private val CLOSE_W = SpringSpec(12.5f, 1.0f)
private val CLOSE_H = SpringSpec(12.5f, 1.0f)
private val OPEN_V = SpringSpec(13f, 1.0f)
private val CLOSE_V = SpringSpec(12.5f, 1.0f)

private fun integrate(s: Spring, target: Float, h: Float, spec: SpringSpec) {
    s.v += (-spec.omega * spec.omega * (s.x - target) - 2f * spec.zeta * spec.omega * s.v) * h
    s.x += s.v * h
}

private fun clamp01(n: Float) = if (n < 0f) 0f else if (n > 1f) 1f else n

private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

/**
 * Every animated value the island draws is a pure function of the
 * springs, computed once per frame — the same contract the HTML
 * render() uses, so shape and content can never drift apart.
 */
@Stable
class IslandMotion {
    /** Pill width in dp. */
    var width by mutableFloatStateOf(190f)
    /** Pill height in dp. */
    var height by mutableFloatStateOf(32f)
    /** Corner radius in dp, following the height spring. */
    var radius by mutableFloatStateOf(16f)

    /** Compact face: fades out over the first 12% of travel. */
    var compactAlpha by mutableFloatStateOf(1f)
    var compactScale by mutableFloatStateOf(1f)

    /** Wallet face blooms in between 14% and 44% of travel. */
    var faceAlpha by mutableFloatStateOf(0f)
    var faceScale by mutableFloatStateOf(1f)
    var faceShift by mutableFloatStateOf(0f)

    /** QR face blooms in behind the view spring. */
    var qrAlpha by mutableFloatStateOf(0f)
    var qrScale by mutableFloatStateOf(0.96f)
    var qrShift by mutableFloatStateOf(10f)

    /** Scanner face blooms in behind the scan spring. */
    var scanAlpha by mutableFloatStateOf(0f)
    var scanScale by mutableFloatStateOf(0.96f)
    var scanShift by mutableFloatStateOf(10f)

    /** Address-detail face blooms in behind the detail spring. */
    var detailAlpha by mutableFloatStateOf(0f)
    var detailScale by mutableFloatStateOf(0.96f)
    var detailShift by mutableFloatStateOf(10f)

    /** Transaction-check face blooms in behind its own spring, like detail. */
    var txAlpha by mutableFloatStateOf(0f)
    var txScale by mutableFloatStateOf(0.96f)
    var txShift by mutableFloatStateOf(10f)

    /** Own-wallet holdings face blooms in behind its own spring. */
    var holdingsAlpha by mutableFloatStateOf(0f)
    var holdingsScale by mutableFloatStateOf(0.96f)
    var holdingsShift by mutableFloatStateOf(10f)

    /** Own-wallet transaction-history face blooms in behind its spring. */
    var historyAlpha by mutableFloatStateOf(0f)
    var historyScale by mutableFloatStateOf(0.96f)
    var historyShift by mutableFloatStateOf(10f)

    /** Chart face rises in from below behind the page spring. */
    var chartAlpha by mutableFloatStateOf(0f)
    var chartScale by mutableFloatStateOf(0.96f)
    var chartShift by mutableFloatStateOf(10f)

    /** Trades face rises in from below the chart, same page spring. */
    var tradesAlpha by mutableFloatStateOf(0f)
    var tradesScale by mutableFloatStateOf(0.96f)
    var tradesShift by mutableFloatStateOf(10f)

    /** News face rises in from below the trades, same page spring. */
    var newsAlpha by mutableFloatStateOf(0f)
    var newsScale by mutableFloatStateOf(0.96f)
    var newsShift by mutableFloatStateOf(10f)

    /** Page dots on the wallet/chart/trades/news pages only. */
    var dotsAlpha by mutableFloatStateOf(0f)
    var dotNearWallet by mutableFloatStateOf(1f)
    var dotNearChart by mutableFloatStateOf(0f)
    var dotNearTrades by mutableFloatStateOf(0f)
    var dotNearNews by mutableFloatStateOf(0f)

    /** Account row, balance, actions arrive in that order. */
    var topAlpha by mutableFloatStateOf(0f)
    var topShift by mutableFloatStateOf(0f)
    var bottomAlpha by mutableFloatStateOf(0f)
    var bottomShift by mutableFloatStateOf(0f)
    var actionsAlpha by mutableFloatStateOf(0f)
    var actionsShift by mutableFloatStateOf(0f)
}

@Composable
fun rememberIslandMotion(
    target: Float,
    viewTarget: Float,
    scanTarget: Float,
    detailTarget: Float,
    txTarget: Float = 0f,
    holdingsTarget: Float = 0f,
    historyTarget: Float = 0f,
    chartTarget: Float,
    expandedWidthDp: Float,
    compactWidthDp: Float = 190f,
    compactHeightDp: Float = 32f,
    expandedHeightDp: Float = 208f,
    qrHeightDp: Float,
    scanHeightDp: Float = 364f,
    detailHeightDp: Float = 460f,
    txHeightDp: Float = detailHeightDp,
    holdingsHeightDp: Float = detailHeightDp,
    historyHeightDp: Float = detailHeightDp,
    chartHeightDp: Float = 360f,
    tradesHeightDp: Float = 420f,
    newsHeightDp: Float = 480f,
    tradesEnabled: Boolean = true,
    compactRadiusDp: Float = 16f,
    expandedRadiusDp: Float = 32f,
    reducedMotion: Boolean = false,
    onSettledClosed: () -> Unit = {},
): IslandMotion {
    val motion = remember { IslandMotion() }
    val sw = remember { Spring() }
    val sh = remember { Spring() }
    val sv = remember { Spring() }
    val ss = remember { Spring() }
    val sd = remember { Spring() }
    val stx = remember { Spring() }
    val shold = remember { Spring() }
    val shist = remember { Spring() }
    val sc = remember { Spring() }

    // Geometry sizes are effect keys too: without them, a size
    // change made while the springs are settled (effect loop has
    // broken out) never re-renders, so Width/Height/Overall/Radius
    // adjustments appeared to do nothing until the next expand.
    // Springs are remembered outside the effect, so restarting
    // the loop keeps their positions/velocities intact.
    LaunchedEffect(
        target, viewTarget, scanTarget, detailTarget, txTarget, holdingsTarget,
        historyTarget, chartTarget, tradesEnabled, reducedMotion,
        expandedWidthDp, compactWidthDp, compactHeightDp, expandedHeightDp, qrHeightDp,
        scanHeightDp, detailHeightDp, txHeightDp, holdingsHeightDp, historyHeightDp,
        chartHeightDp, tradesHeightDp,
        newsHeightDp, compactRadiusDp, expandedRadiusDp,
    ) {
        var lastTime = 0L
        while (true) {
            if (reducedMotion) {
                // Snap straight to the targets (retraction resets the
                // view springs while invisible, as on settle below).
                sw.x = target; sw.v = 0f
                sh.x = target; sh.v = 0f
                sv.x = if (target == 0f) 0f else viewTarget; sv.v = 0f
                ss.x = if (target == 0f) 0f else scanTarget; ss.v = 0f
                sd.x = if (target == 0f) 0f else detailTarget; sd.v = 0f
                stx.x = if (target == 0f) 0f else txTarget; stx.v = 0f
                shold.x = if (target == 0f) 0f else holdingsTarget; shold.v = 0f
                shist.x = if (target == 0f) 0f else historyTarget; shist.v = 0f
                sc.x = if (target == 0f) 0f else chartTarget; sc.v = 0f
                render(
                    motion, sw, sh, sv, ss, sd, stx, shold, shist, sc,
                    compactWidthDp, compactHeightDp, expandedWidthDp,
                    expandedHeightDp, qrHeightDp, scanHeightDp,
                    detailHeightDp, txHeightDp, holdingsHeightDp, historyHeightDp, chartHeightDp, tradesHeightDp, newsHeightDp, tradesEnabled,
                    compactRadiusDp, expandedRadiusDp,
                )
                if (target == 0f) onSettledClosed()
                break
            }
            val now = withFrameNanos { it }
            val dt = if (lastTime == 0L) {
                1f / 120f
            } else {
                ((now - lastTime) / 1_000_000_000f).coerceAtMost(1f / 30f)
            }
            lastTime = now

            val specs = if (target == 1f) {
                Pair(OPEN_W, OPEN_H)
            } else {
                Pair(CLOSE_W, CLOSE_H)
            }
            val viewSpec = if (viewTarget == 1f) OPEN_V else CLOSE_V
            val scanSpec = if (scanTarget == 1f) OPEN_V else CLOSE_V
            val detailSpec = if (detailTarget == 1f) OPEN_V else CLOSE_V
            val txSpec = if (txTarget == 1f) OPEN_V else CLOSE_V
            val holdingsSpec = if (holdingsTarget == 1f) OPEN_V else CLOSE_V
            val historySpec = if (historyTarget == 1f) OPEN_V else CLOSE_V
            val chartSpec = if (chartTarget != 0f) OPEN_V else CLOSE_V

            val steps = ceil(dt / (1f / 240f)).toInt().coerceAtLeast(1)
            val h = dt / steps
            repeat(steps) {
                integrate(sw, target, h, specs.first)
                integrate(sh, target, h, specs.second)
                integrate(sv, viewTarget, h, viewSpec)
                integrate(ss, scanTarget, h, scanSpec)
                integrate(sd, detailTarget, h, detailSpec)
                integrate(stx, txTarget, h, txSpec)
                integrate(shold, holdingsTarget, h, holdingsSpec)
                integrate(shist, historyTarget, h, historySpec)
                integrate(sc, chartTarget, h, chartSpec)
            }
            // Hard clamp on the size springs (owner: no shake after
            // close, none at all): they only ever target 0/1, so pin
            // them to that range — no integration overshoot or
            // oscillation can reach the render, and the settle snap
            // below can never move the pill by a visible amount.
            if (sw.x < 0f) { sw.x = 0f; if (sw.v < 0f) sw.v = 0f }
            if (sw.x > 1f) { sw.x = 1f; if (sw.v > 0f) sw.v = 0f }
            if (sh.x < 0f) { sh.x = 0f; if (sh.v < 0f) sh.v = 0f }
            if (sh.x > 1f) { sh.x = 1f; if (sh.v > 0f) sh.v = 0f }

            render(
                motion, sw, sh, sv, ss, sd, stx, shold, shist, sc,
                compactWidthDp, compactHeightDp, expandedWidthDp,
                expandedHeightDp, qrHeightDp, scanHeightDp,
                detailHeightDp, txHeightDp, holdingsHeightDp, historyHeightDp, chartHeightDp, tradesHeightDp, newsHeightDp, tradesEnabled,
                compactRadiusDp, expandedRadiusDp,
            )

            val settled =
                abs(sw.x - target) < 0.001f && abs(sw.v) < 0.01f &&
                    abs(sh.x - target) < 0.001f && abs(sh.v) < 0.01f &&
                    abs(sv.x - viewTarget) < 0.001f && abs(sv.v) < 0.01f &&
                    abs(ss.x - scanTarget) < 0.001f && abs(ss.v) < 0.01f &&
                    abs(sd.x - detailTarget) < 0.001f && abs(sd.v) < 0.01f &&
                    abs(stx.x - txTarget) < 0.001f && abs(stx.v) < 0.01f &&
                    abs(shold.x - holdingsTarget) < 0.001f && abs(shold.v) < 0.01f &&
                    abs(shist.x - historyTarget) < 0.001f && abs(shist.v) < 0.01f &&
                    abs(sc.x - chartTarget) < 0.001f && abs(sc.v) < 0.01f

            if (settled) {
                sw.x = target; sw.v = 0f
                sh.x = target; sh.v = 0f
                // Retracting from the QR or the scanner resets the
                // view while invisible, so the next open starts on
                // the wallet.
                sv.x = if (target == 0f) 0f else viewTarget
                sv.v = 0f
                ss.x = if (target == 0f) 0f else scanTarget
                ss.v = 0f
                sd.x = if (target == 0f) 0f else detailTarget
                sd.v = 0f
                stx.x = if (target == 0f) 0f else txTarget
                stx.v = 0f
                shold.x = if (target == 0f) 0f else holdingsTarget
                shold.v = 0f
                shist.x = if (target == 0f) 0f else historyTarget
                shist.v = 0f
                sc.x = if (target == 0f) 0f else chartTarget
                sc.v = 0f
                render(
                    motion, sw, sh, sv, ss, sd, stx, shold, shist, sc,
                    compactWidthDp, compactHeightDp, expandedWidthDp,
                    expandedHeightDp, qrHeightDp, scanHeightDp,
                    detailHeightDp, txHeightDp, holdingsHeightDp, historyHeightDp, chartHeightDp, tradesHeightDp, newsHeightDp, tradesEnabled,
                    compactRadiusDp, expandedRadiusDp,
                )
                // The overlay window shrinks at this exact moment
                // (see ZenIsland.onClosedSettled) instead of on a
                // 1.2s timer — a late discrete relayout read as a
                // shake once per close.
                if (target == 0f) onSettledClosed()
                break
            }
        }
    }

    return motion
}

private fun render(
    motion: IslandMotion,
    sw: Spring,
    sh: Spring,
    sv: Spring,
    ss: Spring,
    sd: Spring,
    stx: Spring,
    shold: Spring,
    shist: Spring,
    sc: Spring,
    compactWidthDp: Float,
    compactHeightDp: Float,
    expandedWidthDp: Float,
    expandedHeightDp: Float,
    qrHeightDp: Float,
    scanHeightDp: Float,
    detailHeightDp: Float,
    txHeightDp: Float,
    holdingsHeightDp: Float,
    historyHeightDp: Float,
    chartHeightDp: Float,
    tradesHeightDp: Float,
    newsHeightDp: Float,
    tradesEnabled: Boolean,
    compactRadiusDp: Float,
    expandedRadiusDp: Float,
) {
    val xh = sh.x
    val xv = sv.x
    val xs = ss.x
    val xd = sd.x
    val xtx = stx.x
    val xhold = shold.x
    val xhist = shist.x
    val xc = sc.x

    // Never dip below compact size on spring undershoot: a smaller
    // width for a frame reads as a sideways flicker on close.
    // Never exceed the expanded width either: the overlay window
    // is tight around the target size, so any overshoot (even a
    // few dp at ζ≈0.9) clipped the pill's sides while opening.
    motion.width = lerp(compactWidthDp, expandedWidthDp, sw.x)
        .coerceIn(compactWidthDp, maxOf(compactWidthDp, expandedWidthDp))
    val walletH = lerp(compactHeightDp, expandedHeightDp, xh)
    val qrH = lerp(compactHeightDp, qrHeightDp, xh)
    val scanH = lerp(compactHeightDp, scanHeightDp, xh)
    val detailH = lerp(compactHeightDp, detailHeightDp, xh)
    val txH = lerp(compactHeightDp, txHeightDp, xh)
    val holdingsH = lerp(compactHeightDp, holdingsHeightDp, xh)
    val historyH = lerp(compactHeightDp, historyHeightDp, xh)
    val chartH = lerp(compactHeightDp, chartHeightDp, xh)
    val tradesH = lerp(compactHeightDp, tradesHeightDp, xh)
    val newsH = lerp(compactHeightDp, newsHeightDp, xh)
    // Nesting: wallet -> QR -> scanner -> detail -> tx -> chart ->
    // trades -> news (trades page inserted by owner), so
    // retraction from any face goes straight to the pill.
    // Same ceiling as the width: spring overshoot past the tallest
    // face would clip against the tight overlay window while
    // opening (the window is sized to the target height).
    val tallestFaceDp = maxOf(
        expandedHeightDp, qrHeightDp, scanHeightDp, detailHeightDp,
        txHeightDp, holdingsHeightDp, historyHeightDp,
        chartHeightDp, tradesHeightDp, newsHeightDp,
    )
    // Sequential form of the old nested-lerp chain (same math):
    // wallet -> QR -> scan -> detail -> tx -> holdings -> history
    // -> chart -> trades -> news.
    var blendedHeight = lerp(walletH, qrH, clamp01(xv))
    blendedHeight = lerp(blendedHeight, scanH, clamp01(xs))
    blendedHeight = lerp(blendedHeight, detailH, clamp01(xd))
    blendedHeight = lerp(blendedHeight, txH, clamp01(xtx))
    blendedHeight = lerp(blendedHeight, holdingsH, clamp01(xhold))
    blendedHeight = lerp(blendedHeight, historyH, clamp01(xhist))
    blendedHeight = lerp(blendedHeight, chartH, clamp01(xc))
    blendedHeight = lerp(blendedHeight, tradesH, clamp01(xc - 1f))
    blendedHeight = lerp(blendedHeight, newsH, clamp01(xc - 2f))
    motion.height = blendedHeight
        .coerceIn(compactHeightDp, maxOf(compactHeightDp, tallestFaceDp))
    motion.radius = lerp(compactRadiusDp, expandedRadiusDp, xh)

    val compactO = clamp01(1f - xh / 0.12f)
    motion.compactAlpha = compactO
    // Position-locked morph (owner request: the island must not
    // move at all when closing/opening, not even a little): no
    // scale pulse on the compact face either — only the size
    // springs and the alpha crossfade animate.
    motion.compactScale = 1f

    val faceP = clamp01((xh - 0.14f) / 0.3f)
    // The wallet face fades out as any other view spring moves away,
    // shrinking a touch as it goes.
    val viewAway = maxOf(
        clamp01(xv), clamp01(xs), clamp01(xd), clamp01(xtx),
        clamp01(xhold), clamp01(xhist), clamp01(xc),
    )
    motion.faceAlpha = faceP *
        clamp01(1f - xv / 0.3f) *
        clamp01(1f - xs / 0.3f) *
        clamp01(1f - xd / 0.3f) *
        clamp01(1f - xtx / 0.3f) *
        clamp01(1f - xhold / 0.3f) *
        clamp01(1f - xhist / 0.3f) *
        clamp01(1f - xc / 0.3f)
    // No scale/shift on the wallet face during open/close either
    // (position-locked, see compactScale above).
    motion.faceScale = 1f
    motion.faceShift = 0f

    val qrP = faceP * clamp01((xv - 0.18f) / 0.32f)
    motion.qrAlpha = qrP
    motion.qrScale = lerp(0.985f, 1f, qrP)
    motion.qrShift = lerp(10f, 0f, qrP)

    val scanP = faceP * clamp01((xs - 0.18f) / 0.32f)
    motion.scanAlpha = scanP
    motion.scanScale = lerp(0.985f, 1f, scanP)
    motion.scanShift = lerp(10f, 0f, scanP)

    val detailP = faceP * clamp01((xd - 0.18f) / 0.32f)
    motion.detailAlpha = detailP
    motion.detailScale = lerp(0.985f, 1f, detailP)
    motion.detailShift = lerp(10f, 0f, detailP)

    val txP = faceP * clamp01((xtx - 0.18f) / 0.32f)
    motion.txAlpha = txP
    motion.txScale = lerp(0.985f, 1f, txP)
    motion.txShift = lerp(10f, 0f, txP)

    val holdingsP = faceP * clamp01((xhold - 0.18f) / 0.32f)
    motion.holdingsAlpha = holdingsP
    motion.holdingsScale = lerp(0.985f, 1f, holdingsP)
    motion.holdingsShift = lerp(10f, 0f, holdingsP)

    val historyP = faceP * clamp01((xhist - 0.18f) / 0.32f)
    motion.historyAlpha = historyP
    motion.historyScale = lerp(0.985f, 1f, historyP)
    motion.historyShift = lerp(10f, 0f, historyP)

    val chartP = faceP * clamp01((xc - 0.18f) / 0.32f) * clamp01(1f - (xc - 1f) / 0.3f)
    motion.chartAlpha = chartP
    motion.chartScale = lerp(0.985f, 1f, chartP)
    motion.chartShift = 12f * (1f - clamp01(xc)) - 12f * clamp01(xc - 1f) +
        lerp(10f, 0f, chartP)

    // Trades page exists only while Jupiter is connected (owner
    // request): without it the pager is wallet/chart/news (3 pages)
    // and news sits at index 2 instead of 3.
    val newsBase = if (tradesEnabled) 2f else 1f
    val tradesP = if (tradesEnabled) {
        faceP * clamp01((xc - 1.18f) / 0.32f) * clamp01(1f - (xc - 2f) / 0.3f)
    } else {
        0f
    }
    motion.tradesAlpha = tradesP
    motion.tradesScale = lerp(0.985f, 1f, tradesP)
    motion.tradesShift = if (tradesEnabled) {
        12f * (1f - clamp01(xc - 1f)) - 12f * clamp01(xc - 2f) +
            lerp(10f, 0f, tradesP)
    } else {
        0f
    }

    val newsP = faceP * clamp01((xc - (newsBase + 0.18f)) / 0.32f)
    motion.newsAlpha = newsP
    motion.newsScale = lerp(0.985f, 1f, newsP)
    motion.newsShift = 12f * (1f - clamp01(xc - newsBase)) + lerp(10f, 0f, newsP)

    motion.dotsAlpha = faceP * clamp01(1f - maxOf(xv, xs, xd, xtx, xhold, xhist) / 0.3f)
    motion.dotNearWallet = clamp01(1f - kotlin.math.abs(xc - 0f))
    motion.dotNearChart = clamp01(1f - kotlin.math.abs(xc - 1f))
    motion.dotNearTrades = if (tradesEnabled) {
        clamp01(1f - kotlin.math.abs(xc - 2f))
    } else {
        0f
    }
    motion.dotNearNews = clamp01(1f - kotlin.math.abs(xc - (newsBase + 1f)))

    // Header/balance/actions fade in only once the island is wide
    // enough for them: with four header icons (bell, coins, clock,
    // more) an early fade overflowed the still-narrow pill and
    // clipped the right-hand icons against the corner (owner
    // screenshot).
    val topP = clamp01((xh - 0.34f) / 0.3f)
    motion.topAlpha = topP
    motion.topShift = 0f

    val bottomP = clamp01((xh - 0.3f) / 0.3f)
    motion.bottomAlpha = bottomP
    motion.bottomShift = 0f

    val actionsP = clamp01((xh - 0.36f) / 0.3f)
    motion.actionsAlpha = actionsP
    motion.actionsShift = 0f
}
