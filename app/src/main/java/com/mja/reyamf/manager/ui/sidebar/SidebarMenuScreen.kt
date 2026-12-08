package com.mja.reyamf.manager.ui.sidebar

import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import com.mja.reyamf.R
import com.mja.reyamf.common.model.AppInfo
import com.mja.reyamf.manager.sidebar.SidebarGestureBridge
import com.mja.reyamf.xposed.utils.componentName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SidebarMenuScreen(
    apps: List<AppInfo>,
    frequentApps: List<AppInfo>,
    isLoading: Boolean,
    isRightSide: Boolean,
    yOffsetPx: Int,
    pillWidth: Dp,
    pillHeight: Dp,
    onAppClick: (AppInfo) -> Unit,
    onAppLongClick: (AppInfo) -> Unit,
    onOpenAppList: () -> Unit,
    onCurrentToWindow: () -> Unit,
    onKillSidebar: () -> Unit,
    onDismiss: () -> Unit,
    onCancelDrag: () -> Unit
) {
    var showExtraTools by remember { mutableStateOf(false) }
    var isClosing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val animProgress = remember {
        Animatable(
            if (SidebarGestureBridge.isDragging || SidebarGestureBridge.shouldCommit) {
                SidebarGestureBridge.dragProgress
            } else {
                0f
            }
        )
    }

    LaunchedEffect(SidebarGestureBridge.isDragging, SidebarGestureBridge.dragProgress) {
        if (SidebarGestureBridge.isDragging && !isClosing) {
            animProgress.snapTo(SidebarGestureBridge.dragProgress)
        }
    }

    LaunchedEffect(SidebarGestureBridge.commitEventId, SidebarGestureBridge.isDragging) {
        if (!SidebarGestureBridge.isDragging && !isClosing) {
            if (SidebarGestureBridge.shouldCommit) {
                animProgress.animateTo(
                    targetValue = 1f,
                    animationSpec = spring(
                        dampingRatio = 0.82f,
                        stiffness = Spring.StiffnessMediumLow
                    )
                )
            } else {
                animProgress.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(160, easing = FastOutSlowInEasing)
                )
                onCancelDrag()
            }
        }
    }

    fun animateAndRun(action: () -> Unit) {
        if (isClosing) return
        isClosing = true
        showExtraTools = false
        scope.launch {
            animProgress.animateTo(
                targetValue = 0f,
                animationSpec = tween(180, easing = FastOutSlowInEasing)
            )
            action()
        }
    }

    val rawProgress = animProgress.value.coerceAtLeast(0f)
    val clampedProgress = rawProgress.coerceIn(0f, 1f)
    val expandWidth = lerp(pillWidth, 70.dp, rawProgress.coerceAtMost(1.06f))
    val expandHeight = lerp(pillHeight, 350.dp, clampedProgress)
    val edgePadding = lerp(5.dp, 6.dp, clampedProgress)
    val isContentVisible = !SidebarGestureBridge.isDragging && !isClosing && clampedProgress >= 0.96f
    val animatedContentAlpha by animateFloatAsState(
        targetValue = if (isContentVisible) 1f else 0f,
        animationSpec = tween(durationMillis = 120),
        label = "sidebarContentAlpha"
    )
    val contentAlpha = if (isContentVisible) animatedContentAlpha else 0f
    val contentScale = 0.92f + 0.08f * contentAlpha
    val scrimAlpha = 0.3f * clampedProgress
    var menuTopOnScreenY by remember { mutableIntStateOf(0) }
    val resolvedYOffsetPx = if (SidebarGestureBridge.pillTopOnScreenY >= 0) {
        SidebarGestureBridge.pillTopOnScreenY - menuTopOnScreenY
    } else {
        yOffsetPx
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { coords ->
                menuTopOnScreenY = coords.positionOnScreen().y.toInt()
            }
            .background(Color.Black.copy(0.0f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {
                    if (!SidebarGestureBridge.isDragging) {
                        animateAndRun(onDismiss)
                    }
                }
            )
    ) {
        Row(
            modifier = Modifier
                .align(if (isRightSide) Alignment.TopEnd else Alignment.TopStart)
                .offset { IntOffset(0, resolvedYOffsetPx) }
                .padding(horizontal = edgePadding)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {},
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Top
        ) {
            if (isRightSide) {
                AnimatedVisibility(
                    visible = showExtraTools && !isClosing,
                    enter = fadeIn(tween(200)) + slideInHorizontally(tween(200)) { it },
                    exit = fadeOut(tween(160)) + slideOutHorizontally(tween(160)) { it }
                ) {
                    ExtraToolsCard(
                        onKillSidebar = { animateAndRun(onKillSidebar) },
                        onCurrentToWindow = { animateAndRun(onCurrentToWindow) },
                        onOpenAppList = { animateAndRun(onOpenAppList) }
                    )
                }

                ExpandingSidebarContainer(
                    width = expandWidth,
                    height = expandHeight,
                    isRightSide = isRightSide,
                    contentAlpha = contentAlpha,
                    contentScale = contentScale,
                    apps = apps,
                    frequentApps = frequentApps,
                    isLoading = isLoading,
                    onToggleExtraTools = { showExtraTools = !showExtraTools },
                    onAppClick = { appInfo -> animateAndRun { onAppClick(appInfo) } },
                    onAppLongClick = onAppLongClick
                )
            } else {
                ExpandingSidebarContainer(
                    width = expandWidth,
                    height = expandHeight,
                    isRightSide = isRightSide,
                    contentAlpha = contentAlpha,
                    contentScale = contentScale,
                    apps = apps,
                    frequentApps = frequentApps,
                    isLoading = isLoading,
                    onToggleExtraTools = { showExtraTools = !showExtraTools },
                    onAppClick = { appInfo -> animateAndRun { onAppClick(appInfo) } },
                    onAppLongClick = onAppLongClick
                )

                AnimatedVisibility(
                    visible = showExtraTools && !isClosing,
                    enter = fadeIn(tween(200)) + slideInHorizontally(tween(200)) { -it },
                    exit = fadeOut(tween(160)) + slideOutHorizontally(tween(160)) { -it }
                ) {
                    ExtraToolsCard(
                        onKillSidebar = { animateAndRun(onKillSidebar) },
                        onCurrentToWindow = { animateAndRun(onCurrentToWindow) },
                        onOpenAppList = { animateAndRun(onOpenAppList) }
                    )
                }
            }
        }
    }
}

@Composable
private fun ExpandingSidebarContainer(
    width: androidx.compose.ui.unit.Dp,
    height: androidx.compose.ui.unit.Dp,
    isRightSide: Boolean,
    contentAlpha: Float,
    contentScale: Float,
    apps: List<AppInfo>,
    frequentApps: List<AppInfo>,
    isLoading: Boolean,
    onToggleExtraTools: () -> Unit,
    onAppClick: (AppInfo) -> Unit,
    onAppLongClick: (AppInfo) -> Unit
) {
    Box(
        modifier = Modifier
            .border(
                width = 1.dp,
                color = colorResource(R.color.transparentOutline),
                shape = RoundedCornerShape(21.dp)
            )
            .padding(1.dp)
    ) {
        Card(
            modifier = Modifier.size(width = width, height = height),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = 8.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(20.dp)),
                contentAlignment = if (isRightSide) Alignment.TopEnd else Alignment.TopStart
            ) {
                Box(
                    modifier = Modifier
                        .requiredWidth(70.dp)
                        .requiredHeight(350.dp)
                        .graphicsLayer {
                            alpha = contentAlpha
                            scaleX = contentScale
                            scaleY = contentScale
                            transformOrigin = TransformOrigin(if (isRightSide) 1f else 0f, 0f)
                        }
                ) {
                    MainSidebarContent(
                        apps = apps,
                        frequentApps = frequentApps,
                        isLoading = isLoading,
                        onToggleExtraTools = onToggleExtraTools,
                        onAppClick = onAppClick,
                        onAppLongClick = onAppLongClick
                    )
                }
            }
        }
    }
}

@Composable
private fun MainSidebarContent(
    apps: List<AppInfo>,
    frequentApps: List<AppInfo>,
    isLoading: Boolean,
    onToggleExtraTools: () -> Unit,
    onAppClick: (AppInfo) -> Unit,
    onAppLongClick: (AppInfo) -> Unit
) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            IconButton(
                onClick = onToggleExtraTools,
                modifier = Modifier.size(38.dp)
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.three_dot_horiz),
                    contentDescription = "Extra Tools",
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }

            Spacer(modifier = Modifier.height(4.dp))

            if (isLoading) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(32.dp),
                        color = MaterialTheme.colorScheme.primary,
                        strokeWidth = 3.dp
                    )
                }
            } else if (apps.isEmpty() && frequentApps.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(id = R.string.wow_nsuch_empty),
                        style = MaterialTheme.typography.bodySmall,
                        textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentPadding = PaddingValues(vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    items(apps, key = { "pinned_${it.userId}_${it.activityInfo.componentName.flattenToString()}" }) { appInfo ->
                        SidebarAppItem(
                            appInfo = appInfo,
                            onClick = { onAppClick(appInfo) },
                            onLongClick = { onAppLongClick(appInfo) }
                        )
                    }
                    if (frequentApps.isNotEmpty()) {
                        if (apps.isNotEmpty()) {
                            item(key = "frequent_divider") {
                                HorizontalDivider(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp),
                                    color = MaterialTheme.colorScheme.outlineVariant
                                )
                            }
                        }
                        items(frequentApps, key = { "freq_${it.userId}_${it.activityInfo.componentName.flattenToString()}" }) { appInfo ->
                            SidebarAppItem(
                                appInfo = appInfo,
                                onClick = { onAppClick(appInfo) },
                                onLongClick = {}
                            )
                        }
                    }
                }
            }
        }
}

@Composable
private fun ExtraToolsCard(
    onKillSidebar: () -> Unit,
    onCurrentToWindow: () -> Unit,
    onOpenAppList: () -> Unit
) {
    Box(
        modifier = Modifier
            .border(
                width = 1.dp,
                color = colorResource(R.color.transparentOutline),
                shape = RoundedCornerShape(21.dp)
            )
            .padding(1.dp)
    ) {
        Card(
            modifier = Modifier
                .width(200.dp)
                .height(350.dp),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = 8.dp)
        ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onKillSidebar) {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_close_24),
                        contentDescription = "Close Sidebar",
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }

                IconButton(onClick = onCurrentToWindow) {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_picture_in_picture_alt_24),
                        contentDescription = "Current to Window",
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }

                IconButton(onClick = onOpenAppList) {
                    Icon(
                        painter = painterResource(id = R.drawable.baseline_apps_24),
                        contentDescription = "App List",
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SidebarAppItem(
    appInfo: AppInfo,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val context = LocalContext.current
    var iconDrawable by remember(appInfo) { mutableStateOf<Drawable?>(null) }

    LaunchedEffect(appInfo) {
        withContext(Dispatchers.IO) {
            val pm = context.packageManager
            iconDrawable = try {
                pm.getActivityIcon(appInfo.activityInfo.componentName)
            } catch (e: PackageManager.NameNotFoundException) {
                ContextCompat.getDrawable(context, R.drawable.work_icon)
            }
        }
    }

    Box(
        modifier = Modifier
            .size(46.dp)
            .clip(CircleShape)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            ),
        contentAlignment = Alignment.Center
    ) {
        val bitmap = remember(iconDrawable) {
            iconDrawable?.toBitmap(40.dpToPx(context), 40.dpToPx(context))?.asImageBitmap()
        }

        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = null,
                modifier = Modifier.size(38.dp)
            )
        } else {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .background(MaterialTheme.colorScheme.surfaceVariant, CircleShape)
            )
        }

        if (appInfo.userId != 0) {
            Box(
                modifier = Modifier
                    .size(16.dp)
                    .align(Alignment.BottomEnd)
                    .background(MaterialTheme.colorScheme.primaryContainer, CircleShape)
                    .border(1.dp, MaterialTheme.colorScheme.surface, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.work_icon),
                    contentDescription = "Work profile",
                    modifier = Modifier.size(10.dp),
                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
        }
    }
}

private fun Int.dpToPx(context: android.content.Context): Int {
    return (this * context.resources.displayMetrics.density).toInt()
}
