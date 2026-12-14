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
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.novatask.api.ai.RouterCallLog
import com.novatask.api.ui.theme.NovaBorder
import com.novatask.api.ui.theme.NovaCyan
import com.novatask.api.ui.theme.NovaGreen
import com.novatask.api.ui.theme.NovaSurface
import com.novatask.api.voicegate.EncryptedVoiceprintStore
import com.novatask.api.voicegate.OfflineWakeWordService
import com.novatask.api.voicegate.SherpaOnnxBridge
import com.novatask.api.voicegate.SpeakerMath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val ENROLLMENT_CONDITIONS = listOf(
    "1. Quiet room — say \"Hey Nova\" + 2 short sentences",
    "2. Noisy room — say \"Hey Nova\" + a command",
    "3. Near the phone — normal speaking voice",
    "4. Arm's length away — clear speaking voice",
    "5. Soft or tired voice — natural relaxed tone"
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
    var enrollStatus by remember { mutableStateOf("Ready for offline enrollment") }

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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Offline Voice Gate & Debug", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            TextButton(onClick = onBack) { Text("Back") }
        }

        // Permissions & Background Service Card
        Surface(shape = RoundedCornerShape(16.dp), color = NovaSurface, border = BorderStroke(1.dp, NovaBorder)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Offline Wake Word Service (${gateState.name})", fontWeight = FontWeight.SemiBold, color = NovaCyan)
                Text(
                    "• RECORD_AUDIO + Microphone Foreground Service: keeps \"Hey Nova\" & \"Nova disconnect\" listening 100% offline.\n" +
                        "• Battery Optimization Exemption: prevents Android from killing the low-power VAD listener.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = if (SherpaOnnxBridge.hasBundledModels(context))
                        "Sherpa-ONNX models detected in assets/sherpa/."
                    else
                        "Using on-device spectral VAD + embedding engine (bundle .onnx files in assets/sherpa/ for full Sherpa-ONNX accuracy).",
                    fontSize = 11.5.sp,
                    color = MaterialTheme.colorScheme.secondary
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            val svcIntent = Intent(context, OfflineWakeWordService::class.java)
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                context.startForegroundService(svcIntent)
                            } else {
                                context.startService(svcIntent)
                            }
                        },
                        enabled = hasMicPerm && samples.size >= 5,
                        modifier = Modifier.weight(1f)
                    ) { Text("Start Gate") }
                    OutlinedButton(
                        onClick = { context.stopService(Intent(context, OfflineWakeWordService::class.java)) },
                        modifier = Modifier.weight(1f)
                    ) { Text("Stop Gate") }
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
            }
        }

        // 5-Sample Owner Enrollment Card
        Surface(shape = RoundedCornerShape(16.dp), color = NovaSurface, border = BorderStroke(1.dp, NovaBorder)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val progress = (samples.size.coerceAtMost(5) / 5f)
                Text("Owner Voice Enrollment (${samples.size}/5 samples)", fontWeight = FontWeight.SemiBold)
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                val nextPrompt = ENROLLMENT_CONDITIONS.getOrElse(samples.size) { "Optional extra sample — say \"Hey Nova\" + free sentence" }
                Text(nextPrompt, style = MaterialTheme.typography.bodySmall, color = NovaCyan)
                Text(enrollStatus, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        enabled = !isRecording && hasMicPerm,
                        onClick = {
                            scope.launch {
                                isRecording = true
                                enrollStatus = "Recording 5 seconds... speak now"
                                val pcm = recordSamplePcm(5)
                                if (pcm != null && pcm.isNotEmpty()) {
                                    val emb = SherpaOnnxBridge.extractSpeakerEmbedding(pcm)
                                    samples = store.addSample(nextPrompt.take(28), emb)
                                    enrollStatus = "Sample ${samples.size} encrypted & saved (raw audio discarded)."
                                } else {
                                    enrollStatus = "Microphone unavailable."
                                }
                                isRecording = false
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text(if (samples.size < 5) "Record Sample ${samples.size + 1}" else "Add Sample") }

                    OutlinedButton(
                        enabled = !isRecording && samples.isNotEmpty(),
                        onClick = {
                            store.deleteVoiceprint()
                            samples = emptyList()
                            enrollStatus = "Voiceprint deleted."
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("Delete / Re-enroll") }
                }
            }
        }

        // Threshold Slider & Calibration Tool
        Surface(shape = RoundedCornerShape(16.dp), color = NovaSurface, border = BorderStroke(1.dp, NovaBorder)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Verification Threshold: ${"%.2f".format(threshold)}", fontWeight = FontWeight.SemiBold)
                Slider(
                    value = threshold,
                    onValueChange = {
                        threshold = it
                        store.setThreshold(it)
                    },
                    valueRange = 0.40f..0.90f
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Easier to open (0.40)", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Stricter (0.90)", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                HorizontalDivider(color = NovaBorder)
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
                    "Security note: Voice verification reduces unauthorized wake-ups, but a high-quality recording of the owner's voice played back could still fool cosine similarity.",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Debug Logs: Voice Verification & Multi-API Router Cost
        Surface(shape = RoundedCornerShape(16.dp), color = NovaSurface, border = BorderStroke(1.dp, NovaBorder)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Debug: Scores (${scoreLogs.size}) & API Calls (${routerLogs.size})", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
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
