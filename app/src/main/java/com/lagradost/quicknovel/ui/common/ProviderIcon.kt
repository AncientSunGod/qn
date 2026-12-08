package com.lagradost.quicknovel.ui.common

import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.lagradost.quicknovel.R

@Composable
fun ProviderIcon(
    @DrawableRes iconId: Int?,
    iconUrl: String?,
    @ColorRes iconBackgroundId: Int = R.color.primaryGrayBackground,
    contentDescription: String?,
    containerSize: Dp = 44.dp,
    iconSize: Dp = 32.dp,
    cornerRadius: Dp = 12.dp,
    modifier: Modifier = Modifier,
) {
    val fallbackRes = iconId ?: R.drawable.extension_24px
    val fallbackPainter = painterResource(fallbackRes)
    val shape = RoundedCornerShape(cornerRadius)

    Box(
        modifier = modifier
            .size(containerSize)
            .clip(shape)
            .background(colorResource(iconBackgroundId)),
        contentAlignment = Alignment.Center,
    ) {
        if (!iconUrl.isNullOrBlank()) {
            val context = LocalContext.current
            val request = ImageRequest.Builder(context)
                .data(iconUrl)
                .crossfade(true)
                .build()
            AsyncImage(
                model = request,
                contentDescription = contentDescription,
                placeholder = fallbackPainter,
                error = fallbackPainter,
                fallback = fallbackPainter,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(4.dp)
                    .clip(RoundedCornerShape((cornerRadius - 3.dp).coerceAtLeast(4.dp))),
            )
        } else {
            Image(
                painter = fallbackPainter,
                contentDescription = contentDescription,
                modifier = Modifier.size(iconSize),
            )
        }
    }
}
