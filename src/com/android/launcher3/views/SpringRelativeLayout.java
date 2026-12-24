/*
 * Copyright (C) 2018 The Android Open Source Project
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
package com.android.launcher3.views;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.RenderNode;
import android.util.AttributeSet;
import android.view.View;
import android.widget.EdgeEffect;
import android.widget.RelativeLayout;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;
import androidx.recyclerview.widget.RecyclerView.EdgeEffectFactory;

import com.android.launcher3.util.ApiWrapper;


/**
 * View group to allow rendering overscroll effect in a child at the parent level
 */
public class SpringRelativeLayout extends RelativeLayout {

    // fixed edge at the time force is applied
    private final EdgeEffect mEdgeGlowTop;
    private final EdgeEffect mEdgeGlowBottom;

    // P404: this frame's stretch (HWUI direction: top +, bottom -), and a view held still.
    // EdgeEffect's stretch intensities and HWUI's stretch shader's interpolation strength.
    private static final float LINEAR_STRETCH_INTENSITY = 0.016f;
    private static final float EXP_STRETCH_INTENSITY = 0.016f;
    private static final float SCROLL_DIST_AFFECTED_BY_EXP_STRETCH = 0.33f;
    private static final float STRETCH_INTERPOLATION = 0.7f;
    private static final float STRETCH_FLAT = 1 - STRETCH_INTERPOLATION;
    private float mStretch;
    // P404: with the bounce, drawChild moves the children, so the fixed view isn't clipped.
    private float mBounceShift;
    private Boolean mEdgeBounce;
    private RenderNode mBounceNode;
    private View mStretchFixedView;
    private final Matrix mStretchFixedMatrix = new Matrix();

    public SpringRelativeLayout(Context context) {
        this(context, null);
    }

    public SpringRelativeLayout(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public SpringRelativeLayout(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        mEdgeGlowTop = new EdgeEffect(context, attrs);
        mEdgeGlowBottom = new EdgeEffect(context, attrs);
        // P404: reading the bounce makes these edges bounce from their first frame.
        ApiWrapper api = ApiWrapper.INSTANCE.get(context);
        api.getEdgeBounceOffset(mEdgeGlowTop);
        api.getEdgeBounceOffset(mEdgeGlowBottom);
        setWillNotDraw(false);
    }

    @Override
    public void draw(Canvas canvas) {
        // P404: the stretch only sets this view's RenderNode; set first, it applies this frame.
        if (canvas.isHardwareAccelerated() && isEdgeBounce()) {
            // The edge effects animate here, and set their bounce on a node nothing draws.
            if (mBounceNode == null) {
                mBounceNode = new RenderNode("SpringRelativeLayout bounce");
            }
            drawEdgeEffects(mBounceNode.beginRecording(getWidth(), getHeight()));
            mBounceNode.endRecording();
            ApiWrapper api = ApiWrapper.INSTANCE.get(getContext());
            mBounceShift = (api.getEdgeBounceOffset(mEdgeGlowTop)
                    - api.getEdgeBounceOffset(mEdgeGlowBottom)) * getHeight();
            super.draw(canvas);
        } else if (canvas.isHardwareAccelerated()) {
            drawEdgeEffects(canvas);
            updateStretch();
            super.draw(canvas);
        } else {
            super.draw(canvas);
            drawEdgeEffects(canvas);
        }
    }

    private boolean isEdgeBounce() {
        if (mEdgeBounce == null) {
            mEdgeBounce = ApiWrapper.INSTANCE.get(getContext()).isEdgeBounce();
        }
        return mEdgeBounce;
    }

    @Override
    protected boolean drawChild(Canvas canvas, View child, long drawingTime) {
        if (mBounceShift == 0 || child == mStretchFixedView) {
            return super.drawChild(canvas, child, drawingTime);
        }
        final int save = canvas.save();
        canvas.translate(0, mBounceShift);
        final boolean more = super.drawChild(canvas, child, drawingTime);
        canvas.restoreToCount(save);
        return more;
    }

    private void drawEdgeEffects(Canvas canvas) {
        if (!mEdgeGlowTop.isFinished()) {
            final int restoreCount = canvas.save();
            canvas.translate(0, 0);
            mEdgeGlowTop.setSize(getWidth(), getHeight());
            if (mEdgeGlowTop.draw(canvas)) {
                postInvalidateOnAnimation();
            }
            canvas.restoreToCount(restoreCount);
        }
        if (!mEdgeGlowBottom.isFinished()) {
            final int restoreCount = canvas.save();
            final int width = getWidth();
            final int height = getHeight();
            canvas.translate(-width, height);
            canvas.rotate(180, width, 0);
            mEdgeGlowBottom.setSize(width, height);
            if (mEdgeGlowBottom.draw(canvas)) {
                postInvalidateOnAnimation();
            }
            canvas.restoreToCount(restoreCount);
        }
    }

    /** P404: holds [view] still while the stretch moves the rest of the content. */
    public void setStretchFixedView(View view) {
        if (mStretchFixedView == view) {
            return;
        }
        if (mStretchFixedView != null) {
            mStretchFixedView.setAnimationMatrix(null);
        }
        mStretchFixedView = view;
        applyStretchFixedView();
    }

    /**
     * Where the content the stretch draws at [y] is, in this view as laid out: its shader's
     * sampling (HWUI StretchEffect), so content placed there shows at [y].
     */
    public float getStretchSource(float y) {
        float o = mStretch;
        float h = getHeight();
        if (o == 0 || h <= 0) {
            return y;
        }
        if (o > 0) {
            float offset = h - y;
            float intensity = o * (STRETCH_FLAT + STRETCH_INTERPOLATION * offset / h);
            return h / (1 + o) - offset / (1 + intensity);
        }
        float intensity = -o * (STRETCH_FLAT + STRETCH_INTERPOLATION * y / h);
        return h - (h / (1 - o) - y / (1 + intensity));
    }

    /** The stretch this frame's edge effects set, as EdgeEffect#draw sets it. */
    private void updateStretch() {
        float stretch = 0;
        if (!mEdgeGlowTop.isFinished()) {
            stretch += dampStretchVector(mEdgeGlowTop.getDistance());
        }
        if (!mEdgeGlowBottom.isFinished()) {
            stretch -= dampStretchVector(mEdgeGlowBottom.getDistance());
        }
        if (stretch != mStretch) {
            mStretch = stretch;
            applyStretchFixedView();
        }
    }

    private void applyStretchFixedView() {
        View view = mStretchFixedView;
        if (view == null) {
            return;
        }
        float center = view.getTop() + view.getTranslationY() + view.getHeight() / 2f;
        float shift = getStretchSource(center) - center;
        if (shift == 0) {
            view.setAnimationMatrix(null);
        } else {
            mStretchFixedMatrix.setTranslate(0, shift);
            view.setAnimationMatrix(mStretchFixedMatrix);
        }
    }

    // EdgeEffect's dampStretchVector.
    private static float dampStretchVector(float distance) {
        float overscroll = Math.min(Math.abs(distance), 1f);
        double exp = EXP_STRETCH_INTENSITY
                * (1 - Math.exp(-overscroll * Math.E / SCROLL_DIST_AFFECTED_BY_EXP_STRETCH));
        return (float) (LINEAR_STRETCH_INTENSITY * overscroll + exp);
    }



    /**
     * Absorbs the velocity as a result for swipe-up fling
     */
    protected void absorbSwipeUpVelocity(int velocity) {
        mEdgeGlowBottom.onAbsorb(velocity);
        invalidate();
    }

    protected void absorbPullDeltaDistance(float deltaDistance, float displacement) {
        mEdgeGlowBottom.onPull(deltaDistance, displacement);
        invalidate();
    }

    public void onRelease() {
        mEdgeGlowBottom.onRelease();
    }

    public EdgeEffectFactory createEdgeEffectFactory() {
        return new ProxyEdgeEffectFactory();
    }

    private class ProxyEdgeEffectFactory extends EdgeEffectFactory {

        @NonNull @Override
        protected EdgeEffect createEdgeEffect(RecyclerView view, int direction) {
            if (direction == DIRECTION_TOP) {
                return new EdgeEffectProxy(getContext(), mEdgeGlowTop, /* settlingList= */ null);
            }
            if (direction == DIRECTION_BOTTOM) {
                // Move the whole container at the bottom too, so a bounce doesn't slide the list
                // under the views above it.
                return new EdgeEffectProxy(getContext(), mEdgeGlowBottom, /* settlingList= */ view);
            }
            return super.createEdgeEffect(view, direction);
        }
    }

    private class EdgeEffectProxy extends EdgeEffect {

        private final EdgeEffect mParent;
        // P404: the list that catches this edge as it settles, only at the bottom and at its end.
        private final RecyclerView mSettlingList;
        // Whether the list is pulling this edge, in the current drag.
        private boolean mPulling;

        EdgeEffectProxy(Context context, EdgeEffect parent, RecyclerView settlingList) {
            super(context);
            mParent = parent;
            mSettlingList = settlingList;
        }

        @Override
        public boolean draw(Canvas canvas) {
            return false;
        }

        private void invalidateParentScrollEffect() {
            if (!mParent.isFinished()) {
                invalidate();
            }
        }

        @Override
        public void onAbsorb(int velocity) {
            mPulling = false;
            mParent.onAbsorb(velocity);
            invalidateParentScrollEffect();
        }

        @Override
        public void onPull(float deltaDistance) {
            mPulling = true;
            mParent.onPull(deltaDistance);
            invalidateParentScrollEffect();
        }

        @Override
        public void onPull(float deltaDistance, float displacement) {
            mPulling = true;
            mParent.onPull(deltaDistance, displacement);
            invalidateParentScrollEffect();
        }

        @Override
        public float onPullDistance(float deltaDistance, float displacement) {
            mPulling = true;
            float consumed = mParent.onPullDistance(deltaDistance, displacement);
            invalidateParentScrollEffect();
            return consumed;
        }

        @Override
        public float getDistance() {
            boolean caught = mPulling
                    || (mSettlingList != null && !mSettlingList.canScrollVertically(1));
            return caught ? mParent.getDistance() : 0;
        }

        @Override
        public void onRelease() {
            mPulling = false;
            mParent.onRelease();
            invalidateParentScrollEffect();
        }

        @Override
        public void finish() {
            mPulling = false;
            mParent.finish();
        }

        @Override
        public boolean isFinished() {
            return mParent.isFinished();
        }
    }
}