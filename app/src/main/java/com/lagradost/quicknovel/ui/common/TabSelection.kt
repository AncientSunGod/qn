package com.lagradost.quicknovel.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SecondaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.lagradost.cloudstream4.compose.circle
import com.lagradost.cloudstream4.compose.liquidGlass
import com.lagradost.cloudstream4.theme.CloudStreamPreviewTheme
import com.lagradost.quicknovel.R
import kotlinx.collections.immutable.PersistentList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.launch

@Composable
fun HorizontalTab(
    pagerState: PagerState,
    names: PersistentList<Int>,
    containerColor: Color,
    edgePadding: Dp = 0.dp,
    counts: PersistentList<Int>? = null,
) {
    val resolvedNames = names.mapIndexed { index, row ->
        val count = counts?.getOrNull(index)
        val baseLabel = stringResource(row)
        if (count != null) "$baseLabel ($count)" else baseLabel
    }.let { kotlinx.collections.immutable.persistentListOf(*it.toTypedArray()) }

    HorizontalTextTab(
        pagerState = pagerState,
        labels = resolvedNames,
        containerColor = containerColor,
        edgePadding = edgePadding,
    )
}

@Composable
fun HorizontalTextTab(
    pagerState: PagerState,
    labels: PersistentList<String>,
    containerColor: Color,
    edgePadding: Dp = 0.dp,
) {
    if (labels.isEmpty()) return

    val currentPage = pagerState.currentPage.coerceIn(0, labels.lastIndex)
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val glassStyle = com.lagradost.cloudstream4.compose.LocalGlassStyle.current
    val tabShape = RoundedCornerShape(
        (glassStyle.cornerRadiusDp + 2).coerceIn(14, 24).dp
    )
    val glassAlpha = if (containerColor == Color.Transparent || glassStyle.hasWallpaper) {
        (glassStyle.containerAlpha * 0.48f).coerceIn(0.20f, 0.50f)
    } else {
        (glassStyle.containerAlpha * 0.82f).coerceIn(0.45f, 0.85f)
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp)
            .liquidGlass(
                shape = tabShape,
                containerAlpha = glassAlpha,
                borderAlpha = maxOf(glassStyle.borderAlpha, 0.14f),
            )
    ) {
        val tabWidth = ((maxWidth - edgePadding * 2.0f) / labels.size).coerceAtLeast(78.dp)

        androidx.compose.runtime.key(labels.size) {
            SecondaryScrollableTabRow(
                selectedTabIndex = currentPage,
                edgePadding = edgePadding,
                containerColor = Color.Transparent,
                indicator = {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(42.dp)
                            .zIndex(-1.0f)
                            .tabIndicatorOffset(currentPage, matchContentSize = false)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 4.dp, vertical = 5.dp)
                                .circle()
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.22f))
                                .border(
                                    width = 1.dp,
                                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.48f),
                                    shape = CircleShape
                                )
                        )
                    }
                },
                divider = { }
            ) {
                labels.forEachIndexed { index, tabLabel ->
                    val selected = index == currentPage
                    Tab(
                        modifier = Modifier
                            .height(42.dp)
                            .widthIn(min = tabWidth)
                            .circle(),
                        selected = selected,
                        onClick = {
                            scope.launch {
                                pagerState.animateScrollToPage(index.coerceIn(0, labels.lastIndex))
                            }
                        },
                        text = {
                            Text(
                                text = tabLabel,
                                maxLines = 1,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (selected) {
                                    MaterialTheme.colorScheme.onBackground
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                    )
                }
            }
        }
    }
}

@PreviewLightDark
@Composable
fun Preview() {
    CloudStreamPreviewTheme {
        val list = persistentListOf(
            R.string.downloaded,
            R.string.type_reading,
            R.string.type_dropped,
            R.string.type_completed,
            R.string.type_completed,
            R.string.type_completed,
            R.string.type_completed,
            R.string.type_completed,
            R.string.type_completed,
            R.string.type_completed,
            R.string.type_completed,
            R.string.type_completed
        )
        val pager = rememberPagerState() { list.size }
        HorizontalTab(pager, list, Color.Transparent)
    }
}