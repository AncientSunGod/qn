package com.lagradost.quicknovel.compose

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lagradost.cloudstream4.compose.LocalGlassStyle
import com.lagradost.cloudstream4.compose.liquidGlass
import com.lagradost.cloudstream4.rememberAppSettings
import com.lagradost.quicknovel.R
import com.mihon.presentation.settings.collectAsState
import kotlin.math.abs
import kotlin.math.roundToInt

data class KototoroNavItem(
    val destinationId: Int,
    val labelRes: Int,
    val iconRes: Int,
)

val KototoroNavDestinations: List<KototoroNavItem> = listOf(
    KototoroNavItem(
        destinationId = R.id.navigation_download,
        labelRes = R.string.title_download,
        iconRes = R.drawable.ic_baseline_collections_bookmark_24,
    ),
    KototoroNavItem(
        destinationId = R.id.navigation_search,
        labelRes = R.string.title_search,
        iconRes = R.drawable.search_icon,
    ),
    KototoroNavItem(
        destinationId = R.id.navigation_history,
        labelRes = R.string.title_history,
        iconRes = R.drawable.ic_baseline_history_24,
    ),
    KototoroNavItem(
        destinationId = R.id.navigation_settings,
        labelRes = R.string.title_settings,
        iconRes = R.drawable.ic_outline_settings_24,
    ),
)

internal fun kototoroNavSelectedSlot(destinationId: Int?): Int {
    if (destinationId == null) return -1
    val direct = KototoroNavDestinations.indexOfFirst { it.destinationId == destinationId }
    if (direct >= 0) return direct
    return when (destinationId) {
        R.id.navigation_homepage,
        R.id.navigation_mainpage -> 1
        else -> -1
    }
}

internal fun kototoroNavFractionForOffset(
    offsetX: Float,
    totalWidthPx: Float,
    tabCount: Int,
): Float {
    if (tabCount <= 1 || totalWidthPx <= 0f) return 0f
    val slotWidth = totalWidthPx / tabCount.toFloat()
    val rawSlot = (offsetX / slotWidth) - 0.5f
    return rawSlot.coerceIn(0f, (tabCount - 1).toFloat())
}

internal fun kototoroNavSlotIndexForOffset(
    offsetX: Float,
    totalWidthPx: Float,
    tabCount: Int,
): Int {
    if (tabCount <= 1 || totalWidthPx <= 0f) return 0
    return kototoroNavFractionForOffset(offsetX, totalWidthPx, tabCount)
        .roundToInt()
        .coerceIn(0, tabCount - 1)
}

@Composable
fun KototoroBottomNav(
    activeDestinationId: Int?,
    onSelectDestination: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val settings = rememberAppSettings()
    val glassStyle = LocalGlassStyle.current
    val navbarWidthDp by settings.ui.navbarWidthDp.collectAsState()
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current

    val items = KototoroNavDestinations
    val settledSlot = kototoroNavSelectedSlot(activeDestinationId)

    val activeColor = if (glassStyle.navSelectedColor != Color.Unspecified) {
        glassStyle.navSelectedColor
    } else {
        MaterialTheme.colorScheme.primary
    }
    val inactiveColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.80f)

    val dockCornerDp = (glassStyle.cornerRadiusDp + 4).coerceIn(18, 28)
    val dockShape = RoundedCornerShape(dockCornerDp.dp)
    val pillShape = RoundedCornerShape((dockCornerDp - 4).coerceIn(14, 24).dp)

    val dockAlpha = if (glassStyle.hasWallpaper) {
        (glassStyle.containerAlpha * 0.52f).coerceIn(0.22f, 0.54f)
    } else {
        (glassStyle.containerAlpha * 0.84f).coerceIn(0.45f, 0.86f)
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(bottom = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        val widthModifier = if (navbarWidthDp >= 415) {
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp)
        } else {
            Modifier
                .widthIn(max = navbarWidthDp.dp)
                .fillMaxWidth()
                .padding(horizontal = 14.dp)
        }

        BoxWithConstraints(
            modifier = widthModifier
                .height(64.dp)
                .liquidGlass(
                    shape = dockShape,
                    containerAlpha = dockAlpha,
                    borderAlpha = maxOf(glassStyle.borderAlpha, 0.16f),
                    accentGlow = true,
                ),
        ) {
            val totalWidthPx = with(density) { maxWidth.toPx() }
            val slotWidthDp = maxWidth / items.size
            val slotWidthPx = totalWidthPx / items.size

            var isDragging by remember { mutableStateOf(false) }
            var dragX by remember { mutableFloatStateOf(0f) }
            var dragFraction by remember { mutableFloatStateOf(settledSlot.coerceAtLeast(0).toFloat()) }
            var lastHapticSlot by remember { mutableIntStateOf(settledSlot.coerceAtLeast(0)) }

            val targetFraction = if (isDragging) {
                dragFraction
            } else {
                settledSlot.coerceAtLeast(0).toFloat()
            }

            val animatedFraction by animateFloatAsState(
                targetValue = targetFraction,
                animationSpec = if (isDragging || glassStyle.performanceMode) {
                    spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessHigh,
                    )
                } else {
                    spring(
                        dampingRatio = 0.78f,
                        stiffness = Spring.StiffnessMediumLow,
                    )
                },
                label = "KototoroNavPillFraction",
            )

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(items.size, totalWidthPx, glassStyle.tactileResponse) {
                        detectHorizontalDragGestures(
                            onDragStart = { startOffset ->
                                dragX = startOffset.x.coerceIn(0f, totalWidthPx)
                                val nextFraction = kototoroNavFractionForOffset(
                                    offsetX = dragX,
                                    totalWidthPx = totalWidthPx,
                                    tabCount = items.size,
                                )
                                dragFraction = nextFraction
                                isDragging = true
                                val slot = nextFraction.roundToInt().coerceIn(0, items.lastIndex)
                                if (slot != lastHapticSlot) {
                                    lastHapticSlot = slot
                                    if (glassStyle.tactileResponse) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                }
                            },
                            onHorizontalDrag = { change, dragAmount ->
                                change.consume()
                                dragX = (dragX + dragAmount).coerceIn(0f, totalWidthPx)
                                val nextFraction = kototoroNavFractionForOffset(
                                    offsetX = dragX,
                                    totalWidthPx = totalWidthPx,
                                    tabCount = items.size,
                                )
                                dragFraction = nextFraction
                                val slot = nextFraction.roundToInt().coerceIn(0, items.lastIndex)
                                if (slot != lastHapticSlot) {
                                    lastHapticSlot = slot
                                    if (glassStyle.tactileResponse) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                }
                            },
                            onDragEnd = {
                                val targetIndex = dragFraction.roundToInt().coerceIn(0, items.lastIndex)
                                isDragging = false
                                lastHapticSlot = targetIndex
                                onSelectDestination(items[targetIndex].destinationId)
                            },
                            onDragCancel = {
                                isDragging = false
                            },
                        )
                    },
            ) {
                if (isDragging || settledSlot >= 0) {
                    val horizontalInsetPx = with(density) { 5.dp.toPx() }
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .offset {
                                IntOffset(
                                    x = (animatedFraction * slotWidthPx + horizontalInsetPx).roundToInt(),
                                    y = 0,
                                )
                            }
                            .width((slotWidthDp - 10.dp).coerceAtLeast(44.dp))
                            .height(50.dp)
                            .clip(pillShape)
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        activeColor.copy(alpha = if (isDragging) 0.32f else 0.24f),
                                        activeColor.copy(alpha = if (isDragging) 0.16f else 0.11f),
                                    )
                                )
                            )
                            .border(
                                width = 1.dp,
                                brush = Brush.verticalGradient(
                                    colors = listOf(
                                        activeColor.copy(alpha = if (isDragging) 0.72f else 0.54f),
                                        activeColor.copy(alpha = 0.22f),
                                    )
                                ),
                                shape = pillShape,
                            ),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxSize(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    items.forEachIndexed { index, item ->
                        val proximity = if (isDragging || settledSlot >= 0) {
                            (1f - abs(animatedFraction - index)).coerceIn(0f, 1f)
                        } else {
                            0f
                        }
                        val tint = lerp(inactiveColor, activeColor, proximity)
                        val interactionSource = remember { MutableInteractionSource() }

                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .clickable(
                                    interactionSource = interactionSource,
                                    indication = null,
                                ) {
                                    if (glassStyle.tactileResponse) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                    lastHapticSlot = index
                                    onSelectDestination(item.destinationId)
                                },
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Icon(
                                painter = painterResource(item.iconRes),
                                contentDescription = stringResource(item.labelRes),
                                tint = tint,
                                modifier = Modifier
                                    .size(21.dp)
                                    .graphicsLayer {
                                        val s = 1f + 0.08f * proximity
                                        scaleX = s
                                        scaleY = s
                                    },
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = stringResource(item.labelRes),
                                color = tint,
                                fontSize = 11.sp,
                                lineHeight = 13.sp,
                                fontWeight = if (proximity > 0.5f) FontWeight.SemiBold else FontWeight.Medium,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}
