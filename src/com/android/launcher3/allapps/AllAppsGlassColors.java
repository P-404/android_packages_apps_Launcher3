/*
 * Copyright (C) 2026 The 404 Project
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

package com.android.launcher3.allapps;

import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Color;

import androidx.core.graphics.ColorUtils;

import com.android.launcher3.R;

/**
 * 404: the glass drawer's colors, the quick settings' (SystemUI's ShadeColors#shadePanel and the
 * Fresh shade's text): a tint over the blurred wallpaper, light or dark with the theme, and text
 * in the theme's color on it.
 */
public final class AllAppsGlassColors {

    /** The Fresh shade's text in the light theme (FreshShade.kt's LightColors#ink). */
    private static final int LIGHT_THEME_TEXT = 0xFF161829;

    private AllAppsGlassColors() {}

    /** The tint over the blurred wallpaper: the shade's panel, over its scrim. */
    public static int getTint(Context context) {
        int fg = getSystemColor(context, "shade_panel_fg");
        int bg = getSystemColor(context, "shade_panel_bg");
        int scrim = getSystemColor(context, "shade_panel_scrim");
        if (fg == 0 && bg == 0) {
            // Not in this framework: the launcher's own copy of the panel.
            fg = context.getColor(R.color.blur_shade_panel_fg);
            bg = context.getColor(R.color.blur_shade_panel_bg);
        }
        return ColorUtils.compositeColors(ColorUtils.compositeColors(fg, bg), scrim);
    }

    /**
     * The search bar's fill: the glass of the shade's footer buttons, tiles and notification
     * cards (the theme's surface effect 1).
     */
    public static int getSurface(Context context) {
        int surface = getSystemColor(context, "customColorSurfaceEffect1");
        if (surface != Color.TRANSPARENT) {
            return surface;
        }
        return isDarkText(context) ? 0x14000000 : 0x1CFFFFFF;
    }

    /** Whether the drawer's text is dark: in the light theme, as the shade's. */
    public static boolean isDarkText(Context context) {
        return (context.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) != Configuration.UI_MODE_NIGHT_YES;
    }

    /** The drawer's text color. */
    public static int getTextColor(Context context) {
        return isDarkText(context) ? LIGHT_THEME_TEXT : Color.WHITE;
    }

    private static int getSystemColor(Context context, String name) {
        int id = Resources.getSystem().getIdentifier(name, "color", "android");
        if (id == 0) {
            return Color.TRANSPARENT;
        }
        try {
            return context.getColor(id);
        } catch (Resources.NotFoundException e) {
            return Color.TRANSPARENT;
        }
    }
}
