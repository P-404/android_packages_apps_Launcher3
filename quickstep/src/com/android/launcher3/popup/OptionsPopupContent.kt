/*
 * Copyright (C) 2026 The Android Open Source Project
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

package com.android.launcher3.popup

import android.graphics.Rect
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.android.launcher3.R
import com.android.launcher3.popup.ui.PopupMenuItem
import com.android.launcher3.popup.ui.PopupMenuItemDimens.systemShortcutIconPadding

/**
 * The workspace long press menu of [OptionsPopupDialog], laid out like Pixel Launcher's: one card
 * with the recent wallpapers on top of "Wallpaper & style", followed by the other options.
 *
 * @param wallpaperItem The "Wallpaper & style" option, if there is one.
 * @param otherItems The other options, in order.
 * @param wallpapers The recent wallpapers, the current one first. The carousel shows when there is
 *   more than one.
 * @param isApplying Whether a wallpaper is being set, which disables the carousel.
 * @param maxWidth The widest the menu can be on this screen.
 * @param maxHeight The tallest the menu can be on this screen; it scrolls past that.
 * @param onItemClick Called with a tapped option.
 * @param onWallpaperClick Called with a tapped wallpaper other than the selected one, and its
 *   bounds in the window.
 */
@Composable
fun OptionsPopupContent(
    wallpaperItem: PopupData?,
    otherItems: List<PopupData>,
    wallpapers: List<RecentWallpapers.Item>,
    isApplying: MutableState<Boolean>,
    maxWidth: Dp,
    maxHeight: Dp,
    onItemClick: (PopupData) -> Unit,
    onWallpaperClick: (RecentWallpapers.Item, Rect) -> Unit,
) {
    Column(
        modifier =
            Modifier.width(minOf(OptionsPopupDimens.width, maxWidth))
                .heightIn(max = maxHeight)
                .clip(RoundedCornerShape(OptionsPopupDimens.cornerRadius))
                .background(colorResource(R.color.materialColorSurfaceContainer))
                .verticalScroll(rememberScrollState())
                .padding(bottom = OptionsPopupDimens.contentBottomPadding)
    ) {
        if (wallpaperItem != null) {
            if (wallpapers.size > 1) {
                WallpaperCarousel(wallpapers, isApplying.value, onWallpaperClick)
            } else {
                Spacer(Modifier.height(OptionsPopupDimens.contentBottomPadding))
            }
            OptionsMenuItem(wallpaperItem, onItemClick)
        }
        otherItems.forEach { OptionsMenuItem(it, onItemClick) }
    }
}

@Composable
private fun OptionsMenuItem(item: PopupData, onClick: (PopupData) -> Unit) {
    val title = stringResource(item.labelResId)
    PopupMenuItem(
        modifier = Modifier.fillMaxWidth(),
        icon = {
            Spacer(modifier = Modifier.width(systemShortcutIconPadding))
            Icon(
                painter = painterResource(item.iconResId),
                contentDescription = null,
                tint = colorResource(R.color.materialColorOnSurface),
            )
        },
        title = title,
        itemContentDescription = title,
        onClick = { onClick(item) },
    )
}

/** The recent wallpapers; the selected one is wider and checked, like Pixel Launcher's. */
@Composable
private fun WallpaperCarousel(
    wallpapers: List<RecentWallpapers.Item>,
    isApplying: Boolean,
    onClick: (RecentWallpapers.Item, Rect) -> Unit,
) {
    var selectedId by remember { mutableStateOf(wallpapers.first().id) }
    Row(
        modifier =
            Modifier.fillMaxWidth()
                .padding(
                    top = OptionsPopupDimens.carouselTopPadding,
                    bottom = OptionsPopupDimens.carouselBottomPadding,
                )
                .height(OptionsPopupDimens.carouselHeight)
                .padding(horizontal = OptionsPopupDimens.carouselHorizontalPadding),
        horizontalArrangement = Arrangement.spacedBy(OptionsPopupDimens.carouselSpacing),
    ) {
        wallpapers.forEachIndexed { index, wallpaper ->
            val isSelected = wallpaper.id == selectedId
            val weight by
                animateFloatAsState(
                    if (isSelected) OptionsPopupDimens.SELECTED_WEIGHT else 1f,
                    label = "WallpaperTileWeight",
                )
            var bounds by remember { mutableStateOf(Rect()) }
            val description =
                wallpaper.title
                    ?: stringResource(
                        R.string.recent_wallpaper_content_description,
                        index + 1,
                        wallpapers.size,
                    )
            Box(
                modifier =
                    Modifier.weight(weight)
                        .fillMaxHeight()
                        .onGloballyPositioned {
                            val r = it.boundsInWindow()
                            bounds =
                                Rect(
                                    r.left.toInt(),
                                    r.top.toInt(),
                                    r.right.toInt(),
                                    r.bottom.toInt(),
                                )
                        }
                        .clip(RoundedCornerShape(OptionsPopupDimens.tileCornerRadius))
                        .background(Color(wallpaper.placeholderColor))
                        .semantics {
                            contentDescription = description
                            selected = isSelected
                        }
                        .clickable(enabled = !isApplying, role = Role.Button) {
                            if (!isSelected) {
                                selectedId = wallpaper.id
                                onClick(wallpaper, bounds)
                            }
                        },
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    bitmap = remember(wallpaper) { wallpaper.thumbnail.asImageBitmap() },
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                if (isSelected) {
                    Box(
                        modifier =
                            Modifier.size(OptionsPopupDimens.checkBackgroundSize)
                                .background(
                                    colorResource(android.R.color.system_accent1_300),
                                    CircleShape,
                                ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_wallpaper_selected),
                            contentDescription = null,
                            modifier = Modifier.size(OptionsPopupDimens.checkSize),
                            tint = colorResource(android.R.color.system_accent1_900),
                        )
                    }
                }
            }
        }
    }
}

/** Sizes of Pixel Launcher's options popup. */
object OptionsPopupDimens {
    val width = 348.dp
    val cornerRadius = 32.dp
    val contentBottomPadding = 6.dp
    val carouselHeight = 80.dp
    val carouselTopPadding = 16.dp
    val carouselBottomPadding = 8.dp
    val carouselHorizontalPadding = 16.dp
    val carouselSpacing = 8.dp
    val tileCornerRadius = 26.dp
    val checkBackgroundSize = 42.dp
    val checkSize = 20.dp
    /** Space kept free above and below the menu. */
    val screenMargin = 20.dp
    const val SELECTED_WEIGHT = 2.4f
}
