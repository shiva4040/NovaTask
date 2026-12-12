package com.novatask.api.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.novatask.api.ui.NovaUiState
import com.novatask.api.ui.theme.NovaCyan

@Composable
fun PlannerScreen(
    state: NovaUiState,
    onGeneratePlan: (prompt: String, repeatRule: String, saveImmediately: Boolean) -> Unit
) {
    var prompt by remember { mutableStateOf("") }
    var repeatRule by remember { mutableStateOf("none") }
    val repeatOptions = listOf("none", "hourly", "daily", "weekly")

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        Text("AI Task Planner", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text(
            "Describe a task in English, Hindi, or Hinglish. The API generates clean step-wise actions.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(14.dp))

        OutlinedTextField(
            value = prompt,
            onValueChange = { prompt = it },
            label = { Text("Task Prompt") },
            placeholder = { Text("Roz subah 8 baje Wi-Fi check karo aur notification bhejo") },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 110.dp),
            maxLines = 5
        )

        Spacer(Modifier.height(12.dp))
        Text("Repeat Schedule", style = MaterialTheme.typography.labelLarge)
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            repeatOptions.forEach { opt ->
                FilterChip(
                    selected = repeatRule == opt,
                    onClick = { repeatRule = opt },
                    label = { Text(opt.replaceFirstChar { it.uppercase() }) }
                )
            }
        }

        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(
                onClick = { onGeneratePlan(prompt, repeatRule, false) },
                enabled = !state.isLoading && prompt.isNotBlank(),
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Default.AutoAwesome, null)
                Spacer(Modifier.width(6.dp))
                Text("Preview Plan")
            }
            Button(
                onClick = { onGeneratePlan(prompt, repeatRule, true) },
                enabled = !state.isLoading && prompt.isNotBlank(),
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Default.Save, null)
                Spacer(Modifier.width(6.dp))
                Text("Save to API")
            }
        }

        if (state.isLoading) {
            Spacer(Modifier.height(12.dp))
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }

        Spacer(Modifier.height(16.dp))
        state.planPreview?.let { plan ->
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(Modifier.padding(14.dp)) {
                    Text(plan.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        "Provider: ${plan.providerUsed} • Repeat: ${plan.repeatRule}",
                        style = MaterialTheme.typography.labelSmall,
                        color = NovaCyan
                    )
                    if (plan.description.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(plan.description, style = MaterialTheme.typography.bodySmall)
                    }
                    Spacer(Modifier.height(10.dp))
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        itemsIndexed(plan.steps) { index, step ->
                            Card(
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                                )
                            ) {
                                Column(Modifier.padding(10.dp).fillMaxWidth()) {
                                    Text(
                                        "${index + 1}. ${step.title}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        "Action: ${step.actionType} • Target: ${step.target}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
