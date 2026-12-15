package com.zen.island

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.encoder.Encoder

private const val INK = 0xFF0A0A0A

/** Raw QR modules, row by row, at error correction H. */
private class QrBits(val n: Int, val dark: BooleanArray) {
    fun isDark(r: Int, c: Int) = dark[r * n + c]
}

private fun encodeQr(content: String): QrBits? {
    if (content.isEmpty()) return null
    return try {
        val code = Encoder.encode(
            content,
            ErrorCorrectionLevel.H,
            mapOf(EncodeHintType.CHARACTER_SET to "UTF-8"),
        )
        val matrix = code.matrix
        val n = matrix.width
        QrBits(
            n = n,
            dark = BooleanArray(n * n) { index ->
                matrix.get(index % n, index / n).toInt() == 1
            },
        )
    } catch (e: Exception) {
        null
    }
}

/**
 * The modern dotted QR, drawn like the HTML: full-size round dots
 * (radius half a module, so neighbours touch and scanners read
 * them), rounded finder squares in the three corners, and the
 * centre left clear for the network logo. The code is generated
 * here from the connected wallet address at error correction H,
 * so the logo never stops it scanning.
 */
@Composable
fun DottedQr(content: String, modifier: Modifier = Modifier) {
    val bits = remember(content) { encodeQr(content) }

    Canvas(modifier) {
        val qr = bits ?: return@Canvas
        val n = qr.n
        if (n <= 0) return@Canvas

        // viewBox -2 -2 (n+4) (n+4): a two-module quiet zone.
        val cell = size.minDimension / (n + 4f)
        val origin = 2f * cell
        val clearR = n * 0.13f
        val half = n / 2f

        for (r in 0 until n) {
            for (c in 0 until n) {
                if (!qr.isDark(r, c)) continue
                // Finder corners are drawn as rounded squares.
                if ((r < 8 && c < 8) ||
                    (r < 8 && c >= n - 8) ||
                    (r >= n - 8 && c < 8)
                ) {
                    continue
                }
                // Keep the centre clean for the logo.
                val dx = c + 0.5f - half
                val dy = r + 0.5f - half
                if (dx * dx + dy * dy < clearR * clearR) continue

                drawCircle(
                    color = Color(INK),
                    radius = 0.5f * cell,
                    center = Offset(
                        origin + (c + 0.5f) * cell,
                        origin + (r + 0.5f) * cell,
                    ),
                )
            }
        }

        fun finder(x: Int, y: Int) {
            fun block(px: Int, py: Int, modules: Int, radius: Float, color: Color) {
                drawRoundRect(
                    color = color,
                    topLeft = Offset(origin + px * cell, origin + py * cell),
                    size = Size(modules * cell, modules * cell),
                    cornerRadius = CornerRadius(radius * cell, radius * cell),
                )
            }
            block(x, y, 7, 2.1f, Color(INK))
            block(x + 1, y + 1, 5, 1.5f, Color.White)
            block(x + 2, y + 2, 3, 1f, Color(INK))
        }
        finder(0, 0)
        finder(n - 7, 0)
        finder(0, n - 7)
    }
}
