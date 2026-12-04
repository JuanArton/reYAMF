package com.mja.reyamf.manager.window

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Context.DISPLAY_SERVICE
import android.content.Context.WINDOW_SERVICE
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.SurfaceTexture
import androidx.core.graphics.drawable.toBitmap
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.InputDevice
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.TextureView
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowInsetsAnimation
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import androidx.annotation.RequiresApi
import androidx.appcompat.view.ContextThemeWrapper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Recomposer
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.dynamicanimation.animation.FlingAnimation
import androidx.dynamicanimation.animation.flingAnimationOf
import com.mja.reyamf.R
import com.mja.reyamf.common.gson
import com.mja.reyamf.common.model.Config
import com.mja.reyamf.manager.services.YAMFManagerProxy
import com.mja.reyamf.manager.sidebar.SidebarService
import com.mja.reyamf.manager.ui.theme.ReyamfTheme
import com.mja.reyamf.manager.ui.window.AppWindowScreen
import com.mja.reyamf.manager.utils.OverlayLifecycleOwner
import com.mja.reyamf.manager.utils.TipUtil
import com.mja.reyamf.xposed.utils.dpToPx
import com.mja.reyamf.xposed.utils.vibratePhone
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sqrt

@SuppressLint("ClickableViewAccessibility")
class AppWindow(
    val context: Context,
    val displayId: Int,
    val configBundle: Bundle,
    private val onDestroyCallback: (Int) -> Unit
) : TextureView.SurfaceTextureListener, SurfaceHolder.Callback {

    companion object {
        const val TAG = "reYAMF_AppWindow"
        const val ACTION_RESET_ALL_WINDOW = "com.mja.reyamf.ui.window.action.ACTION_RESET_ALL_WINDOW"

        // Fallback (API < 31 or SurfaceView): CPU box blur on a small snapshot. The box radius
        // is derived from GPU_BLUR_RADIUS_DP so both paths look about the same.
        private const val LIVE_BLUR_MAX_EDGE = 120   
        private const val LIVE_BLUR_PASSES = 3     
        private const val LIVE_BLUR_INTERVAL_MS = 16L

        // GPU path (API 31+ and TextureView): RenderEffect on the live surface view.
        private const val GPU_BLUR_RADIUS_DP = 12      
        private const val GPU_BLUR_ANIM_IN_MS = 300L
        private const val GPU_BLUR_ANIM_OUT_MS = 300L
        private const val GPU_BLUR_DIM = 1f           
    }

    private val themedContext = ContextThemeWrapper(context, R.style.Theme_Reyamf)
    private val windowManager = context.getSystemService(WINDOW_SERVICE) as WindowManager
    val config: Config = configBundle.getString("configJson")?.let {
        runCatching { gson.fromJson(it, Config::class.java) }.getOrNull()
    } ?: runCatching {
        gson.fromJson(YAMFManagerProxy.getConfigJson(), Config::class.java)
    }.getOrNull() ?: Config()

    lateinit var surfaceView: View
    private lateinit var composeView: ComposeView
    private lateinit var leftBackGesture: View
    private lateinit var rightBackGesture: View
    private lateinit var imeProbeView: View

    private val surfaceOnTouchListener = SurfaceOnTouchListener()
    private val surfaceOnGenericMotionListener = SurfaceOnGenericMotionListener()

    private var isMini by mutableStateOf(false)
    private var isCollapsed by mutableStateOf(false)
    private var isSuperShown by mutableStateOf(false)
    private var isClosing by mutableStateOf(false)
    private var collapsedOnRight = config.sidebarPosition
    private var preCollapseX = 0
    private var preCollapseY = 0
    private var preCollapseGravity = Gravity.CENTER
    private var collapsedLongPressJob: Job? = null
    private var isCollapsedLongPressed = false
    private var collapsedAnimator: ValueAnimator? = null
    private var blurBitmap by mutableStateOf<Bitmap?>(null)
    private var blurJob: Job? = null
    private var blurEpoch = 0
    private var captureBitmap: Bitmap? = null
    private val blurBuffers = arrayOfNulls<Bitmap>(3)
    private var blurBufferIndex = 0
    private var blurPxA: IntArray? = null
    private var blurPxB: IntArray? = null
    @Volatile private var liveBlurRadius = 1

    // GPU blur state.
    private var gpuBlurAnimator: ValueAnimator? = null
    private var gpuBlurRadiusPx = 0f

    private var taskIcon by mutableStateOf<Bitmap?>(null)
    private var windowWidthDp by mutableStateOf(config.defaultWindowWidth.dp)
    private var windowHeightDp by mutableStateOf(config.defaultWindowHeight.dp)
    private var previewWidthDp by mutableStateOf(config.defaultWindowWidth.dp)
    private var previewHeightDp by mutableStateOf(config.defaultWindowHeight.dp)
    private var isResizingLayout = false
    private var orientation by mutableIntStateOf(0)

    private var halfWidth = 0
    private var halfHeight = 0
    private var newDpi = calculateDpi(
        config.defaultWindowWidth, config.defaultWindowHeight,
        calculateScreenInches(config.defaultWindowWidth, config.defaultWindowHeight)
    ) - config.reduceDPI
    private var originalWidthPx: Int = 0
    private var originalHeightPx: Int = 0
    private var isResize: Boolean = true
    private var params = WindowManager.LayoutParams()
    private var paramsBg = WindowManager.LayoutParams()
    private var lastClickTime = 0L
    private val DOUBLE_CLICK_TIME_DELTA: Long = 300
    private var isDestroyed = false
    private var isTop = true
    private var preImeY: Int? = null
    private var preImeTopY: Int? = null
    private var preImeGravity: Int? = null
    private var imeAnimator: ValueAnimator? = null
    private var isReordering = false
    private var isAnimatingSize = false
    private var sizeAnimationJob: Job? = null
    private var windowSurface: Surface? = null
    private var savedSurfaceTexture: SurfaceTexture? = null
    private var lifecycleOwner: OverlayLifecycleOwner? = null
    private var windowRecomposer: Recomposer? = null
    private var recomposeJob: Job? = null
    private var reorderScheduled = false

    // Off-main-thread touch injection.
    private val injectionChannel = Channel<MotionEvent>(Channel.UNLIMITED)
    private var injectionJob: Job? = null

    private val broadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == ACTION_RESET_ALL_WINDOW) {
                resetWindow()
            }
        }
    }

    init {
        runCatching {
            doInit()
        }.onFailure { e ->
            Log.e(TAG, "Failed to create new window view", e)
            TipUtil.showToast("Failed to create new window view")
        }
    }

    private fun doInit() {
        injectionJob = CoroutineScope(Dispatchers.IO + SupervisorJob()).launch {
            for (event in injectionChannel) {
                runCatching {
                    YAMFManagerProxy.injectMotionEvent(displayId, event)
                }.onFailure { e ->
                    Log.e(TAG, "Failed to inject motion event", e)
                }
                event.recycle()
            }
        }

        surfaceView = when (config.surfaceView) {
            0 -> SurfaceView(themedContext).apply {
                holder.addCallback(this@AppWindow)
            }
            1 -> TextureView(themedContext).apply {
                surfaceTextureListener = this@AppWindow
            }
            else -> SurfaceView(themedContext).apply {
                holder.addCallback(this@AppWindow)
            }
        }

        surfaceView.setOnTouchListener(surfaceOnTouchListener)
        surfaceView.setOnGenericMotionListener(surfaceOnGenericMotionListener)

        params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                    WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM,
            PixelFormat.TRANSLUCENT
        )

        val displayManager = context.getSystemService(DISPLAY_SERVICE) as DisplayManager
        val display = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
        val rotation = display?.rotation ?: Surface.ROTATION_0
        params.y = when (rotation) {
            Surface.ROTATION_0, Surface.ROTATION_180 -> {
                orientation = 0
                config.portraitY
            }
            Surface.ROTATION_90, Surface.ROTATION_270 -> {
                orientation = 1
                config.landscapeY
            }
            else -> 0
        }

        val cascadeOffset = ((displayId % 5) * 20).dpToPx().toInt()
        val metrics = context.resources.displayMetrics
        if (orientation == 1) {
            val maxHeightDp = ((metrics.heightPixels / metrics.density) - 24f).coerceAtLeast(160f)
            if (windowHeightDp.value > maxHeightDp) {
                windowHeightDp = maxHeightDp.dp
                previewHeightDp = maxHeightDp.dp
            }
        }
        params.apply {
            if (orientation == 0) {
                gravity = Gravity.CENTER
                y = -80.dpToPx().toInt() + cascadeOffset
                x = cascadeOffset
            } else {
                val sidebarMargin = 36.dpToPx().toInt()
                val winH = (previewHeightDp.value + 4f).dpToPx().toInt()
                gravity = Gravity.TOP or Gravity.START
                y = cascadeOffset.coerceIn(0, (metrics.heightPixels - winH).coerceAtLeast(0))
                x = if (config.sidebarPosition) {
                    (metrics.widthPixels - computeTargetWindowWidthPx() - sidebarMargin - cascadeOffset).coerceAtLeast(0)
                } else {
                    (sidebarMargin + cascadeOffset).coerceAtMost((metrics.widthPixels - computeTargetWindowWidthPx()).coerceAtLeast(0))
                }
            }
        }

        paramsBg = WindowManager.LayoutParams(
            20.dpToPx().toInt(),
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            gravity = Gravity.START or Gravity.TOP
        }

        leftBackGesture = View(themedContext)
        windowManager.addView(leftBackGesture, paramsBg)

        val paramsBgR = WindowManager.LayoutParams(
            20.dpToPx().toInt(),
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            gravity = Gravity.END or Gravity.TOP
        }
        rightBackGesture = View(themedContext)
        windowManager.addView(rightBackGesture, paramsBgR)

        originalWidthPx = config.defaultWindowWidth.dpToPx().toInt()
        originalHeightPx = config.defaultWindowHeight.dpToPx().toInt()

        val owner = OverlayLifecycleOwner()
        lifecycleOwner = owner
        
        val recomposer = Recomposer(AndroidUiDispatcher.Main)
        windowRecomposer = recomposer
        recomposeJob = CoroutineScope(AndroidUiDispatcher.Main).launch {
            recomposer.runRecomposeAndApplyChanges()
        }
        composeView = ComposeView(themedContext).apply {
            owner.attachTo(this)
            setParentCompositionContext(recomposer)
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnLifecycleDestroyed(owner))
            setContent {
                ReyamfTheme {
                    AppWindowScreen(
                        surfaceView = surfaceView,
                        isCollapsed = isCollapsed,
                        isMini = isMini,
                        isSuperShown = isSuperShown,
                        isClosing = isClosing,
                        blurBitmap = blurBitmap,
                        gpuBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && surfaceView is TextureView,
                        taskIcon = taskIcon,
                        windowWidthDp = previewWidthDp,
                        windowHeightDp = previewHeightDp,
                        cornerRadiusDp = config.windowRoundedCorner.dp,
                        orientation = orientation,
                        onExpand = {
                            expandFromCollapsed()
                        },
                        onMiniRestore = {
                            restoreMini()
                        },
                        onCloseSuper = {
                            hideSuperLayout()
                        },
                        onMinimize = {
                            hideSuperLayout {
                                startMinimize()
                            }
                        },
                        onFullscreen = {
                            hideSuperLayout {
                                YAMFManagerProxy.moveToFullscreen(displayId)
                                performClose()
                            }
                        },
                        onCollapse = {
                            hideSuperLayout {
                                collapseToEdge()
                            }
                        },
                        onClose = {
                            performClose()
                        },
                        onResizeStart = {
                            isResizingLayout = true
                        },
                        onResizeDelta = { dx, dy ->
                            val density = themedContext.resources.displayMetrics.density
                            val newW = (previewWidthDp.value + dx / density).coerceAtLeast(120f)
                            val newH = (previewHeightDp.value + dy / density).coerceAtLeast(160f)
                            previewWidthDp = newW.dp
                            previewHeightDp = newH.dp
                            updateWindowLayoutSize()
                        },
                        onResizeEnd = {
                            isResizingLayout = false
                            windowWidthDp = previewWidthDp
                            windowHeightDp = previewHeightDp
                            updateWindowLayoutSize()
                            val wPx = previewWidthDp.value.dpToPx().toInt()
                            val hPx = previewHeightDp.value.dpToPx().toInt()
                            val targetDpi = calculateDpi(wPx, hPx, calculateScreenInches(wPx, hPx)) - config.reduceDPI
                            if (surfaceView is TextureView) {
                                (surfaceView as TextureView).surfaceTexture?.setDefaultBufferSize(wPx, hPx)
                            }
                            YAMFManagerProxy.resizeVirtualDisplay(displayId, wPx, hPx, targetDpi)
                            if (!isTop) moveToTop() else YAMFManagerProxy.windowMovedToTop(displayId)
                        },
                        onSuperTouch = { event, inMenuZone ->
                            handleSuperBarTouch(event, inMenuZone)
                            moveToTopIfNeed(event)
                            true
                        }
                    )
                }
            }
        }

        params.width = computeTargetWindowWidthPx()
        windowManager.addView(composeView, params)

        val imeProbeParams = WindowManager.LayoutParams(
            0,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM,
            PixelFormat.TRANSLUCENT
        ).apply {
            fitInsetsTypes = 0
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            gravity = Gravity.START or Gravity.TOP
        }
        imeProbeView = View(themedContext).apply {
            setOnApplyWindowInsetsListener { v, insets ->
                val imeBottom = if (insets.isVisible(WindowInsets.Type.ime())) {
                    insets.getInsets(WindowInsets.Type.ime()).bottom
                } else {
                    0
                }
                val statusBarTop = insets.getInsets(WindowInsets.Type.statusBars()).top
                handleImeInsetsChanged(imeBottom, statusBarTop, v.height)
                v.onApplyWindowInsets(insets)
            }
            setWindowInsetsAnimationCallback(object : WindowInsetsAnimation.Callback(DISPATCH_MODE_CONTINUE_ON_SUBTREE) {
                override fun onProgress(
                    insets: WindowInsets,
                    runningAnimations: MutableList<WindowInsetsAnimation>
                ): WindowInsets {
                    val imeBottom = insets.getInsets(WindowInsets.Type.ime()).bottom
                    val statusBarTop = insets.getInsets(WindowInsets.Type.statusBars()).top
                    handleImeInsetsChanged(imeBottom, statusBarTop, height)
                    return insets
                }

                override fun onEnd(animation: WindowInsetsAnimation) {
                    if ((animation.typeMask and WindowInsets.Type.ime()) != 0) {
                        val rootInsets = rootWindowInsets ?: return
                        val imeBottom = rootInsets.getInsets(WindowInsets.Type.ime()).bottom
                        val statusBarTop = rootInsets.getInsets(WindowInsets.Type.statusBars()).top
                        handleImeInsetsChanged(imeBottom, statusBarTop, height)
                    }
                }
            })
        }
        windowManager.addView(imeProbeView, imeProbeParams)
        SidebarService.bringToFront()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(broadcastReceiver, IntentFilter(ACTION_RESET_ALL_WINDOW), Context.RECEIVER_EXPORTED)
        } else {
            context.registerReceiver(broadcastReceiver, IntentFilter(ACTION_RESET_ALL_WINDOW))
        }
    }

    /**
     * Plain tap on the three-dot button. A single tap opens the window menu; a double tap
     * closes the window. Taps on the rest of the bar never reach this.
     */
    private fun handleMenuTap() {
        val clickTime = System.currentTimeMillis()
        if (clickTime - lastClickTime < DOUBLE_CLICK_TIME_DELTA) {
            lastClickTime = 0L
            performClose()
        } else if (!isSuperShown) {
            lastClickTime = clickTime
            showSuperLayout()
        } else {
            lastClickTime = clickTime
        }
    }

    /**
     * Plain tap on the expanded window bar, outside the three-dot button. The bar is a
     * drag handle: a single tap does nothing, a double tap closes the window.
     */
    private fun handleBarTap() {
        val clickTime = System.currentTimeMillis()
        if (clickTime - lastClickTime < DOUBLE_CLICK_TIME_DELTA) {
            lastClickTime = 0L
            performClose()
        } else {
            lastClickTime = clickTime
        }
    }

    private fun showSuperLayout() {
        isSuperShown = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && surfaceView is TextureView) {
            animateGpuBlurTo(gpuBlurTargetPx())
        } else {
            startLiveBlur()
        }
    }

    private fun hideSuperLayout(onEnd: (() -> Unit)? = null) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && surfaceView is TextureView) {
            animateGpuBlurTo(0f)
        } else {
            stopLiveBlur()
        }
        isSuperShown = false
        onEnd?.invoke()
    }

    private fun gpuBlurTargetPx(): Float = GPU_BLUR_RADIUS_DP.dpToPx().toFloat()

    @RequiresApi(Build.VERSION_CODES.S)
    private fun applyGpuBlur(radiusPx: Float) {
        gpuBlurRadiusPx = radiusPx
        if (radiusPx < 0.5f) {
            surfaceView.setRenderEffect(null)
            return
        }
        // CLAMP keeps the edges from fading to transparent/dark.
        val blur = RenderEffect.createBlurEffect(radiusPx, radiusPx, Shader.TileMode.CLAMP)
        val effect = if (GPU_BLUR_DIM < 1f) {
            val progress = (radiusPx / gpuBlurTargetPx()).coerceIn(0f, 1f)
            val s = 1f - (1f - GPU_BLUR_DIM) * progress
            val dim = RenderEffect.createColorFilterEffect(
                ColorMatrixColorFilter(ColorMatrix().apply { setScale(s, s, s, 1f) })
            )
            // Inner effect (blur) runs first, then the outer (dim).
            RenderEffect.createChainEffect(dim, blur)
        } else {
            blur
        }
        surfaceView.setRenderEffect(effect)
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun animateGpuBlurTo(target: Float) {
        gpuBlurAnimator?.cancel()
        gpuBlurAnimator = null
        imeAnimator?.cancel()
        imeAnimator = null
        if (isDestroyed) return
        gpuBlurAnimator = ValueAnimator.ofFloat(gpuBlurRadiusPx, target).apply {
            duration = if (target > 0f) GPU_BLUR_ANIM_IN_MS else GPU_BLUR_ANIM_OUT_MS
            addUpdateListener {
                if (!isDestroyed) applyGpuBlur(it.animatedValue as Float)
            }
            start()
        }
    }

    private fun startLiveBlur() {
        blurJob?.cancel()
        val epoch = ++blurEpoch
        blurJob = CoroutineScope(Dispatchers.Default).launch {
            while (isActive && epoch == blurEpoch) {
                val shot = withContext(Dispatchers.Main) {
                    if (epoch != blurEpoch || !isSuperShown || isDestroyed) null
                    else captureWindowFrame()
                }
                if (shot == null) {
                    if (surfaceView !is TextureView) break
                    delay(LIVE_BLUR_INTERVAL_MS)
                    continue
                }
                val blurred = runCatching { boxBlur(shot, liveBlurRadius) }.getOrNull()
                val published = withContext(Dispatchers.Main) {
                    if (epoch != blurEpoch || !isSuperShown || isDestroyed || blurred == null) {
                        false
                    } else {
                        blurBitmap = blurred
                        true
                    }
                }
                if (!published && (epoch != blurEpoch || !isSuperShown || isDestroyed)) break
                delay(LIVE_BLUR_INTERVAL_MS)
            }
        }
    }

    private fun stopLiveBlur(recycleNow: Boolean = false) {
        blurEpoch++
        blurJob?.cancel()
        blurJob = null
        blurBitmap = null
        val pending = ArrayList<Bitmap>(6)
        captureBitmap?.let { pending.add(it) }
        blurBuffers.forEach { it?.let(pending::add) }
        captureBitmap = null
        blurBuffers.fill(null)
        blurBufferIndex = 0
        blurPxA = null
        blurPxB = null
        val recycle = {
            pending.forEach { bmp ->
                if (!bmp.isRecycled) runCatching { bmp.recycle() }
            }
        }
        if (recycleNow || !::composeView.isInitialized) {
            recycle()
        } else {
            composeView.postDelayed(recycle, 400)
        }
    }

    private fun captureWindowFrame(): Bitmap? {
        val tv = surfaceView as? TextureView ?: return null
        if (!tv.isAvailable) return null
        val w = tv.width
        val h = tv.height
        if (w <= 0 || h <= 0) return null
        val scale = LIVE_BLUR_MAX_EDGE.toFloat() / maxOf(w, h)
        val bw = (w * scale).toInt().coerceAtLeast(1)
        val bh = (h * scale).toInt().coerceAtLeast(1)
        val sigma = gpuBlurTargetPx() * scale
        val rr = 3f * sigma * sigma / LIVE_BLUR_PASSES
        liveBlurRadius = ((sqrt(1f + 4f * rr) - 1f) / 2f).roundToInt()
            .coerceIn(1, maxOf(1, minOf(bw, bh) / 2))
        var bmp = captureBitmap
        if (bmp == null || bmp.width != bw || bmp.height != bh || bmp.isRecycled) {
            bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
            captureBitmap = bmp
        }
        return tv.getBitmap(bmp)
    }

    /**
     * Separable box blur, [LIVE_BLUR_PASSES] passes per axis (close to a Gaussian), with
     * edge clamping like the GPU path. All integer running sums, so nothing drifts from
     * frame to frame. Writes the buffer Compose is not showing. Runs on the blur coroutine.
     */
    private fun boxBlur(src: Bitmap, radius: Int): Bitmap? {
        val w = src.width
        val h = src.height
        if (w <= 1 || h <= 1) return src

        val n = w * h
        val a = blurPxA?.takeIf { it.size == n } ?: IntArray(n).also { blurPxA = it }
        val b = blurPxB?.takeIf { it.size == n } ?: IntArray(n).also { blurPxB = it }
        src.getPixels(a, 0, w, 0, 0, w, h)

        repeat(LIVE_BLUR_PASSES) {
            boxBlurAxis(a, b, w, h, radius, horizontal = true)
            boxBlurAxis(b, a, w, h, radius, horizontal = false)
        }

        val index = (blurBufferIndex + 1) % blurBuffers.size
        var dst = blurBuffers[index]
        if (dst == null || dst.width != w || dst.height != h || dst.isRecycled) {
            dst = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            blurBuffers[index] = dst
        }
        dst.setPixels(a, 0, w, 0, 0, w, h)
        blurBufferIndex = index
        return dst
    }

    /** One box-blur pass along one axis. Blurs RGB only; the output is always opaque. */
    private fun boxBlurAxis(
        src: IntArray, dst: IntArray, w: Int, h: Int, r: Int, horizontal: Boolean
    ) {
        val len = if (horizontal) w else h    
        val lines = if (horizontal) h else w     
        val step = if (horizontal) 1 else w   
        val lineStep = if (horizontal) w else 1 
        val div = 2 * r + 1
        val half = div / 2
        val last = len - 1

        for (line in 0 until lines) {
            val base = line * lineStep

            val first = src[base]
            var sr = ((first shr 16) and 0xFF) * r
            var sg = ((first shr 8) and 0xFF) * r
            var sb = (first and 0xFF) * r
            for (k in 0..r) {
                val p = src[base + minOf(k, last) * step]
                sr += (p shr 16) and 0xFF
                sg += (p shr 8) and 0xFF
                sb += p and 0xFF
            }

            var o = base
            for (i in 0 until len) {
                dst[o] = (0xFF shl 24) or
                        (((sr + half) / div) shl 16) or
                        (((sg + half) / div) shl 8) or
                        ((sb + half) / div)

                // Slide the window: add pixel i + r + 1, drop pixel i - r (both clamped).
                val add = src[base + minOf(i + r + 1, last) * step]
                val sub = src[base + maxOf(i - r, 0) * step]
                sr += ((add shr 16) and 0xFF) - ((sub shr 16) and 0xFF)
                sg += ((add shr 8) and 0xFF) - ((sub shr 8) and 0xFF)
                sb += (add and 0xFF) - (sub and 0xFF)
                o += step
            }
        }
    }

    private fun startMinimize() {
        if (isMini || isDestroyed) return
        sizeAnimationJob?.cancel()
        isAnimatingSize = true
        isMini = true
        leftBackGesture.visibility = View.GONE
        rightBackGesture.visibility = View.GONE
        updateWindowLayoutSize()

        sizeAnimationJob = CoroutineScope(Dispatchers.Main).launch {
            delay(240)
            isAnimatingSize = false
            if (!isDestroyed && isMini) {
                val wPx = (previewWidthDp.value / 2).dpToPx().toInt()
                val hPx = (previewHeightDp.value / 2).dpToPx().toInt()
//                val dpi = calculateDpi(wPx, hPx, calculateScreenInches(wPx, hPx)) - config.reduceDPI
//                if (surfaceView is TextureView) {
//                    (surfaceView as TextureView).surfaceTexture?.setDefaultBufferSize(wPx, hPx)
//                }
//                YAMFManagerProxy.resizeVirtualDisplay(displayId, wPx, hPx, dpi)
            }
        }
    }

    private fun restoreMini() {
        if (!isMini || isDestroyed) return
        sizeAnimationJob?.cancel()
        isAnimatingSize = true
        isMini = false
        leftBackGesture.visibility = View.VISIBLE
        rightBackGesture.visibility = View.VISIBLE
        updateWindowLayoutSize()
        if (!isTop) moveToTop() else YAMFManagerProxy.windowMovedToTop(displayId)

        sizeAnimationJob = CoroutineScope(Dispatchers.Main).launch {
            delay(240)
            isAnimatingSize = false
            if (!isDestroyed && !isMini) {
                val wPx = previewWidthDp.value.dpToPx().toInt()
                val hPx = previewHeightDp.value.dpToPx().toInt()
//                val dpi = calculateDpi(wPx, hPx, calculateScreenInches(wPx, hPx)) - config.reduceDPI
//                if (surfaceView is TextureView) {
//                    (surfaceView as TextureView).surfaceTexture?.setDefaultBufferSize(wPx, hPx)
//                }
//                YAMFManagerProxy.resizeVirtualDisplay(displayId, wPx, hPx, dpi)
            }
        }
    }

    fun performClose() {
        if (isClosing || isDestroyed) return
        sizeAnimationJob?.cancel()
        sizeAnimationJob = null
        leftBackGesture.visibility = View.GONE
        rightBackGesture.visibility = View.GONE
        if (config.animationSpeed <= 0f) {
            onDestroy()
        } else {
            isClosing = true
            CoroutineScope(Dispatchers.Main).launch {
                delay(200)
                onDestroy()
            }
        }
    }

    fun onDestroy() {
        if (isDestroyed) return
        isDestroyed = true
        Log.d(TAG, "onDestroy: displayId=$displayId")

        gpuBlurAnimator?.cancel()
        gpuBlurAnimator = null
        imeAnimator?.cancel()
        imeAnimator = null
        stopLiveBlur(recycleNow = true)
        sizeAnimationJob?.cancel()
        sizeAnimationJob = null
        xAnimation?.cancel()
        yAnimation?.cancel()
        collapsedAnimator?.cancel()
        collapsedAnimator = null
        collapsedLongPressJob?.cancel()
        collapsedLongPressJob = null
        velocityTracker?.recycle()
        velocityTracker = null
        injectionJob?.cancel()
        injectionChannel.close()

        runCatching { context.unregisterReceiver(broadcastReceiver) }
        runCatching { windowManager.removeView(composeView) }
        runCatching { windowManager.removeView(leftBackGesture) }
        runCatching { windowManager.removeView(rightBackGesture) }
        runCatching { windowManager.removeView(imeProbeView) }
        YAMFManagerProxy.destroyWindow(displayId)
        lifecycleOwner?.destroy()
        lifecycleOwner = null
        recomposeJob?.cancel()
        recomposeJob = null
        windowRecomposer?.cancel()
        windowRecomposer = null
        windowSurface?.release()
        windowSurface = null
        savedSurfaceTexture?.release()
        savedSurfaceTexture = null
        onDestroyCallback(displayId)
    }

    private fun computeTargetWindowWidthPx(): Int {
        return when {
            isCollapsed || isMini -> WindowManager.LayoutParams.WRAP_CONTENT
            else -> {
                val extraSideBarDp = if (orientation == 1) 25f else 0f
                (previewWidthDp.value + extraSideBarDp + 4f).dpToPx().toInt()
            }
        }
    }

    private fun updateWindowLayoutSize() {
        if (!::composeView.isInitialized || isDestroyed) return
        val targetWidth = computeTargetWindowWidthPx()
        if (params.width != targetWidth) {
            params.width = targetWidth
            runCatching { windowManager.updateViewLayout(composeView, params) }
        }
    }

    fun resetWindow() {
        params.x = 0
        params.y = 0
        windowWidthDp = 200.dp
        windowHeightDp = 300.dp
        previewWidthDp = 200.dp
        previewHeightDp = 300.dp
        params.width = computeTargetWindowWidthPx()
        windowManager.updateViewLayout(composeView, params)
        val width = 200.dpToPx().toInt()
        val height = 300.dpToPx().toInt()
        val targetDpi = calculateDpi(width, height, calculateScreenInches(width, height)) - config.reduceDPI
        YAMFManagerProxy.resizeVirtualDisplay(displayId, width, height, targetDpi)
    }

    private fun scheduleBringViewsToFront() {
        if (reorderScheduled || isDestroyed) return
        reorderScheduled = true
        composeView.post {
            reorderScheduled = false
            if (!isDestroyed) bringViewsToFront()
        }
    }

    private fun bringViewsToFront() {
        if (isDestroyed) return
        runCatching {
            windowManager.removeViewImmediate(leftBackGesture)
            windowManager.removeViewImmediate(rightBackGesture)
            windowManager.addView(leftBackGesture, leftBackGesture.layoutParams)
            windowManager.addView(rightBackGesture, rightBackGesture.layoutParams)

            isReordering = true
            try {
                windowManager.removeViewImmediate(composeView)
                windowManager.addView(composeView, params)
                val textureView = surfaceView as? TextureView
                val preserved = savedSurfaceTexture
                if (textureView != null && preserved != null && textureView.surfaceTexture == null) {
                    runCatching { textureView.setSurfaceTexture(preserved) }
                    savedSurfaceTexture = null
                }
            } finally {
                isReordering = false
            }
            SidebarService.bringToFront()
        }
    }

    private fun moveToTop() {
        isTop = true
        scheduleBringViewsToFront()
        YAMFManagerProxy.windowMovedToTop(displayId)
    }

    private fun moveToTopIfNeed(event: MotionEvent) {
        if ((event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) && !isTop) {
            moveToTop()
        }
    }

    fun updateTask(taskData: Bundle) {
        val packageName = taskData.getString("packageName")
        val iconBitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            taskData.getParcelable("icon", Bitmap::class.java)
        } else {
            @Suppress("DEPRECATION")
            taskData.getParcelable("icon")
        }

        if (iconBitmap != null) {
            taskIcon = iconBitmap
        } else if (!packageName.isNullOrBlank()) {
            val iconSizePx = 48.dpToPx().toInt().coerceAtLeast(1)
            val drawable = runCatching { context.packageManager.getApplicationIcon(packageName) }.getOrNull()
            if (drawable != null) {
                taskIcon = drawable.toBitmap(iconSizePx, iconSizePx)
            }
        }
    }

    fun onTopDisplayChanged(topDisplayId: Int) {
        val wasTop = isTop
        isTop = (topDisplayId == displayId)
        if (!wasTop && isTop) {
            scheduleBringViewsToFront()
        }
        if (isMini || isCollapsed || !isTop) {
            leftBackGesture.visibility = View.GONE
            rightBackGesture.visibility = View.GONE
        } else {
            leftBackGesture.visibility = View.VISIBLE
            rightBackGesture.visibility = View.VISIBLE
        }
    }

    fun onFocusedDisplayChanged(focusedDisplayId: Int) {
        if (isMini || isCollapsed || !isTop || focusedDisplayId != displayId) {
            leftBackGesture.visibility = View.GONE
            rightBackGesture.visibility = View.GONE
        } else {
            leftBackGesture.visibility = View.VISIBLE
            rightBackGesture.visibility = View.VISIBLE
        }
    }

    private fun handleImeInsetsChanged(imeBottom: Int, statusBarTop: Int, probeHeight: Int) {
        if (!::composeView.isInitialized || isDestroyed || isMini || isCollapsed) return
        val screenH = probeHeight.takeIf { it > 0 }
            ?: windowManager.currentWindowMetrics.bounds.height()
        val winH = composeView.height.takeIf { it > 0 }
            ?: (previewHeightDp.value + (if (orientation == 0) 29f else 4f)).dpToPx().toInt()

        if (imeBottom > 0) {
            val probeLoc = IntArray(2)
            imeProbeView.getLocationOnScreen(probeLoc)
            val imeTop = probeLoc[1] + screenH - imeBottom
            val padding = 8.dpToPx().toInt()
            if (preImeY == null) {
                val loc = IntArray(2)
                composeView.getLocationOnScreen(loc)
                val currentTopY = loc[1]
                if (currentTopY + winH <= imeTop) return
                preImeY = params.y
                preImeTopY = currentTopY
                preImeGravity = params.gravity
            }
            val originY = preImeY ?: return
            val originTopY = preImeTopY ?: return
            if (preImeGravity != params.gravity) return
            val desiredTopY = (imeTop - winH - padding).coerceAtLeast(statusBarTop)
            val shiftFromOrigin = (originTopY - desiredTopY).coerceAtLeast(0)
            animateWindowY(originY - shiftFromOrigin)
        } else {
            val savedY = preImeY ?: return
            val savedGravity = preImeGravity
            preImeY = null
            preImeTopY = null
            preImeGravity = null
            if (savedGravity == params.gravity) {
                animateWindowY(savedY)
            }
        }
    }

    private fun animateWindowY(targetY: Int) {
        if (params.y == targetY) return
        imeAnimator?.cancel()
        imeAnimator = ValueAnimator.ofInt(params.y, targetY).apply {
            duration = 200L
            addUpdateListener {
                if (!isDestroyed && ::composeView.isInitialized && composeView.isAttachedToWindow) {
                    params.y = it.animatedValue as Int
                    runCatching { windowManager.updateViewLayout(composeView, params) }
                }
            }
            start()
        }
    }

    fun onScreenOrientationChanged(newOrientation: Int) {
        if (!::composeView.isInitialized || isDestroyed) return
        imeAnimator?.cancel()
        preImeY = null
        preImeTopY = null
        preImeGravity = null
        val displayMetrics = context.resources.displayMetrics
        val screenW = displayMetrics.widthPixels
        val screenH = displayMetrics.heightPixels

        if (orientation != newOrientation) {
            orientation = newOrientation
        }

        if (orientation == 1) {
            val maxHeightDp = ((screenH / displayMetrics.density) - 24f).coerceAtLeast(160f)
            if (previewHeightDp.value > maxHeightDp) {
                windowHeightDp = maxHeightDp.dp
                previewHeightDp = maxHeightDp.dp
            }
        }

        val targetWidth = computeTargetWindowWidthPx()
        if (targetWidth > 0) {
            params.width = targetWidth
        }

        val winW = if (targetWidth > 0) targetWidth else composeView.width
        val winH = composeView.height.takeIf { it > 0 }
            ?: (previewHeightDp.value + (if (orientation == 0) 29f else 4f)).dpToPx().toInt()

        if (params.gravity == Gravity.CENTER) {
            params.gravity = Gravity.TOP or Gravity.START
            params.x = (screenW - winW) / 2 + params.x
            params.y = (screenH - winH) / 2 + params.y
        }

        params.x = params.x.coerceIn(0, (screenW - winW).coerceAtLeast(0))
        params.y = params.y.coerceIn(0, (screenH - winH).coerceAtLeast(0))
        runCatching { windowManager.updateViewLayout(composeView, params) }
    }

    fun rotate(rotation: Int) {
        if (rotation == 1 || rotation == 3) {
            val t = halfHeight
            halfHeight = halfWidth
            halfWidth = t
            val currentW = windowWidthDp
            val currentH = windowHeightDp
            windowWidthDp = currentH
            windowHeightDp = currentW
            previewWidthDp = currentH
            previewHeightDp = currentW
            updateWindowLayoutSize()
        }
        if (isCollapsed) {
            composeView.post {
                if (!isDestroyed && isCollapsed) {
                    params.x = getCollapsedEdgeX(collapsedOnRight)
                    params.y = resolveNonOverlappingCollapsedY(params.y, collapsedOnRight)
                    runCatching { windowManager.updateViewLayout(composeView, params) }
                    updateCollapsedGestureExclusion(true)
                }
            }
        }
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        if (!isMini && !isCollapsed) {
            newDpi = calculateDpi(width, height, calculateScreenInches(width, height)) - config.reduceDPI
            YAMFManagerProxy.resizeVirtualDisplay(displayId, width, height, newDpi)
            surface.setDefaultBufferSize(width, height)
            halfWidth = width % 2
            halfHeight = height % 2
        } else {
            newDpi = calculateDpi(width, height, calculateScreenInches(width, height)) - config.reduceDPI
            YAMFManagerProxy.resizeVirtualDisplay(displayId, width * 2 + halfWidth, height * 2 + halfHeight, newDpi)
            surface.setDefaultBufferSize(width * 2 + halfWidth, height * 2 + halfHeight)
        }
        windowSurface?.release()
        windowSurface = Surface(surface)
        YAMFManagerProxy.setWindowSurface(displayId, windowSurface)
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
        if (isResizingLayout || isAnimatingSize || isCollapsed || isMini) return
        if (isResize) {
            newDpi = calculateDpi(width, height, calculateScreenInches(width, height)) - config.reduceDPI
            YAMFManagerProxy.resizeVirtualDisplay(displayId, width, height, newDpi)
            surface.setDefaultBufferSize(width, height)
            halfWidth = width % 2
            halfHeight = height % 2
        }
    }

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        if (isReordering) {
            savedSurfaceTexture = surface
            return false
        }
        YAMFManagerProxy.setWindowSurface(displayId, null)
        windowSurface?.release()
        windowSurface = null
        savedSurfaceTexture = null
        return true
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}

    private fun calculateScreenInches(width: Int, height: Int): Float {
        val x = (width / context.resources.displayMetrics.xdpi).pow(2)
        val y = (height / context.resources.displayMetrics.ydpi).pow(2)
        return sqrt(x + y)
    }

    private fun calculateDpi(width: Int, height: Int, screenSizeInInches: Float): Int {
        val widthSqr = width.toFloat().pow(2)
        val heightSqr = height.toFloat().pow(2)
        val diagonalPixels = sqrt(widthSqr + heightSqr)
        return floor(diagonalPixels / screenSizeInInches).toInt()
    }

    fun forwardMotionEvent(event: MotionEvent) {
        if (!isSuperShown) {
            val eventCopy = MotionEvent.obtain(event)
            if (!injectionChannel.trySend(eventCopy).isSuccess) {
                eventCopy.recycle()
            }
        }
    }

    inner class SurfaceOnTouchListener : View.OnTouchListener {
        override fun onTouch(v: View, event: MotionEvent): Boolean {
            if (isMini) {
                handleSuperBarTouch(event, inMenuZone = false)
                moveToTopIfNeed(event)
                return true
            }
            if (!isCollapsed && leftBackGesture.visibility != View.VISIBLE) {
                leftBackGesture.visibility = View.VISIBLE
                rightBackGesture.visibility = View.VISIBLE
            }
            forwardMotionEvent(event)
            moveToTopIfNeed(event)
            return true
        }
    }

    inner class SurfaceOnGenericMotionListener : View.OnGenericMotionListener {
        override fun onGenericMotion(v: View, event: MotionEvent): Boolean {
            if (isMini) return true
            leftBackGesture.visibility = View.VISIBLE
            rightBackGesture.visibility = View.VISIBLE
            forwardMotionEvent(event)
            return true
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        YAMFManagerProxy.setWindowSurface(displayId, holder.surface)
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        if (isResizingLayout || isAnimatingSize || isCollapsed || isMini) return
        newDpi = calculateDpi(width, height, calculateScreenInches(width, height)) - config.reduceDPI
        YAMFManagerProxy.resizeVirtualDisplay(displayId, width, height, newDpi)
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        if (isReordering) return
        YAMFManagerProxy.setWindowSurface(displayId, null)
    }

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var dragStartX = 0
    private var dragStartY = 0
    private var downRawX = 0f
    private var downRawY = 0f
    private var isDraggingBar = false
    /** True when this gesture started on the three-dot button, not the rest of the bar. */
    private var menuGesture = false
    private var xAnimation: FlingAnimation? = null
    private var yAnimation: FlingAnimation? = null
    private var velocityTracker: VelocityTracker? = null

    /** Handles tap (uncollapse / double-tap close) and drag+fling on the window bar. */
    private fun handleSuperBarTouch(event: MotionEvent, inMenuZone: Boolean) {
        if (isCollapsed) {
            handleCollapsedTouch(event)
            return
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                xAnimation?.cancel()
                yAnimation?.cancel()
                imeAnimator?.cancel()
                dragStartX = params.x
                dragStartY = params.y
                downRawX = event.rawX
                downRawY = event.rawY
                isDraggingBar = false
                menuGesture = inMenuZone
                velocityTracker?.recycle()
                velocityTracker = VelocityTracker.obtain()?.apply {
                    addScreenEvent(event)
                }
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - downRawX
                val dy = event.rawY - downRawY
                if (!isDraggingBar && (kotlin.math.abs(dx) > touchSlop || kotlin.math.abs(dy) > touchSlop)) {
                    isDraggingBar = true
                    preImeY = null
                    preImeTopY = null
                    preImeGravity = null
                }
                if (isDraggingBar) {
                    params.x = (dragStartX + dx).toInt()
                    params.y = (dragStartY + dy).toInt()
                    runCatching { windowManager.updateViewLayout(composeView, params) }
                }
                velocityTracker?.addScreenEvent(event)
            }
            MotionEvent.ACTION_UP -> {
                val tracker = velocityTracker
                velocityTracker = null
                if (isDraggingBar) {
                    isDraggingBar = false
                    if (tracker != null && event.source != InputDevice.SOURCE_MOUSE) {
                        tracker.addScreenEvent(event)
                        tracker.computeCurrentVelocity(1000)
                        startFling(tracker.xVelocity, tracker.yVelocity)
                    }
                } else {
                    when {
                        isCollapsed -> expandFromCollapsed()
                        isMini -> restoreMini()
                        menuGesture -> handleMenuTap()
                        else -> handleBarTap()
                    }
                }
                tracker?.recycle()
            }
            MotionEvent.ACTION_CANCEL -> {
                isDraggingBar = false
                menuGesture = false
                velocityTracker?.recycle()
                velocityTracker = null
            }
        }
    }

    private fun VelocityTracker.addScreenEvent(event: MotionEvent) {
        val copy = MotionEvent.obtain(event)
        copy.setLocation(event.rawX, event.rawY)
        addMovement(copy)
        copy.recycle()
    }

    private fun startFling(velocityX: Float, velocityY: Float) {
        val minVelocity = ViewConfiguration.get(context).scaledMinimumFlingVelocity.toFloat()
        if (kotlin.math.abs(velocityX) > minVelocity) {
            runCatching {
                val displayWidth = context.resources.displayMetrics.widthPixels.toFloat()
                xAnimation = flingAnimationOf({
                    params.x = it.toInt()
                    runCatching { windowManager.updateViewLayout(composeView, params) }
                }, {
                    params.x.toFloat()
                })
                    .setStartVelocity(velocityX)
                    .setMinValue(0F)
                    .setMaxValue((displayWidth - composeView.width).coerceAtLeast(0f))
                xAnimation?.start()
            }
        }
        if (kotlin.math.abs(velocityY) > minVelocity) {
            runCatching {
                val displayHeight = context.resources.displayMetrics.heightPixels.toFloat()
                yAnimation = flingAnimationOf({
                    params.y = it.toInt()
                    runCatching { windowManager.updateViewLayout(composeView, params) }
                }, {
                    params.y.toFloat()
                })
                    .setStartVelocity(velocityY)
                    .setMinValue(0F)
                    .setMaxValue((displayHeight - composeView.height).coerceAtLeast(0f))
                yAnimation?.start()
            }
        }
    }

    private fun collapsedSizePx(): Int = 58.dpToPx().toInt()

    private fun getScreenSizePx(): Pair<Int, Int> {
        val bounds = windowManager.currentWindowMetrics.bounds
        return bounds.width() to bounds.height()
    }

    private fun getCollapsedEdgeX(onRight: Boolean): Int {
        val (screenW, _) = getScreenSizePx()
        val halfW = collapsedSizePx() / 2
        return if (onRight) screenW - halfW else -halfW
    }

    private fun getCollapsedScreenYOffset(): Int {
        if (isCollapsed && ::composeView.isInitialized && composeView.isAttachedToWindow) {
            val loc = IntArray(2)
            composeView.getLocationOnScreen(loc)
            return loc[1] - params.y
        }
        return windowManager.currentWindowMetrics.windowInsets
            .getInsetsIgnoringVisibility(WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout())
            .top
    }

    private fun clampCollapsedY(y: Int): Int {
        val sizePx = collapsedSizePx()
        val (_, screenH) = getScreenSizePx()
        val yOffset = getCollapsedScreenYOffset()
        val minScreenY = yOffset
        val maxScreenY = (screenH - sizePx).coerceAtLeast(minScreenY)
        return (y + yOffset).coerceIn(minScreenY, maxScreenY) - yOffset
    }

    fun getCollapsedVerticalRange(onRight: Boolean): IntRange? {
        if (!isCollapsed || isDestroyed || collapsedOnRight != onRight) return null
        val screenY = params.y + getCollapsedScreenYOffset()
        return screenY..(screenY + collapsedSizePx())
    }

    fun avoidSidebarOverlap() {
        if (!isCollapsed || isDestroyed || isDraggingBar) return
        val targetY = resolveNonOverlappingCollapsedY(params.y, collapsedOnRight)
        if (targetY != params.y) {
            animateCollapsedTo(getCollapsedEdgeX(collapsedOnRight), targetY)
        }
    }

    private fun resolveNonOverlappingCollapsedY(desiredParamsY: Int, onRight: Boolean): Int {
        val sizePx = collapsedSizePx()
        val (_, screenH) = getScreenSizePx()
        val yOffset = getCollapsedScreenYOffset()
        val minScreenY = yOffset
        val maxScreenY = (screenH - sizePx).coerceAtLeast(minScreenY)
        val desiredScreenY = (desiredParamsY + yOffset).coerceIn(minScreenY, maxScreenY)
        val gapPx = 8.dpToPx().toInt()

        val rawForbidden = mutableListOf<IntRange>()
        SidebarService.getPillBounds()?.let { pill ->
            if (pill.onRight == onRight) {
                rawForbidden.add((pill.topY - gapPx)..(pill.bottomY + gapPx))
            }
        }
        WindowService.getCollapsedEdgeObstacles(displayId, onRight).forEach { range ->
            rawForbidden.add((range.first - gapPx)..(range.last + gapPx))
        }
        if (rawForbidden.isEmpty()) return desiredScreenY - yOffset

        rawForbidden.sortBy { it.first }
        val merged = mutableListOf<IntRange>()
        for (range in rawForbidden) {
            val last = merged.lastOrNull()
            if (last == null || range.first > last.last) {
                merged.add(range)
            } else {
                merged[merged.lastIndex] = last.first..maxOf(last.last, range.last)
            }
        }

        fun overlapsAny(screenY: Int): Boolean {
            val bottom = screenY + sizePx
            return merged.any { f -> screenY < f.last && bottom > f.first }
        }

        if (!overlapsAny(desiredScreenY)) return desiredScreenY - yOffset

        val candidates = buildList {
            for (f in merged) {
                val above = f.first - sizePx
                if (above in minScreenY..maxScreenY) add(above)
                val below = f.last
                if (below in minScreenY..maxScreenY) add(below)
            }
        }.filterNot(::overlapsAny)

        val chosenScreenY = candidates.minByOrNull { kotlin.math.abs(it - desiredScreenY) } ?: desiredScreenY
        return chosenScreenY - yOffset
    }

    private fun updateCollapsedGestureExclusion(enabled: Boolean) {
        composeView.post {
            if (isDestroyed) return@post
            runCatching {
                composeView.systemGestureExclusionRects = if (enabled && composeView.width > 0 && composeView.height > 0) {
                    listOf(Rect(0, 0, composeView.width, composeView.height))
                } else {
                    emptyList()
                }
            }
        }
    }

    private fun animateCollapsedTo(targetX: Int, targetY: Int) {
        collapsedAnimator?.cancel()
        val startX = params.x
        val startY = params.y
        if (startX == targetX && startY == targetY) {
            runCatching { windowManager.updateViewLayout(composeView, params) }
            updateCollapsedGestureExclusion(true)
            return
        }
        collapsedAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 220L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                if (isDestroyed || !isCollapsed) return@addUpdateListener
                val fraction = anim.animatedValue as Float
                params.x = (startX + (targetX - startX) * fraction).toInt()
                params.y = (startY + (targetY - startY) * fraction).toInt()
                runCatching { windowManager.updateViewLayout(composeView, params) }
                if (fraction >= 1f) {
                    updateCollapsedGestureExclusion(true)
                }
            }
            start()
        }
    }

    private fun collapseToEdge() {
        if (isDestroyed || isCollapsed) return
        collapsedAnimator?.cancel()
        xAnimation?.cancel()
        yAnimation?.cancel()
        imeAnimator?.cancel()

        preCollapseX = params.x
        preCollapseY = params.y
        preCollapseGravity = params.gravity

        val loc = IntArray(2)
        composeView.getLocationOnScreen(loc)

        val yOffset = windowManager.currentWindowMetrics.windowInsets
            .getInsetsIgnoringVisibility(WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout())
            .top

        params.gravity = Gravity.TOP or Gravity.START
        params.x = loc[0]
        params.y = (loc[1] - yOffset).coerceAtLeast(0)

        isCollapsed = true
        leftBackGesture.visibility = View.GONE
        rightBackGesture.visibility = View.GONE
        params.width = WindowManager.LayoutParams.WRAP_CONTENT
        runCatching { windowManager.updateViewLayout(composeView, params) }

        val targetY = resolveNonOverlappingCollapsedY(params.y, collapsedOnRight)
        animateCollapsedTo(getCollapsedEdgeX(collapsedOnRight), targetY)
    }

    private fun expandFromCollapsed() {
        if (isDestroyed || !isCollapsed) return
        collapsedLongPressJob?.cancel()
        collapsedLongPressJob = null
        collapsedAnimator?.cancel()
        collapsedAnimator = null
        isCollapsedLongPressed = false

        isCollapsed = false
        params.gravity = preCollapseGravity
        params.x = preCollapseX
        params.y = preCollapseY
        leftBackGesture.visibility = View.VISIBLE
        rightBackGesture.visibility = View.VISIBLE
        params.width = computeTargetWindowWidthPx()
        runCatching { windowManager.updateViewLayout(composeView, params) }
        updateCollapsedGestureExclusion(false)
        if (!isTop) moveToTop() else YAMFManagerProxy.windowMovedToTop(displayId)
    }

    private fun handleCollapsedTouch(event: MotionEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                collapsedAnimator?.cancel()
                collapsedLongPressJob?.cancel()
                dragStartX = params.x
                dragStartY = params.y
                downRawX = event.rawX
                downRawY = event.rawY
                isDraggingBar = false
                isCollapsedLongPressed = false
                velocityTracker?.recycle()
                velocityTracker = VelocityTracker.obtain()?.apply {
                    addScreenEvent(event)
                }
                collapsedLongPressJob = CoroutineScope(Dispatchers.Main).launch {
                    delay(200)
                    if (!isDestroyed && isCollapsed) {
                        isCollapsedLongPressed = true
                        vibratePhone(context)
                    }
                }
            }
            MotionEvent.ACTION_MOVE -> {
                velocityTracker?.addScreenEvent(event)
                val dx = event.rawX - downRawX
                val dy = event.rawY - downRawY
                if (!isDraggingBar && (kotlin.math.abs(dx) > touchSlop || kotlin.math.abs(dy) > touchSlop)) {
                    isDraggingBar = true
                    if (!isCollapsedLongPressed) {
                        collapsedLongPressJob?.cancel()
                        collapsedLongPressJob = null
                    }
                }
                if (isDraggingBar) {
                    if (isCollapsedLongPressed) {
                        params.x = (dragStartX + dx).toInt()
                        params.y = clampCollapsedY((dragStartY + dy).toInt())
                    } else {
                        params.x = dragStartX
                        params.y = resolveNonOverlappingCollapsedY(
                            (dragStartY + dy).toInt(),
                            collapsedOnRight
                        )
                    }
                    runCatching { windowManager.updateViewLayout(composeView, params) }
                }
            }
            MotionEvent.ACTION_UP -> {
                collapsedLongPressJob?.cancel()
                collapsedLongPressJob = null
                val tracker = velocityTracker
                velocityTracker = null
                if (isDraggingBar) {
                    isDraggingBar = false
                    if (isCollapsedLongPressed) {
                        var vx = 0f
                        var vy = 0f
                        if (tracker != null && event.source != InputDevice.SOURCE_MOUSE) {
                            tracker.addScreenEvent(event)
                            tracker.computeCurrentVelocity(1000)
                            vx = tracker.xVelocity
                            vy = tracker.yVelocity
                        }
                        val tossVelocityPx = 350.dpToPx()
                        val (screenW, _) = getScreenSizePx()
                        val centerX = params.x + collapsedSizePx() / 2f
                        collapsedOnRight = when {
                            vx >= tossVelocityPx -> true
                            vx <= -tossVelocityPx -> false
                            else -> centerX >= screenW / 2f
                        }
                        val targetY = resolveNonOverlappingCollapsedY(
                            (params.y + vy * 0.08f).toInt(),
                            collapsedOnRight
                        )
                        animateCollapsedTo(getCollapsedEdgeX(collapsedOnRight), targetY)
                    } else {
                        val targetY = resolveNonOverlappingCollapsedY(params.y, collapsedOnRight)
                        if (targetY != params.y) {
                            animateCollapsedTo(getCollapsedEdgeX(collapsedOnRight), targetY)
                        } else {
                            updateCollapsedGestureExclusion(true)
                        }
                    }
                } else {
                    if (!isCollapsedLongPressed) {
                        expandFromCollapsed()
                    } else {
                        val targetY = resolveNonOverlappingCollapsedY(params.y, collapsedOnRight)
                        animateCollapsedTo(getCollapsedEdgeX(collapsedOnRight), targetY)
                    }
                }
                isCollapsedLongPressed = false
                tracker?.recycle()
            }
            MotionEvent.ACTION_CANCEL -> {
                collapsedLongPressJob?.cancel()
                collapsedLongPressJob = null
                val wasLongPressed = isCollapsedLongPressed
                isDraggingBar = false
                isCollapsedLongPressed = false
                velocityTracker?.recycle()
                velocityTracker = null
                if (wasLongPressed) {
                    val targetY = resolveNonOverlappingCollapsedY(params.y, collapsedOnRight)
                    animateCollapsedTo(getCollapsedEdgeX(collapsedOnRight), targetY)
                }
            }
        }
    }
}