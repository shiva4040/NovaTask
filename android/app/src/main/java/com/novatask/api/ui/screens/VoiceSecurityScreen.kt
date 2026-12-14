package com.novatask.api.ui.screens

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.novatask.api.ai.RouterCallLog
import com.novatask.api.ui.theme.NovaAccent
import com.novatask.api.ui.theme.NovaBorder
import com.novatask.api.ui.theme.NovaCyan
import com.novatask.api.ui.theme.NovaGreen
import com.novatask.api.ui.theme.NovaSurface
import com.novatask.api.ui.theme.NovaSurfaceVariant
import com.novatask.api.voicegate.EncryptedVoiceprintStore
import com.novatask.api.voicegate.OfflineWakeWordService
import com.novatask.api.voicegate.SherpaOnnxBridge
import com.novatask.api.voicegate.SpeakerMath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val VOICE_MATCH_STEPS = listOf(
    "Say \"Hey Nova\" in a quiet room",
    "Say \"Hey Nova\" in a noisy room",
    "Say \"Hey Nova\" near your phone",
    "Say \"Hey Nova\" from arm's length",
    "Say \"Hey Nova\" in a soft voice"
)

@Composable
fun VoiceSecurityScreen(
    routerLogs: List<RouterCallLog>,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { EncryptedVoiceprintStore(context) }
    val gateState by OfflineWakeWordService.gateState.collectAsState()

    var samples by remember { mutableStateOf(store.loadSamples()) }
    var threshold by remember { mutableFloatStateOf(store.getThreshold()) }
    var scoreLogs by remember { mutableStateOf(store.loadScoreLogs()) }
    var isRecording by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf("Set up \"Hey Nova\" Voice Match") }
    var showAdvanced by remember { mutableStateOf(false) }

    var ownerCalScores by remember { mutableStateOf<List<Float>>(emptyList()) }
    var otherCalScores by remember { mutableStateOf<List<Float>>(emptyList()) }
    var calSummary by remember { mutableStateOf("") }

    val hasMicPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED
    val pm = context.getSystemService(PowerManager::class.java)
    val batteryExempt = pm?.isIgnoringBatteryOptimizations(context.packageName) ?: true

    @SuppressLint("MissingPermission")
    suspend fun recordSamplePcm(durationSec: Int = 5): ShortArray? = withContext(Dispatchers.IO) {
        if (!hasMicPerm) return@withContext null
        val rate = 16000
        val minBuf = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            .coerceAtLeast(rate * 2)
        val rec = runCatching {
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, minBuf)
        }.getOrNull() ?: return@withContext null
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            return@withContext null
        }
        val totalSamples = rate * durationSec
        val out = ShortArray(totalSamples)
        runCatching { rec.startRecording() }
        var offset = 0
        while (offset < totalSamples) {
            val read = rec.read(out, offset, (totalSamples - offset).coerceAtMost(1600))
            if (read <= 0) break
            offset += read
        }
        runCatching { rec.stop() }
        rec.release()
        out.copyOf(offset)
    }

    fun startOfflineGateService() {
        val svcIntent = Intent(context, OfflineWakeWordService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(svcIntent)
        } else {
            context.startService(svcIntent)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Voice Match (Hey Nova)", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            TextButton(onClick = onBack) { Text("Back") }
        }

        // Guided "Hey Google"-style Voice Match Wizard Card
        Surface(shape = RoundedCornerShape(20.dp), color = NovaSurface, border = BorderStroke(1.dp, NovaBorder)) {
            Column(
                modifier = Modifier.padding(18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                val enrolledDone = samples.size >= 5
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .clip(CircleShape)
                        .background(
                            when {
                                isRecording -> Color(0xFFEF4444).copy(alpha = 0.2f)
                                enrolledDone -> NovaGreen.copy(alpha = 0.2f)
                                else -> NovaAccent.copy(alpha = 0.18f)
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (enrolledDone && !isRecording) Icons.Default.CheckCircle else Icons.Default.Mic,
                        contentDescription = null,
                        tint = when {
                            isRecording -> Color(0xFFEF4444)
                            enrolledDone -> NovaGreen
                            else -> NovaCyan
                        },
                        modifier = Modifier.size(32.dp)
                    )
                }

                Text(
                    text = if (enrolledDone) "Voice Match Active (${samples.size} samples)" else "Step ${(samples.size + 1).coerceAtMost(5)} of 5",
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp
                )
                LinearProgressIndicator(
                    progress = { (samples.size.coerceAtMost(5) / 5f) },
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = VOICE_MATCH_STEPS.getOrElse(samples.size) { "You're all set! Say \"Hey Nova\" anytime or \"Nova disconnect\" to pause." },
                    style = MaterialTheme.typography.bodyMedium,
                    color = NovaCyan
                )
                Text(statusText, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        enabled = !isRecording && hasMicPerm,
                        onClick = {
                            scope.launch {
                                isRecording = true
                                statusText = "Listening (5s)... speak clearly"
                                val pcm = recordSamplePcm(5)
                                if (pcm != null && pcm.isNotEmpty()) {
                                    val emb = SherpaOnnxBridge.extractSpeakerEmbedding(pcm)
                                    val label = VOICE_MATCH_STEPS.getOrElse(samples.size) { "Extra sample" }.take(28)
                                    samples = store.addSample(label, emb)
                                    if (samples.size >= 5) {
                                        store.setVoiceGateEnabled(true)
                                        startOfflineGateService()
                                        statusText = "Voice Match complete! Offline listener started."
                                    } else {
                                        statusText = "Sample ${samples.size} saved. Tap to record next."
                                    }
                                } else {
                                    statusText = "Microphone permission needed."
                                }
                                isRecording = false
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(if (isRecording) "Recording..." else if (enrolledDone) "Add Sample" else "Record")
                    }

                    if (samples.isNotEmpty()) {
                        OutlinedButton(
                            enabled = !isRecording,
                            onClick = {
                                store.deleteVoiceprint()
                                samples = emptyList()
                                context.stopService(Intent(context, OfflineWakeWordService::class.java))
                                statusText = "Voiceprint cleared. Record 5 samples to re-enroll."
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("Re-enroll") }
                    }
                }
            }
        }

        // Clean Essential Controls Card
        Surface(shape = RoundedCornerShape(16.dp), color = NovaSurface, border = BorderStroke(1.dp, NovaBorder)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column {
                        Text("Offline Wake Word Gate", fontWeight = FontWeight.SemiBold)
                        Text("Status: ${gateState.name}", fontSize = 12.sp, color = NovaCyan)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { startOfflineGateService() }, enabled = hasMicPerm && samples.size >= 5) { Text("Start") }
                        OutlinedButton(onClick = { context.stopService(Intent(context, OfflineWakeWordService::class.java)) }) { Text("Stop") }
                    }
                }
                if (!batteryExempt) {
                    OutlinedButton(
                        onClick = {
                            context.startActivity(
                                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
                            )
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Allow Unoptimized Battery Usage") }
                }
                Text("Match Strictness: ${"%.2f".format(threshold)}", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Slider(
                    value = threshold,
                    onValueChange = {
                        threshold = it
                        store.setThreshold(it)
                    },
                    valueRange = 0.40f..0.90f
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Easier to open", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Stricter", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        // Collapsible Advanced Calibration & Debug Logs (keeps main UI clean)
        TextButton(onClick = { showAdvanced = !showAdvanced }, modifier = Modifier.fillMaxWidth()) {
            Text(if (showAdvanced) "Hide Advanced Calibration & Debug Logs" else "Show Advanced Calibration & Debug Logs")
        }

        AnimatedVisibility(visible = showAdvanced) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(shape = RoundedCornerShape(16.dp), color = NovaSurface, border = BorderStroke(1.dp, NovaBorder)) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Calibration Tool", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                enabled = !isRecording && samples.isNotEmpty(),
                                onClick = {
                                    scope.launch {
                                        isRecording = true
                                        val pcm = recordSamplePcm(3)
                                        if (pcm != null && pcm.isNotEmpty()) {
                                            val sc = SpeakerMath.cosineSimilarity(SherpaOnnxBridge.extractSpeakerEmbedding(pcm), store.loadAverageEmbedding())
                                            ownerCalScores = ownerCalScores + sc
                                        }
                                        isRecording = false
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            ) { Text("Owner (${ownerCalScores.size})") }
                            OutlinedButton(
                                enabled = !isRecording && samples.isNotEmpty(),
                                onClick = {
                                    scope.launch {
                                        isRecording = true
                                        val pcm = recordSamplePcm(3)
                                        if (pcm != null && pcm.isNotEmpty()) {
                                            val sc = SpeakerMath.cosineSimilarity(SherpaOnnxBridge.extractSpeakerEmbedding(pcm), store.loadAverageEmbedding())
                                            otherCalScores = otherCalScores + sc
                                        }
                                        isRecording = false
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            ) { Text("Other (${otherCalScores.size})") }
                        }
                        if (ownerCalScores.isNotEmpty() && otherCalScores.isNotEmpty()) {
                            Button(
                                onClick = {
                                    val cal = SpeakerMath.calibrateThreshold(ownerCalScores, otherCalScores)
                                    threshold = cal.suggestedThreshold
                                    store.setThreshold(threshold)
                                    calSummary = "Suggested: ${cal.suggestedThreshold} (FAR=${"%.0f".format(cal.falseAcceptRate * 100)}%, FRR=${"%.0f".format(cal.falseRejectRate * 100)}%)"
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Apply Calibrated Threshold") }
                        }
                        if (calSummary.isNotBlank()) Text(calSummary, fontSize = 12.sp, color = NovaGreen)
                        Text(
                            "Security note: High-quality recorded playback of the owner's voice could still pass cosine similarity.",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Surface(shape = RoundedCornerShape(16.dp), color = NovaSurface, border = BorderStroke(1.dp, NovaBorder)) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Scores (${scoreLogs.size}) & API Calls (${routerLogs.size})", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            TextButton(onClick = { scoreLogs = store.loadScoreLogs() }) { Text("Refresh", fontSize = 11.sp) }
                        }
                        scoreLogs.take(8).forEach { log ->
                            Text(
                                "${if (log.accepted) "PASS" else "REJECT"} • score=${"%.2f".format(log.score)} • ${log.eventType}",
                                fontSize = 11.5.sp,
                                color = if (log.accepted) NovaGreen else MaterialTheme.colorScheme.error
                            )
                        }
                        if (routerLogs.isNotEmpty()) HorizontalDivider(color = NovaBorder)
                        routerLogs.takeLast(8).forEach { r ->
                            Text(
                                "${r.role.name} -> ${r.providerId} (${r.latencyMs}ms, ${r.tokens} tok, $${"%.4f".format(r.costUsd)}) ${if (r.success) "OK" else r.note}",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}
