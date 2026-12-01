package com.mja.reyamf.manager.ui.setting

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mja.reyamf.R

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingScreen(
    viewModel: SettingViewModel,
    onNavigateBack: () -> Unit
) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val config = uiState.config
    var showFlagsDialog by remember { mutableStateOf(false) }

    if (showFlagsDialog) {
        FlagsDialog(
            currentFlags = config.flags,
            onDismiss = { showFlagsDialog = false },
            onConfirm = { newFlags ->
                viewModel.setFlags(newFlags)
                showFlagsDialog = false
            },
            onAbout = {
                context.startActivity(Intent(Intent.ACTION_VIEW).apply {
                    data = "https://cs.android.com/android/platform/superproject/+/master:frameworks/base/core/java/android/hardware/display/DisplayManager.java".toUri()
                })
            }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings), fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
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
            SettingsSection(title = stringResource(R.string.details)) {
                var roundedCorner by remember(config.windowRoundedCorner) { mutableIntStateOf(config.windowRoundedCorner) }
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(stringResource(R.string.window_rounded_corner))
                        Text("$roundedCorner dp")
                    }
                    Slider(
                        value = roundedCorner.toFloat(),
                        onValueChange = { roundedCorner = it.toInt() },
                        onValueChangeFinished = {
                            viewModel.setWindowRoundedCorner(roundedCorner)
                        },
                        valueRange = 0f..40f
                    )
                }

                var animSpeed by remember(config.animationSpeed) { mutableFloatStateOf(config.animationSpeed) }
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(stringResource(R.string.animation_speed))
                        Text(if (animSpeed == 0f) stringResource(R.string.disabled) else "${animSpeed.toInt()} ms")
                    }
                    Slider(
                        value = animSpeed,
                        onValueChange = { animSpeed = (it / 50f).toInt() * 50f },
                        onValueChangeFinished = {
                            viewModel.setAnimationSpeed(animSpeed)
                        },
                        valueRange = 0f..2000f,
                        steps = 39
                    )
                }

                SettingSwitchRow(
                    title = stringResource(R.string.colored_controller),
                    checked = config.coloredController,
                    onCheckedChange = viewModel::setColoredController
                )

                SettingDropdown(
                    label = stringResource(R.string.view_type),
                    options = listOf("Texture View", "Surface View"),
                    selectedIndex = config.surfaceView.coerceIn(0, 1),
                    onSelect = viewModel::setSurfaceView
                )
            }

            SettingsSection(title = stringResource(R.string.default_window_size_text)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    var widthText by remember(config.defaultWindowWidth) { mutableStateOf(config.defaultWindowWidth.toString()) }
                    var heightText by remember(config.defaultWindowHeight) { mutableStateOf(config.defaultWindowHeight.toString()) }

                    OutlinedTextField(
                        value = widthText,
                        onValueChange = {
                            widthText = it
                            it.toIntOrNull()?.let(viewModel::setDefaultWindowWidth)
                        },
                        label = { Text("Width") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = heightText,
                        onValueChange = {
                            heightText = it
                            it.toIntOrNull()?.let(viewModel::setDefaultWindowHeight)
                        },
                        label = { Text("Height") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                }

                var reduceDpiText by remember(config.reduceDPI) { mutableStateOf(config.reduceDPI.toString()) }
                OutlinedTextField(
                    value = reduceDpiText,
                    onValueChange = {
                        reduceDpiText = it
                        it.toIntOrNull()?.let(viewModel::setReduceDpi)
                    },
                    label = { Text(stringResource(R.string.reduce_dpi)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            SettingsSection(title = stringResource(R.string.settings)) {
                SettingDropdown(
                    label = stringResource(R.string.launch_method),
                    options = listOf("Move Task", "Start Activity", "Hybrid"),
                    selectedIndex = config.windowfy.coerceIn(0, 2),
                    onSelect = viewModel::setLaunchMethod
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showFlagsDialog = true }
                        .padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(stringResource(R.string.flags))
                    Text(
                        text = "${config.flags}",
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                SettingSwitchRow(
                    title = stringResource(R.string.ime_switch_text),
                    checked = config.showImeInWindow,
                    onCheckedChange = viewModel::setShowImeInWindow
                )

                SettingSwitchRow(
                    title = stringResource(R.string.force_show_ime),
                    checked = config.showForceShowIME,
                    onCheckedChange = viewModel::setShowForceShowIme
                )

                SettingSwitchRow(
                    title = stringResource(R.string.recents_back_home),
                    checked = config.recentBackHome,
                    onCheckedChange = viewModel::setRecentBackHome
                )

                SettingSwitchRow(
                    title = stringResource(R.string.redirect_intent_to_freeform),
                    checked = config.redirectIntentToFreeform,
                    onCheckedChange = viewModel::setRedirectIntentToFreeform
                )

                SettingSwitchRow(
                    title = stringResource(R.string.use_app_list),
                    checked = uiState.useAppList,
                    onCheckedChange = viewModel::setUseAppList
                )
            }

            SettingsSection(title = stringResource(R.string.launcher_might_need_to_be_restarted_twice_for_hooks_to_take_effect)) {
                SettingSwitchRow(
                    title = stringResource(R.string.recents_app_icon_hook),
                    checked = config.hookLauncher.hookRecents,
                    onCheckedChange = viewModel::setHookRecents
                )

                SettingSwitchRow(
                    title = stringResource(R.string.taskbar_hook),
                    checked = config.hookLauncher.hookTaskbar,
                    onCheckedChange = viewModel::setHookTaskbar
                )

                SettingSwitchRow(
                    title = stringResource(R.string.app_long_press_hook),
                    checked = config.hookLauncher.hookPopup,
                    onCheckedChange = viewModel::setHookPopup
                )

                SettingSwitchRow(
                    title = stringResource(R.string.transient_taskbar_hook),
                    checked = config.hookLauncher.hookTransientTaskbar,
                    onCheckedChange = viewModel::setHookTransientTaskbar
                )
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun SettingsSection(
    title: String,
    content: @Composable () -> Unit
) {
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
            Text(
                text = title,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
                color = MaterialTheme.colorScheme.primary
            )
            content()
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = title, modifier = Modifier.weight(1f))
        Spacer(modifier = Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingDropdown(
    label: String,
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }

    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = it }
    ) {
        OutlinedTextField(
            value = options.getOrElse(selectedIndex) { "" },
            onValueChange = {},
            readOnly = true,
            label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor()
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            options.forEachIndexed { index, option ->
                DropdownMenuItem(
                    text = { Text(option) },
                    onClick = {
                        onSelect(index)
                        expanded = false
                    }
                )
            }
        }
    }
}

enum class VirtualDisplayFlag(val label: String) {
    PUBLIC("VIRTUAL_DISPLAY_FLAG_PUBLIC"),
    PRESENTATION("VIRTUAL_DISPLAY_FLAG_PRESENTATION"),
    SECURE("VIRTUAL_DISPLAY_FLAG_SECURE"),
    OWN_CONTENT_ONLY("VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY"),
    AUTO_MIRROR("VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR"),
    CAN_SHOW_WITH_INSECURE_KEYGUARD("VIRTUAL_DISPLAY_FLAG_CAN_SHOW_WITH_INSECURE_KEYGUARD"),
    SUPPORTS_TOUCH("VIRTUAL_DISPLAY_FLAG_SUPPORTS_TOUCH"),
    ROTATES_WITH_CONTENT("VIRTUAL_DISPLAY_FLAG_ROTATES_WITH_CONTENT"),
    DESTROY_CONTENT_ON_REMOVAL("VIRTUAL_DISPLAY_FLAG_DESTROY_CONTENT_ON_REMOVAL"),
    SHOULD_SHOW_SYSTEM_DECORATIONS("VIRTUAL_DISPLAY_FLAG_SHOULD_SHOW_SYSTEM_DECORATIONS"),
    TRUSTED("VIRTUAL_DISPLAY_FLAG_TRUSTED"),
    OWN_DISPLAY_GROUP("VIRTUAL_DISPLAY_FLAG_OWN_DISPLAY_GROUP"),
    ALWAYS_UNLOCKED("VIRTUAL_DISPLAY_FLAG_ALWAYS_UNLOCKED"),
    TOUCH_FEEDBACK_DISABLED("VIRTUAL_DISPLAY_FLAG_TOUCH_FEEDBACK_DISABLED")
}

@Composable
private fun FlagsDialog(
    currentFlags: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit,
    onAbout: () -> Unit
) {
    val flagsList = VirtualDisplayFlag.entries.map { it.label }
    var selectedFlags by remember { mutableIntStateOf(currentFlags) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.flags)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                flagsList.forEachIndexed { i, name ->
                    val isChecked = (selectedFlags and (1 shl i)) != 0
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                selectedFlags = if (isChecked) {
                                    selectedFlags and (1 shl i).inv()
                                } else {
                                    selectedFlags or (1 shl i)
                                }
                            }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = isChecked,
                            onCheckedChange = { checked ->
                                selectedFlags = if (checked) {
                                    selectedFlags or (1 shl i)
                                } else {
                                    selectedFlags and (1 shl i).inv()
                                }
                            }
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(name, fontSize = 13.sp)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(selectedFlags) }) {
                Text("OK")
            }
        },
        dismissButton = {
            TextButton(onClick = onAbout) {
                Text("About")
            }
        }
    )
}
