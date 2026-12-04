package com.mja.reyamf.manager.ui.window

import android.graphics.Bitmap
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.mja.reyamf.R

/** Tint drawn over the blurred content behind the window menu. */
private const val MENU_SCRIM_ALPHA = 0.45f

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun AppWindowScreen(
    surfaceView: View,
    isCollapsed: Boolean,
    isMini: Boolean,
    isSuperShown: Boolean,
    isClosing: Boolean,
    blurBitmap: Bitmap?,
    gpuBlur: Boolean = false,
    taskIcon: Bitmap?,
    windowWidthDp: Dp,
    windowHeightDp: Dp,
    cornerRadiusDp: Dp,
    orientation: Int, // 0 = Portrait, 1 = Landscape
    onExpand: () -> Unit,
    onMiniRestore: () -> Unit,
    onCloseSuper: () -> Unit,
    onMinimize: () -> Unit,
    onFullscreen: () -> Unit,
    onCollapse: () -> Unit,
    onClose: () -> Unit,
    onResizeStart: () -> Unit = {},
    onResizeDelta: (Float, Float) -> Unit,
    onResizeEnd: () -> Unit,
    onSuperTouch: (MotionEvent, Boolean) -> Boolean
) {
    var isOpening by remember { mutableStateOf(true) }
    var isResizing by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        isOpening = false
    }

    val windowScale by animateFloatAsState(
        targetValue = when {
            isClosing -> 0.7f
            isOpening -> 0.8f
            else -> 1f
        },
        animationSpec = tween(200, easing = FastOutSlowInEasing),
        label = "windowScale"
    )
    val windowAlpha by animateFloatAsState(
        targetValue = when {
            isClosing -> 0f
            isOpening -> 0f
            else -> 1f
        },
        animationSpec = tween(200, easing = FastOutSlowInEasing),
        label = "windowAlpha"
    )

    val currentWidth by animateDpAsState(
        targetValue = if (isMini) windowWidthDp / 2 else windowWidthDp,
        animationSpec = if (isResizing) snap() else tween(220, easing = FastOutSlowInEasing),
        label = "windowWidth"
    )
    val currentHeight by animateDpAsState(
        targetValue = if (isMini) windowHeightDp / 2 else windowHeightDp,
        animationSpec = if (isResizing) snap() else tween(220, easing = FastOutSlowInEasing),
        label = "windowHeight"
    )
    val density = LocalDensity.current
    // Matches the icon's touch target: centered 48dp along the bar, not the whole strip.
    val menuHitRadiusPx = with(density) { 24.dp.toPx() }
    fun MotionEvent.hitsMenuButton(portrait: Boolean): Boolean {
        return if (portrait) {
            val center = with(density) { currentWidth.toPx() } / 2f
            x in (center - menuHitRadiusPx)..(center + menuHitRadiusPx)
        } else {
            val center = with(density) { currentHeight.toPx() } / 2f
            y in (center - menuHitRadiusPx)..(center + menuHitRadiusPx)
        }
    }

    Box(
        modifier = Modifier
            .wrapContentSize()
            .graphicsLayer {
                scaleX = windowScale
                scaleY = windowScale
                alpha = windowAlpha
            }
    ) {
        Crossfade(
            targetState = isCollapsed,
            animationSpec = tween(200, easing = FastOutSlowInEasing),
            label = "collapsedCrossfade"
        ) { collapsed ->
            if (collapsed) {
                // Collapsed state: floating app icon that can be dragged or tapped
                Box(
                    modifier = Modifier
                        .border(
                            width = 2.dp,
                            color = colorResource(R.color.transparentOutline),
                            shape = RoundedCornerShape(cornerRadiusDp + 2.dp)
                        )
                        .padding(2.dp)
                        .size(54.dp)
                        .clip(RoundedCornerShape(cornerRadiusDp))
                        .background(MaterialTheme.colorScheme.surface)
                        .pointerInteropFilter { event -> onSuperTouch(event, false) }
                        .padding(3.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (taskIcon != null) {
                        Image(
                            bitmap = remember(taskIcon) { taskIcon.asImageBitmap() },
                            contentDescription = stringResource(R.string.collapsed_app_icon),
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(CircleShape)
                        )
                    } else {
                        Icon(
                            painter = painterResource(R.drawable.work_icon),
                            contentDescription = null,
                            modifier = Modifier.size(32.dp),
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            } else {
                // Normal or Mini state: Window Card container
                Box(contentAlignment = Alignment.BottomEnd) {
                    Box(
                        modifier = Modifier
                            .border(
                                width = 2.dp,
                                color = colorResource(R.color.transparentOutline),
                                shape = RoundedCornerShape(cornerRadiusDp + 2.dp)
                            )
                            .padding(2.dp)
                            // Mini window: entire surface is a drag/tap handle
                            .then(
                                if (isMini) Modifier.pointerInteropFilter { event -> onSuperTouch(event, false) }
                                else Modifier
                            )
                    ) {
                        Card(
                            shape = RoundedCornerShape(cornerRadiusDp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
                        ) {
                            if (orientation == 0) {
                                // Portrait: Display on top, bottom bar below
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    DisplayContainer(
                                        surfaceView = surfaceView,
                                        widthDp = currentWidth,
                                        heightDp = currentHeight,
                                        isMini = isMini,
                                        isSuperShown = isSuperShown,
                                        blurBitmap = blurBitmap,
                                        gpuBlur = gpuBlur,
                                        cornerRadiusDp = cornerRadiusDp,
                                        onCloseSuper = onCloseSuper,
                                        onMinimize = onMinimize,
                                        onFullscreen = onFullscreen,
                                        onCollapse = onCollapse,
                                        onClose = onClose
                                    )

                                    if (!isMini) {
                                        Box(
                                            modifier = Modifier
                                                .width(currentWidth)
                                                .height(25.dp)
                                                .background(MaterialTheme.colorScheme.surface)
                                                .pointerInteropFilter { event ->
                                                    onSuperTouch(event, event.hitsMenuButton(portrait = true))
                                                },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                painter = painterResource(R.drawable.three_dot_horiz),
                                                contentDescription = "Window controls",
                                                modifier = Modifier.size(28.dp),
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            } else {
                                // Landscape: Display on left, side bar on right
                                Row(
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    DisplayContainer(
                                        surfaceView = surfaceView,
                                        widthDp = currentWidth,
                                        heightDp = currentHeight,
                                        isMini = isMini,
                                        isSuperShown = isSuperShown,
                                        blurBitmap = blurBitmap,
                                        gpuBlur = gpuBlur,
                                        cornerRadiusDp = cornerRadiusDp,
                                        onCloseSuper = onCloseSuper,
                                        onMinimize = onMinimize,
                                        onFullscreen = onFullscreen,
                                        onCollapse = onCollapse,
                                        onClose = onClose
                                    )

                                    if (!isMini) {
                                        Box(
                                            modifier = Modifier
                                                .width(25.dp)
                                                .height(currentHeight)
                                                .background(MaterialTheme.colorScheme.surface)
                                                .pointerInteropFilter { event ->
                                                    onSuperTouch(event, event.hitsMenuButton(portrait = false))
                                                },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                painter = painterResource(R.drawable.three_dot_horiz),
                                                contentDescription = "Window controls",
                                                modifier = Modifier.size(28.dp),
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Resize handle at bottom-right corner
                    if (!isMini && !isSuperShown) {
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .pointerInput(Unit) {
                                    awaitEachGesture {
                                        // Claim the down immediately so Card/AndroidView can't steal it
                                        val down = awaitFirstDown(requireUnconsumed = false)
                                        down.consume()
                                        isResizing = true
                                        onResizeStart()
                                        try {
                                            while (true) {
                                                val event = awaitPointerEvent()
                                                val drag = event.changes.firstOrNull() ?: break
                                                if (drag.pressed) {
                                                    val delta = drag.position - drag.previousPosition
                                                    drag.consume()
                                                    onResizeDelta(delta.x, delta.y)
                                                } else {
                                                    // Finger lifted
                                                    drag.consume()
                                                    break
                                                }
                                            }
                                        } finally {
                                            isResizing = false
                                            onResizeEnd()
                                        }
                                    }
                                }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DisplayContainer(
    surfaceView: View,
    widthDp: Dp,
    heightDp: Dp,
    isMini: Boolean,
    isSuperShown: Boolean,
    blurBitmap: Bitmap?,
    gpuBlur: Boolean,
    cornerRadiusDp: Dp,
    onCloseSuper: () -> Unit,
    onMinimize: () -> Unit,
    onFullscreen: () -> Unit,
    onCollapse: () -> Unit,
    onClose: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(widthDp, heightDp)
            .clip(RoundedCornerShape(topStart = cornerRadiusDp, topEnd = cornerRadiusDp))
    ) {
        AndroidView(
            factory = {
                (surfaceView.parent as? ViewGroup)?.removeView(surfaceView)
                surfaceView
            },
            modifier = Modifier.fillMaxSize()
        )

        // Super Menu Overlay
        AnimatedVisibility(
            visible = isSuperShown,
            enter = fadeIn(tween(200)),
            exit = fadeOut(tween(150))
        ) {
            SuperMenuOverlay(
                blurBitmap = blurBitmap,
                gpuBlur = gpuBlur,
                onCloseSuper = onCloseSuper,
                onMinimize = onMinimize,
                onFullscreen = onFullscreen,
                onCollapse = onCollapse,
                onClose = onClose
            )
        }
    }
}

@Composable
private fun SuperMenuOverlay(
    blurBitmap: Bitmap?,
    gpuBlur: Boolean,
    onCloseSuper: () -> Unit,
    onMinimize: () -> Unit,
    onFullscreen: () -> Unit,
    onCollapse: () -> Unit,
    onClose: () -> Unit
) {
    Box(modifier = Modifier.fillMaxSize()) {
        when {
            // CPU fallback: Compose draws the softened snapshot, then tints it.
            blurBitmap != null -> {
                Image(
                    bitmap = remember(blurBitmap) { blurBitmap.asImageBitmap() },
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = MENU_SCRIM_ALPHA))
                )
            }
            // GPU path: the live surface underneath is already blurred by RenderEffect,
            // so only tint it. An opaque box here would hide the blur entirely.
            gpuBlur -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = MENU_SCRIM_ALPHA))
                )
            }
            // No blur available (e.g. SurfaceView): solid backdrop for legibility.
            else -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.surface)
                )
            }
        }

        // Top-right close button
        IconButton(
            onClick = onCloseSuper,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(16.dp)
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_close_24),
                contentDescription = stringResource(R.string.close_desc),
                tint = MaterialTheme.colorScheme.onSurface
            )
        }

        // 2x2 grid of actions
        Column(
            modifier = Modifier.align(Alignment.Center),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(24.dp)
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(36.dp)) {
                SuperMenuActionButton(
                    iconRes = R.drawable.ic_minimize,
                    label = stringResource(R.string.minimize),
                    onClick = onMinimize
                )
                SuperMenuActionButton(
                    iconRes = R.drawable.ic_maximize,
                    label = stringResource(R.string.fullscreen),
                    onClick = onFullscreen
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(36.dp)) {
                SuperMenuActionButton(
                    iconRes = R.drawable.ic_collapse,
                    label = stringResource(R.string.collapse),
                    onClick = onCollapse
                )
                SuperMenuActionButton(
                    iconRes = R.drawable.ic_close,
                    label = stringResource(R.string.close),
                    onClick = onClose
                )
            }
        }
    }
}

@Composable
private fun SuperMenuActionButton(
    iconRes: Int,
    label: String,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(8.dp)
    ) {
        Icon(
            painter = painterResource(id = iconRes),
            contentDescription = label,
            modifier = Modifier.size(36.dp),
            tint = MaterialTheme.colorScheme.onSurface
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}