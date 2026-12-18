package com.novatask.api.ui.screens

import android.view.SoundEffectConstants
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.novatask.api.ui.NovaUiState
import com.novatask.api.ui.theme.NovaAccent
import com.novatask.api.ui.theme.NovaBorder
import com.novatask.api.ui.theme.NovaCyan
import com.novatask.api.ui.theme.NovaGreen
import com.novatask.api.ui.theme.NovaSurface
import com.novatask.api.ui.theme.NovaSurfaceVariant
import kotlinx.coroutines.launch

@Composable
fun HomeScreen(
    state: NovaUiState,
    onSendGoal: (String) -> Unit,
    onStopAgent: () -> Unit,
    onToggleMute: () -> Unit,
    onVoiceInput: ((String) -> Unit) -> Unit,
    onNewChat: () -> Unit,
    onSelectSession: (String) -> Unit,
    onDeleteSession: (String) -> Unit,
    onToggleVision: (Boolean) -> Unit
) {
    val view = LocalView.current
    var input by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val drawerScope = rememberCoroutineScope()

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

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = NovaSurface,
                modifier = Modifier.width(296.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "NOVATASK",
                            fontWeight = FontWeight.Black,
                            letterSpacing = 1.1.sp,
                            fontSize = 16.sp,
                            color = NovaCyan
                        )
                        FilledTonalButton(
                            onClick = {
                                view.playSoundEffect(SoundEffectConstants.CLICK)
                                onNewChat()
                                drawerScope.launch { drawerState.close() }
                            },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                        ) {
                            Icon(Icons.Default.Add, contentDescription = "New Chat", modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("New Chat", fontSize = 12.sp)
                        }
                    }

                    HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                    Text(
                        text = "Chat History",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (state.chatSessions.isEmpty()) {
                            item {
                                Text(
                                    text = "No previous chats yet. Start a conversation!",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(vertical = 8.dp)
                                )
                            }
                        } else {
                            items(state.chatSessions, key = { it.id }) { session ->
                                val isSelected = session.id == state.currentSessionId
                                Surface(
                                    onClick = {
                                        view.playSoundEffect(SoundEffectConstants.CLICK)
                                        onSelectSession(session.id)
                                        drawerScope.launch { drawerState.close() }
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (isSelected) NovaCyan.copy(alpha = 0.14f) else Color.Transparent,
                                    border = if (isSelected) BorderStroke(1.dp, NovaCyan.copy(alpha = 0.45f)) else null
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 10.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.ChatBubbleOutline,
                                            contentDescription = null,
                                            tint = if (isSelected) NovaCyan else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(15.dp)
                                        )
                                        Text(
                                            text = session.title,
                                            fontSize = 13.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.weight(1f)
                                        )
                                        IconButton(
                                            onClick = {
                                                view.playSoundEffect(SoundEffectConstants.CLICK)
                                                onDeleteSession(session.id)
                                            },
                                            modifier = Modifier.size(24.dp)
                                        ) {
                                            Icon(
                                                Icons.Default.DeleteOutline,
                                                contentDescription = "Delete chat",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(15.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            Icons.Default.Extension,
                            contentDescription = null,
                            tint = NovaCyan,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = "Plugins & Capabilities",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0xFF131A33)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Vision Screen Context", fontSize = 12.5.sp)
                                Switch(
                                    checked = state.settings.sendScreenshots,
                                    onCheckedChange = {
                                        view.playSoundEffect(SoundEffectConstants.CLICK)
                                        onToggleVision(it)
                                    }
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Voice Commentary", fontSize = 12.5.sp)
                                Switch(
                                    checked = !state.isMuted,
                                    onCheckedChange = {
                                        view.playSoundEffect(SoundEffectConstants.CLICK)
                                        onToggleMute()
                                    }
                                )
                            }
                            Text(
                                text = "Active: Accessibility UI Tree • Aurora Orb • Verified Workflows",
                                fontSize = 10.5.sp,
                                color = NovaCyan.copy(alpha = 0.85f)
                            )
                        }
                    }
                }
            }
        }
    ) {
    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            // Clean minimalist header with badge
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IconButton(
                        onClick = {
                            view.playSoundEffect(SoundEffectConstants.CLICK)
                            drawerScope.launch { drawerState.open() }
                        },
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Menu,
                            contentDescription = "Chat History & Plugins",
                            tint = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Text(
                        text = "NOVATASK",
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = 1.2.sp,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Box(
                        modifier = Modifier
                            .border(1.dp, NovaCyan.copy(alpha = 0.55f), RoundedCornerShape(4.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = if (state.isAgentRunning) "RUNNING" else "AGENT",
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.8.sp,
                            color = NovaCyan
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (state.isAgentRunning) {
                        FilledTonalButton(
                            onClick = {
                                view.playSoundEffect(SoundEffectConstants.CLICK)
                                onStopAgent()
                            },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                        ) {
                            Icon(Icons.Default.Stop, contentDescription = "Stop", modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Stop", fontSize = 12.sp)
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(if (state.isConnected) NovaGreen else Color(0xFFF59E0B))
                        )
                    }
                    IconButton(
                        onClick = {
                            view.playSoundEffect(SoundEffectConstants.CLICK)
                            onNewChat()
                        },
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = "New Chat",
                            tint = NovaCyan,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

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
                        Text(
                            text = "AGENT DESK • LIVE",
                            fontSize = 10.5.sp,
                            letterSpacing = 1.6.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "NOVATASK",
                            fontSize = 34.sp,
                            fontWeight = FontWeight.Black,
                            letterSpacing = 1.5.sp,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Spacer(Modifier.height(6.dp))
                        listOf(
                            "Open Calculator and type 9",
                            "Open Settings and check Android version",
                            "Turn on Wi-Fi in Settings"
                        ).forEach { suggestion ->
                            Surface(
                                shape = RoundedCornerShape(24.dp),
                                color = Color(0xFF11172E),
                                modifier = Modifier
                                    .shadow(4.dp, RoundedCornerShape(24.dp))
                                    .clip(RoundedCornerShape(24.dp))
                                    .border(1.dp, NovaCyan.copy(alpha = 0.4f), RoundedCornerShape(24.dp))
                                    .clickable {
                                        view.playSoundEffect(SoundEffectConstants.CLICK)
                                        onSendGoal(suggestion)
                                    }
                            ) {
                                Text(
                                    text = suggestion,
                                    fontSize = 13.sp,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp)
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
                    contentPadding = PaddingValues(vertical = 10.dp)
                ) {
                    items(state.chatMessages, key = { it.id }) { msg ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = if (msg.isUser) Arrangement.End else Arrangement.Start
                        ) {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = if (msg.isUser) MaterialTheme.colorScheme.primaryContainer else NovaSurface,
                                border = BorderStroke(
                                    1.dp,
                                    if (msg.isUser) NovaAccent.copy(alpha = 0.35f) else NovaBorder
                                ),
                                modifier = Modifier.widthIn(max = 310.dp)
                            ) {
                                Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                                    if (!msg.isUser && !msg.stepTag.isNullOrBlank()) {
                                        Text(
                                            text = msg.stepTag,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            letterSpacing = 0.6.sp,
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

            // Recent interaction history chips for 1-tap reuse above input bar
            val recentHistory = (
                state.chatMessages.filter { it.isUser }.map { it.text.trim() } +
                    state.savedWorkflows.map { it.goal.trim() }
                ).filter {
                it.isNotBlank() && it.lowercase() !in setOf("stop", "cancel", "ruko")
            }.distinct().takeLast(3).reversed()
            if (recentHistory.isNotEmpty()) {
                val chipView = androidx.compose.ui.platform.LocalView.current
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    recentHistory.forEach { item ->
                        Surface(
                            onClick = {
                                chipView.playSoundEffect(SoundEffectConstants.CLICK)
                                onSendGoal(item)
                            },
                            enabled = !state.isAgentRunning,
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                            border = BorderStroke(
                                1.dp,
                                MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
                            )
                        ) {
                            Text(
                                text = item,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }

            // Crisp outlined capsule input bar with clear button spacing & dynamic glow
            val isConversing = state.isListening || state.voiceModeActive || state.isAgentRunning
            Column(modifier = Modifier.fillMaxWidth()) {
                Surface(
                    shape = RoundedCornerShape(28.dp),
                    color = NovaSurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .shadow(
                            elevation = if (isConversing) 16.dp else 4.dp,
                            shape = RoundedCornerShape(28.dp),
                            ambientColor = if (isConversing) NovaAccent else Color.Black,
                            spotColor = if (isConversing) NovaCyan else Color.Black
                        )
                        .border(
                            width = if (isConversing) 1.4.dp else 1.dp,
                            color = if (isConversing) NovaAccent.copy(alpha = 0.85f) else NovaBorder,
                            shape = RoundedCornerShape(28.dp)
                        )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 18.dp, end = 8.dp, top = 7.dp, bottom = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            if (input.isEmpty()) {
                                Text(
                                    text = when {
                                        state.isMuted -> "Muted (tap unmute)"
                                        state.isListening -> "Listening..."
                                        else -> "Ask NovaTask anything"
                                    },
                                    fontSize = 14.5.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            BasicTextField(
                                value = input,
                                onValueChange = { input = it },
                                singleLine = true,
                                textStyle = TextStyle(
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontSize = 14.5.sp
                                ),
                                cursorBrush = SolidColor(NovaCyan),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        AnimatedVisibility(
                            visible = state.voiceModeActive || state.isListening,
                            enter = fadeIn(),
                            exit = fadeOut()
                        ) {
                            IconButton(
                                onClick = {
                                    view.playSoundEffect(SoundEffectConstants.CLICK)
                                    onToggleMute()
                                },
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .background(if (state.isMuted) Color(0xFFEF4444).copy(alpha = 0.22f) else NovaSurfaceVariant)
                                    .border(1.dp, if (state.isMuted) Color(0xFFEF4444).copy(alpha = 0.5f) else NovaBorder, CircleShape)
                            ) {
                                Icon(
                                    imageVector = if (state.isMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.Default.MicOff,
                                    contentDescription = if (state.isMuted) "Unmute voice" else "Mute voice",
                                    tint = if (state.isMuted) Color(0xFFEF4444) else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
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
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(if (state.voiceModeActive || state.isListening) Color(0xFFEF4444) else NovaSurfaceVariant)
                                .border(1.dp, if (state.voiceModeActive || state.isListening) Color(0xFFEF4444) else NovaBorder, CircleShape)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Mic,
                                contentDescription = "Voice chat",
                                tint = if (state.voiceModeActive || state.isListening) Color.White else NovaCyan,
                                modifier = Modifier.size(18.dp)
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
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(if (input.isNotBlank()) NovaAccent else NovaSurfaceVariant)
                                .border(1.dp, if (input.isNotBlank()) NovaAccent else NovaBorder, CircleShape)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Send,
                                contentDescription = "Send",
                                tint = if (input.isNotBlank()) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
                // Subtle ambient light/shadow bar below input when conversing
                AnimatedVisibility(visible = isConversing, enter = fadeIn(), exit = fadeOut()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 28.dp, vertical = 3.dp)
                            .height(3.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(
                                Brush.horizontalGradient(
                                    colors = listOf(
                                        Color.Transparent,
                                        NovaCyan.copy(alpha = 0.75f),
                                        Color(0xFF8B5CF6).copy(alpha = 0.85f),
                                        Color.Transparent
                                    )
                                )
                            )
                    )
                }
            }
        }
    }
    }
}
