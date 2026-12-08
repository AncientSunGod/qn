package com.lagradost.cloudstream4.compose

import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.allowHardware
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Collections
import kotlin.random.Random

/**
 * Bounded LRU cache for cover aura colors extracted off the main thread.
 * Zero extra dependencies required and thread-safe for concurrent LazyGrid items.
 */
object CoverAuraCache {
    private const val MAX_ENTRIES = 160
    private val map = Collections.synchronizedMap(
        object : LinkedHashMap<String, Color>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Color>?): Boolean {
                return size > MAX_ENTRIES
            }
        }
    )

    fun get(key: String): Color? = map[key]

    suspend fun extract(bitmap: Bitmap, key: String): Color {
        map[key]?.let { return it }
        return withContext(Dispatchers.Default) {
            if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) {
                return@withContext Color.Unspecified
            }
            val color = extractDominantAccentColor(bitmap)
            if (color != Color.Unspecified) {
                map[key] = color
            }
            color
        }
    }

    internal fun extractDominantAccentColor(bitmap: Bitmap): Color {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O &&
            bitmap.config == Bitmap.Config.HARDWARE
        ) {
            return Color.Unspecified
        }
        val stepX = (bitmap.width / 12).coerceAtLeast(1)
        val stepY = (bitmap.height / 12).coerceAtLeast(1)
        var bestScore = -1f
        var bestR = 0
        var bestG = 0
        var bestB = 0
        var fallbackCount = 0
        var sumR = 0L
        var sumG = 0L
        var sumB = 0L

        val hsv = FloatArray(3)
        var y = 0
        while (y < bitmap.height) {
            var x = 0
            while (x < bitmap.width) {
                val pixel = bitmap.getPixel(x, y)
                val alpha = (pixel ushr 24) and 0xFF
                if (alpha >= 96) {
                    val r = (pixel ushr 16) and 0xFF
                    val g = (pixel ushr 8) and 0xFF
                    val b = pixel and 0xFF
                    sumR += r
                    sumG += g
                    sumB += b
                    fallbackCount++

                    android.graphics.Color.RGBToHSV(r, g, b, hsv)
                    val saturation = hsv[1]
                    val value = hsv[2]
                    if (value > 0.14f && value < 0.96f) {
                        val score = saturation * 2.2f + (1f - kotlin.math.abs(value - 0.58f))
                        if (score > bestScore) {
                            bestScore = score
                            bestR = r
                            bestG = g
                            bestB = b
                        }
                    }
                }
                x += stepX
            }
            y += stepY
        }

        val resolved = if (bestScore > 0.25f) {
            Color(red = bestR / 255f, green = bestG / 255f, blue = bestB / 255f, alpha = 0.42f)
        } else if (fallbackCount > 0) {
            Color(
                red = (sumR / fallbackCount) / 255f,
                green = (sumG / fallbackCount) / 255f,
                blue = (sumB / fallbackCount) / 255f,
                alpha = 0.34f,
            )
        } else {
            Color.Unspecified
        }
        return resolved
    }
}

private var cachedGrainBitmap: ImageBitmap? = null

private suspend fun getOrCreateGrainBitmap(): ImageBitmap = withContext(Dispatchers.Default) {
    cachedGrainBitmap?.let { return@withContext it }
    val size = 128
    val pixels = IntArray(size * size)
    val rng = Random(2026)
    for (i in pixels.indices) {
        val v = rng.nextInt(40, 216)
        val a = rng.nextInt(18, 72)
        pixels[i] = (a shl 24) or (v shl 16) or (v shl 8) or v
    }
    val bmp = Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888).asImageBitmap()
    cachedGrainBitmap = bmp
    bmp
}

@Composable
fun WallpaperBackdropOverlay(
    wallpaperUri: String,
    blurLevel: Int,
    dimPercent: Int,
    vignettePercent: Int,
    grainPercent: Int,
    performanceMode: Boolean,
    modifier: Modifier = Modifier,
) {
    if (wallpaperUri.isBlank()) return
    val context = LocalContext.current
    val parsedUri = remember(wallpaperUri) { runCatching { Uri.parse(wallpaperUri) }.getOrNull() }
    val request = remember(context, parsedUri, wallpaperUri) {
        ImageRequest.Builder(context)
            .data(parsedUri ?: wallpaperUri)
            .allowHardware(true)
            .build()
    }

    val blurModifier = remember(blurLevel, performanceMode) {
        if (!performanceMode && blurLevel > 0 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Modifier.blur((blurLevel.coerceIn(1, 25)).dp)
        } else {
            Modifier
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        AsyncImage(
            model = request,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxSize()
                .then(blurModifier)
        )

        val dimAlpha = (dimPercent.coerceIn(0, 90)) / 100f
        if (dimAlpha > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = dimAlpha))
            )
        }

        val vignetteAlpha = (vignettePercent.coerceIn(0, 100)) / 100f * 0.72f
        if (!performanceMode && vignetteAlpha > 0.01f) {
            val vignetteBrush = remember(vignetteAlpha) {
                Brush.radialGradient(
                    0.35f to Color.Transparent,
                    1.0f to Color.Black.copy(alpha = vignetteAlpha),
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(vignetteBrush)
            )
        }

        val normalizedGrain = if (performanceMode) 0f else (grainPercent.coerceIn(0, 60)) / 100f
        if (normalizedGrain > 0.01f) {
            val grainBitmap = produceState<ImageBitmap?>(initialValue = cachedGrainBitmap) {
                if (value == null) value = getOrCreateGrainBitmap()
            }.value
            if (grainBitmap != null) {
                val grainBrush = remember(grainBitmap) {
                    ShaderBrush(
                        ImageShader(
                            image = grainBitmap,
                            tileModeX = TileMode.Repeated,
                            tileModeY = TileMode.Repeated,
                        )
                    )
                }
                Canvas(modifier = Modifier.fillMaxSize()) {
                    drawRect(brush = grainBrush, alpha = (normalizedGrain * 0.45f).coerceIn(0f, 0.35f))
                }
            }
        }
    }
}
