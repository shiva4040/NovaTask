package com.novatask.api

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import com.novatask.api.ui.NovaViewModel
import com.novatask.api.ui.screens.AgentScreen
import com.novatask.api.ui.screens.HomeScreen
import com.novatask.api.ui.screens.PlannerScreen
import com.novatask.api.ui.screens.SettingsScreen
import com.novatask.api.ui.theme.NovaTaskTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            NovaTaskTheme {
                NovaTaskApp()
            }
        }
    }
}

@Composable
private fun NovaTaskApp(vm: NovaViewModel = viewModel()) {
    val state by vm.state.collectAsState()
    var tab by remember { mutableIntStateOf(0) }
    var pendingGoal by remember { mutableStateOf("") }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(state.statusMessage) {
        state.statusMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            vm.clearMessage()
        }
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
