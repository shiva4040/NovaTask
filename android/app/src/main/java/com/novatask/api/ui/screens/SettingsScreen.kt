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
    onTestConnection: () -> Unit,
    onOpenVoiceSecurity: () -> Unit = {}
) {
    val context = LocalContext.current
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    var lastCrash by remember { mutableStateOf(com.novatask.api.data.CrashLogStore.readLastCrash(context)) }
    var directMode by remember(state.settings) { mutableStateOf(state.settings.directMode) }
    var backendUrl by remember(state.settings) { mutableStateOf(state.settings.backendUrl) }
    var apiToken by remember(state.settings) { mutableStateOf(state.settings.apiToken) }
    var aiProvider by remember(state.settings) { mutableStateOf(state.settings.aiProvider) }
    var geminiKey by remember(state.settings) { mutableStateOf(state.settings.geminiApiKey) }
    var geminiModel by remember(state.settings) { mutableStateOf(state.settings.geminiModel) }
    var groqKey by remember(state.settings) { mutableStateOf(state.settings.groqApiKey) }
    var groqModel by remember(state.settings) { mutableStateOf(state.settings.groqModel) }
    var openAiKey by remember(state.settings) { mutableStateOf(state.settings.openAiApiKey) }
    var openAiBaseUrl by remember(state.settings) { mutableStateOf(state.settings.openAiBaseUrl) }
    var openAiModel by remember(state.settings) { mutableStateOf(state.settings.openAiModel) }
    var anthropicKey by remember(state.settings) { mutableStateOf(state.settings.anthropicApiKey) }
    var anthropicModel by remember(state.settings) { mutableStateOf(state.settings.anthropicModel) }
    var customKey by remember(state.settings) { mutableStateOf(state.settings.customApiKey) }
    var customBaseUrl by remember(state.settings) { mutableStateOf(state.settings.customBaseUrl) }
    var customModel by remember(state.settings) { mutableStateOf(state.settings.customModel) }
    var talkativeness by remember(state.settings) { mutableStateOf(state.settings.talkativeness) }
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

        if (!lastCrash.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Last Crash Log", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error)
                    Text(
                        lastCrash!!.take(600),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            clipboard.setText(androidx.compose.ui.text.AnnotatedString(lastCrash!!))
                        }) { Text("Copy Log") }
                        TextButton(onClick = {
                            com.novatask.api.data.CrashLogStore.clear(context)
                            lastCrash = null
                        }) { Text("Clear") }
                    }
                }
            }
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

        when (aiProvider) {
            "gemini" -> {
                OutlinedTextField(value = geminiKey, onValueChange = { geminiKey = it }, label = { Text("Gemini API Key") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = geminiModel, onValueChange = { geminiModel = it }, label = { Text("Gemini Model") }, modifier = Modifier.fillMaxWidth())
            }
            "groq" -> {
                OutlinedTextField(value = groqKey, onValueChange = { groqKey = it }, label = { Text("Groq API Key") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = groqModel, onValueChange = { groqModel = it }, label = { Text("Groq Model") }, modifier = Modifier.fillMaxWidth())
            }
            "anthropic" -> {
                OutlinedTextField(value = anthropicKey, onValueChange = { anthropicKey = it }, label = { Text("Anthropic API Key") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = anthropicModel, onValueChange = { anthropicModel = it }, label = { Text("Anthropic Model") }, modifier = Modifier.fillMaxWidth())
            }
            "custom" -> {
                OutlinedTextField(value = customBaseUrl, onValueChange = { customBaseUrl = it }, label = { Text("Custom Base URL") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = customKey, onValueChange = { customKey = it }, label = { Text("Custom API Key") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = customModel, onValueChange = { customModel = it }, label = { Text("Custom Model") }, modifier = Modifier.fillMaxWidth())
            }
            else -> {
                OutlinedTextField(value = openAiBaseUrl, onValueChange = { openAiBaseUrl = it }, label = { Text("OpenAI Base URL") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = openAiKey, onValueChange = { openAiKey = it }, label = { Text("OpenAI API Key") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = openAiModel, onValueChange = { openAiModel = it }, label = { Text("OpenAI Model") }, modifier = Modifier.fillMaxWidth())
            }
        }

        Text("Primary Provider (All configured keys auto-route)", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("gemini", "groq", "openai", "anthropic", "custom").forEach { p ->
                FilterChip(
                    selected = aiProvider == p,
                    onClick = { aiProvider = p },
                    label = { Text(p.uppercase(), style = MaterialTheme.typography.labelSmall) }
                )
            }
        }

        Text("Voice Talkativeness", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("every_step" to "Every Step", "major_only" to "Major Only", "silent" to "Silent").forEach { (id, label) ->
                FilterChip(
                    selected = talkativeness == id,
                    onClick = { talkativeness = id },
                    label = { Text(label, style = MaterialTheme.typography.labelSmall) }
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
                        state.settings.copy(
                            directMode = directMode,
                            backendUrl = backendUrl,
                            apiToken = apiToken,
                            aiProvider = aiProvider,
                            geminiApiKey = geminiKey,
                            geminiModel = geminiModel,
                            groqApiKey = groqKey,
                            groqModel = groqModel,
                            openAiApiKey = openAiKey,
                            openAiBaseUrl = openAiBaseUrl,
                            openAiModel = openAiModel,
                            anthropicApiKey = anthropicKey,
                            anthropicModel = anthropicModel,
                            customApiKey = customKey,
                            customBaseUrl = customBaseUrl,
                            customModel = customModel,
                            sendScreenshots = sendScreenshots,
                            directGeminiFallback = directFallback,
                            talkativeness = talkativeness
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
        Button(
            onClick = onOpenVoiceSecurity,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Offline Voice Gate, Enrollment & Debug Logs")
        }
            }
        }

        HorizontalDivider()

        val scope = rememberCoroutineScope()
        val installedVer = remember { GitHubAutoUpdater.getInstalledVersionName(context) }
        var updateStatus by remember { mutableStateOf("Installed: v$installedVer • Checking GitHub...") }
        var latestApkUrl by remember { mutableStateOf(GitHubAutoUpdater.DEFAULT_APK_URL) }
        var hasNewerUpdate by remember { mutableStateOf(false) }
        var remoteVersionName by remember { mutableStateOf("") }
        var downloadProgress by remember { mutableStateOf<Float?>(null) }
        var downloadedApk by remember {
            mutableStateOf(
                java.io.File(context.cacheDir, "updates/NovaTask.apk").takeIf { it.exists() }
            )
        }

        suspend fun refreshUpdateStatus() {
            val res = GitHubAutoUpdater.checkLatestRelease(installedVer).getOrNull()
            val cachedVer = downloadedApk?.takeIf { it.exists() }?.let { GitHubAutoUpdater.getApkVersionName(context, it) }
            if (res != null) {
                latestApkUrl = res.apkUrl
                hasNewerUpdate = res.isNewer
                remoteVersionName = res.versionName
                if (res.isNewer) {
                    val noteSummary = res.notes.trim().take(240)
                    val dlLine = if (cachedVer == res.versionName) "\nDownloaded APK: v$cachedVer (ready to install)" else ""
                    updateStatus = "Update available: ${res.tagName} (Installed: v$installedVer)$dlLine" +
                        if (noteSummary.isNotBlank()) "\n$noteSummary" else ""
                } else {
                    val installedNotes = GitHubAutoUpdater.fetchReleaseNotesForVersion(installedVer).take(240)
                    updateStatus = "Up to date (Installed: v$installedVer)" +
                        if (installedNotes.isNotBlank()) "\n$installedNotes" else ""
                }
            } else {
                hasNewerUpdate = false
                updateStatus = "Installed: v$installedVer"
            }
        }

        LaunchedEffect(Unit) {
            refreshUpdateStatus()
        }

        Text("Installed Version: v$installedVer", style = MaterialTheme.typography.labelLarge)
        Text(updateStatus, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
        if (downloadProgress != null) {
            LinearProgressIndicator(progress = { downloadProgress ?: 0f }, modifier = Modifier.fillMaxWidth())
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(
                onClick = {
                    scope.launch {
                        updateStatus = "Installed: v$installedVer • Checking GitHub..."
                        refreshUpdateStatus()
                    }
                },
                modifier = Modifier.weight(1f)
            ) {
                Text("Check Update")
            }
            val cachedVer = downloadedApk?.takeIf { it.exists() }?.let { GitHubAutoUpdater.getApkVersionName(context, it) }
            val matchingApkReady = hasNewerUpdate && downloadedApk?.exists() == true &&
                remoteVersionName.isNotBlank() && cachedVer == remoteVersionName

            if (!hasNewerUpdate) {
                OutlinedButton(
                    enabled = false,
                    onClick = {},
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Up to date")
                }
            } else if (matchingApkReady && downloadProgress == null) {
                Button(
                    onClick = {
                        GitHubAutoUpdater.installApk(context, downloadedApk!!)
                            .onFailure { updateStatus = it.message ?: "Install failed" }
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Install v$remoteVersionName")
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
                                    updateStatus = "Downloaded v$remoteVersionName! Launching installer..."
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
                    Text(if (downloadProgress != null) "Downloading..." else "Download v$remoteVersionName")
                }
            }
        }
    }
}
