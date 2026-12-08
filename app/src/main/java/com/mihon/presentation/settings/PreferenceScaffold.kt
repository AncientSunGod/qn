package com.mihon.presentation.settings

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.FocusRequester.Companion.FocusRequesterFactory.component1
import androidx.compose.ui.focus.FocusRequester.Companion.FocusRequesterFactory.component2
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import com.lagradost.cloudstream4.compose.LocalGlassStyle
import com.mihon.material.AppBar
import com.mihon.material.Scaffold

@Composable
fun PreferenceScaffold(
    title: String,
    actions: @Composable RowScope.() -> Unit = {},
    onBackPressed: (() -> Unit)? = null,
    itemsProvider: @Composable () -> List<Preference>,
) {
    val (top, bottom) = remember { FocusRequester.createRefs() }
    val hasWallpaper = LocalGlassStyle.current.hasWallpaper
    val layoutDirection = LocalLayoutDirection.current

    Scaffold(
        containerColor = if (hasWallpaper) Color.Transparent else MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
        topBar = {
            AppBar(
                modifier = Modifier.focusRequester(top).focusProperties {
                    down = bottom
                },
                backgroundColor = if (hasWallpaper) {
                    MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.55f)
                } else {
                    null
                },
                title = title,
                navigateUp = onBackPressed,
                actions = actions,
                scrollBehavior = it,
            )
        },
        content = { contentPadding ->
            val adjustedPadding = PaddingValues(
                start = contentPadding.calculateLeftPadding(layoutDirection),
                top = contentPadding.calculateTopPadding(),
                end = contentPadding.calculateRightPadding(layoutDirection),
                bottom = contentPadding.calculateBottomPadding() + 104.dp,
            )
            PreferenceScreen(
                modifier = Modifier.focusRequester(bottom).focusProperties {
                    up = top
                },
                items = itemsProvider(),
                contentPadding = adjustedPadding,
            )
        },
    )
}
