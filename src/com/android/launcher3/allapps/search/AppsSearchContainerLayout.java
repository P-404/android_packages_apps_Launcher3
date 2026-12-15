/*
 * Copyright (C) 2017 The Android Open Source Project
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
package com.android.launcher3.allapps.search;

import static com.android.launcher3.Utilities.prefixTextWithIcon;

import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Rect;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.text.Selection;
import android.text.SpannableStringBuilder;
import android.text.method.TextKeyListener;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.ViewGroup.MarginLayoutParams;

import com.android.launcher3.ExtendedEditText;
import com.android.launcher3.Insettable;
import com.android.launcher3.R;
import com.android.launcher3.Utilities;
import com.android.launcher3.allapps.ActivityAllAppsContainerView;
import com.android.launcher3.allapps.AllAppsGlassColors;
import com.android.launcher3.allapps.AllAppsStore;
import com.android.launcher3.allapps.BaseAllAppsAdapter.AdapterItem;
import com.android.launcher3.allapps.PrivateProfileManager;
import com.android.launcher3.allapps.SearchUiManager;
import com.android.launcher3.search.SearchCallback;
import com.android.launcher3.util.ApiWrapper;
import com.android.launcher3.util.Themes;
import com.android.launcher3.views.ActivityContext;

import java.util.ArrayList;

/**
 * Layout to contain the All-apps search UI.
 */
public class AppsSearchContainerLayout extends ExtendedEditText
        implements SearchUiManager, SearchCallback<AdapterItem>,
        AllAppsStore.OnUpdateListener, Insettable {

    private final ActivityContext mLauncher;
    private final AllAppsSearchBarController mSearchBarController;
    private final SpannableStringBuilder mSearchQueryBuilder;

    private ActivityAllAppsContainerView<?> mAppsView;

    // 404: the look from the layout, restored when the glass drawer's look is turned off.
    private boolean mGlassStyle;
    private Drawable mDefaultBackground;
    private int mDefaultGravity;
    private int mDefaultPaddingStart, mDefaultPaddingTop, mDefaultPaddingEnd,
            mDefaultPaddingBottom;
    private ColorStateList mDefaultTextColors;
    private ColorStateList mDefaultHintColors;

    public AppsSearchContainerLayout(Context context) {
        this(context, null);
    }

    public AppsSearchContainerLayout(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public AppsSearchContainerLayout(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);

        mLauncher = ActivityContext.lookupContext(context);
        mSearchBarController = new AllAppsSearchBarController();

        mSearchQueryBuilder = new SpannableStringBuilder();
        Selection.setSelection(mSearchQueryBuilder, 0);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if(mAppsView != null)
            mAppsView.getAppsStore().addUpdateListener(this);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if(mAppsView != null)
            mAppsView.getAppsStore().removeUpdateListener(this);
    }

    @Override
    public void initializeSearch(ActivityAllAppsContainerView<?> appsView) {
        mAppsView = appsView;
        mSearchBarController.initialize(
                new DefaultAppSearchAlgorithm(getContext(), mLauncher.getUiExecutor(), true),
                this, mLauncher, this);
    }

    /**
     * 404: the glass drawer's search bar, a frosted pill on the wallpaper like OnePlus's: a
     * search icon and the hint at its start, in the drawer's text color (AllAppsGlassColors).
     */
    public void setGlassStyle(boolean glass) {
        if (glass == mGlassStyle) {
            return;
        }
        if (glass) {
            mDefaultBackground = getBackground();
            mDefaultGravity = getGravity();
            mDefaultPaddingStart = getPaddingStart();
            mDefaultPaddingTop = getPaddingTop();
            mDefaultPaddingEnd = getPaddingEnd();
            mDefaultPaddingBottom = getPaddingBottom();
            mDefaultTextColors = getTextColors();
            mDefaultHintColors = getHintTextColors();

            int textColor = AllAppsGlassColors.getTextColor(getContext());
            int hintColor = (textColor & 0x00FFFFFF) | 0xAD000000;
            GradientDrawable pill = new GradientDrawable();
            pill.setShape(GradientDrawable.RECTANGLE);
            pill.setCornerRadius(dp(GLASS_HEIGHT_DP / 2));
            pill.setColor(AllAppsGlassColors.getSurface(getContext()));
            setBackground(pill);

            Drawable icon = getContext().getDrawable(R.drawable.ic_allapps_search).mutate();
            int iconSize = Math.round(dp(17));
            icon.setBounds(0, 0, iconSize, iconSize);
            icon.setTintList(ColorStateList.valueOf(hintColor));
            setCompoundDrawablesRelative(icon, null, null, null);
            setCompoundDrawablePadding(Math.round(dp(11)));
            setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            setPaddingRelative(Math.round(dp(14)), 0, Math.round(dp(14)), 0);
            setTextColor(textColor);
            setHintTextColor(hintColor);

            // What scrolls under it shows only as soft color, like OnePlus's: blurred behind it
            // alone, in its rounded shape.
            float radius = (dp(GLASS_UNDER_SIGMA_DP) - 0.5f) / 0.57735f;
            ApiWrapper.INSTANCE.get(getContext()).setBackdropRenderEffect(this,
                    RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP));
            setClipToOutline(true);
        } else {
            ApiWrapper.INSTANCE.get(getContext()).setBackdropRenderEffect(this, null);
            setClipToOutline(false);
            setBackground(mDefaultBackground);
            setCompoundDrawablesRelative(null, null, null, null);
            setCompoundDrawablePadding(0);
            setGravity(mDefaultGravity);
            setPaddingRelative(mDefaultPaddingStart, mDefaultPaddingTop, mDefaultPaddingEnd,
                    mDefaultPaddingBottom);
            setTextColor(mDefaultTextColors);
            setHintTextColor(mDefaultHintColors);
        }
        mGlassStyle = glass;
    }

    /** The glass search bar's height: the home screen's Google search bar's. */
    public static final float GLASS_HEIGHT_DP = 48;
    // The blur of what shows under it, as measured on OnePlus's: a 14dp sigma (RenderEffect's
    // radius from it as HWUI converts them, sigma = 0.57735r + 0.5).
    private static final float GLASS_UNDER_SIGMA_DP = 14;

    private float dp(float dp) {
        return TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, dp, getResources().getDisplayMetrics());
    }

    @Override
    public void onAppsUpdated() {
        mSearchBarController.refreshSearchResult();
    }

    @Override
    public void resetSearch() {
        mSearchBarController.reset();
    }

    @Override
    public boolean isSearchQueryEmpty() {
        String query = Utilities.trim(getEditableText().toString());
        return query.isEmpty();
    }

    @Override
    public void preDispatchKeyEvent(KeyEvent event) {
        // Determine if the key event was actual text, if so, focus the search bar and then dispatch
        // the key normally so that it can process this key event
        if (!mSearchBarController.isSearchFieldFocused() &&
                event.getAction() == KeyEvent.ACTION_DOWN) {
            final int unicodeChar = event.getUnicodeChar();
            final boolean isKeyNotWhitespace = unicodeChar > 0 &&
                    !Character.isWhitespace(unicodeChar) && !Character.isSpaceChar(unicodeChar);
            if (isKeyNotWhitespace) {
                boolean gotKey = TextKeyListener.getInstance().onKeyDown(this, mSearchQueryBuilder,
                        event.getKeyCode(), event);
                if (gotKey && mSearchQueryBuilder.length() > 0) {
                    mSearchBarController.focusSearchField();
                }
            }
        }
    }

    @Override
    public void onSearchResult(String query, ArrayList<AdapterItem> items) {
        if (query.equalsIgnoreCase(getContext().getString(R.string.private_space_label))) {
            privateSpaceQuery();
            return;
        }
        if (items != null) {
            mAppsView.setSearchResults(items);
        }
    }

    @Override
    public void clearSearchResult() {
        // Clear the search query
        mSearchQueryBuilder.clear();
        mSearchQueryBuilder.clearSpans();
        Selection.setSelection(mSearchQueryBuilder, 0);
        mAppsView.onClearSearchResult();
    }

    @Override
    public void setInsets(Rect insets) {
        MarginLayoutParams mlp = (MarginLayoutParams) getLayoutParams();
        mlp.topMargin =
                getResources().getDimensionPixelOffset(R.dimen.bottom_sheet_handle_area_height);
        int margin = mLauncher.getDeviceProfile().getAllAppsIconStartMargin(getContext());
        mlp.setMarginStart(margin);
        mlp.setMarginEnd(margin);
        setLayoutParams(mlp);
        requestLayout();
    }

    @Override
    public ExtendedEditText getEditText() {
        return this;
    }

    private void privateSpaceQuery() {
        PrivateProfileManager privateProfileManager = mAppsView.getPrivateProfileManager();
        if (privateProfileManager.isPrivateSpaceHidden()) {
            privateProfileManager.setQuietMode(false);
        } else if (!mAppsView.hasPrivateProfile()) {
            final Intent privateSpaceSettingsIntent =
                    ApiWrapper.INSTANCE.get(getContext()).getPrivateSpaceSettingsIntent();
            if (privateSpaceSettingsIntent != null) {
                mLauncher.startActivitySafely(mAppsView, privateSpaceSettingsIntent, null);
            }
        }
    }
}
