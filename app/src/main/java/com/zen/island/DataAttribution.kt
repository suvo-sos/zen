package com.zen.island

import androidx.compose.foundation.clickable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp

private const val COINGECKO_ATTRIBUTION_URL = "https://www.coingecko.com/en/api"

@Composable
internal fun DataAttribution(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.White.copy(alpha = 0.58f),
    fontSize: TextUnit = 10.sp,
) {
    val uriHandler = LocalUriHandler.current
    Text(
        text = text,
        color = color,
        style = TextStyle(
            fontFamily = IslandSans,
            fontWeight = FontWeight.Normal,
            fontSize = fontSize,
            textDecoration = TextDecoration.Underline,
        ),
        modifier = modifier.clickable {
            runCatching { uriHandler.openUri(COINGECKO_ATTRIBUTION_URL) }
        },
    )
}
