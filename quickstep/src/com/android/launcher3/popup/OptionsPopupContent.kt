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
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.android.launcher3.R
import com.android.launcher3.popup.ui.PopupMenuItemDimens.popupMenuItemHeight
import com.android.launcher3.popup.ui.PopupMenuItemDimens.popupMenuItemHorizontalPadding
import com.android.launcher3.popup.ui.PopupMenuItemDimens.popupMenuItemIconSpacerWidth
import com.android.launcher3.popup.ui.PopupMenuItemDimens.popupMenuItemWidth
import com.android.launcher3.popup.ui.PopupMenuStyles
import com.android.launcher3.util.BlurBackgroundHelper

/**
 * The content of [OptionsPopupDialog], laid out as Pixel Launcher's: one card, blurred when blur
 * is enabled, with the recent wallpapers on top of "Wallpaper & style", followed by the other
 * options.
 *
 * @param wallpaperItem The "Wallpaper & style" option, if there is one.
 * @param otherItems The other options, in order.
 * @param wallpapers The recent wallpapers, the current one first. The carousel shows when there is
 *   more than one.
 * @param isApplying Whether a wallpaper is being set, which disables the carousel.
 * @param isBlurEnabled Whether the card blurs what is behind it.
 * @param maxHeight The tallest the menu can be; it scrolls past that.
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
    isBlurEnabled: Boolean,
    maxHeight: Dp,
    onItemClick: (PopupData) -> Unit,
    onWallpaperClick: (RecentWallpapers.Item, Rect) -> Unit,
) {
    Column(
        modifier =
            Modifier.widthIn(max = OptionsPopupDimens.width)
                .heightIn(max = maxHeight)
                .verticalScroll(rememberScrollState())
                .padding(vertical = OptionsPopupDimens.contentSpacerHeight)
    ) {
        OptionsItemContainer(isBlurEnabled) {
            Column(modifier = Modifier.padding(bottom = OptionsPopupDimens.contentBottomPadding)) {
                if (wallpaperItem != null) {
                    if (wallpapers.size > 1) {
                        WallpaperCarousel(wallpapers, isApplying.value, onWallpaperClick)
                    }
                    OptionsMenuItem(wallpaperItem, onItemClick)
                }
                otherItems.forEach { OptionsMenuItem(it, onItemClick) }
            }
        }
    }
}

/** The card of the menu, which blurs what is behind it when blur is enabled. */
@Composable
private fun OptionsItemContainer(isBlurEnabled: Boolean, content: @Composable () -> Unit) {
    val view = LocalView.current
    val context = LocalContext.current
    val density = LocalDensity.current
    val cornerRadius = with(density) { OptionsPopupDimens.cornerRadius.toPx() }
    val blurRadius = with(density) { OptionsPopupDimens.blurRadius.toPx() }
    val blurDrawable = remember {
        view.viewRootImpl?.createBackgroundBlurDrawable()?.apply {
            setBlurRadius(blurRadius.toInt())
            setCornerRadius(cornerRadius, cornerRadius, cornerRadius, cornerRadius)
            setVisible(false, false)
        }
    }
    val blurModifier =
        if (isBlurEnabled) {
            Modifier.drawBehind {
                blurDrawable?.let {
                    it.setVisible(true, false)
                    it.setBounds(0, 0, size.width.toInt(), size.height.toInt())
                    drawIntoCanvas { canvas -> it.draw(canvas.nativeCanvas) }
                }
            }
        } else {
            SideEffect { blurDrawable?.setVisible(false, false) }
            Modifier
        }
    Box(
        modifier =
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(OptionsPopupDimens.cornerRadius))
                .then(blurModifier)
                .background(
                    Color(BlurBackgroundHelper.getBlurPanelColorWithSE0(context, isBlurEnabled))
                )
    ) {
        content()
    }
}

/** An option, as PopupMenuItem shows them on a blurred menu. */
@Composable
private fun OptionsMenuItem(item: PopupData, onClick: (PopupData) -> Unit) {
    val title = stringResource(item.labelResId)
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isFocused by interactionSource.collectIsFocusedAsState()
    Surface(
        modifier = Modifier.fillMaxWidth().size(popupMenuItemWidth, popupMenuItemHeight),
        shape = RoundedCornerShape(OptionsPopupDimens.itemCornerRadius),
        color =
            if (!isHovered) Color.Transparent
            else colorResource(R.color.materialColorSurfaceVariant),
        border =
            if (isFocused) BorderStroke(3.dp, colorResource(R.color.materialColorSecondary))
            else null,
    ) {
        Row(
            modifier =
                Modifier.fillMaxSize()
                    .hoverable(interactionSource)
                    .clickable(
                        interactionSource = interactionSource,
                        indication = null,
                        role = Role.Button,
                    ) {
                        onClick(item)
                    }
                    .padding(horizontal = popupMenuItemHorizontalPadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(item.iconResId),
                contentDescription = null,
                modifier = Modifier.size(OptionsPopupDimens.itemIconSize),
                tint = colorResource(R.color.materialColorOnSurface),
            )
            Spacer(modifier = Modifier.width(popupMenuItemIconSpacerWidth))
            Text(
                text = title,
                color = colorResource(R.color.materialColorOnSurface),
                style = PopupMenuStyles.popupMenuItemTextStyle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** The recent wallpapers; the selected one is wider and checked. */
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
        verticalAlignment = Alignment.Top,
    ) {
        wallpapers.forEachIndexed { index, wallpaper ->
            val isSelected = wallpaper.id == selectedId
            val weight by
                animateFloatAsState(
                    if (isSelected) OptionsPopupDimens.SELECTED_WEIGHT else 1f,
                    label = "WallpaperTileWeight",
                )
            var bounds by remember { mutableStateOf(Rect()) }
            WallpaperTile(
                wallpaper = wallpaper,
                description =
                    wallpaper.title
                        ?: stringResource(
                            R.string.recent_wallpaper_content_description,
                            index + 1,
                            wallpapers.size,
                        ),
                isSelected = isSelected,
                enabled = !isApplying,
                onClick = {
                    if (!isSelected) {
                        selectedId = wallpaper.id
                        onClick(wallpaper, bounds)
                    }
                },
                modifier =
                    Modifier.weight(weight).fillMaxSize().onGloballyPositioned {
                        val r = it.boundsInWindow()
                        bounds =
                            Rect(r.left.toInt(), r.top.toInt(), r.right.toInt(), r.bottom.toInt())
                    },
            )
        }
    }
}

@Composable
private fun WallpaperTile(
    wallpaper: RecentWallpapers.Item,
    description: String,
    isSelected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    val cornerRadius by
        animateDpAsState(OptionsPopupDimens.tileCornerRadius, label = "WallpaperTileCorners")
    Box(
        modifier =
            modifier
                .semantics { selected = isSelected }
                .clip(RoundedCornerShape(cornerRadius))
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .background(Color(wallpaper.placeholderColor)),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            bitmap = remember(wallpaper) { wallpaper.thumbnail.asImageBitmap() },
            contentDescription = description,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        if (isSelected) {
            Box(
                modifier =
                    Modifier.size(OptionsPopupDimens.checkBackgroundSize)
                        .background(colorResource(android.R.color.system_accent1_300), CircleShape),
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

/** Sizes of Pixel Launcher's options popup. */
object OptionsPopupDimens {
    val width = 348.dp
    val cornerRadius = 32.dp
    val blurRadius = 34.dp
    val contentSpacerHeight = 2.dp
    val contentBottomPadding = 6.dp
    val itemCornerRadius = 24.dp
    val itemIconSize = 24.dp
    val carouselHeight = 80.dp
    val carouselTopPadding = 16.dp
    val carouselBottomPadding = 8.dp
    val carouselHorizontalPadding = 16.dp
    val carouselSpacing = 8.dp
    val tileCornerRadius = 26.dp
    val checkBackgroundSize = 42.dp
    val checkSize = 20.dp
    /** Size of the area around a touch that the menu opens next to. */
    val anchorSize = 32.dp
    /** Space kept free above and below the menu. */
    val screenMargin = 40.dp
    const val SELECTED_WEIGHT = 2.4f
}
