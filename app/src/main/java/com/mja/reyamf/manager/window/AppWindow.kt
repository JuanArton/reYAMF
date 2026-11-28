package com.mja.reyamf.manager.window

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Context.DISPLAY_SERVICE
import android.content.Context.WINDOW_SERVICE
import android.content.Intent
import android.content.IntentFilter
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.SurfaceTexture
import android.graphics.drawable.BitmapDrawable
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.util.TypedValue
import android.view.Display
import android.view.GestureDetector
import android.view.Gravity
import android.view.InputDevice
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ImageButton
import androidx.appcompat.view.ContextThemeWrapper
import androidx.core.graphics.ColorUtils
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.dynamicanimation.animation.FlingAnimation
import androidx.dynamicanimation.animation.flingAnimationOf
import androidx.wear.widget.RoundedDrawable
import com.google.android.material.color.MaterialColors
import com.mja.reyamf.R
import com.mja.reyamf.common.getAttr
import com.mja.reyamf.common.gson
import com.mja.reyamf.common.model.Config
import com.mja.reyamf.common.onException
import com.mja.reyamf.common.runMain
import com.mja.reyamf.databinding.LeftBackGestureOverlayBinding
import com.mja.reyamf.databinding.RightBackGestureOverlayBinding
import com.mja.reyamf.databinding.WindowAppBinding
import com.mja.reyamf.manager.services.YAMFManagerProxy
import com.mja.reyamf.manager.utils.TipUtil
import com.mja.reyamf.xposed.utils.animateAlpha
import com.mja.reyamf.xposed.utils.animateResize
import com.mja.reyamf.xposed.utils.animateScaleThenResize
import com.mja.reyamf.xposed.utils.dpToPx
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sqrt

@SuppressLint("ClickableViewAccessibility", "SetTextI18n")
class AppWindow(
    val context: Context,
    val displayId: Int,
    val configBundle: Bundle,
    private val onDestroyCallback: (Int) -> Unit
) : TextureView.SurfaceTextureListener, SurfaceHolder.Callback {

    companion object {
        const val TAG = "reYAMF_AppWindow"
        const val ACTION_RESET_ALL_WINDOW = "com.mja.reyamf.ui.window.action.ACTION_RESET_ALL_WINDOW"
    }

    private val themedContext = ContextThemeWrapper(context, R.style.Theme_Reyamf)
    private val windowManager = context.getSystemService(WINDOW_SERVICE) as WindowManager
    val config: Config = configBundle.getString("configJson")?.let {
        runCatching { gson.fromJson(it, Config::class.java) }.getOrNull()
    } ?: runCatching {
        gson.fromJson(YAMFManagerProxy.getConfigJson(), Config::class.java)
    }.getOrNull() ?: Config()

    lateinit var binding: WindowAppBinding
    lateinit var bindingLeftBackGesture: LeftBackGestureOverlayBinding
    lateinit var bindingRightBackGesture: RightBackGestureOverlayBinding

    private val surfaceOnTouchListener = SurfaceOnTouchListener()
    private val surfaceOnGenericMotionListener = SurfaceOnGenericMotionListener()

    var rotateLock = false
    var isMini = false
    var isCollapsed = false
    private var halfWidth = 0
    private var halfHeight = 0
    lateinit var surfaceView: View
    private var newDpi = calculateDpi(
        config.defaultWindowWidth, config.defaultWindowHeight,
        calculateScreenInches(config.defaultWindowWidth, config.defaultWindowHeight)
    ) - config.reduceDPI
    private var originalWidth: Int = 0
    private var originalHeight: Int = 0
    private var isResize: Boolean = true
    private var orientation = 0
    private var params = WindowManager.LayoutParams()
    private var paramsBg = WindowManager.LayoutParams()
    private var backGestureJob: Job? = null
    private var superClickJob: Job? = null
    private var lastClickTime = 0L
    private val DOUBLE_CLICK_TIME_DELTA: Long = 300
    private var isSuperShown = false
    private var isDestroyed = false
    private var isTop = true
    private var windowSurface: Surface? = null

    // Off-main-thread touch injection.  Every ACTION_MOVE via synchronous AIDL Binder blocks the
    // main thread for ~0.5-1 ms per event which at 60 fps is enough to cause consistent frame
    // drops and flickering.  An unbounded Channel + single-consumer coroutine ensures events stay
    // ordered and ACTION_UP/ACTION_DOWN are never dropped during rapid scrolling.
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
            binding = WindowAppBinding.inflate(LayoutInflater.from(themedContext))
            bindingLeftBackGesture = LeftBackGestureOverlayBinding.inflate(LayoutInflater.from(themedContext))
            bindingRightBackGesture = RightBackGestureOverlayBinding.inflate(LayoutInflater.from(themedContext))
        }.onException { e ->
            Log.e(TAG, "Failed to create new window view", e)
            TipUtil.showToast("Failed to create new window view")
        }.onSuccess {
            doInit()
        }
    }

    private fun doInit() {
        // Start async touch-injection consumer before any touch listeners are registered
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

        when (config.surfaceView) {
            0 -> {
                surfaceView = binding.viewSurface
                binding.viewTexture.visibility = View.GONE
            }
            1 -> {
                surfaceView = binding.viewTexture
                binding.viewSurface.visibility = View.GONE
            }
        }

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
                binding.rlBarControllerSide.isVisible = false
                config.portraitY
            }
            Surface.ROTATION_90, Surface.ROTATION_270 -> {
                orientation = 1
                binding.rlBarControllerBottom.isVisible = false
                config.landscapeY
            }
            else -> 0
        }

        params.apply {
            if (orientation == 0) {
                gravity = Gravity.CENTER
                y = -80.dpToPx().toInt()
            } else {
                gravity = Gravity.TOP or Gravity.START
                y = 0
            }
            x = 0
        }

        paramsBg = WindowManager.LayoutParams(
            20.dpToPx().toInt(),
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        )
        paramsBg.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS

        bindingLeftBackGesture.root.let {
            paramsBg.gravity = Gravity.START or Gravity.TOP
            windowManager.addView(bindingLeftBackGesture.root, paramsBg)
        }

        bindingRightBackGesture.root.let {
            val paramsBgR = WindowManager.LayoutParams(
                20.dpToPx().toInt(),
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT
            )
            paramsBgR.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            paramsBgR.gravity = Gravity.END or Gravity.TOP
            windowManager.addView(bindingRightBackGesture.root, paramsBgR)
        }

        binding.root.let { layout ->
            windowManager.addView(layout, params)
        }

        binding.rootClickMask.setOnTouchListener { _, event ->
            moveGestureDetector.onTouchEvent(event)
            moveToTopIfNeed(event)
            true
        }

        binding.cvBarClickMask.setOnClickListener {
            handleBarDoubleClick()
        }

        binding.cvBarSideClickMask.setOnClickListener {
            handleBarDoubleClick()
        }

        binding.ibSuper.setOnClickListener {
            handleSuperClick()
        }

        binding.cvBarClickMask.setOnTouchListener { _, event ->
            moveGestureDetector.onTouchEvent(event)
            moveToTopIfNeed(event)
            false
        }

        binding.cvBarSideClickMask.setOnTouchListener { _, event ->
            moveGestureDetector.onTouchEvent(event)
            moveToTopIfNeed(event)
            false
        }

        binding.ibSuper.setOnTouchListener { _, event ->
            moveGestureDetector.onTouchEvent(event)
            moveToTopIfNeed(event)
            false
        }

        rightResize(binding.ibRightResize)

        surfaceView.setOnTouchListener(surfaceOnTouchListener)
        surfaceView.setOnGenericMotionListener(surfaceOnGenericMotionListener)

        binding.ibClose.setOnClickListener {
            performClose()
        }

        binding.ibFullscreen.setOnClickListener {
            hideSuperLayout()
            YAMFManagerProxy.moveToFullscreen(displayId)
            binding.ibClose.callOnClick()
        }

        binding.ibMinimize.setOnClickListener {
            hideSuperLayout { changeMini() }
        }

        binding.ibCollapse.setOnClickListener {
            hideSuperLayout { changeCollapsed() }
        }

        binding.ibSuperClose.setOnClickListener {
            hideSuperLayout()
        }

        (surfaceView as? TextureView)?.surfaceTextureListener = this
        (surfaceView as? SurfaceView)?.holder?.addCallback(this)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(broadcastReceiver, IntentFilter(ACTION_RESET_ALL_WINDOW), Context.RECEIVER_EXPORTED)
        } else {
            context.registerReceiver(broadcastReceiver, IntentFilter(ACTION_RESET_ALL_WINDOW))
        }

        val width = config.defaultWindowWidth.dpToPx().toInt()
        val height = config.defaultWindowHeight.dpToPx().toInt()
        surfaceView.updateLayoutParams {
            this.width = width
            this.height = height
        }
        binding.vSizePreviewer.updateLayoutParams {
            this.width = width
            this.height = height
        }

        isResize = false
        binding.cvBackground.post {
            originalWidth = binding.cvBackground.width
            originalHeight = binding.cvBackground.height
            binding.cvBackground.visibility = View.VISIBLE

            binding.cvBackground.radius = config.windowRoundedCorner.dpToPx()
            binding.cvappIcon.radius = config.windowRoundedCorner.dpToPx()

            binding.cvParent.radius = (config.windowRoundedCorner + 2).dpToPx()
            originalWidth = binding.cvParent.width
            originalHeight = binding.cvParent.height
            binding.cvParent.visibility = View.VISIBLE

            animateScaleThenResize(
                binding.cvBackground,
                0F, 0F,
                1F, 1F,
                0.5F, 0.5F,
                originalWidth, originalHeight,
                context
            ) {
                setBackgroundWrapContent()

                if (config.animationSpeed <= 0f) {
                    binding.cvParent.strokeWidth = 2.dpToPx().toInt()
                } else {
                    CoroutineScope(Dispatchers.Main).launch {
                        delay(200)
                        binding.cvParent.strokeWidth = 2.dpToPx().toInt()
                    }
                }

                isResize = true
            }
        }
    }

    private fun handleBarDoubleClick() {
        val clickTime = System.currentTimeMillis()
        if (clickTime - lastClickTime < DOUBLE_CLICK_TIME_DELTA) {
            superClickJob?.cancel()
            superClickJob = null
            lastClickTime = 0L
            performClose()
        } else {
            lastClickTime = clickTime
        }
    }

    private fun handleSuperClick() {
        val clickTime = System.currentTimeMillis()
        if (clickTime - lastClickTime < DOUBLE_CLICK_TIME_DELTA) {
            superClickJob?.cancel()
            superClickJob = null
            lastClickTime = 0L
            performClose()
        } else {
            lastClickTime = clickTime
            superClickJob?.cancel()
            superClickJob = CoroutineScope(Dispatchers.Main).launch {
                delay(DOUBLE_CLICK_TIME_DELTA)
                if (!isDestroyed && !isSuperShown) {
                    showSuperLayout()
                }
            }
        }
    }

    private fun showSuperLayout() {
        if (surfaceView is TextureView) {
            val bmp = (surfaceView as TextureView).bitmap
            if (bmp != null) {
                binding.ivSuperBlur.setImageBitmap(bmp)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    binding.ivSuperBlur.setRenderEffect(
                        RenderEffect.createBlurEffect(25f, 25f, Shader.TileMode.CLAMP)
                    )
                }
                val surfaceColor = MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorSurface)
                binding.vSuperScrim.setBackgroundColor(ColorUtils.setAlphaComponent(surfaceColor, (0.75f * 255).toInt()))
                binding.ivSuperBlur.visibility = View.VISIBLE
                binding.vSuperScrim.visibility = View.VISIBLE
                binding.clSuperLayout.setBackgroundColor(Color.TRANSPARENT)
            } else {
                binding.ivSuperBlur.visibility = View.GONE
                binding.vSuperScrim.visibility = View.GONE
                binding.clSuperLayout.setBackgroundColor(
                    MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorSurface)
                )
            }
        } else {
            // SurfaceView - keep current implementation (solid colorSurface background)
            binding.ivSuperBlur.visibility = View.GONE
            binding.vSuperScrim.visibility = View.GONE
            binding.clSuperLayout.setBackgroundColor(
                MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorSurface)
            )
        }
        isSuperShown = true
        animateAlpha(binding.clSuperLayout, 0f, 1f)
    }

    private fun hideSuperLayout(onEnd: (() -> Unit)? = null) {
        isSuperShown = false
        animateAlpha(binding.clSuperLayout, 1f, 0f) {
            binding.clSuperLayout.visibility = View.GONE
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                binding.ivSuperBlur.setRenderEffect(null)
            }
            binding.ivSuperBlur.setImageDrawable(null)
            binding.ivSuperBlur.visibility = View.GONE
            binding.vSuperScrim.visibility = View.GONE
            onEnd?.invoke()
        }
    }

    private fun performClose() {
        isResize = false
        superClickJob?.cancel()
        superClickJob = null
        backGestureJob?.cancel()
        backGestureJob = null

        binding.cvappIcon.visibility = View.INVISIBLE
        if (orientation == 0) {
            animateAlpha(binding.rlBarControllerBottom, 1f, 0f) {
                binding.rlBarControllerBottom.visibility = View.GONE
            }
        } else {
            animateAlpha(binding.rlBarControllerSide, 1f, 0f) {
                binding.rlBarControllerSide.visibility = View.GONE
            }
        }

        if (config.animationSpeed <= 0f) {
            onDestroy()
        } else {
            CoroutineScope(Dispatchers.IO).launch {
                delay(200)

                withContext(Dispatchers.Main) {
                    animateScaleThenResize(
                        binding.cvParent,
                        1F, 1F,
                        0F, 0F,
                        0.5F, 0.5F,
                        0, 0,
                        context
                    ) {
                        onDestroy()
                    }
                }
            }
        }
    }

    fun onDestroy() {
        if (isDestroyed) return
        isDestroyed = true

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            binding.ivSuperBlur.setRenderEffect(null)
        }
        binding.ivSuperBlur.setImageDrawable(null)

        superClickJob?.cancel()
        superClickJob = null
        backGestureJob?.cancel()
        // Stop async injection before tearing down views
        injectionJob?.cancel()
        injectionChannel.close()
        runCatching { context.unregisterReceiver(broadcastReceiver) }
        runCatching { windowManager.removeView(binding.root) }
        runCatching { windowManager.removeView(bindingLeftBackGesture.root) }
        runCatching { windowManager.removeView(bindingRightBackGesture.root) }
        YAMFManagerProxy.destroyWindow(displayId)
        windowSurface?.release()
        windowSurface = null
        onDestroyCallback(displayId)
    }

    fun resetWindow() {
        val lp = binding.root.layoutParams as WindowManager.LayoutParams
        lp.x = 0
        lp.y = 0
        windowManager.updateViewLayout(binding.root, lp)
        val width = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 200F, context.resources.displayMetrics).toInt()
        val height = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 300F, context.resources.displayMetrics).toInt()
        binding.vSizePreviewer.updateLayoutParams {
            this.width = width
            this.height = height
        }
        surfaceView.updateLayoutParams {
            this.width = width
            this.height = height
        }
        val targetDpi = calculateDpi(width, height, calculateScreenInches(width, height)) - config.reduceDPI
        YAMFManagerProxy.resizeVirtualDisplay(displayId, width, height, targetDpi)
    }

    private fun moveToTop() {
        isTop = true
        runCatching {
            windowManager.removeView(bindingLeftBackGesture.root)
            windowManager.removeView(bindingRightBackGesture.root)
            windowManager.addView(bindingLeftBackGesture.root, bindingLeftBackGesture.root.layoutParams)
            windowManager.addView(bindingRightBackGesture.root, bindingRightBackGesture.root.layoutParams)

            windowManager.removeView(binding.root)
            windowManager.addView(binding.root, binding.root.layoutParams)
        }
        YAMFManagerProxy.windowMovedToTop(displayId)
    }

    private fun moveToTopIfNeed(event: MotionEvent) {
        if (event.action == MotionEvent.ACTION_UP && !isTop) {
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
        val backgroundColor = taskData.getInt("backgroundColor")
        val statusBarColor = taskData.getInt("statusBarColor")
        val navigationBarColor = taskData.getInt("navigationBarColor")

        val iconDrawable = iconBitmap?.let { BitmapDrawable(context.resources, it) }
            ?: packageName?.let {
                runCatching { context.packageManager.getApplicationIcon(it) }.getOrNull()
            }

        if (iconDrawable != null) {
            binding.appIcon.setImageDrawable(RoundedDrawable().apply {
                drawable = iconDrawable
                isClipEnabled = true
                radius = 100
            })
        }

        if (config.coloredController) {
            val onStateBar = if (MaterialColors.isColorLight(ColorUtils.compositeColors(statusBarColor, backgroundColor)) xor ((context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES)) {
                themedContext.theme.getAttr(com.google.android.material.R.attr.colorOnPrimaryContainer).data
            } else {
                themedContext.theme.getAttr(com.google.android.material.R.attr.colorOnPrimary).data
            }

            binding.ibClose.imageTintList = ColorStateList.valueOf(onStateBar)
            binding.background.setBackgroundColor(navigationBarColor)

            val onNavigationBar = if (MaterialColors.isColorLight(ColorUtils.compositeColors(navigationBarColor, backgroundColor)) xor ((context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES)) {
                themedContext.theme.getAttr(com.google.android.material.R.attr.colorOnPrimaryContainer).data
            } else {
                themedContext.theme.getAttr(com.google.android.material.R.attr.colorOnPrimary).data
            }

            binding.ibMinimize.imageTintList = ColorStateList.valueOf(onNavigationBar)
            binding.ibFullscreen.imageTintList = ColorStateList.valueOf(onNavigationBar)
            binding.ibRightResize.imageTintList = ColorStateList.valueOf(onNavigationBar)
        }
    }

    fun onTopDisplayChanged(topDisplayId: Int) {
        isTop = (topDisplayId == displayId)
        if (isMini || isCollapsed || !isTop) {
            bindingLeftBackGesture.root.visibility = View.GONE
            bindingRightBackGesture.root.visibility = View.GONE
        } else {
            bindingLeftBackGesture.root.visibility = View.VISIBLE
            bindingRightBackGesture.root.visibility = View.VISIBLE
        }

        if (!isMini && !isCollapsed) {
            if (orientation == 0) {
                binding.rlBarControllerBottom.visibility = View.VISIBLE
            } else {
                binding.rlBarControllerSide.visibility = View.VISIBLE
            }
        }
    }

    fun rotate(rotation: Int) {
        if (rotation == 1 || rotation == 3) {
            val t = halfHeight
            halfHeight = halfWidth
            halfWidth = t
            val surfaceWidth = surfaceView.width
            val surfaceHeight = surfaceView.height
            binding.vSizePreviewer.updateLayoutParams {
                width = surfaceHeight
                height = surfaceWidth
            }
            surfaceView.updateLayoutParams {
                width = surfaceHeight
                height = surfaceWidth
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
        if (isResize) {
            if (!isMini) {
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
        }
    }

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        YAMFManagerProxy.setWindowSurface(displayId, null)
        windowSurface?.release()
        windowSurface = null
        return true
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}

    private fun changeMini() {
        isCollapsed = false
        isResize = false

        if (isMini) {
            isMini = false
            isResize = true
            binding.rootClickMask.visibility = View.GONE

            if (surfaceView is SurfaceView) {
                binding.cvBackground.updateLayoutParams {
                    width = originalWidth
                    height = originalHeight
                }
                setBackgroundWrapContent()
                setParentWrapContent()
                if (orientation == 0) {
                    binding.rlBarControllerBottom.visibility = View.VISIBLE
                    binding.rlBarControllerSide.visibility = View.GONE
                } else {
                    binding.rlBarControllerSide.visibility = View.VISIBLE
                    binding.rlBarControllerBottom.visibility = View.GONE
                }
            } else {
                binding.cvBackground.updateLayoutParams {
                    width = originalWidth
                    height = originalHeight
                }
                animateScaleThenResize(
                    binding.cvBackground,
                    0.5F, 0.5F,
                    1F, 1F,
                    0F, 0F,
                    originalWidth, originalHeight,
                    context
                ) {
                    setBackgroundWrapContent()
                    setParentWrapContent()
                    bindingLeftBackGesture.root.visibility = View.VISIBLE
                    bindingRightBackGesture.root.visibility = View.VISIBLE
                }
            }

            binding.ibRightResize.visibility = View.VISIBLE
            if (orientation == 0) {
                binding.rlBarControllerBottom.visibility = View.VISIBLE
            } else {
                binding.rlBarControllerSide.visibility = View.VISIBLE
            }
            surfaceView.visibility = View.VISIBLE
            surfaceView.setOnTouchListener(surfaceOnTouchListener)
            surfaceView.setOnGenericMotionListener(surfaceOnGenericMotionListener)
            return
        } else {
            binding.rootClickMask.visibility = View.VISIBLE
            binding.rlBarControllerBottom.visibility = View.GONE
            binding.rlBarControllerSide.visibility = View.GONE
            isMini = true

            if (config.surfaceView == 1) {
                binding.cvBackground.updateLayoutParams {
                    width = originalWidth / 2
                    height = originalHeight / 2
                }
            } else {
                animateResize(
                    binding.cvBackground,
                    originalWidth, originalWidth / 2,
                    originalHeight, originalHeight / 2,
                    context
                ) {
                    isResize = true
                    bindingLeftBackGesture.root.visibility = View.GONE
                    bindingRightBackGesture.root.visibility = View.GONE
                }
            }

            binding.ibRightResize.visibility = View.GONE
            surfaceView.setOnTouchListener(null)
            surfaceView.setOnGenericMotionListener(null)
            return
        }
    }

    private fun setBackgroundWrapContent() {
        val layoutParams = binding.cvBackground.layoutParams
        layoutParams.width = ViewGroup.LayoutParams.WRAP_CONTENT
        layoutParams.height = ViewGroup.LayoutParams.WRAP_CONTENT
        binding.cvBackground.layoutParams = layoutParams
    }

    private fun setParentWrapContent() {
        val layoutParams = binding.cvParent.layoutParams
        layoutParams.width = ViewGroup.LayoutParams.WRAP_CONTENT
        layoutParams.height = ViewGroup.LayoutParams.WRAP_CONTENT
        binding.cvParent.layoutParams = layoutParams
    }

    private fun changeCollapsed() {
        isResize = false
        if (isCollapsed) {
            binding.rootClickMask.visibility = View.GONE
            expandWindow()
            bindingLeftBackGesture.root.visibility = View.VISIBLE
            bindingRightBackGesture.root.visibility = View.VISIBLE
        } else {
            binding.rootClickMask.visibility = View.VISIBLE
            binding.rlBarControllerBottom.visibility = View.GONE
            binding.rlBarControllerSide.visibility = View.GONE
            collapseWindow()
            bindingLeftBackGesture.root.visibility = View.GONE
            bindingRightBackGesture.root.visibility = View.GONE
        }
    }

    private fun expandWindow() {
        isCollapsed = false
        binding.background.visibility = View.VISIBLE

        animateResize(
            binding.appIcon, 40.dpToPx().toInt(), 0, 40.dpToPx().toInt(), 0, context
        ) {
            binding.cvappIcon.visibility = View.GONE
            animateResize(binding.cvBackground, 0, originalWidth, 0, originalHeight, context) {
                setBackgroundWrapContent()
                setParentWrapContent()
                binding.cvappIcon.visibility = View.VISIBLE

                if (config.animationSpeed <= 0f) {
                    if (orientation == 0) {
                        binding.rlBarControllerBottom.visibility = View.VISIBLE
                    } else {
                        binding.rlBarControllerSide.visibility = View.VISIBLE
                    }
                } else {
                    CoroutineScope(Dispatchers.Main).launch {
                        delay(200)
                        if (orientation == 0) {
                            binding.rlBarControllerBottom.visibility = View.VISIBLE
                        } else {
                            binding.rlBarControllerSide.visibility = View.VISIBLE
                        }
                    }
                }

                binding.cvappIcon.visibility = View.GONE
                isResize = true
            }
        }
    }

    private fun collapseWindow() {
        isCollapsed = true

        val performCollapse = {
            animateResize(binding.cvBackground, binding.cvBackground.width, 0, binding.cvBackground.height, 0, context) {
                binding.cvappIcon.visibility = View.VISIBLE
                binding.background.visibility = View.GONE
                animateResize(binding.appIcon, 0, 40.dpToPx().toInt(), 0, 40.dpToPx().toInt(), context)
                isResize = true
            }
        }
        if (config.animationSpeed <= 0f) {
            performCollapse()
        } else {
            CoroutineScope(Dispatchers.Main).launch {
                delay(200)
                performCollapse()
            }
        }
    }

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

    private fun rightResize(ibResize: ImageButton) {
        ibResize.setOnTouchListener(object : View.OnTouchListener {
            var beginX = 0F
            var beginY = 0F
            var beginWidth = 0
            var beginHeight = 0
            var offsetX = 0F
            var offsetY = 0F

            override fun onTouch(v: View, event: MotionEvent): Boolean {
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        beginX = event.rawX
                        beginY = event.rawY
                        binding.vSizePreviewer.layoutParams.let {
                            beginWidth = it.width
                            beginHeight = it.height
                        }
                        binding.vSizePreviewer.visibility = View.VISIBLE
                        binding.cvParent.strokeWidth = 0
                    }
                    MotionEvent.ACTION_MOVE -> {
                        offsetX = event.rawX - beginX
                        offsetY = event.rawY - beginY
                        binding.vSizePreviewer.updateLayoutParams {
                            val targetWidth = beginWidth + offsetX.toInt()
                            if (targetWidth > 0) width = targetWidth
                            val targetHeight = beginHeight + offsetY.toInt()
                            if (targetHeight > 0) height = targetHeight
                        }
                    }
                    MotionEvent.ACTION_UP -> {
                        binding.vSizePreviewer.post {
                            surfaceView.updateLayoutParams {
                                width = binding.vSizePreviewer.width
                                height = binding.vSizePreviewer.height
                            }
                            val targetWidth = binding.vSizePreviewer.width
                            val targetHeight = binding.vSizePreviewer.height
                            val targetDpi = calculateDpi(targetWidth, targetHeight, calculateScreenInches(targetWidth, targetHeight)) - config.reduceDPI
                            YAMFManagerProxy.resizeVirtualDisplay(displayId, targetWidth, targetHeight, targetDpi)
                        }

                        binding.vSizePreviewer.visibility = View.GONE
                        moveToTopIfNeed(event)
                        binding.cvParent.strokeWidth = 2.dpToPx().toInt()
                    }
                }
                return true
            }
        })
    }

    fun forwardMotionEvent(event: MotionEvent) {
        if (!isSuperShown) {
            // Copy the event before handing off to the background channel — the original
            // MotionEvent is recycled by the framework once onTouch() returns.
            val eventCopy = MotionEvent.obtain(event)
            if (!injectionChannel.trySend(eventCopy).isSuccess) {
                // Channel full — drop oldest would be better but trySend failing is very rare;
                // just recycle to avoid leak.
                eventCopy.recycle()
            }
        }
    }

    inner class SurfaceOnTouchListener : View.OnTouchListener {
        override fun onTouch(v: View, event: MotionEvent): Boolean {
            if (!isMini && !isCollapsed && bindingLeftBackGesture.root.visibility != View.VISIBLE) {
                bindingLeftBackGesture.root.visibility = View.VISIBLE
                bindingRightBackGesture.root.visibility = View.VISIBLE
            }
            forwardMotionEvent(event)
            moveToTopIfNeed(event)
            return true
        }
    }

    inner class SurfaceOnGenericMotionListener : View.OnGenericMotionListener {
        override fun onGenericMotion(v: View, event: MotionEvent): Boolean {
            bindingLeftBackGesture.root.visibility = View.VISIBLE
            bindingRightBackGesture.root.visibility = View.VISIBLE
            forwardMotionEvent(event)
            return true
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        YAMFManagerProxy.setWindowSurface(displayId, holder.surface)
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        newDpi = calculateDpi(width, height, calculateScreenInches(width, height)) - config.reduceDPI
        YAMFManagerProxy.resizeVirtualDisplay(displayId, width, height, newDpi)
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        YAMFManagerProxy.setWindowSurface(displayId, null)
    }

    private val moveGestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        var startX = 0
        var startY = 0
        var xAnimation: FlingAnimation? = null
        var yAnimation: FlingAnimation? = null
        var lastX = 0F
        var lastY = 0F
        var last2X = 0F
        var last2Y = 0F

        override fun onDown(e: MotionEvent): Boolean {
            xAnimation?.cancel()
            yAnimation?.cancel()
            val params = binding.root.layoutParams as WindowManager.LayoutParams
            startX = params.x
            startY = params.y
            return true
        }

        override fun onScroll(
            e1: MotionEvent?,
            e2: MotionEvent,
            distanceX: Float,
            distanceY: Float
        ): Boolean {
            e1 ?: return false
            val params = binding.root.layoutParams as WindowManager.LayoutParams
            params.x = (startX + (e2.rawX - e1.rawX)).toInt()
            params.y = (startY + (e2.rawY - e1.rawY)).toInt()
            windowManager.updateViewLayout(binding.root, params)
            last2X = lastX
            last2Y = lastY
            lastX = e2.rawX
            lastY = e2.rawY
            return true
        }

        override fun onFling(
            e1: MotionEvent?,
            e2: MotionEvent,
            velocityX: Float,
            velocityY: Float
        ): Boolean {
            e1 ?: return false
            if (e1.source == InputDevice.SOURCE_MOUSE) return false
            val params = binding.root.layoutParams as WindowManager.LayoutParams

            runCatching {
                if (sign(velocityX) != sign(e2.rawX - last2X)) return@runCatching
                val displayWidth = context.resources.displayMetrics.widthPixels.toFloat()
                xAnimation = flingAnimationOf({
                    params.x = it.toInt()
                    windowManager.updateViewLayout(binding.root, params)
                }, {
                    params.x.toFloat()
                })
                    .setStartVelocity(velocityX)
                    .setMinValue(0F)
                    .setMaxValue(displayWidth - binding.root.width)
                xAnimation?.start()
            }
            runCatching {
                if (sign(velocityY) != sign(e2.rawY - last2Y)) return@runCatching
                val displayHeight = context.resources.displayMetrics.heightPixels.toFloat()
                yAnimation = flingAnimationOf({
                    params.y = it.toInt()
                    windowManager.updateViewLayout(binding.root, params)
                }, {
                    params.y.toFloat()
                })
                    .setStartVelocity(velocityY)
                    .setMinValue(0F)
                    .setMaxValue(displayHeight - binding.root.height)
                yAnimation?.start()
            }
            return true
        }

        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            if (isMini && !isCollapsed) changeMini()
            else if (!isMini && isCollapsed) changeCollapsed()
            return true
        }
    })
}
