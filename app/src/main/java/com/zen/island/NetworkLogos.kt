package com.zen.island

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import kotlin.math.min

private fun networkColor(name: String): Color = when (name) {
    "Solana" -> Color(0xFF000000)
    "Ethereum" -> Color(0xFF627EEA)
    "Base" -> Color(0xFF0052FF)
    "Arbitrum" -> Color(0xFF213147)
    "Optimism" -> Color(0xFFFF0420)
    "Polygon" -> Color(0xFF8247E5)
    "Bitcoin" -> Color(0xFFF7931A)
    "BNB Chain" -> Color(0xFFF3BA2F)
    "Avalanche" -> Color(0xFFE84142)
    "XRP Ledger" -> Color(0xFF23292F)
    "Dogecoin" -> Color(0xFFC2A633)
    "Cardano" -> Color(0xFF0033AD)
    "TRON" -> Color(0xFFFF060A)
    "TON" -> Color(0xFF0098EA)
    "Sui" -> Color(0xFF4DA2FF)
    "NEAR" -> Color(0xFF00EC97)
    "Aptos" -> Color(0xFF141414)
    "Litecoin" -> Color(0xFFA6A9AA)
    "Polkadot" -> Color(0xFFE6007A)
    else -> Color(0xFF2C2C2E)
}

private fun networkMark(name: String): String = when (name) {
    "Ethereum" -> "\u039E"
    "Base" -> "B"
    "Arbitrum" -> "A"
    "Optimism" -> "OP"
    "Polygon" -> "P"
    "Bitcoin" -> "\u20BF"
    "BNB Chain" -> "B"
    "Avalanche" -> "A"
    "XRP Ledger" -> "X"
    "Dogecoin" -> "\u00D0"
    "Cardano" -> "A"
    "TRON" -> "T"
    "TON" -> "T"
    "Sui" -> "S"
    "NEAR" -> "N"
    "Aptos" -> "A"
    "Litecoin" -> "\u0141"
    "Polkadot" -> "P"
    else -> name.take(1)
}

/**
 * Network logo in a circle. Solana gets its three skewed bars,
 * drawn exactly like the HTML fallback mark; every other network
 * gets its colour with a bold mark, until live CoinGecko images
 * land in the data phase.
 */
@Composable
fun NetworkLogo(name: String, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(networkColor(name)),
        contentAlignment = Alignment.Center,
    ) {
        if (name == "Solana") {
            SolanaMark(Modifier.fillMaxSize(0.8f))
        } else {
            Text(
                text = networkMark(name),
                color = Color.White,
                style = TextStyle(
                    fontFamily = IslandSans,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp,
                ),
            )
        }
    }
}

@Composable
private fun SolanaMark(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val u = min(size.width, size.height) / 48f
        fun bar(points: FloatArray, color: Color) {
            val path = Path().apply {
                moveTo(points[0] * u, points[1] * u)
                lineTo(points[2] * u, points[3] * u)
                lineTo(points[4] * u, points[5] * u)
                lineTo(points[6] * u, points[7] * u)
                close()
            }
            drawPath(path, color)
        }
        bar(
            floatArrayOf(17.5f, 13.5f, 35f, 13.5f, 31.5f, 18.5f, 14f, 18.5f),
            Color(0xFF9945FF),
        )
        bar(
            floatArrayOf(17.5f, 21.5f, 35f, 21.5f, 31.5f, 26.5f, 14f, 26.5f),
            Color(0xFF5497D5),
        )
        bar(
            floatArrayOf(17.5f, 29.5f, 35f, 29.5f, 31.5f, 34.5f, 14f, 34.5f),
            Color(0xFF14F195),
        )
    }
}
