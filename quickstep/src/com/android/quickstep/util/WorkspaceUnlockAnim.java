/*
 * Copyright (C) 2021 The Android Open Source Project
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
package com.android.quickstep.util;

import static com.android.app.animation.Interpolators.EMPHASIZED_DECELERATE;

import android.graphics.Point;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.view.View;

import com.android.launcher3.CellLayout;
import com.android.launcher3.Launcher;
import com.android.launcher3.ShortcutAndWidgetContainer;
import com.android.launcher3.Utilities;
import com.android.launcher3.Workspace;
import com.android.launcher3.qsb.SmartspaceViewContainer;

import java.util.ArrayList;
import java.util.List;

/**
 * Animation to animate in a workspace during the unlock transition.
 *
 * 404: the workspace comes in out of a blur that is gone about halfway, while it fades in, grows
 * and rises into place. The lockscreen blurs away over it meanwhile (KeyguardUnlockAnimation
 * Controller#playLockscreenExit in SystemUI).
 */
// TODO(b/219444608): use SCALE_PROPERTY_FACTORY once the scale is reset to 1.0 after unlocking.
public class WorkspaceUnlockAnim {
    /** Scale for the workspace icons at the beginning of the animation. */
    private static final float START_SCALE = 0.9f;

    /** Starting translation Y value for the animation. */
    private static final int START_TRANSLATION_DP = 20;

    /** The blur the workspace comes out of. */
    private static final int START_BLUR_DP = 12;

    /** How far into the animation the workspace is opaque, and sharp. */
    private static final float FADE_END = 0.35f;
    private static final float BLUR_END = 0.55f;

    private final Launcher mLauncher;

    /** The views being animated in, each drawn once as a layer; empty when there is no unlock. */
    private final List<View> mTargets = new ArrayList<>();
    private View mPageIndicator;

    public WorkspaceUnlockAnim(Launcher launcher) {
        mLauncher = launcher;
    }

    /**
     * Called when we're about to make the Launcher window visible and play the unlock animation.
     *
     * @param animateSmartspace whether the smartspace moves in from the lockscreen on its own, so
     *                          that only the views around it can be animated, rather than the page.
     */
    public void prepareForUnlock(boolean animateSmartspace) {
        // Leave nothing behind of an unlock that never played.
        setUnlockAmount(1f);

        Workspace<?> workspace = mLauncher.getWorkspace();
        final Point workspaceCenter = new Point(
                workspace.getLeft() + workspace.getWidth() / 2,
                workspace.getTop() + workspace.getHeight() / 2);

        CellLayout currentPage = workspace.getScreenWithId(
                workspace.getScreenIdForPageIndex(workspace.getCurrentPage()));
        if (currentPage != null) {
            ShortcutAndWidgetContainer container = currentPage.getShortcutsAndWidgets();
            if (animateSmartspace) {
                for (int i = 0; i < container.getChildCount(); i++) {
                    View cell = container.getChildAt(i);
                    if (!(cell instanceof SmartspaceViewContainer)) {
                        mTargets.add(cell);
                    }
                }
            } else {
                mTargets.add(container);
            }
        }
        mTargets.add(mLauncher.getHotseat());
        mTargets.forEach(v -> setViewPivotTowardsPoint(v, workspaceCenter));
        mPageIndicator = workspace.getPageIndicator();

        setUnlockAmount(0f);
    }

    private void setViewPivotTowardsPoint(View view, Point point) {
        float centerX = view.getX() + view.getWidth() / 2;
        float centerY = view.getY() + view.getHeight() / 2;
        float offsetX = point.x - centerX;
        float offsetY = point.y - centerY;
        float clipX = Math.min(view.getWidth() / 2, Math.abs(offsetX));
        float clipY = Math.min(view.getHeight() / 2, Math.abs(offsetY));
        view.setPivotX(view.getWidth() / 2 + (clipX * (offsetX > 0 ? 1 : -1)));
        view.setPivotY(view.getHeight() / 2 + (clipY * (offsetY > 0 ? 1 : -1)));
    }

    /** Sets how far the workspace has come in, linear in time: 0 is hidden, 1 is in place. */
    public void setUnlockAmount(float amount) {
        final float moved = EMPHASIZED_DECELERATE.getInterpolation(amount);
        final float scale = START_SCALE + (1f - START_SCALE) * moved;
        final float translationY = Utilities.dpToPx(START_TRANSLATION_DP) * (1f - moved);
        // Transition alpha, as the launcher's states animate the views' own.
        final float alpha = Math.min(1f, amount / FADE_END);
        final float blurred = 1f - Math.min(1f, amount / BLUR_END);
        final float radius = Utilities.dpToPx(START_BLUR_DP) * blurred * blurred;
        final RenderEffect blur = radius > 0.5f
                ? RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.DECAL) : null;

        for (View v : mTargets) {
            v.setScaleX(scale);
            v.setScaleY(scale);
            v.setTranslationY(translationY);
            v.setTransitionAlpha(alpha);
            v.setRenderEffect(blur);
        }
        if (mPageIndicator != null) {
            mPageIndicator.setTransitionAlpha(alpha);
        }

        if (amount >= 1f) {
            mTargets.clear();
            mPageIndicator = null;
        }
    }
}
