package com.novatask.api.ui.screens

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.novatask.api.data.AppSettings
import com.novatask.api.ui.NovaUiState

@Composable
fun SettingsScreen(
    state: NovaUiState,
    onSave: (AppSettings) -> Unit,
    onTestConnection: () -> Unit
) {
    val context = LocalContext.current
    var backendUrl by remember(state.settings) { mutableStateOf(state.settings.backendUrl) }
    var apiToken by remember(state.settings) { mutableStateOf(state.settings.apiToken) }
    var aiProvider by remember(state.settings) { mutableStateOf(state.settings.aiProvider) }
    var geminiKey by remember(state.settings) { mutableStateOf(state.settings.geminiApiKey) }
    var geminiModel by remember(state.settings) { mutableStateOf(state.settings.geminiModel) }
    var openAiKey by remember(state.settings) { mutableStateOf(state.settings.openAiApiKey) }
    var openAiBaseUrl by remember(state.settings) { mutableStateOf(state.settings.openAiBaseUrl) }
    var openAiModel by remember(state.settings) { mutableStateOf(state.settings.openAiModel) }
    var sendScreenshots by remember(state.settings) { mutableStateOf(state.settings.sendScreenshots) }
    var directFallback by remember(state.settings) { mutableStateOf(state.settings.directGeminiFallback) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("API Settings", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text(state.connectionStatus, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)

        OutlinedTextField(
            value = backendUrl,
            onValueChange = { backendUrl = it },
            label = { Text("FastAPI Backend URL") },
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = apiToken,
            onValueChange = { apiToken = it },
            label = { Text("X-API-Token (Optional)") },
            modifier = Modifier.fillMaxWidth()
        )

        Text("Default AI Provider", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("gemini", "openai", "custom").forEach { p ->
                FilterChip(
                    selected = aiProvider == p,
                    onClick = { aiProvider = p },
                    label = { Text(p.uppercase()) }
                )
            }
        }

        if (aiProvider == "gemini") {
            OutlinedTextField(
                value = geminiKey,
                onValueChange = { geminiKey = it },
                label = { Text("Gemini API Key") },
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = geminiModel,
                onValueChange = { geminiModel = it },
                label = { Text("Gemini Model") },
                modifier = Modifier.fillMaxWidth()
            )
        } else {
            OutlinedTextField(
                value = openAiBaseUrl,
                onValueChange = { openAiBaseUrl = it },
                label = { Text("OpenAI-Compatible Base URL") },
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = openAiKey,
                onValueChange = { openAiKey = it },
                label = { Text("API Key") },
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = openAiModel,
                onValueChange = { openAiModel = it },
                label = { Text("Model") },
                modifier = Modifier.fillMaxWidth()
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Send Screen Screenshots (Vision)")
            Switch(checked = sendScreenshots, onCheckedChange = { sendScreenshots = it })
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Direct Gemini Fallback (No Backend)")
            Switch(checked = directFallback, onCheckedChange = { directFallback = it })
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = {
                    onSave(
                        AppSettings(
                            backendUrl = backendUrl,
                            apiToken = apiToken,
                            aiProvider = aiProvider,
                            geminiApiKey = geminiKey,
                            geminiModel = geminiModel,
                            openAiApiKey = openAiKey,
                            openAiBaseUrl = openAiBaseUrl,
                            openAiModel = openAiModel,
                            sendScreenshots = sendScreenshots,
                            directGeminiFallback = directFallback
                        )
                    )
                },
                modifier = Modifier.weight(1f)
            ) {
                Text("Save Settings")
            }
            OutlinedButton(onClick = onTestConnection, modifier = Modifier.weight(1f)) {
                Text("Test API")
            }
        }

        OutlinedButton(
            onClick = { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Open Accessibility Settings (Enable ReAct Agent)")
        }
    }
}
