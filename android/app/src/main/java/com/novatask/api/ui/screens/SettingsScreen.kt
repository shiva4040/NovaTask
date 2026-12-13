package com.novatask.api.ui.screens

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import com.novatask.api.ui.theme.NovaBorder
import com.novatask.api.ui.theme.NovaSurface
import com.novatask.api.update.GitHubAutoUpdater
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(
    state: NovaUiState,
    onSave: (AppSettings) -> Unit,
    onTestConnection: () -> Unit
) {
    val context = LocalContext.current
    var directMode by remember(state.settings) { mutableStateOf(state.settings.directMode) }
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
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Column {
            Text("Settings", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(state.connectionStatus, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
        }

        Surface(
            shape = RoundedCornerShape(16.dp),
            color = NovaSurface,
            border = BorderStroke(1.dp, NovaBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Direct API Mode", fontWeight = FontWeight.SemiBold)
                        Text(
                            "Call AI directly from phone without a separate server.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = directMode, onCheckedChange = { directMode = it })
                }

        if (aiProvider == "gemini") {
            OutlinedTextField(
                value = geminiKey,
                onValueChange = { geminiKey = it },
                label = { Text("Gemini API Key") },
                placeholder = { Text("Paste your Gemini API key here") },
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

        Text("Provider", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("gemini", "groq", "openai", "anthropic", "custom").forEach { p ->
                FilterChip(
                    selected = aiProvider == p,
                    onClick = {
                        aiProvider = p
                        when (p) {
                            "groq" -> {
                                openAiBaseUrl = "https://api.groq.com/openai/v1"
                                openAiModel = "llama-3.3-70b-versatile"
                            }
                            "openai" -> {
                                openAiBaseUrl = "https://api.openai.com/v1"
                                openAiModel = "gpt-4o-mini"
                            }
                            "anthropic" -> {
                                openAiBaseUrl = "https://api.anthropic.com/v1"
                                openAiModel = "claude-3-5-sonnet-latest"
                            }
                        }
                    },
                    label = { Text(p.uppercase(), style = MaterialTheme.typography.labelSmall) }
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Send Screen Screenshots (Vision)")
            Switch(checked = sendScreenshots, onCheckedChange = { sendScreenshots = it })
        }

        if (!directMode) {
            HorizontalDivider()
            Text("Optional Backend Server", style = MaterialTheme.typography.labelLarge)
            OutlinedTextField(
                value = backendUrl,
                onValueChange = { backendUrl = it },
                label = { Text("FastAPI Backend URL") },
                placeholder = { Text("http://192.168.1.x:8000") },
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = apiToken,
                onValueChange = { apiToken = it },
                label = { Text("X-API-Token (Optional)") },
                modifier = Modifier.fillMaxWidth()
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = {
                    onSave(
                        AppSettings(
                            directMode = directMode,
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
            Text("Enable Accessibility (Required for Live Actions)")
        }
            }
        }

        HorizontalDivider()

        val scope = rememberCoroutineScope()
        val installedVer = remember { GitHubAutoUpdater.getInstalledVersionName(context) }
        var updateStatus by remember { mutableStateOf("Checking for updates...") }
        var latestApkUrl by remember { mutableStateOf(GitHubAutoUpdater.DEFAULT_APK_URL) }
        var downloadProgress by remember { mutableStateOf<Float?>(null) }
        var downloadedApk by remember { mutableStateOf<java.io.File?>(null) }

        LaunchedEffect(Unit) {
            val res = GitHubAutoUpdater.checkLatestRelease(installedVer).getOrNull()
            if (res != null) {
                latestApkUrl = res.apkUrl
                updateStatus = if (res.isNewer) {
                    val noteSummary = res.notes.trim().take(200)
                    if (noteSummary.isNotBlank()) {
                        "Update available: ${res.tagName} (Installed: v$installedVer)\n$noteSummary"
                    } else {
                        "Update available: ${res.tagName} (Installed: v$installedVer)"
                    }
                } else {
                    "Up to date (v$installedVer)"
                }
            } else {
                updateStatus = "Installed: v$installedVer"
            }
        }

        Text("App Version & Auto-Update (v$installedVer)", style = MaterialTheme.typography.labelLarge)
        Text(updateStatus, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
        if (downloadProgress != null) {
            LinearProgressIndicator(progress = { downloadProgress ?: 0f }, modifier = Modifier.fillMaxWidth())
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(
                onClick = {
                    scope.launch {
                        updateStatus = "Checking GitHub..."
                        val res = GitHubAutoUpdater.checkLatestRelease(installedVer)
                        res.fold(
                            onSuccess = { info ->
                                latestApkUrl = info.apkUrl
                                updateStatus = if (info.isNewer) {
                                    val noteSummary = info.notes.trim().take(200)
                                    if (noteSummary.isNotBlank()) {
                                        "Update available: ${info.tagName}\n$noteSummary"
                                    } else {
                                        "Update available: ${info.tagName}"
                                    }
                                } else {
                                    "Up to date (v$installedVer)"
                                }
                            },
                            onFailure = { updateStatus = "Check failed (offline)" }
                        )
                    }
                },
                modifier = Modifier.weight(1f)
            ) {
                Text("Check Update")
            }
            if (downloadedApk?.exists() == true && downloadProgress == null) {
                Button(
                    onClick = {
                        GitHubAutoUpdater.installApk(context, downloadedApk!!)
                            .onFailure { updateStatus = it.message ?: "Install failed" }
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Install APK")
                }
            } else {
                Button(
                    enabled = downloadProgress == null,
                    onClick = {
                        scope.launch {
                            downloadProgress = 0.01f
                            updateStatus = "Downloading NovaTask.apk..."
                            val dl = GitHubAutoUpdater.downloadApk(context, latestApkUrl) { p ->
                                downloadProgress = p
                            }
                            downloadProgress = null
                            dl.fold(
                                onSuccess = { f ->
                                    downloadedApk = f
                                    updateStatus = "Downloaded! Launching installer..."
                                    GitHubAutoUpdater.installApk(context, f)
                                        .onFailure { updateStatus = it.message ?: "Install failed" }
                                },
                                onFailure = { err ->
                                    updateStatus = "Download failed: ${err.message}"
                                }
                            )
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(if (downloadProgress != null) "Downloading..." else "Download & Update")
                }
            }
        }
    }
}
