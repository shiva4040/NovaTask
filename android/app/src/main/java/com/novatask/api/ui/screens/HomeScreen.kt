package com.novatask.api.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.novatask.api.data.TaskDto
import com.novatask.api.ui.NovaUiState
import com.novatask.api.ui.theme.NovaCyan
import com.novatask.api.ui.theme.NovaGreen
import com.novatask.api.ui.theme.NovaSurfaceVariant

@Composable
fun HomeScreen(
    state: NovaUiState,
    onRefresh: () -> Unit,
    onRunTask: (String) -> Unit,
    onDeleteTask: (String) -> Unit,
    onOpenPlanner: () -> Unit,
    onOpenAgent: (String) -> Unit
) {
    var quickGoal by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text(
                    "NovaTask API",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    state.connectionStatus,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (state.isConnected) NovaGreen else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = onRefresh) {
                Icon(Icons.Default.Refresh, contentDescription = "Refresh")
            }
        }

        Spacer(Modifier.height(14.dp))

        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = NovaSurfaceVariant)
        ) {
            Column(Modifier.padding(14.dp)) {
                Text(
                    "Quick ReAct Goal",
                    style = MaterialTheme.typography.labelLarge,
                    color = NovaCyan
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = quickGoal,
                    onValueChange = { quickGoal = it },
                    placeholder = { Text("e.g. Open Settings and turn on Wi-Fi") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            if (quickGoal.isNotBlank()) onOpenAgent(quickGoal)
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.PlayArrow, null)
                        Spacer(Modifier.width(6.dp))
                        Text("Run ReAct")
                    }
                    OutlinedButton(
                        onClick = onOpenPlanner,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.AutoAwesome, null)
                        Spacer(Modifier.width(6.dp))
                        Text("Plan Task")
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))

        Text(
            "Scheduled & Saved Tasks (${state.tasks.size})",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(Modifier.height(8.dp))

        if (state.isLoading) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
        }

        if (state.tasks.isEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(Icons.Default.CloudQueue, null, tint = NovaCyan)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "No API tasks yet. Use Plan Task or Run ReAct above to start.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 24.dp)
            ) {
                items(state.tasks, key = { it.id }) { task ->
                    TaskCard(
                        task = task,
                        onRun = { onRunTask(task.id) },
                        onDelete = { onDeleteTask(task.id) },
                        onRunReAct = { onOpenAgent(task.sourcePrompt.ifBlank { task.title }) }
                    )
                }
            }
        }
    }
}

@Composable
private fun TaskCard(
    task: TaskDto,
    onRun: () -> Unit,
    onDelete: () -> Unit,
    onRunReAct: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(task.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    if (task.description.isNotBlank()) {
                        Text(
                            task.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                AssistChip(
                    onClick = {},
                    label = { Text(task.status.uppercase()) }
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "${task.steps.size} steps • repeat: ${task.repeatRule}",
                style = MaterialTheme.typography.labelSmall,
                color = NovaCyan
            )
            task.steps.take(4).forEach { step ->
                Text(
                    "  • [${step.actionType}] ${step.title} (${step.status})",
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = onRun) {
                    Icon(Icons.Default.Bolt, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Run API")
                }
                OutlinedButton(onClick = onRunReAct) {
                    Icon(Icons.Default.Visibility, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("ReAct")
                }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onDelete) {
                    Icon(Icons.Default.DeleteOutline, contentDescription = "Delete")
                }
            }
        }
    }
}
