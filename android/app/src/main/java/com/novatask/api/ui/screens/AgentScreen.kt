package com.novatask.api.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.novatask.api.ui.NovaUiState
import com.novatask.api.ui.theme.NovaCyan
import com.novatask.api.ui.theme.NovaGreen

@Composable
fun AgentScreen(
    state: NovaUiState,
    initialGoal: String,
    onStartAgent: (String) -> Unit,
    onStopAgent: () -> Unit
) {
    var goal by remember(initialGoal) { mutableStateOf(initialGoal.ifBlank { state.agentGoal }) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        Text("ReAct Screen Agent", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text(
            "Observe screen → Think (API) → Act → Verify loop.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(12.dp))

        OutlinedTextField(
            value = goal,
            onValueChange = { goal = it },
            label = { Text("Agent Goal") },
            placeholder = { Text("e.g. Open Settings and tap Wi-Fi") },
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(10.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = { onStartAgent(goal) },
                enabled = !state.isAgentRunning && goal.isNotBlank(),
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Default.PlayArrow, null)
                Spacer(Modifier.width(6.dp))
                Text("Start ReAct")
            }
            OutlinedButton(
                onClick = onStopAgent,
                enabled = state.isAgentRunning,
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Default.Stop, null)
                Spacer(Modifier.width(6.dp))
                Text("Stop")
            }
        }

        if (state.isAgentRunning) {
            Spacer(Modifier.height(10.dp))
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }

        Spacer(Modifier.height(14.dp))
        Text("Execution Trace (${state.agentTurns.size})", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))

        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = 24.dp)
        ) {
            items(state.agentTurns, key = { it.step }) { turn ->
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(
                            "Step ${turn.step} • ${turn.action.uppercase()} (${turn.providerUsed})",
                            style = MaterialTheme.typography.labelLarge,
                            color = if (turn.done) NovaGreen else NovaCyan,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(4.dp))
                        Text("Thought: ${turn.thought}", style = MaterialTheme.typography.bodySmall)
                        if (turn.target.isNotBlank()) {
                            Text("Target: ${turn.target}", style = MaterialTheme.typography.bodySmall)
                        }
                        if (turn.x > 0 || turn.y > 0) {
                            Text("Coords: (${turn.x}, ${turn.y})", style = MaterialTheme.typography.labelSmall)
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Observation: ${turn.observation}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}
