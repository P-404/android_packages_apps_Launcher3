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

import android.graphics.BlendMode;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Shader;

import com.android.launcher3.util.ApiWrapper;

/**
 * 404: the app drawer's edges, with no sheet behind it: what it draws fades as it scrolls under
 * the status bar, and under the search bar at the bottom, like OnePlus's drawer. As OnePlus's
 * (and View's fading edges): a layer for each band alone, its content cut by a gradient, so no
 * full-size layer and no blur. What shows under the search bar, its own backdrop blur softens.
 *
 * <p>The bands are in the drawer's coordinates. Top: clear from {@code topClear} down; 30% at
 * {@code anchor}, ramping smoothly to clear below it; above it fading on to nothing at the top of
 * the screen. Bottom: clear down to {@code bottomClear}, easing in from there to 24% at the
 * search bar's top (OnePlus's mask) and gone at its bottom, and below it.
 */
final class AllAppsGlassEdges {

    private static final float EDGE_ALPHA = 0.3f;
    private static final float UNDER_ALPHA = 0.24f;
    // Stops the edges' curves are drawn with: under 0.5% off.
    private static final int ANCHOR_STOPS = 8;
    private static final int RAMP_STOPS = 12;

    private final Paint mTopPaint = newMaskPaint();
    private final Paint mBottomPaint = newMaskPaint();
    private final Matrix mTopMatrix = new Matrix();
    private final Matrix mBottomMatrix = new Matrix();

    private float mAnchor = Float.NaN;
    private float mTopClear;
    private float mBottomClear;
    private float mSearchTop;
    private float mSearchBottom;

    private int mTopSave = -1;
    private int mBottomSave = -1;
    private boolean mOpen;

    private static Paint newMaskPaint() {
        Paint paint = new Paint();
        paint.setBlendMode(BlendMode.DST_OUT);
        return paint;
    }

    /**
     * Sets the bands, in the drawer's coordinates as laid out (not stretched). Returns whether they
     * changed.
     */
    boolean setBands(float anchor, float topClear, float bottomClear, float searchTop,
            float searchBottom) {
        if (anchor == mAnchor && topClear == mTopClear && bottomClear == mBottomClear
                && searchTop == mSearchTop && searchBottom == mSearchBottom) {
            return false;
        }
        mAnchor = anchor;
        mTopClear = topClear;
        mBottomClear = bottomClear;
        mSearchTop = searchTop;
        mSearchBottom = searchBottom;

        // The gradients take what's cut, the rest of what shows.
        anchor = Math.max(1, anchor);
        topClear = Math.max(anchor + 1, topClear);
        // One smooth curve, nothing at the top, EDGE_ALPHA at the anchor, all at topClear: eased
        // at both ends, and through the anchor at one slope (monotone cubic Hermite, the harmonic
        // mean of its two sides' slopes), so no crease anywhere.
        float slopeAbove = EDGE_ALPHA / anchor;
        float slopeBelow = (1 - EDGE_ALPHA) / (topClear - anchor);
        float slope = 2 * slopeAbove * slopeBelow / (slopeAbove + slopeBelow);
        int[] colors = new int[ANCHOR_STOPS + RAMP_STOPS + 1];
        float[] positions = new float[colors.length];
        for (int i = 0; i <= ANCHOR_STOPS; i++) {
            float t = (float) i / ANCHOR_STOPS;
            positions[i] = anchor * t / topClear;
            colors[i] = cut(hermite(t, 0, EDGE_ALPHA, 0, slope * anchor));
        }
        for (int i = 1; i <= RAMP_STOPS; i++) {
            float t = (float) i / RAMP_STOPS;
            positions[ANCHOR_STOPS + i] = (anchor + (topClear - anchor) * t) / topClear;
            colors[ANCHOR_STOPS + i] = cut(hermite(t, EDGE_ALPHA, 1,
                    slope * (topClear - anchor), 0));
        }
        mTopPaint.setShader(new LinearGradient(0, 0, 0, topClear, colors, positions,
                Shader.TileMode.CLAMP));

        searchBottom = Math.max(searchTop + 1, searchBottom);
        bottomClear = Math.min(searchTop - 1, bottomClear);
        float length = searchBottom - bottomClear;
        float ramp = searchTop - bottomClear;
        float under = searchBottom - searchTop;
        // The top's curve, mirrored: all at bottomClear, UNDER_ALPHA at the search bar's top,
        // nothing at its bottom; eased at both ends and through the bar's top at one slope.
        slopeAbove = (1 - UNDER_ALPHA) / ramp;
        slopeBelow = UNDER_ALPHA / under;
        slope = 2 * slopeAbove * slopeBelow / (slopeAbove + slopeBelow);
        colors = new int[RAMP_STOPS + ANCHOR_STOPS + 1];
        positions = new float[colors.length];
        for (int i = 0; i <= RAMP_STOPS; i++) {
            float t = (float) i / RAMP_STOPS;
            positions[i] = ramp * t / length;
            colors[i] = cut(hermite(t, 1, UNDER_ALPHA, 0, -slope * ramp));
        }
        for (int i = 1; i <= ANCHOR_STOPS; i++) {
            float t = (float) i / ANCHOR_STOPS;
            positions[RAMP_STOPS + i] = (ramp + under * t) / length;
            colors[RAMP_STOPS + i] = cut(hermite(t, UNDER_ALPHA, 0, -slope * under, 0));
        }
        mBottomPaint.setShader(new LinearGradient(0, bottomClear, 0, searchBottom, colors,
                positions, Shader.TileMode.CLAMP));
        return true;
    }

    /** The cubic from {@code from} to {@code to} over t in [0, 1], at slopes (per t) given. */
    private static float hermite(float t, float from, float to, float slopeFrom, float slopeTo) {
        float t2 = t * t;
        float t3 = t2 * t;
        return (2 * t3 - 3 * t2 + 1) * from + (t3 - 2 * t2 + t) * slopeFrom
                + (-2 * t3 + 3 * t2) * to + (t3 - t2) * slopeTo;
    }

    private static int cut(float shown) {
        return Math.round((1 - shown) * 255) << 24;
    }

    boolean isOpen() {
        return mOpen;
    }

    /** Where the top band fades most visibly: its 30% at the status bar. */
    float getTopAnchor() {
        return mAnchor;
    }

    /** Where the bottom band meets the search bar. */
    float getBottomAnchor() {
        return mSearchTop;
    }

    /**
     * Starts fading what's drawn next, till close: the bands moved by {@code topShift} and
     * {@code bottomShift}, down positive, so a stretch of what's drawn leaves them still on
     * screen.
     */
    void open(Canvas canvas, ApiWrapper api, int width, int height, float topShift,
            float bottomShift) {
        if (Float.isNaN(mAnchor)) {
            return;
        }
        mTopMatrix.setTranslate(0, topShift);
        mBottomMatrix.setTranslate(0, bottomShift);
        mTopPaint.getShader().setLocalMatrix(mTopMatrix);
        mBottomPaint.getShader().setLocalMatrix(mBottomMatrix);
        mTopSave = api.saveUnclippedLayer(canvas, 0, (int) Math.floor(Math.min(0, topShift)),
                width, (int) Math.ceil(mTopClear + topShift));
        mBottomSave = api.saveUnclippedLayer(canvas, 0,
                (int) Math.floor(Math.min(mBottomClear, mSearchTop) + bottomShift), width,
                (int) Math.ceil(Math.max(height, mSearchBottom) + Math.max(0, bottomShift)));
        mOpen = true;
    }

    /** Cuts what was drawn since open by the bands. */
    void close(Canvas canvas, ApiWrapper api) {
        if (mBottomSave >= 0) {
            api.restoreUnclippedLayer(canvas, mBottomSave, mBottomPaint);
        }
        if (mTopSave >= 0) {
            api.restoreUnclippedLayer(canvas, mTopSave, mTopPaint);
        }
        mTopSave = -1;
        mBottomSave = -1;
        mOpen = false;
    }
}
