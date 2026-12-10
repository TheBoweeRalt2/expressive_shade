package com.example.expressive_shade

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import io.flutter.embedding.android.FlutterView
import io.flutter.embedding.android.RenderMode
import io.flutter.embedding.android.TransparencyMode
import io.flutter.embedding.engine.FlutterEngineCache
import io.flutter.embedding.engine.renderer.FlutterUiDisplayListener
import io.flutter.plugin.common.MethodChannel

class ExpressiveAccessibilityService : AccessibilityService() {
    companion object {
        var instance: ExpressiveAccessibilityService? = null
            private set
        var isEnabled = false
        var isOverlayShowing = false
    }

    private var windowManager: WindowManager? = null
    private var topTriggerView: View? = null
    private var triggerBallView: View? = null
    private var shadeFlutterView: FlutterView? = null
    private var shadeWindowLayoutParams: WindowManager.LayoutParams? = null
    private var shadeControlChannel: MethodChannel? = null
    private var lastTriggerTime = 0L

    private var lastDeployTime = 0L
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        isEnabled = ServicePrefs.isEnabled(this)
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        if (isEnabled) {
            setupTopGestureTrigger()
        }
    }

    fun setupTopGestureTrigger() {
        mainHandler.post {
            try {
                removeTopGestureTrigger()

                // Strictly match the physical status bar height with no extra padding below it
                val resId = resources.getIdentifier("status_bar_height", "dimen", "android")
                val heightPx = if (resId > 0) resources.getDimensionPixelSize(resId) else (28 * resources.displayMetrics.density).toInt()

                val params = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    heightPx,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.TOP or Gravity.START
                    x = 0
                    y = 0
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    }
                }

                var startX = 0f
                var startY = 0f
                var isSwipeTriggered = false

                topTriggerView = View(this).apply {
                    setOnTouchListener { _, event ->
                        if (!isEnabled || isOverlayShowing) {
                            return@setOnTouchListener false
                        }

                        when (event.actionMasked) {
                            MotionEvent.ACTION_DOWN -> {
                                startX = event.rawX
                                startY = event.rawY
                                isSwipeTriggered = false
                                // Consume the first status-bar touch so SystemUI cannot take
                                // over the same pointer stream. Collapse any existing peek,
                                // then wait for the downward movement.
                                performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
                                true
                            }
                            MotionEvent.ACTION_MOVE -> {
                                val dy = event.rawY - startY
                                val dx = Math.abs(event.rawX - startX)
                                val minSwipeDistance = 5f * resources.displayMetrics.density
                                if (!isSwipeTriggered &&
                                    dy >= minSwipeDistance &&
                                    dy > dx * 0.3f
                                ) {
                                    isSwipeTriggered = true
                                    // One consistent shade from every horizontal start position.
                                    performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
                                    deployCustomShade("quick_settings")
                                }
                                true
                            }
                            MotionEvent.ACTION_UP -> {
                                val dy = event.rawY - startY
                                val dx = Math.abs(event.rawX - startX)
                                val flickThreshold = 8f * resources.displayMetrics.density
                                if (!isSwipeTriggered &&
                                    dy >= flickThreshold &&
                                    dy > dx * 0.3f
                                ) {
                                    isSwipeTriggered = true
                                    performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
                                    deployCustomShade("quick_settings")
                                }
                                isSwipeTriggered = false
                                true
                            }
                            MotionEvent.ACTION_CANCEL -> {
                                isSwipeTriggered = false
                                true
                            }
                            else -> true
                        }
                    }
                }

                windowManager?.addView(topTriggerView, params)

                // If accessibility service trigger is active, remove redundant fallback overlay trigger
                ExpressiveOverlayService.instance?.removeFallbackOverlayTrigger()
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun removeTopGestureTrigger() {
        try {
            if (topTriggerView != null && windowManager != null) {
                windowManager?.removeView(topTriggerView)
                topTriggerView = null
            }
        } catch (_: Exception) {}
    }

    fun setupTriggerBall() {
        mainHandler.post {
            try {
                removeTriggerBall()
                if (!ServicePrefs.isTriggerBallEnabled(this)) return@post

                val density = resources.displayMetrics.density
                val ballSize = (48 * density).toInt()

                val ballParams = WindowManager.LayoutParams(
                    ballSize,
                    ballSize,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.END or Gravity.CENTER_VERTICAL
                    x = (4 * density).toInt()
                    y = 0
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    }
                }

                val ballView = android.widget.FrameLayout(this).apply {
                    val circleDrawable = android.graphics.drawable.GradientDrawable().apply {
                        shape = android.graphics.drawable.GradientDrawable.OVAL
                        setColor(0xEE1E1F22.toInt()) // Deep Material Expressive pill background
                        setStroke((1.5f * density).toInt(), 0x66A8C7FA.toInt()) // Subtle Google Blue accent border
                    }
                    background = circleDrawable
                    elevation = 10f * density

                    // Add an icon inside the ball
                    val icon = android.widget.ImageView(context).apply {
                        val innerDot = android.graphics.drawable.GradientDrawable().apply {
                            shape = android.graphics.drawable.GradientDrawable.OVAL
                            setColor(0xFFD3E3FD.toInt())
                        }
                        setImageDrawable(innerDot)
                        val iconSize = (14 * density).toInt()
                        val lp = android.widget.FrameLayout.LayoutParams(iconSize, iconSize, Gravity.CENTER)
                        layoutParams = lp
                    }
                    addView(icon)

                    var startX = 0f
                    var startY = 0f
                    var initialY = 0
                    var initialTouchY = 0f
                    var isDrag = false

                    setOnTouchListener { v, event ->
                        when (event.actionMasked) {
                            MotionEvent.ACTION_DOWN -> {
                                startX = event.rawX
                                startY = event.rawY
                                initialY = ballParams.y
                                initialTouchY = event.rawY
                                isDrag = false
                                v.animate().scaleX(0.85f).scaleY(0.85f).setDuration(100).start()
                                true
                            }
                            MotionEvent.ACTION_MOVE -> {
                                val deltaY = (event.rawY - initialTouchY).toInt()
                                val dx = Math.abs(event.rawX - startX)
                                val dy = Math.abs(event.rawY - startY)
                                if (dy > 8 * density || dx > 8 * density) {
                                    isDrag = true
                                    ballParams.y = initialY + deltaY
                                    try {
                                        val wm = (getSystemService(Context.WINDOW_SERVICE) as? WindowManager) ?: windowManager
                                        wm?.updateViewLayout(v, ballParams)
                                    } catch (_: Exception) {}
                                }
                                true
                            }
                            MotionEvent.ACTION_UP -> {
                                v.animate().scaleX(1.0f).scaleY(1.0f).setDuration(150).start()
                                if (!isDrag) {
                                    // Smooth toggle!
                                    val overlayAct = ShadeOverlayActivity.currentInstance
                                    if (overlayAct != null && !overlayAct.isFinishing && !overlayAct.isDestroyed) {
                                        overlayAct.requestSmoothDismiss()
                                    } else {
                                        performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
                                        deployCustomShade("quick_settings")
                                    }
                                }
                                true
                            }
                            MotionEvent.ACTION_CANCEL -> {
                                v.animate().scaleX(1.0f).scaleY(1.0f).setDuration(150).start()
                                true
                            }
                            else -> false
                        }
                    }
                }

                triggerBallView = ballView
                val wm = (getSystemService(Context.WINDOW_SERVICE) as? WindowManager) ?: windowManager
                wm?.addView(ballView, ballParams)
                ExpressiveOverlayService.instance?.removeTriggerBall()
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun removeTriggerBall() {
        mainHandler.post {
            try {
                if (triggerBallView != null) {
                    val wm = (getSystemService(Context.WINDOW_SERVICE) as? WindowManager) ?: windowManager
                    wm?.removeView(triggerBallView)
                    triggerBallView = null
                }
            } catch (_: Exception) {}
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (isEnabled) {
            setupTopGestureTrigger()
        }
        if (ServicePrefs.isTriggerBallEnabled(this)) {
            setupTriggerBall()
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!isEnabled || isOverlayShowing || event == null) return

        // Some Android builds route the initial top-edge swipe to SystemUI before an
        // accessibility overlay can consume it. Watch only SystemUI window-state changes
        // that identify the expanded notification / Quick Settings panel. No window
        // hierarchy or on-screen text is read.
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            event.eventType != AccessibilityEvent.TYPE_WINDOWS_CHANGED &&
            event.eventType != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
        ) return

        val packageName = event.packageName?.toString()?.lowercase() ?: return
        if (packageName != "com.android.systemui" && !packageName.endsWith(".systemui")) return

        val className = event.className?.toString()?.lowercase().orEmpty()
        val isExpandedShade = className.contains("notificationshade") ||
                className.contains("notificationpanel") ||
                className.contains("notificationpanelview") ||
                className.contains("notificationshadewindow") ||
                className.contains("quicksettings") ||
                className.contains("qspanel") ||
                className.contains("statusbarexpanded") ||
                className.contains("shadewindowview")
        if (!isExpandedShade) return

        val now = System.currentTimeMillis()
        if (now - lastTriggerTime < 900L) return
        lastTriggerTime = now

        // Let SystemUI finish its expand transition, then dismiss it and show our
        // cached Flutter shade. The top-edge touch overlay remains the first path.
        mainHandler.postDelayed({
            if (!isEnabled || isOverlayShowing) return@postDelayed
            performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
            deployCustomShade("quick_settings")
        }, 90L)
    }

    /**
     * Render the cached Flutter shade directly in an accessibility overlay window.
     * This avoids launching a normal Activity, which can remain underneath SystemUI.
     */
    fun deployCustomShade(target: String) {
        mainHandler.post {
            if (!isEnabled) return@post

            if (shadeFlutterView != null) {
                shadeControlChannel?.invokeMethod("onPanelTargetChanged", target)
                return@post
            }

            val now = System.currentTimeMillis()
            if (now - lastDeployTime < 280L) return@post

            val engine = ExpressiveApplication.sharedEngine
                ?: FlutterEngineCache.getInstance().get(ExpressiveApplication.CACHED_ENGINE_ID)
            if (engine == null) {
                android.util.Log.e("ExpressiveShade", "Cached Flutter engine is unavailable.")
                return@post
            }

            val view = try {
                @Suppress("DEPRECATION")
                FlutterView(this, RenderMode.texture, TransparencyMode.transparent).apply {
                    setBackgroundColor(Color.TRANSPARENT)
                    isFocusable = true
                    isFocusableInTouchMode = true
                    setLayerType(View.LAYER_TYPE_HARDWARE, null)
                }
            } catch (error: Exception) {
                android.util.Log.e("ExpressiveShade", "Could not create Flutter shade view.", error)
                return@post
            }

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                        WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = 0
                y = 0
                softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                }
            }

            val channel = MethodChannel(
                engine.dartExecutor.binaryMessenger,
                "com.expressive_shade/overlay_activity"
            )
            channel.setMethodCallHandler { call, result ->
                when (call.method) {
                    "dismissOverlay" -> {
                        result.success(true)
                        hideCustomShade()
                    }
                    "setBackdropBlur" -> {
                        val radiusDp = call.argument<Double>("radiusDp") ?: 0.0
                        setShadeBackdropBlur(radiusDp.toFloat())
                        result.success(true)
                    }
                    else -> result.notImplemented()
                }
            }

            val firstFrameListener = object : FlutterUiDisplayListener {
                override fun onFlutterUiDisplayed() {
                    mainHandler.post {
                        if (shadeFlutterView === view) {
                            channel.invokeMethod("onPanelTargetChanged", target)
                        }
                    }
                }

                override fun onFlutterUiNoLongerDisplayed() = Unit
            }
            view.addOnFirstFrameRenderedListener(firstFrameListener)

            try {
                val wm = windowManager ?: (getSystemService(Context.WINDOW_SERVICE) as WindowManager)
                shadeFlutterView = view
                shadeWindowLayoutParams = params
                shadeControlChannel = channel
                isOverlayShowing = true
                wm.addView(view, params)
                view.attachToFlutterEngine(engine)
                engine.lifecycleChannel.appIsResumed()
                view.requestFocus()
                lastDeployTime = now
            } catch (error: Exception) {
                android.util.Log.e("ExpressiveShade", "Could not attach the custom shade overlay.", error)
                channel.setMethodCallHandler(null)
                try { windowManager?.removeView(view) } catch (_: Exception) {}
                try { if (view.isAttachedToFlutterEngine) view.detachFromFlutterEngine() } catch (_: Exception) {}
                shadeFlutterView = null
                shadeWindowLayoutParams = null
                shadeControlChannel = null
                isOverlayShowing = false
            }
        }
    }

    /**
     * Apply Android's native cross-window blur behind the accessibility overlay.
     * Flutter BackdropFilter cannot sample pixels from another app's window.
     */
    fun setShadeBackdropBlur(radiusDp: Float) {
        mainHandler.post {
            val view = shadeFlutterView ?: return@post
            val params = shadeWindowLayoutParams ?: return@post
            val wm = windowManager ?: (getSystemService(Context.WINDOW_SERVICE) as WindowManager)
            val radiusPx = if (
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                wm.isCrossWindowBlurEnabled
            ) {
                (radiusDp.coerceIn(0f, 40f) * resources.displayMetrics.density).toInt()
            } else {
                0
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (radiusPx > 0) {
                    params.flags = params.flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
                    params.setBlurBehindRadius(radiusPx)
                } else {
                    params.flags = params.flags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND.inv()
                    params.setBlurBehindRadius(0)
                }
                try {
                    wm.updateViewLayout(view, params)
                } catch (error: Exception) {
                    android.util.Log.w("ExpressiveShade", "Unable to update cross-window blur.", error)
                }
            }
        }
    }

    /** Hide the custom window without stopping the foreground/accessibility service. */
    fun hideCustomShade() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { hideCustomShade() }
            return
        }

        val view = shadeFlutterView ?: return
        val engine = shadeFlutterEngineOrCached()
        shadeFlutterView = null
        shadeWindowLayoutParams = null
        shadeControlChannel?.setMethodCallHandler(null)
        shadeControlChannel = null
        isOverlayShowing = false

        try { engine?.lifecycleChannel?.appIsPaused() } catch (_: Exception) {}
        try {
            windowManager?.removeView(view)
        } catch (_: Exception) {
            try { windowManager?.removeViewImmediate(view) } catch (_: Exception) {}
        }
        try {
            if (view.isAttachedToFlutterEngine) view.detachFromFlutterEngine()
        } catch (_: Exception) {}
    }

    private fun shadeFlutterEngineOrCached() =
        ExpressiveApplication.sharedEngine
            ?: FlutterEngineCache.getInstance().get(ExpressiveApplication.CACHED_ENGINE_ID)

    override fun onInterrupt() {}

    override fun onDestroy() {
        hideCustomShade()
        removeTopGestureTrigger()
        removeTriggerBall()
        instance = null
        isOverlayShowing = false
        super.onDestroy()
    }
}
