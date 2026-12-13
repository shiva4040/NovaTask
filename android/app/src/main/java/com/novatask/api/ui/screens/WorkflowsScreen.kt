package com.novatask.api.ui.screens

import android.view.SoundEffectConstants
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.novatask.api.data.SavedWorkflow
import com.novatask.api.ui.theme.NovaAccent
import com.novatask.api.ui.theme.NovaBorder
import com.novatask.api.ui.theme.NovaCyan
import com.novatask.api.ui.theme.NovaGreen
import com.novatask.api.ui.theme.NovaSurface
import com.novatask.api.ui.theme.NovaSurfaceVariant

@Composable
fun WorkflowsScreen(
    workflows: List<SavedWorkflow>,
    onRunWorkflow: (String) -> Unit,
    onDeleteWorkflow: (String) -> Unit
) {
    val view = LocalView.current
    var expandedId by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "Workflows",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Verified, concise automations ready for 1-tap replay",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = NovaSurfaceVariant,
                border = BorderStroke(1.dp, NovaBorder)
            ) {
                Text(
                    text = "${workflows.size}",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = NovaCyan,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
        }

        Spacer(Modifier.height(16.dp))

        if (workflows.isEmpty()) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = NovaSurface,
                border = BorderStroke(1.dp, NovaBorder)
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.AccountTree,
                        contentDescription = null,
                        tint = NovaCyan,
                        modifier = Modifier.size(30.dp)
                    )
                    Text("No saved workflows yet", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    Text(
                        text = "Completed tasks are automatically verified and saved here for instant reuse.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(workflows, key = { it.id }) { wf ->
                    val expanded = expandedId == wf.id
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = NovaSurface,
                        border = BorderStroke(1.dp, if (expanded) NovaAccent.copy(alpha = 0.5f) else NovaBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                view.playSoundEffect(SoundEffectConstants.CLICK)
                                expandedId = if (expanded) null else wf.id
                            }
                    ) {
                        Column(Modifier.padding(14.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = wf.goal,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 14.5.sp,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = "${wf.steps.size} steps • ${wf.summary.ifBlank { "Verified" }}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = NovaGreen,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                FilledTonalIconButton(
                                    onClick = {
                                        view.playSoundEffect(SoundEffectConstants.CLICK)
                                        onRunWorkflow(wf.goal)
                                    },
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(Icons.Default.PlayArrow, contentDescription = "Run workflow", tint = NovaCyan, modifier = Modifier.size(18.dp))
                                }
                                IconButton(
                                    onClick = {
                                        view.playSoundEffect(SoundEffectConstants.CLICK)
                                        onDeleteWorkflow(wf.id)
                                    },
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Icon(Icons.Default.DeleteOutline, contentDescription = "Delete", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                                }
                                Icon(
                                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }

                            if (expanded) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(vertical = 10.dp),
                                    color = NovaBorder
                                )
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    wf.steps.forEachIndexed { idx, step ->
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            verticalAlignment = Alignment.Top
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(20.dp)
                                                    .clip(CircleShape)
                                                    .background(NovaSurfaceVariant),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text("${idx + 1}", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = NovaCyan)
                                            }
                                            Column {
                                                Text(
                                                    text = "${step.action.uppercase()} ${step.target.ifBlank { step.text }}",
                                                    fontSize = 12.5.sp,
                                                    fontWeight = FontWeight.Medium
                                                )
                                                if (step.thought.isNotBlank()) {
                                                    Text(
                                                        text = step.thought,
                                                        fontSize = 11.5.sp,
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
            }
        }
    }
}
