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

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.app.Activity
import android.app.Application
import android.app.Dialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Insets
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.util.Property
import android.view.ContextThemeWrapper
import android.view.MotionEvent
import android.view.SurfaceControl
import android.view.View
import android.view.View.ALPHA
import android.view.View.SCALE_X
import android.view.View.SCALE_Y
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.view.WindowManagerGlobal
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.Toast
import android.window.ScreenCaptureInternal
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.android.app.animation.Interpolators.EMPHASIZED_ACCELERATE
import com.android.app.animation.Interpolators.EMPHASIZED_DECELERATE
import com.android.app.animation.Interpolators.LINEAR
import com.android.launcher3.AbstractFloatingView
import com.android.launcher3.AbstractFloatingView.TYPE_OPTIONS_POPUP
import com.android.launcher3.Launcher
import com.android.launcher3.R
import com.android.launcher3.logging.StatsLogManager.LauncherEvent.IGNORE
import com.android.launcher3.model.data.ItemInfo
import com.android.launcher3.util.Executors.MAIN_EXECUTOR
import com.android.launcher3.util.Executors.UI_HELPER_EXECUTOR
import com.android.launcher3.util.BlurBackgroundHelper.Companion.getBlurPanelColorWithSE0
import com.android.launcher3.util.Themes
import kotlin.math.hypot

/**
 * The workspace long press menu, shown like Pixel Launcher's: in a window of its own, with the
 * recent wallpapers above "Wallpaper & style".
 *
 * Tapping a recent wallpaper sets it while the menu stays open, and reveals it in a circle growing
 * from the tapped thumbnail. As the new wallpaper may change the theme colors, and the launcher be
 * recreated for that, the menu lives in an overlay window that outlasts the launcher activity: it
 * covers the change with a screenshot of the old wallpaper and home screen, and follows the
 * launcher to its new instance.
 */
class OptionsPopupDialog
private constructor(private var launcher: Launcher?, private val anchor: Point?) :
    Application.ActivityLifecycleCallbacks {

    private val application = launcher!!.application
    private val context: Context =
        ContextThemeWrapper(
            application.createWindowContext(
                launcher!!.display!!,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                /* options= */ null,
            ),
            Themes.getActivityThemeRes(launcher!!),
        )
    private val handler = Handler(Looper.getMainLooper())
    private val lifecycleOwner = PopupLifecycleOwner()
    private val isApplying = mutableStateOf(false)
    private val root = RootView(context)
    private val popup = ComposeView(context)
    private val dialog = PopupWindowDialog(context)
    private var floatingView: LauncherFloatingView? = null
    private var revealView: RevealView? = null
    /** The screenshot being revealed, shared with the menu's cards. */
    private val revealState = mutableStateOf<WallpaperReveal?>(null)
    private val isBlurEnabled = mutableStateOf(false)
    /** Changes when the menu must be composed again, to pick up new wallpaper colors. */
    private val colorsGeneration = mutableIntStateOf(0)
    /** Whether the reveal waits for the launcher, recreated for the new wallpaper's colors. */
    private var revealAfterRecreate = false
    /** The earliest time to reveal the wallpaper being set. */
    private var revealNotBefore = 0L
    /** Whether new colors wait for the new wallpaper to be revealed. */
    private var hasPendingColors = false
    private var revealAnimator: Animator? = null
    private var pendingReveal: Runnable? = null
    private var isClosing = false
    private var openCloseAnimator: Animator? = null

    private fun show(): Boolean {
        val launcher = launcher ?: return false
        val options = WorkspaceLongPressOptions.getAll(launcher)
        if (options.isEmpty()) return false
        val wallpaperItem = options.find { it.labelResId == R.string.styles_wallpaper_button_text }
        val otherItems = options.filter { it !== wallpaperItem }
        val wallpapers = RecentWallpapers.get(launcher).items
        val configuration = launcher.resources.configuration
        val maxHeight = configuration.screenHeightDp.dp - OptionsPopupDimens.screenMargin * 2
        isBlurEnabled.value = launcher.activityComponent.getBlurBackgroundHelper().isBlurEnabled()
        val selectedWallpaperId = mutableStateOf(wallpapers.firstOrNull()?.id)

        popup.setContent {
            val generation = colorsGeneration.intValue
            val context = LocalContext.current
            val blur = isBlurEnabled.value
            // Fades to the new colors as the new wallpaper is revealed.
            val panelColor by
                animateColorAsState(
                    remember(generation, blur) {
                        ComposeColor(getBlurPanelColorWithSE0(context, blur))
                    },
                    tween(
                        context.resources.getInteger(android.R.integer.config_longAnimTime),
                        easing = LinearEasing,
                    ),
                    label = "PanelColor",
                )
            // Composed again with the new colors once the launcher is recreated for them.
            key(generation) {
                OptionsPopupContent(
                    wallpaperItem = wallpaperItem,
                    otherItems = otherItems,
                    wallpapers = wallpapers,
                    selectedWallpaperId = selectedWallpaperId,
                    isApplying = isApplying,
                    reveal = revealState,
                    isBlurEnabled = blur,
                    panelColor = panelColor,
                    maxHeight = maxHeight,
                    onItemClick = ::onItemClick,
                    onWallpaperClick = { wallpaper, bounds ->
                        setWallpaper(wallpaper, Point(bounds.centerX(), bounds.centerY()))
                    },
                )
            }
        }
        root.addView(
            popup,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        root.setViewTreeLifecycleOwner(lifecycleOwner)
        root.setViewTreeSavedStateRegistryOwner(lifecycleOwner)

        dialog.setContentView(root)
        dialog.setOnDismissListener { onDismissed() }
        dialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            setFormat(PixelFormat.TRANSLUCENT)
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setWindowAnimations(0)
            setDecorFitsSystemWindows(false)
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            addFlags(
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
            )
            attributes =
                attributes.apply {
                    type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    title = TAG
                }
        }

        dialog.show()
        application.registerActivityLifecycleCallbacks(this)
        attachToLauncher(launcher)
        return true
    }

    /** Closes the menu along with the launcher's floating views. */
    private fun attachToLauncher(launcher: Launcher) {
        floatingView?.let { (it.parent as? ViewGroup)?.removeView(it) }
        floatingView =
            LauncherFloatingView(launcher).also {
                launcher.dragLayer.addView(it, 0, 0)
                it.open()
            }
    }

    private fun isLauncherRecreating() = launcher?.isChangingConfigurations == true

    /**
     * Whether the menu stays open when the launcher closes its floating views: while it is
     * recreated, or a wallpaper is set, which can recreate it more than once.
     */
    private fun isKeptOpen() = isLauncherRecreating() || isApplying.value || revealView != null

    fun close(animate: Boolean) {
        if (isClosing) return
        isClosing = true
        floatingView?.let {
            floatingView = null
            it.dismissSilently()
        }
        if (!animate || !popup.isLaidOut) {
            dialog.dismiss()
            return
        }
        // As ArrowPopup closes.
        openCloseAnimator?.cancel()
        openCloseAnimator =
            AnimatorSet().apply {
                playTogether(
                    popupAnimator(SCALE_X, CLOSE_DURATION_MS, 0, EMPHASIZED_ACCELERATE, 1f, 0.5f),
                    popupAnimator(SCALE_Y, CLOSE_DURATION_MS, 0, EMPHASIZED_ACCELERATE, 1f, 0.5f),
                    popupAnimator(ALPHA, FADE_DURATION_MS, CLOSE_FADE_DELAY_MS, LINEAR, 1f, 0f),
                )
                addListener(
                    object : AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: Animator) {
                            dialog.dismiss()
                        }
                    }
                )
                start()
            }
    }

    /** Animates the menu as ArrowPopup animates itself, open or closed. */
    private fun popupAnimator(
        property: Property<View, Float>,
        duration: Long,
        startDelay: Long,
        interpolator: TimeInterpolator,
        vararg values: Float,
    ): Animator =
        ObjectAnimator.ofFloat(popup, property, *values).apply {
            setDuration(duration)
            setStartDelay(startDelay)
            setInterpolator(interpolator)
        }

    private fun animateOpen() {
        popup.alpha = 0f
        openCloseAnimator =
            AnimatorSet().apply {
                playTogether(
                    popupAnimator(ALPHA, FADE_DURATION_MS, 0, LINEAR, 0f, 1f),
                    popupAnimator(SCALE_X, OPEN_DURATION_MS, 0, EMPHASIZED_DECELERATE, 0.5f, 1.02f),
                    popupAnimator(SCALE_Y, OPEN_DURATION_MS, 0, EMPHASIZED_DECELERATE, 0.5f, 1.02f),
                    popupAnimator(
                        SCALE_X,
                        OPEN_OVERSHOOT_DURATION_MS,
                        OPEN_DURATION_MS,
                        OVERSHOOT_INTERPOLATOR,
                        1.02f,
                        1f,
                    ),
                    popupAnimator(
                        SCALE_Y,
                        OPEN_OVERSHOOT_DURATION_MS,
                        OPEN_DURATION_MS,
                        OVERSHOOT_INTERPOLATOR,
                        1.02f,
                        1f,
                    ),
                )
                addListener(
                    object : AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: Animator) {
                            openCloseAnimator = null
                        }
                    }
                )
                start()
            }
    }

    private fun onDismissed() {
        isClosing = true
        application.unregisterActivityLifecycleCallbacks(this)
        floatingView?.let {
            floatingView = null
            it.dismissSilently()
        }
        pendingReveal?.let { handler.removeCallbacks(it) }
        revealAnimator?.cancel()
        openCloseAnimator?.cancel()
        lifecycleOwner.destroy()
    }

    private fun onItemClick(item: PopupData) {
        val launcher = launcher ?: return
        if (item.eventId != IGNORE) {
            launcher.statsLogManager.logger().log(item.eventId)
        }
        item.popupAction(launcher, ItemInfo(), launcher.dragLayer)
        close(animate = true)
    }

    /**
     * Sets [wallpaper], first covering the screen with a screenshot of the current wallpaper and
     * home screen so that the new one can be revealed from [center].
     */
    private fun setWallpaper(wallpaper: RecentWallpapers.Item, center: Point) {
        if (isApplying.value) return
        isApplying.value = true
        pendingReveal?.let { handler.removeCallbacks(it) }
        revealAnimator?.cancel()

        val launcherSurface = launcher?.dragLayer?.viewRootImpl?.surfaceControl
        val displayId = root.display?.displayId
        if (launcherSurface == null || !launcherSurface.isValid || displayId == null) {
            applyWallpaper(wallpaper)
            return
        }
        val location = IntArray(2).also { root.getLocationOnScreen(it) }
        val bounds =
            Rect(location[0], location[1], location[0] + root.width, location[1] + root.height)
        UI_HELPER_EXECUTOR.execute {
            val screenshot = captureHomeScreen(displayId, launcherSurface, bounds)
            MAIN_EXECUTOR.execute {
                if (screenshot == null || isClosing) {
                    applyWallpaper(wallpaper)
                } else {
                    // Sets the wallpaper once the screenshot covers the screen.
                    val state = WallpaperReveal(screenshot, center, revealMaskPaint())
                    val view = RevealView(context, state) { applyWallpaper(wallpaper) }
                    revealView = view
                    revealState.value = state
                    root.addView(view, 0)
                }
            }
        }
    }

    private fun applyWallpaper(wallpaper: RecentWallpapers.Item) {
        RecentWallpapers.get(context).apply(wallpaper) { applied ->
            if (applied) {
                // Leaves the system time to show the new wallpaper, and the launcher to update.
                val delay =
                    if (wallpaper.isLive) LIVE_WALLPAPER_REVEAL_DELAY_MS
                    else STATIC_WALLPAPER_REVEAL_DELAY_MS
                revealNotBefore = SystemClock.uptimeMillis() + delay
                scheduleReveal(delay)
            } else {
                isApplying.value = false
                removeRevealView()
                close(animate = true)
                Toast.makeText(
                        context.applicationContext,
                        R.string.set_wallpaper_error_message,
                        Toast.LENGTH_SHORT,
                    )
                    .show()
            }
        }
    }

    private fun scheduleReveal(delay: Long) {
        pendingReveal?.let { handler.removeCallbacks(it) }
        val reveal = Runnable { reveal() }
        pendingReveal = reveal
        handler.postDelayed(reveal, delay)
    }

    /**
     * Reveals the new wallpaper once [launcher], recreated for its colors, has loaded and drawn
     * its home screen; but no sooner than the wallpaper was to be revealed anyway.
     */
    private fun revealWhenDrawn(launcher: Launcher) {
        val giveUpAt = SystemClock.uptimeMillis() + MAX_LAUNCHER_WAIT_MS
        val waitForLoad =
            object : Runnable {
                override fun run() {
                    if (pendingReveal !== this) return
                    val isLoading =
                        launcher.isWorkspaceLoading || !launcher.dragLayer.isAttachedToWindow
                    if (isLoading && SystemClock.uptimeMillis() < giveUpAt) {
                        handler.postDelayed(this, FRAME_POLL_MS)
                        return
                    }
                    // Revealed anyway if the launcher doesn't draw.
                    val waitForDraw = Runnable { reveal() }
                    pendingReveal = waitForDraw
                    handler.postDelayed(waitForDraw, MAX_LAUNCHER_WAIT_MS)
                    launcher.dragLayer.viewTreeObserver.registerFrameCommitCallback {
                        if (pendingReveal !== waitForDraw) return@registerFrameCommitCallback
                        val untilDue = revealNotBefore - SystemClock.uptimeMillis()
                        scheduleReveal(maxOf(untilDue, LAUNCHER_SETTLE_DELAY_MS))
                    }
                    launcher.dragLayer.invalidate()
                }
            }
        pendingReveal = waitForLoad
        handler.post(waitForLoad)
    }

    private fun reveal() {
        pendingReveal = null
        isApplying.value = false
        // The new colors come in with the new wallpaper.
        if (hasPendingColors) {
            hasPendingColors = false
            colorsGeneration.intValue++
        }
        val view = revealView ?: return
        val center = view.state.center
        val radius =
            maxOf(
                hypot(center.x.toDouble(), center.y.toDouble()),
                hypot((root.width - center.x).toDouble(), center.y.toDouble()),
                hypot(center.x.toDouble(), (root.height - center.y).toDouble()),
                hypot((root.width - center.x).toDouble(), (root.height - center.y).toDouble()),
            )
        revealAnimator =
            ValueAnimator.ofFloat(0f, radius.toFloat()).apply {
                setDuration(
                    context.resources.getInteger(android.R.integer.config_longAnimTime).toLong()
                )
                interpolator = REVEAL_INTERPOLATOR
                addUpdateListener {
                    view.state.radius = it.animatedValue as Float
                    view.invalidate()
                }
                addListener(
                    object : AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: Animator) {
                            revealAnimator = null
                            removeRevealView()
                            // Closes now if the launcher was left while the wallpaper was set.
                            if (launcher?.isStarted != true) close(animate = false)
                        }
                    }
                )
                start()
            }
    }

    private fun removeRevealView() {
        revealView?.let { root.removeView(it) }
        revealView = null
        revealState.value = null
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
        if (activity is Launcher && launcher == null) launcher = activity
    }

    override fun onActivityPostCreated(activity: Activity, savedInstanceState: Bundle?) {
        if (activity !== launcher || isClosing) return
        attachToLauncher(activity as Launcher)
        // The launcher is recreated when the theme changes, as with the new wallpaper's colors;
        // the menu outlives it, so it takes up the new colors itself.
        isBlurEnabled.value = activity.activityComponent.getBlurBackgroundHelper().isBlurEnabled()
        if (isApplying.value) {
            hasPendingColors = true
        } else {
            colorsGeneration.intValue++
        }
        if (revealAfterRecreate) {
            revealAfterRecreate = false
            revealWhenDrawn(activity)
        }
    }

    override fun onActivityStopped(activity: Activity) {
        if (activity === launcher && !isKeptOpen()) close(animate = false)
    }

    override fun onActivityDestroyed(activity: Activity) {
        if (activity !== launcher) return
        if (!isKeptOpen()) close(animate = false)
        launcher = null
    }

    override fun onActivityStarted(activity: Activity) {}

    override fun onActivityResumed(activity: Activity) {}

    override fun onActivityPaused(activity: Activity) {}

    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {
        val reveal = pendingReveal
        if (activity === launcher && isLauncherRecreating() && reveal != null) {
            handler.removeCallbacks(reveal)
            pendingReveal = null
            revealAfterRecreate = true
        }
    }

    /** The window content: places the menu next to [anchor], and closes it on outside taps. */
    private inner class RootView(context: Context) : FrameLayout(context) {

        private var hasAnimatedOpen = false

        init {
            clipChildren = false
        }

        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            super.onLayout(changed, left, top, right, bottom)
            if (popup.parent !== this) return
            val insets =
                rootWindowInsets?.getInsets(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
                ) ?: Insets.NONE
            val density = resources.displayMetrics.density
            val width = popup.measuredWidth
            val height = popup.measuredHeight
            val location = IntArray(2).also { getLocationOnScreen(it) }
            val center =
                anchor?.let { Point(it.x - location[0], it.y - location[1]) }
                    ?: Point(this.width / 2, this.height / 2)

            // Like ArrowPopup about a target the size of a thumb around the touch.
            val target = (OptionsPopupDimens.anchorSize.value * density / 2).toInt()
            val targetRect =
                Rect(center.x - target, center.y - target, center.x + target, center.y + target)
            val arrowWidth = (ARROW_WIDTH_DP * density).toInt()
            val arrowOffset = (ARROW_CENTER_OFFSET_DP * density).toInt() - arrowWidth / 2
            val xOffset = targetRect.width() / 2 - arrowOffset - arrowWidth / 2
            val extraVerticalSpace = (EXTRA_VERTICAL_SPACE_DP * density).toInt()
            val isRtl = layoutDirection == LAYOUT_DIRECTION_RTL

            val leftAlignedX = targetRect.left + xOffset
            val rightAlignedX = targetRect.right - width - xOffset
            val fitsLeftAligned = leftAlignedX + width < this.width - insets.right
            val fitsRightAligned = rightAlignedX > insets.left
            var isLeftAligned =
                if (isRtl) !fitsRightAligned && fitsLeftAligned
                else fitsLeftAligned || !fitsRightAligned
            var x = if (isLeftAligned) leftAlignedX else rightAlignedX
            var y = targetRect.top - extraVerticalSpace - height
            var isAbove = y > insets.top
            if (!isAbove) y = targetRect.bottom + extraVerticalSpace
            if (y + height > this.height - insets.bottom) {
                // Too tall to fit above or below: centered vertically, next to the target.
                y = (this.height - height) / 2
                isAbove = true
                val rightSide = targetRect.right
                val leftSide = targetRect.left - width
                isLeftAligned =
                    if (isRtl) leftSide <= 0 else rightSide + width < this.width
                x = if (isLeftAligned) rightSide else leftSide
            }
            x = x.coerceIn(insets.left, maxOf(insets.left, this.width - insets.right - width))
            y = y.coerceIn(insets.top, maxOf(insets.top, this.height - insets.bottom - height))
            popup.layout(x, y, x + width, y + height)

            if (!hasAnimatedOpen && height > 0) {
                hasAnimatedOpen = true
                val arrowCenter = arrowOffset + arrowWidth / 2f
                popup.pivotX = if (isLeftAligned) arrowCenter else width - arrowCenter
                popup.pivotY = if (isAbove) height.toFloat() else 0f
                animateOpen()
            }
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (
                event.actionMasked == MotionEvent.ACTION_DOWN &&
                    (event.x < popup.left ||
                        event.x > popup.right ||
                        event.y < popup.top ||
                        event.y > popup.bottom)
            ) {
                close(animate = true)
            }
            return true
        }
    }

    private inner class PopupWindowDialog(context: Context) :
        Dialog(context, android.R.style.Theme_Translucent_NoTitleBar) {

        @Deprecated("Deprecated in Java")
        override fun onBackPressed() {
            close(animate = true)
        }

        override fun onWindowFocusChanged(hasFocus: Boolean) {
            super.onWindowFocusChanged(hasFocus)
            // E.g. the notification shade was pulled down.
            if (!hasFocus && !isKeptOpen()) close(animate = true)
        }
    }

    /** Lets the launcher close the menu like its own floating views, e.g. when going home. */
    private inner class LauncherFloatingView(context: Context) :
        AbstractFloatingView(context, null) {

        fun open() {
            mIsOpen = true
        }

        /** Removes this view without closing the menu. */
        fun dismissSilently() {
            mIsOpen = false
            (parent as? ViewGroup)?.removeView(this)
        }

        override fun handleClose(animate: Boolean) {
            if (!mIsOpen) return
            mIsOpen = false
            (parent as? ViewGroup)?.removeView(this)
            if (floatingView !== this) return
            if (isKeptOpen()) {
                // Stays attached to the launcher, to close with it later.
                this@OptionsPopupDialog.handler.post {
                    val launcher = launcher
                    if (floatingView === this && !isClosing && launcher != null &&
                        !launcher.isDestroyed && !launcher.isChangingConfigurations) {
                        attachToLauncher(launcher)
                    }
                }
                return
            }
            floatingView = null
            this@OptionsPopupDialog.close(animate)
        }

        override fun isOfType(type: Int) = (type and TYPE_OPTIONS_POPUP) != 0

        override fun onControllerInterceptTouchEvent(ev: MotionEvent) = false
    }

    /** Lifecycle for the menu's Compose content, which has no activity of its own. */
    private class PopupLifecycleOwner : LifecycleOwner, SavedStateRegistryOwner {
        private val registry = LifecycleRegistry(this)
        private val savedStateController = SavedStateRegistryController.create(this)

        override val lifecycle: Lifecycle
            get() = registry

        override val savedStateRegistry: SavedStateRegistry
            get() = savedStateController.savedStateRegistry

        init {
            savedStateController.performAttach()
            savedStateController.performRestore(null)
            registry.currentState = Lifecycle.State.RESUMED
        }

        fun destroy() {
            registry.currentState = Lifecycle.State.DESTROYED
        }
    }

    /**
     * Shows [screenshot] of the previous wallpaper and home screen, and erases it in a soft edged
     * circle of [radius] around [center] to reveal the new wallpaper behind the window.
     */
    /** Erases a blurred circle, as the reveal erases the screenshot. */
    private fun revealMaskPaint() =
        Paint().apply {
            maskFilter =
                BlurMaskFilter(
                    REVEAL_BLUR_RADIUS_DP * context.resources.displayMetrics.density,
                    BlurMaskFilter.Blur.NORMAL,
                )
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
        }

    /** Covers the screen with [state]'s screenshot, less the circle erased from it. */
    private class RevealView(
        context: Context,
        val state: WallpaperReveal,
        private val onShown: () -> Unit,
    ) : View(context) {

        private var isShown = false

        override fun onDraw(canvas: Canvas) {
            canvas.drawColor(Color.BLACK)
            canvas.drawBitmap(state.screenshot, 0f, 0f, null)
            if (!isShown) {
                isShown = true
                post { onShown() }
            }
            if (state.radius > 0f) {
                canvas.drawCircle(
                    state.center.x.toFloat(),
                    state.center.y.toFloat(),
                    state.radius,
                    state.maskPaint,
                )
            }
        }
    }

    companion object {
        private const val TAG = "OptionsPopupDialog"

        // ArrowPopup's open and close animation.
        private const val OPEN_DURATION_MS = 200L
        private const val OPEN_OVERSHOOT_DURATION_MS = 200L
        private const val CLOSE_DURATION_MS = 233L
        private const val CLOSE_FADE_DELAY_MS = 150L
        private const val FADE_DURATION_MS = 83L
        private val OVERSHOOT_INTERPOLATOR = PathInterpolator(0.3f, 0f, 0.33f, 1f)

        // ArrowPopup's placement: popup_arrow_width, popup_arrow_horizontal_center_offset, and
        // popup_arrow_height + popup_arrow_vertical_offset + popup_vertical_padding.
        private const val ARROW_WIDTH_DP = 12
        private const val ARROW_CENTER_OFFSET_DP = 26
        private const val EXTRA_VERTICAL_SPACE_DP = 13

        private const val STATIC_WALLPAPER_REVEAL_DELAY_MS = 750L
        /** How long a recreated launcher is left to settle after drawing, before it's revealed. */
        private const val LAUNCHER_SETTLE_DELAY_MS = 100L
        private const val FRAME_POLL_MS = 16L
        private const val MAX_LAUNCHER_WAIT_MS = 1000L
        private const val LIVE_WALLPAPER_REVEAL_DELAY_MS = 1250L
        private const val REVEAL_BLUR_RADIUS_DP = 75f
        private val REVEAL_INTERPOLATOR = PathInterpolator(0f, 0f, 0.7f, 1f)

        /**
         * Shows the menu for a long press at ([x], [y]) in the drag layer, or in the middle of the
         * screen when they are negative.
         *
         * @return whether the menu is shown.
         */
        @JvmStatic
        fun show(launcher: Launcher, x: Float, y: Float): Boolean {
            if (launcher.display == null) return false
            val anchor =
                if (x < 0 || y < 0) {
                    null
                } else {
                    val location = IntArray(2).also { launcher.dragLayer.getLocationOnScreen(it) }
                    Point(x.toInt() + location[0], y.toInt() + location[1])
                }
            return try {
                OptionsPopupDialog(launcher, anchor).show()
            } catch (e: RuntimeException) {
                Log.e(TAG, "Unable to show the options popup", e)
                false
            }
        }

        /**
         * Captures the wallpaper and the launcher window, without this menu's window, within
         * [bounds] of the display.
         */
        private fun captureHomeScreen(
            displayId: Int,
            launcherSurface: SurfaceControl,
            bounds: Rect,
        ): Bitmap? {
            val wallpaperMirror =
                try {
                    WindowManagerGlobal.getInstance().mirrorWallpaperSurface(displayId)
                } catch (e: RuntimeException) {
                    Log.w(TAG, "Unable to mirror the wallpaper", e)
                    null
                } ?: return null
            val launcherMirror = SurfaceControl.mirrorSurface(launcherSurface)
            val container = SurfaceControl.Builder().setName("$TAG screenshot").build()
            return try {
                SurfaceControl.Transaction()
                    .reparent(wallpaperMirror, container)
                    .setLayer(wallpaperMirror, -1)
                    .reparent(launcherMirror, container)
                    .setLayer(launcherMirror, 0)
                    .apply(/* sync= */ true)
                ScreenCaptureInternal.captureLayers(container, bounds, /* frameScale= */ 1f)
                    ?.asBitmap()
            } catch (e: RuntimeException) {
                Log.w(TAG, "Unable to capture the home screen", e)
                null
            } finally {
                container.release()
                launcherMirror.release()
                wallpaperMirror.release()
            }
        }
    }
}
