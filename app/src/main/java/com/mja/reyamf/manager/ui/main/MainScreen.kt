package com.mja.reyamf.manager.ui.main

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mja.reyamf.BuildConfig
import com.mja.reyamf.R
import com.mja.reyamf.common.model.Config

enum class ActivationStatus {
    NOT_ACTIVATED,
    ACTIVATED,
    NEED_REBOOT
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    viewModel: MainViewModel,
    onMenuAction: (Int) -> Unit
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val status = uiState.status
    var menuExpanded by remember { mutableStateOf(false) }
    var showRebootDialog by remember { mutableStateOf(false) }

    if (showRebootDialog) {
        AlertDialog(
            onDismissRequest = { showRebootDialog = false },
            title = { Text(stringResource(R.string.need_reboot)) },
            text = { Text(stringResource(R.string.need_reboot_message)) },
            confirmButton = {
                TextButton(onClick = { showRebootDialog = false }) {
                    Text(stringResource(R.string.reboot))
                }
            }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.app_name), fontWeight = FontWeight.Bold) },
                actions = {
                    IconButton(onClick = { menuExpanded = true }) {
                        Icon(Icons.Default.MoreVert, contentDescription = "Menu")
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.new_window)) },
                            onClick = { menuExpanded = false; onMenuAction(R.id.new_window) }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.current_to_window)) },
                            onClick = { menuExpanded = false; onMenuAction(R.id.current_to_window) }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.open_app_list)) },
                            onClick = { menuExpanded = false; onMenuAction(R.id.open_app_list) }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.settings)) },
                            onClick = { menuExpanded = false; onMenuAction(R.id.settings) }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.telegram_channel)) },
                            onClick = { menuExpanded = false; onMenuAction(R.id.channel) }
                        )
                        DropdownMenuItem(
                            text = { Text("GitHub") },
                            onClick = { menuExpanded = false; onMenuAction(R.id.github) }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.donate_juan)) },
                            onClick = { menuExpanded = false; onMenuAction(R.id.donate) }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.donate)) },
                            onClick = { menuExpanded = false; onMenuAction(R.id.donate2) }
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            StatusCard(
                status = status,
                versionText = uiState.versionText,
                onClick = {
                    if (status == ActivationStatus.NEED_REBOOT) {
                        showRebootDialog = true
                    }
                }
            )

            if (status != ActivationStatus.NOT_ACTIVATED) {
                InfoCard(openCount = uiState.openCount)

                SidebarCard(
                    config = uiState.config,
                    swipeToExpand = uiState.sidebarSwipeToExpand,
                    viewModel = viewModel
                )
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun StatusCard(
    status: ActivationStatus,
    versionText: String,
    onClick: () -> Unit
) {
    val cardColors = when (status) {
        ActivationStatus.NOT_ACTIVATED -> CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer
        )
        ActivationStatus.ACTIVATED -> CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
        )
        ActivationStatus.NEED_REBOOT -> CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
            contentColor = MaterialTheme.colorScheme.onTertiaryContainer
        )
    }

    val iconRes = when (status) {
        ActivationStatus.NOT_ACTIVATED -> R.drawable.ic_error_outline_24
        ActivationStatus.ACTIVATED -> R.drawable.ic_round_check_circle_24
        ActivationStatus.NEED_REBOOT -> R.drawable.ic_warning_amber_24
    }

    val titleRes = when (status) {
        ActivationStatus.NOT_ACTIVATED -> R.string.not_activated
        ActivationStatus.ACTIVATED -> R.string.activated
        ActivationStatus.NEED_REBOOT -> R.string.need_reboot
    }

    Card(
        onClick = onClick,
        colors = cardColors,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                painter = painterResource(id = iconRes),
                contentDescription = null,
                modifier = Modifier.size(36.dp)
            )
            Spacer(modifier = Modifier.width(16.dp))
            Column {
                Text(
                    text = stringResource(id = titleRes),
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                if (versionText.isNotEmpty() && status != ActivationStatus.NOT_ACTIVATED) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(text = versionText, fontSize = 14.sp)
                }
            }
        }
    }
}

@Composable
private fun InfoCard(openCount: Int) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = stringResource(R.string.details),
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(stringResource(R.string.open_count))
                Text(openCount.toString(), fontWeight = FontWeight.SemiBold)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(stringResource(R.string.info_system_version))
                val systemVersion = if (Build.VERSION.PREVIEW_SDK_INT != 0) {
                    "${Build.VERSION.CODENAME} Preview (API ${Build.VERSION.SDK_INT})"
                } else {
                    "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
                }
                Text(systemVersion, fontWeight = FontWeight.SemiBold)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(stringResource(R.string.build_type))
                Text(BuildConfig.BUILD_TYPE, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun SidebarCard(
    config: Config,
    swipeToExpand: Boolean,
    viewModel: MainViewModel
) {
    var transparency by remember(config.sidebarTransparency) {
        mutableFloatStateOf(config.sidebarTransparency.toFloat())
    }
    var pillWidth by remember(config.sidebarPillWidth) {
        mutableFloatStateOf(config.sidebarPillWidth)
    }
    var pillHeight by remember(config.sidebarPillHeight) {
        mutableFloatStateOf(config.sidebarPillHeight.toFloat())
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.enable_sidebar),
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp
                )
                Switch(
                    checked = config.enableSidebar,
                    onCheckedChange = viewModel::setEnableSidebar
                )
            }

            AnimatedVisibility(visible = config.enableSidebar) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(stringResource(R.string.launch_at_startup))
                        Switch(
                            checked = config.launchSideBarAtBoot,
                            onCheckedChange = viewModel::setLaunchSidebarAtBoot
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(stringResource(R.string.sidebar_position))
                        Switch(
                            checked = config.sidebarPosition,
                            onCheckedChange = viewModel::setSidebarPosition
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(stringResource(R.string.sidebar_swipe_to_expand))
                        Switch(
                            checked = swipeToExpand,
                            onCheckedChange = viewModel::setSidebarSwipeToExpand
                        )
                    }

                    Button(
                        onClick = viewModel::launchSidebar,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.launch_sidebar))
                    }

                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(stringResource(R.string.sidebar_transparency))
                            Text("${transparency.toInt()}")
                        }
                        Slider(
                            value = transparency,
                            onValueChange = { transparency = it },
                            onValueChangeFinished = {
                                viewModel.setSidebarTransparency(transparency.toInt())
                            },
                            valueRange = 0f..255f
                        )
                    }

                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(stringResource(R.string.sidebar_pill_width))
                            Text("%.1f dp".format(pillWidth))
                        }
                        Slider(
                            value = pillWidth,
                            onValueChange = { pillWidth = it },
                            onValueChangeFinished = {
                                viewModel.setSidebarPillWidth(pillWidth)
                            },
                            valueRange = 2f..10f,
                            steps = 15
                        )
                    }

                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(stringResource(R.string.sidebar_pill_height))
                            Text("${pillHeight.toInt()} dp")
                        }
                        Slider(
                            value = pillHeight,
                            onValueChange = { pillHeight = it },
                            onValueChangeFinished = {
                                viewModel.setSidebarPillHeight(pillHeight.toInt())
                            },
                            valueRange = 40f..160f,
                            steps = 23
                        )
                    }
                }
            }
        }
    }
}
