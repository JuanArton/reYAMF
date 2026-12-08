package com.mja.reyamf.manager.sidebar

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.IBinder
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.view.WindowManager
import androidx.appcompat.view.ContextThemeWrapper
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationCompat
import androidx.preference.PreferenceManager
import com.mja.reyamf.xposed.utils.dpToPx
import kotlin.math.abs
import com.juanarton.batterysense.batterymonitorservice.ServiceState
import com.juanarton.batterysense.batterymonitorservice.setServiceState
import com.mja.reyamf.R
import com.mja.reyamf.common.gson
import com.mja.reyamf.common.runMain
import com.mja.reyamf.manager.core.data.source.local.ConfigDataSource
import com.mja.reyamf.manager.core.domain.repository.IReyamfRepository
import com.mja.reyamf.manager.services.YAMFManagerProxy
import com.mja.reyamf.manager.sidebar.SidebarMenuService.Companion.SERVICE_NOTIFICATION_ID
import com.mja.reyamf.manager.sidebar.SidebarMenuService.Companion.SERVICE_NOTIF_CHANNEL_ID
import com.mja.reyamf.manager.utils.OverlayLifecycleOwner
import com.mja.reyamf.manager.window.WindowService
import com.mja.reyamf.xposed.IAppLaunchListener
import com.mja.reyamf.xposed.utils.vibratePhone
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import javax.inject.Inject
import com.mja.reyamf.common.model.Config as YAMFConfig

@AndroidEntryPoint
class SidebarService : Service() {

    data class SidebarPillBounds(val onRight: Boolean, val topY: Int, val bottomY: Int)

    companion object {
        private const val TAG = "reYAMF_SideBar"
        private const val EXPAND_DISTANCE_DP = 140f
        private const val FAST_FLING_VELOCITY_DP = 400f
        private const val CANCEL_FLING_VELOCITY_DP = -250f
        private const val COMMIT_PROGRESS_THRESHOLD = 0.35f
        private const val TOSS_VELOCITY_DP = 350f
        private const val SIDE_ANIMATION_MS = 160L
        private const val TOUCH_AREA_WIDTH_DP = 25f
        private const val DRAG_PILL_WIDTH_DP = 20f
        private const val DRAG_PILL_ANIM_MS = 120

        @Volatile
        private var instance: SidebarService? = null
        @Volatile
        private var lastPillBounds: SidebarPillBounds? = null

        /** Keeps the sidebar pill above AppWindow's edge back-gesture overlays. */
        fun bringToFront() {
            val service = instance ?: return
            runMain {
                service.bringOverlayToFront()
            }
        }

        /** Switches between swipe and tap expand mode without restarting the service. */
        fun setSwipeToExpand(enabled: Boolean) {
            val service = instance ?: return
            runMain {
                service.applySwipeToExpand(enabled)
            }
        }

        /** Rebuilds the pill overlay so size changes apply immediately. */
        fun reloadOverlay() {
            val service = instance ?: return
            runMain {
                service.recreateOverlay()
            }
        }

        /** Returns the current or last known screen bounds of the sidebar pill, if active. */
        fun getPillBounds(): SidebarPillBounds? {
            val service = instance
            if (service != null && service.isServiceRunning && !service.isServiceDestroyed &&
                service::composeView.isInitialized && service.composeView.isAttachedToWindow &&
                service.composeView.height > 0
            ) {
                val loc = IntArray(2)
                service.composeView.getLocationOnScreen(loc)
                val bounds = SidebarPillBounds(
                    onRight = service.config.sidebarPosition,
                    topY = loc[1],
                    bottomY = loc[1] + service.composeView.height
                )
                lastPillBounds = bounds
                return bounds
            }
            return lastPillBounds
        }

        fun clearPillBounds() {
            lastPillBounds = null
        }
    }

    @Inject
    lateinit var iReyamfRepository: IReyamfRepository

    lateinit var config: YAMFConfig
    private lateinit var composeView: ComposeView
    private var lifecycleOwner: OverlayLifecycleOwner? = null
    private lateinit var params: WindowManager.LayoutParams
    private lateinit var windowManager: WindowManager
    private var isServiceRunning = false

    private var initialX: Int = 0
    private var initialY: Int = 0
    private var initialTouchX: Float = 0f
    private var initialTouchY: Float = 0f
    private var job: Job? = null
    private var movable = false
    private var swipeX = 0

    private var orientation = 0
    private var isAppLaunchListenerRegistered = false
    @Volatile
    private var isServiceDestroyed = false
    private var isSwipeToExpandEnabled = true
    private var isInteractiveDragging = false
    private var movedBeyondTapSlop = false
    private var velocityTracker: VelocityTracker? = null
    private var sideAnimator: ValueAnimator? = null
    private var isDragActive = false
    private val pillOnRight = mutableStateOf(false)
    private val isDragMode = mutableStateOf(false)
    private val touchSlop by lazy { ViewConfiguration.get(this).scaledTouchSlop.toFloat() }

    private val appLaunchListener = object : IAppLaunchListener.Stub() {
        override fun onAppLaunched(packageName: String?, userId: Int) {
            if (packageName.isNullOrBlank()) return
            iReyamfRepository.recordAppLaunch(packageName, userId)
        }
    }

    private val serviceConnectedListener: () -> Unit = {
        if (!isAppLaunchListenerRegistered && !isServiceDestroyed && YAMFManagerProxy.asBinder() != null) {
            runCatching {
                YAMFManagerProxy.registerAppLaunchListener(appLaunchListener)
                isAppLaunchListenerRegistered = true
            }.onFailure { e ->
                Log.e(TAG, "Failed to register AppLaunchListener", e)
            }
        }
    }

    override fun onBind(intent: Intent): IBinder? {
        return null
    }

    override fun onCreate() {
        super.onCreate()
        isServiceDestroyed = false
        YAMFManagerProxy.addServiceConnectedListener(serviceConnectedListener)

        if (!isServiceRunning) {
            isServiceRunning = true
            initSidebar()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!isServiceRunning) {
            isServiceRunning = true
            initSidebar()
        } else {
            reloadConfig()
            recreateOverlay()
        }
        return START_STICKY
    }

    private fun recreateOverlay() {
        if (!::composeView.isInitialized) {
            initSidebar()
            return
        }
        runCatching { windowManager.removeViewImmediate(composeView) }
        lifecycleOwner?.destroy()
        lifecycleOwner = null
        initSidebar()
    }

    private fun reloadConfig() {
        config = gson.fromJson(YAMFManagerProxy.configJson, YAMFConfig::class.java)
        applySwipeToExpand(readSwipeToExpandPref())
    }

    private fun readSwipeToExpandPref(): Boolean =
        PreferenceManager.getDefaultSharedPreferences(this)
            .getBoolean(ConfigDataSource.KEY_SIDEBAR_SWIPE_TO_EXPAND, true)

    private fun applySwipeToExpand(enabled: Boolean) {
        isSwipeToExpandEnabled = enabled
        updateSystemGestureExclusion()
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun initSidebar() {
        val themedContext = ContextThemeWrapper(this, R.style.Theme_Reyamf)
        config = gson.fromJson(YAMFManagerProxy.configJson, YAMFConfig::class.java)
        isSwipeToExpandEnabled = readSwipeToExpandPref()

        params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            gravity = Gravity.NO_GRAVITY
            x = edgeX(config.sidebarPosition)
        }

        val displayManager = getSystemService(DISPLAY_SERVICE) as DisplayManager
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

        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        val pillAlpha = if (config.sidebarTransparency == 100) 0xFF else
            (config.sidebarTransparency * 255 / 100)
        val pillColor = android.graphics.Color.argb(pillAlpha, 0xAA, 0xAA, 0xAA)

        pillOnRight.value = config.sidebarPosition
        isDragMode.value = false
        val pillWidthDp = ConfigDataSource.readPillWidth(this).coerceIn(1f, 18f).dp
        val pillHeightDp = ConfigDataSource.readPillHeight(this).coerceIn(30, 300).dp
        val pillCornerDp = (ConfigDataSource.readPillHeight(this) / 2).coerceAtMost(20).dp
        val owner = OverlayLifecycleOwner()
        lifecycleOwner = owner
        composeView = ComposeView(themedContext).apply {
            owner.attachTo(this)
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnLifecycleDestroyed(owner))
            setOnTouchListener { _, event ->
                handleTouchEvent(event)
            }
            setContent {
                val isRight = pillOnRight.value
                val pillWidth by animateDpAsState(
                    targetValue = if (isDragMode.value) DRAG_PILL_WIDTH_DP.dp else pillWidthDp,
                    animationSpec = tween(DRAG_PILL_ANIM_MS),
                    label = "pillWidth"
                )
                Box(
                    modifier = Modifier.size(width = TOUCH_AREA_WIDTH_DP.dp, height = pillHeightDp),
                    contentAlignment = if (isRight) Alignment.CenterEnd else Alignment.CenterStart
                ) {
                    Box(
                        modifier = Modifier
                            .padding(
                                start = if (!isRight) 5.dp else 0.dp,
                                end = if (isRight) 5.dp else 0.dp
                            )
                            .size(width = pillWidth, height = pillHeightDp)
                            .clip(RoundedCornerShape(pillCornerDp))
                            .background(Color(pillColor))
                    )
                }
            }
        }

        windowManager.addView(composeView, params)
        instance = this

        composeView.post {
            if (!movable && !isInteractiveDragging && sideAnimator == null) {
                params.x = edgeX(config.sidebarPosition)
            }
            runCatching { windowManager.updateViewLayout(composeView, params) }
            updateSystemGestureExclusion()
        }

        composeView.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val currentDisplay = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
            val currentRotation = currentDisplay?.rotation ?: Surface.ROTATION_0
            val newOrientation = when (currentRotation) {
                Surface.ROTATION_90, Surface.ROTATION_270 -> 1
                else -> 0
            }
            val targetY = if (newOrientation == 0) config.portraitY else config.landscapeY
            val rotationChanged = orientation != newOrientation
            if (rotationChanged || params.y != targetY) {
                orientation = newOrientation
                params.y = targetY
                if (rotationChanged || (!movable && !isInteractiveDragging && sideAnimator == null)) {
                    params.x = edgeX(config.sidebarPosition)
                }
                runCatching { windowManager.updateViewLayout(composeView, params) }
            }
            updateSystemGestureExclusion()
            getPillBounds()
        }
    }

    private fun updateSystemGestureExclusion() {
        if (!::composeView.isInitialized || composeView.width <= 0 || composeView.height <= 0) return
        runCatching {
            composeView.systemGestureExclusionRects = if (isSwipeToExpandEnabled) {
                listOf(Rect(0, 0, composeView.width, composeView.height))
            } else {
                emptyList()
            }
        }
    }

    private fun handleTouchEvent(event: MotionEvent): Boolean {
        return when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                storeTouchs(event)
                true
            }
            MotionEvent.ACTION_MOVE -> {
                moveSidebar(event)
                true
            }
            MotionEvent.ACTION_UP -> {
                openApp(event)
                true
            }
            MotionEvent.ACTION_CANCEL -> {
                handleTouchCancel()
                true
            }
            else -> false
        }
    }

    private fun handleTouchCancel() {
        job?.cancel()
        val wasMovable = movable
        movable = false
        if (wasMovable) {
            persistConfig()
            animatePillToEdge(config.sidebarPosition) { isDragMode.value = false }
            updateSystemGestureExclusion()
        } else {
            isDragMode.value = false
        }
        if (isInteractiveDragging) {
            SidebarGestureBridge.finishDrag(commit = false)
            if (::composeView.isInitialized) composeView.alpha = 1f
        }
        recycleVelocityTracker()
        isInteractiveDragging = false
        movedBeyondTapSlop = false
        isDragActive = false
    }

    private fun openApp(event: MotionEvent): Boolean {
        job?.cancel()
        val wasMovable = movable
        movable = false
        val tracker = velocityTracker
        velocityTracker = null

        if (wasMovable) {
            finishToss(event, tracker)
            persistConfig()
            animatePillToEdge(config.sidebarPosition) { isDragMode.value = false }
            updateSystemGestureExclusion()
        } else if (isInteractiveDragging) {
            isDragMode.value = false
            var inwardVelocity = 0f
            if (tracker != null) {
                addScreenVelocityEvent(tracker, event)
                tracker.computeCurrentVelocity(1000)
                inwardVelocity = if (config.sidebarPosition) -tracker.xVelocity else tracker.xVelocity
            }
            val progress = SidebarGestureBridge.dragProgress
            val isFastInwardSwipe = inwardVelocity >= FAST_FLING_VELOCITY_DP.dpToPx()
            val isFastOutwardSwipe = inwardVelocity <= CANCEL_FLING_VELOCITY_DP.dpToPx()
            val shouldCommit = !isFastOutwardSwipe &&
                (isFastInwardSwipe || progress >= COMMIT_PROGRESS_THRESHOLD)

            SidebarGestureBridge.finishDrag(commit = shouldCommit)
            if (shouldCommit) {
                vibratePhone(this)
                stopService()
                swipeX = 0
            } else {
                if (::composeView.isInitialized) composeView.alpha = 1f
            }
        } else if (!isSwipeToExpandEnabled) {
            isDragMode.value = false
            val absDx = abs(event.rawX - initialTouchX)
            val absDy = abs(event.rawY - initialTouchY)
            val isTap = !movedBeyondTapSlop && absDx <= touchSlop && absDy <= touchSlop
            if (isTap) {
                SidebarGestureBridge.beginTapOpen()
                expandSidebar()
            }
        }

        tracker?.recycle()
        isInteractiveDragging = false
        movedBeyondTapSlop = false
        isDragActive = false
        return true
    }

    private fun finishToss(event: MotionEvent, tracker: VelocityTracker?) {
        var vx = 0f
        if (tracker != null) {
            addScreenVelocityEvent(tracker, event)
            tracker.computeCurrentVelocity(1000)
            vx = tracker.xVelocity
        }
        val tossVelocityPx = TOSS_VELOCITY_DP.dpToPx()
        val onRight = when {
            vx >= tossVelocityPx -> true
            vx <= -tossVelocityPx -> false
            else -> params.x >= 0
        }
        if (onRight == config.sidebarPosition) return
        config.sidebarPosition = onRight
        pillOnRight.value = onRight
        vibratePhone(this)
    }

    private fun edgeX(onRight: Boolean): Int {
        val screenWidth = resources.displayMetrics.widthPixels
        val viewWidth = if (::composeView.isInitialized && composeView.width > 0) {
            composeView.width
        } else {
            TOUCH_AREA_WIDTH_DP.dpToPx().toInt()
        }
        val halfSpan = ((screenWidth - viewWidth) / 2).coerceAtLeast(0)
        return if (onRight) halfSpan else -halfSpan
    }

    private fun animatePillToEdge(onRight: Boolean, onFinished: () -> Unit = {}) {
        if (!::composeView.isInitialized || composeView.width <= 0) {
            onFinished()
            return
        }
        val targetX = edgeX(onRight)
        if (params.x == targetX) {
            onFinished()
            return
        }
        val previous = sideAnimator
        sideAnimator = null
        previous?.cancel()
        val animator = ValueAnimator.ofInt(params.x, targetX).apply {
            duration = SIDE_ANIMATION_MS
            addUpdateListener {
                params.x = it.animatedValue as Int
                runCatching { windowManager.updateViewLayout(composeView, params) }
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (sideAnimator !== animation) return
                    sideAnimator = null
                    onFinished()
                }
            })
        }
        sideAnimator = animator
        animator.start()
    }

    private fun moveSidebar(event: MotionEvent): Boolean {
        swipeX = event.rawX.toInt()

        if (movable) {
            velocityTracker?.let { addScreenVelocityEvent(it, event) }
            if (!isDragActive) {
                isDragActive = true
                if (isInteractiveDragging) {
                    isInteractiveDragging = false
                    SidebarGestureBridge.finishDrag(commit = false)
                    if (::composeView.isInitialized) composeView.alpha = 1f
                }
                initialX = params.x
                initialY = params.y
                initialTouchX = event.rawX
                initialTouchY = event.rawY
                return true
            }
            val dragDx = event.rawX - initialTouchX
            val dragDy = event.rawY - initialTouchY
            val halfSpan = edgeX(true)
            params.x = (initialX + dragDx).toInt().coerceIn(-halfSpan, halfSpan)
            params.y = initialY + dragDy.toInt()
            runCatching { windowManager.updateViewLayout(composeView, params) }
            updateConfigY(params.y)
            getPillBounds()
            WindowService.repositionCollapsedWindows()
            return true
        }

        val dx = event.rawX - initialTouchX
        val dy = event.rawY - initialTouchY
        val absDx = abs(dx)
        val absDy = abs(dy)
        if (absDx > touchSlop || absDy > touchSlop) {
            movedBeyondTapSlop = true
        }

        if (isSwipeToExpandEnabled) {
            velocityTracker?.let { addScreenVelocityEvent(it, event) }
            val inwardDx = if (config.sidebarPosition) -dx else dx
            if (!isInteractiveDragging && inwardDx > touchSlop && inwardDx > absDy) {
                job?.cancel()
                isInteractiveDragging = true
                val initialProgress = ((inwardDx - touchSlop) / EXPAND_DISTANCE_DP.dpToPx())
                    .coerceIn(0f, 1.06f)
                SidebarGestureBridge.beginDrag(initialProgress)
                if (::composeView.isInitialized) composeView.alpha = 0f
                startService(Intent(this, SidebarMenuService::class.java))
            } else if (isInteractiveDragging) {
                val progress = ((inwardDx - touchSlop) / EXPAND_DISTANCE_DP.dpToPx())
                    .coerceIn(0f, 1.06f)
                SidebarGestureBridge.updateDrag(progress)
            }
        }
        return true
    }

    private fun expandSidebar() {
        vibratePhone(this)
        startService(Intent(this, SidebarMenuService::class.java))
        stopService()
        swipeX = 0
    }

    private fun addScreenVelocityEvent(tracker: VelocityTracker, event: MotionEvent) {
        val copy = MotionEvent.obtain(event)
        copy.setLocation(event.rawX, event.rawY)
        tracker.addMovement(copy)
        copy.recycle()
    }

    private fun recycleVelocityTracker() {
        velocityTracker?.recycle()
        velocityTracker = null
    }

    private fun updateConfigY(y: Int) {
        val displayManager = getSystemService(DISPLAY_SERVICE) as DisplayManager
        val display = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
        display?.let {
            when (it.rotation) {
                Surface.ROTATION_0, Surface.ROTATION_180 -> config.portraitY = y
                Surface.ROTATION_90, Surface.ROTATION_270 -> config.landscapeY = y
            }
        }
    }

    private fun persistConfig() {
        runCatching { YAMFManagerProxy.updateConfig(gson.toJson(config)) }
        getPillBounds()
        WindowService.repositionCollapsedWindows()
    }

    private fun storeTouchs(event: MotionEvent): Boolean {
        isInteractiveDragging = false
        movedBeyondTapSlop = false
        isDragActive = false
        initialX = params.x
        if (::composeView.isInitialized) {
            val loc = IntArray(2)
            composeView.getLocationOnScreen(loc)
            SidebarGestureBridge.pillTopOnScreenY = loc[1]
        }
        recycleVelocityTracker()
        velocityTracker = VelocityTracker.obtain()?.also {
            addScreenVelocityEvent(it, event)
        }
        startCounter()
        initialY = params.y
        initialTouchX = event.rawX
        initialTouchY = event.rawY
        return true
    }

    private fun startCounter() {
        job = CoroutineScope(Dispatchers.Main).launch {
            delay(200)
            movable = true
            if (isInteractiveDragging) {
                isInteractiveDragging = false
                SidebarGestureBridge.finishDrag(commit = false)
                if (::composeView.isInitialized) composeView.alpha = 1f
            }
            isDragMode.value = true
            vibratePhone(this@SidebarService)
        }
    }

    private fun createNotification(): Notification {
        val channelId = SERVICE_NOTIF_CHANNEL_ID
        val channel = NotificationChannel(
            channelId,
            "reYAMF Sidebar Service",
            NotificationManager.IMPORTANCE_LOW
        )
        val manager = getSystemService(NotificationManager::class.java)
        manager?.createNotificationChannel(channel)

        return NotificationCompat.Builder(this, channelId)
            .setContentTitle("Sidebar Service Running")
            .setContentText("reYAMF Sidebar Service")
            .build()
    }

    private fun bringOverlayToFront() {
        if (!isServiceRunning || !::composeView.isInitialized || !composeView.isAttachedToWindow) return
        runCatching {
            windowManager.removeViewImmediate(composeView)
            windowManager.addView(composeView, params)
            composeView.post { updateSystemGestureExclusion() }
        }
    }

    private fun unregisterAppLaunchListener() {
        isServiceDestroyed = true
        YAMFManagerProxy.removeServiceConnectedListener(serviceConnectedListener)
        if (isAppLaunchListenerRegistered) {
            runCatching {
                YAMFManagerProxy.unregisterAppLaunchListener(appLaunchListener)
            }
            isAppLaunchListenerRegistered = false
        }
    }

    private fun stopService() {
        if (instance === this) instance = null
        isServiceRunning = false
        sideAnimator?.cancel()
        sideAnimator = null
        unregisterAppLaunchListener()
        try {
            windowManager.removeView(composeView)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        } catch (e: Exception) {
            Log.d("reYAMF", "Sidebar killed: ${e.message}")
        }
        lifecycleOwner?.destroy()
        lifecycleOwner = null
        setServiceState(this, ServiceState.STOPPED)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        isServiceRunning = false
        sideAnimator?.cancel()
        sideAnimator = null
        recycleVelocityTracker()
        unregisterAppLaunchListener()
        try {
            windowManager.removeView(composeView)
        } catch (_: Exception) {}
        lifecycleOwner?.destroy()
        lifecycleOwner = null
        super.onDestroy()
    }
}
