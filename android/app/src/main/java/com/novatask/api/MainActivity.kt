package com.novatask.api

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.novatask.api.service.NovaAccessibilityService
import com.novatask.api.ui.NovaViewModel
import com.novatask.api.ui.screens.AgentScreen
import com.novatask.api.ui.screens.HomeScreen
import com.novatask.api.ui.screens.PlannerScreen
import com.novatask.api.ui.screens.SettingsScreen
import com.novatask.api.ui.theme.NovaTaskTheme
import com.novatask.api.update.AutoUpdatePromptDialog

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            NovaTaskTheme {
                NovaTaskApp()
                AutoUpdatePromptDialog()
            }
        }
    }
}

@Composable
private fun NovaTaskApp(vm: NovaViewModel = viewModel()) {
    val context = LocalContext.current
    val state by vm.state.collectAsState()
    var tab by remember { mutableIntStateOf(0) }
    var pendingGoal by remember { mutableStateOf("") }
    var showAccessibilityDialog by remember { mutableStateOf(NovaAccessibilityService.instance == null) }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(state.statusMessage) {
        state.statusMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            vm.clearMessage()
        }
    }

    if (showAccessibilityDialog && NovaAccessibilityService.instance == null) {
        AlertDialog(
            onDismissRequest = { showAccessibilityDialog = false },
            title = { Text("Accessibility Permission Required") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Live ReAct actions (tap, swipe, type, open apps) ke liye NovaTask ReAct Screen Agent ON karna zaroori hai.")
                    Text("Android 13/14/15 par pehle App Info → ⋮ (3 dots) → Allow restricted settings tap karein, phir Accessibility ON karein.")
                    Button(
                        onClick = {
                            val intent = Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:${context.packageName}")
                            )
                            context.startActivity(intent)
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("1. Open App Info (Allow Restricted)")
                    }
                    OutlinedButton(
                        onClick = {
                            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("2. Open Accessibility Settings")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showAccessibilityDialog = false }) {
                    Text("Done / Later")
                }
            }
        )
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = tab == 0,
                    onClick = { tab = 0 },
                    icon = { Icon(Icons.Default.Home, null) },
                    label = { Text("Tasks") }
                )
                NavigationBarItem(
                    selected = tab == 1,
                    onClick = { tab = 1 },
                    icon = { Icon(Icons.Default.AutoAwesome, null) },
                    label = { Text("Planner") }
                )
                NavigationBarItem(
                    selected = tab == 2,
                    onClick = { tab = 2 },
                    icon = { Icon(Icons.Default.Visibility, null) },
                    label = { Text("ReAct") }
                )
                NavigationBarItem(
                    selected = tab == 3,
                    onClick = { tab = 3 },
                    icon = { Icon(Icons.Default.Settings, null) },
                    label = { Text("API") }
                )
            }
        }
    ) { padding ->
        Surface(modifier = Modifier.padding(padding)) {
            when (tab) {
                0 -> HomeScreen(
                    state = state,
                    onRefresh = vm::refreshTasks,
                    onRunTask = vm::runTask,
                    onDeleteTask = vm::deleteTask,
                    onOpenPlanner = { tab = 1 },
                    onOpenAgent = { goal ->
                        pendingGoal = goal
                        tab = 2
                    }
                )
                1 -> PlannerScreen(
                    state = state,
                    onGeneratePlan = vm::generatePlan
                )
                2 -> AgentScreen(
                    state = state,
                    initialGoal = pendingGoal,
                    onStartAgent = { g -> vm.startReActAgent(g) },
                    onStopAgent = vm::stopReActAgent
                )
                3 -> SettingsScreen(
                    state = state,
                    onSave = vm::updateSettings,
                    onTestConnection = vm::testConnection
                )
            }
        }
    }
}
