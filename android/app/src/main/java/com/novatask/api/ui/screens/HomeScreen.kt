package com.novatask.api.ui.screens

import android.view.SoundEffectConstants
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.novatask.api.ui.NovaUiState
import com.novatask.api.ui.theme.NovaCyan
import com.novatask.api.ui.theme.NovaGreen
import com.novatask.api.ui.theme.NovaSurfaceVariant

@Composable
fun HomeScreen(
    state: NovaUiState,
    onSendGoal: (String) -> Unit,
    onStopAgent: () -> Unit,
    onToggleMute: () -> Unit,
    onVoiceInput: ((String) -> Unit) -> Unit
) {
    val view = LocalView.current
    var input by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(state.liveTranscript) {
        if (state.isListening && state.liveTranscript.isNotBlank()) {
            input = state.liveTranscript
        }
    }

    LaunchedEffect(state.chatMessages.size) {
        if (state.chatMessages.isNotEmpty()) {
            listState.animateScrollToItem(state.chatMessages.lastIndex)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        // Minimal NovaTask header
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(if (state.isConnected) NovaGreen else Color(0xFFF59E0B))
                )
                Text(
                    text = "NovaTask",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = if (state.isAgentRunning) "• RUNNING" else "• READY",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (state.isAgentRunning) NovaCyan else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (state.isAgentRunning) {
                FilledTonalButton(
                    onClick = {
                        view.playSoundEffect(SoundEffectConstants.CLICK)
                        onStopAgent()
                    },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                ) {
                    Icon(Icons.Default.Stop, contentDescription = "Stop", modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Stop", fontSize = 12.sp)
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        // Chat / Live Step Feed
        if (state.chatMessages.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.AutoAwesome,
                        contentDescription = null,
                        tint = NovaCyan,
                        modifier = Modifier.size(36.dp)
                    )
                    Text(
                        text = "How can NovaTask help?",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = state.connectionStatus,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(4.dp))
                    listOf(
                        "Open Calculator and type 9",
                        "Open Settings and check Android version",
                        "Turn on Wi-Fi in Settings"
                    ).forEach { suggestion ->
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = NovaSurfaceVariant,
                            modifier = Modifier
                                .clip(RoundedCornerShape(20.dp))
                                .border(1.dp, NovaCyan.copy(alpha = 0.25f), RoundedCornerShape(20.dp))
                                .clickable {
                                    view.playSoundEffect(SoundEffectConstants.CLICK)
                                    onSendGoal(suggestion)
                                }
                        ) {
                            Text(
                                text = suggestion,
                                fontSize = 13.sp,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
                            )
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(vertical = 8.dp)
            ) {
                items(state.chatMessages, key = { it.id }) { msg ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = if (msg.isUser) Arrangement.End else Arrangement.Start
                    ) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = if (msg.isUser) MaterialTheme.colorScheme.primaryContainer else NovaSurfaceVariant,
                            modifier = Modifier.widthIn(max = 310.dp)
                        ) {
                            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                                if (!msg.isUser && !msg.stepTag.isNullOrBlank()) {
                                    Text(
                                        text = msg.stepTag,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = NovaCyan
                                    )
                                    Spacer(Modifier.height(2.dp))
                                }
                                Text(text = msg.text, fontSize = 14.sp)
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        // Minimal Chatbot Input Bar: Text + Mute + Voice Mic + Send (all with click sound)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                placeholder = {
                    Text(
                        if (state.isListening) "Listening..." else "Ask NovaTask anything...",
                        fontSize = 13.5.sp
                    )
                },
                singleLine = true,
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier.weight(1f)
            )

            IconButton(
                onClick = {
                    view.playSoundEffect(SoundEffectConstants.CLICK)
                    onToggleMute()
                },
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(if (state.isMuted) Color(0xFFEF4444).copy(alpha = 0.2f) else NovaSurfaceVariant)
            ) {
                Icon(
                    imageVector = if (state.isMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                    contentDescription = if (state.isMuted) "Unmute voice" else "Mute voice",
                    tint = if (state.isMuted) Color(0xFFEF4444) else MaterialTheme.colorScheme.onSurface
                )
            }

            IconButton(
                onClick = {
                    view.playSoundEffect(SoundEffectConstants.CLICK)
                    onVoiceInput { spoken ->
                        input = ""
                        onSendGoal(spoken)
                    }
                },
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(if (state.isListening) Color(0xFFEF4444) else NovaSurfaceVariant)
            ) {
                Icon(
                    imageVector = Icons.Default.Mic,
                    contentDescription = "Voice chat",
                    tint = if (state.isListening) Color.White else NovaCyan
                )
            }

            IconButton(
                enabled = input.isNotBlank() && !state.isAgentRunning,
                onClick = {
                    view.playSoundEffect(SoundEffectConstants.CLICK)
                    val goal = input.trim()
                    if (goal.isNotEmpty()) {
                        input = ""
                        onSendGoal(goal)
                    }
                },
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Send,
                    contentDescription = "Send",
                    tint = MaterialTheme.colorScheme.onPrimary
                )
            }
        }
    }
}
