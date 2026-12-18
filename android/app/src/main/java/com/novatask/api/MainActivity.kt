package com.novatask.api

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.SoundEffectConstants
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.novatask.api.service.NovaAccessibilityService
import com.novatask.api.ui.NovaViewModel
import com.novatask.api.ui.screens.AgentScreen
import com.novatask.api.ui.screens.HomeScreen
import com.novatask.api.ui.screens.SettingsScreen
import com.novatask.api.ui.screens.VoiceSecurityScreen
import com.novatask.api.ui.screens.WorkflowsScreen
import com.novatask.api.ui.theme.NovaTaskTheme
import com.novatask.api.update.AutoUpdatePromptDialog

class MainActivity : ComponentActivity() {
    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        com.novatask.api.data.CrashLogStore.install(applicationContext)
        requestPermissionsIfNeeded()
        val initialGoal = intent?.getStringExtra("extra_goal")?.trim().orEmpty()
        setContent {
            NovaTaskTheme {
                NovaTaskApp(initialOrbGoal = initialGoal)
                AutoUpdatePromptDialog()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    private fun isAccessibilityEnabled(): Boolean {
        if (NovaAccessibilityService.instance != null) return true
        val enabled = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ).orEmpty()
        return enabled.contains(packageName, ignoreCase = true)
    }

    override fun onResume() {
        super.onResume()
        NovaAccessibilityService.instance?.showOrb()
    }

    private fun requestPermissionsIfNeeded() {
        val needed = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.RECORD_AUDIO)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (needed.isNotEmpty()) {
            permissionLauncher.launch(needed.toTypedArray())
        }
        val pm = getSystemService(android.os.PowerManager::class.java)
        if (pm != null && !pm.isIgnoringBatteryOptimizations(packageName)) {
            runCatching {
                startActivity(
                    Intent(
                        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:$packageName")
                    )
                )
            }
        }
    }
}

@Composable
private fun NovaTaskApp(initialOrbGoal: String = "", vm: NovaViewModel = viewModel()) {
    val context = LocalContext.current
    val view = LocalView.current
    val state by vm.state.collectAsState()
    val runner = remember { com.novatask.api.service.NovaAgentRunner.get(context) }
    val pendingRisky by runner.pendingRiskyStep.collectAsState()
    val routerLogs by runner.routerLogs.collectAsState()
    var showVoiceSecurity by remember { mutableStateOf(false) }
    var tab by remember { mutableIntStateOf(0) }
    val accEnabled = remember(context) {
        NovaAccessibilityService.instance != null ||
            Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ).orEmpty().contains(context.packageName, ignoreCase = true)
    }
    var showSetupDialog by remember {
        mutableStateOf(!accEnabled || !Settings.canDrawOverlays(context))
    }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(initialOrbGoal) {
        if (initialOrbGoal.isNotBlank()) {
            vm.startReActAgent(initialOrbGoal)
        }
    }

    LaunchedEffect(state.statusMessage) {
        state.statusMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            vm.clearMessage()
        }
    }

    if (showSetupDialog && (!accEnabled || !Settings.canDrawOverlays(context))) {
        AlertDialog(
            onDismissRequest = { showSetupDialog = false },
            title = { Text("Enable NovaTask Permissions") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Live ReAct actions aur floating orb ke liye Accessibility aur Display-over-other-apps ON karein.")
                    Button(
                        onClick = {
                            view.playSoundEffect(SoundEffectConstants.CLICK)
                            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("1. Enable Accessibility")
                    }
                    OutlinedButton(
                        onClick = {
                            view.playSoundEffect(SoundEffectConstants.CLICK)
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:${context.packageName}")
                                )
                            )
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("2. Allow Floating Orb Overlay")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    view.playSoundEffect(SoundEffectConstants.CLICK)
                    showSetupDialog = false
                }) {
                    Text("Done")
                }
            }
        )
    }

    if (pendingRisky != null) {
        val riskyStep = pendingRisky!!
        AlertDialog(
            onDismissRequest = { runner.resolveRiskyConfirmation(false) },
            title = { Text("Confirm Risky Action") },
            text = {
                Text("Allow NovaTask to execute Step ${riskyStep.stepNumber}: \"${riskyStep.description}\"?")
            },
            confirmButton = {
                Button(onClick = { runner.resolveRiskyConfirmation(true) }) { Text("Allow") }
            },
            dismissButton = {
                TextButton(onClick = { runner.resolveRiskyConfirmation(false) }) { Text("Skip") }
            }
        )
    }

    Scaffold(
        containerColor = com.novatask.api.ui.theme.NovaBg,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            Column {
                HorizontalDivider(color = com.novatask.api.ui.theme.NovaBorder, thickness = 1.dp)
                NavigationBar(
                    containerColor = com.novatask.api.ui.theme.NovaSurface,
                    tonalElevation = 0.dp
                ) {
                    NavigationBarItem(
                        selected = tab == 0,
                        onClick = { view.playSoundEffect(SoundEffectConstants.CLICK); tab = 0 },
                        icon = { Icon(Icons.Default.Home, null) },
                        label = { Text("Chat") }
                    )
                    NavigationBarItem(
                        selected = tab == 1,
                        onClick = { view.playSoundEffect(SoundEffectConstants.CLICK); tab = 1 },
                        icon = { Icon(Icons.Default.AccountTree, null) },
                        label = { Text("Workflows") }
                    )
                    NavigationBarItem(
                        selected = tab == 2,
                        onClick = { view.playSoundEffect(SoundEffectConstants.CLICK); tab = 2 },
                        icon = { Icon(Icons.Default.Settings, null) },
                        label = { Text("Settings") }
                    )
                }
            }
        }
    ) { innerPadding ->
        Column(modifier = Modifier.padding(innerPadding)) {
            when (tab) {
                0 -> HomeScreen(
                    state = state,
                    onSendGoal = { goal -> vm.startReActAgent(goal) },
                    onStopAgent = vm::stopReActAgent,
                    onToggleMute = vm::toggleMute,
                    onVoiceInput = vm::startVoiceInput,
                    onNewChat = vm::newChat,
                    onSelectSession = vm::selectChatSession,
                    onDeleteSession = vm::deleteChatSession,
                    onToggleVision = vm::toggleVisionScreenshots
                )
                1 -> WorkflowsScreen(
                    workflows = state.savedWorkflows,
                    onRunWorkflow = { goal ->
                        tab = 0
                        vm.startReActAgent(goal)
                    },
                    onDeleteWorkflow = vm::deleteWorkflow
                )
                else -> if (showVoiceSecurity) {
                    VoiceSecurityScreen(
                        routerLogs = routerLogs,
                        onBack = { showVoiceSecurity = false }
                    )
                } else {
                    SettingsScreen(
                        state = state,
                        onSave = vm::updateSettings,
                        onTestConnection = vm::testConnection,
                        onOpenVoiceSecurity = { showVoiceSecurity = true }
                    )
                }
            }
        }
    }
}
