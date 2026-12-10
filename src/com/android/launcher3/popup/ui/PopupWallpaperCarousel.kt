/*
 * Copyright (C) 2026 Project 404
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.launcher3.popup.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.android.launcher3.R
import com.android.launcher3.popup.RecentWallpapers
import com.android.launcher3.popup.ui.PopupMenuItemDimens.popupMenuItemHorizontalPadding
import com.android.launcher3.popup.ui.PopupMenuItemDimens.popupMenuItemWidth

/**
 * The recent wallpapers shown above the "Wallpaper & style" item of the workspace long press menu.
 *
 * @param items The recent wallpapers, the current one excluded.
 * @param onClick Called with the tapped wallpaper. The menu stays open: the caller applies it and
 *   closes the menu once the new wallpaper shows behind it.
 */
class PopupWallpaperCarousel(
    val items: List<RecentWallpapers.Item>,
    val onClick: (RecentWallpapers.Item) -> Unit,
) {
    /** Height the carousel adds to the system shortcuts section. */
    val height: Dp
        get() = WallpaperCarouselDimens.itemHeight + WallpaperCarouselDimens.verticalPadding * 2
}

/** The carousel of the popup being shown, if it has one. */
val LocalPopupWallpaperCarousel = compositionLocalOf<PopupWallpaperCarousel?> { null }

@Composable
fun WallpaperCarouselRow(carousel: PopupWallpaperCarousel) {
    var selectedId by remember { mutableStateOf<String?>(null) }
    Row(
        modifier =
            Modifier.size(popupMenuItemWidth, carousel.height)
                .padding(
                    horizontal = popupMenuItemHorizontalPadding,
                    vertical = WallpaperCarouselDimens.verticalPadding,
                ),
        horizontalArrangement = Arrangement.spacedBy(WallpaperCarouselDimens.itemSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        carousel.items.forEachIndexed { index, item ->
            val selected = selectedId
            val alpha by
                animateFloatAsState(
                    if (selected == null || selected == item.id) 1f else DIMMED_ALPHA,
                    label = "WallpaperAlpha",
                )
            val scale by
                animateFloatAsState(
                    if (selected == item.id) SELECTED_SCALE else 1f,
                    label = "WallpaperScale",
                )
            val description =
                item.title
                    ?: stringResource(
                        R.string.recent_wallpaper_content_description,
                        index + 1,
                        carousel.items.size,
                    )
            Image(
                bitmap = remember(item) { item.thumbnail.asImageBitmap() },
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier =
                    Modifier.width(WallpaperCarouselDimens.itemWidth)
                        .fillMaxHeight()
                        .graphicsLayer {
                            this.alpha = alpha
                            scaleX = scale
                            scaleY = scale
                        }
                        .clip(RoundedCornerShape(WallpaperCarouselDimens.cornerRadius))
                        .semantics { contentDescription = description }
                        .clickable(enabled = selected == null, role = Role.Button) {
                            selectedId = item.id
                            carousel.onClick(item)
                        },
            )
        }
    }
}

private object WallpaperCarouselDimens {
    val itemHeight = 72.dp
    val itemSpacing = 4.dp
    val cornerRadius = 12.dp
    val verticalPadding = 8.dp
    /** Sized for a full carousel, so that a shorter one does not stretch its thumbnails. */
    val itemWidth =
        (popupMenuItemWidth - popupMenuItemHorizontalPadding * 2 -
            itemSpacing * (RecentWallpapers.MAX_ITEMS - 1)) / RecentWallpapers.MAX_ITEMS
}

private const val DIMMED_ALPHA = 0.4f
private const val SELECTED_SCALE = 0.92f
