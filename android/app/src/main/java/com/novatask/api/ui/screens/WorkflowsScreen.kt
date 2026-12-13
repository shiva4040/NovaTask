package com.novatask.api.ui.screens

import android.view.SoundEffectConstants
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.novatask.api.data.SavedWorkflow
import com.novatask.api.ui.theme.NovaCyan
import com.novatask.api.ui.theme.NovaGreen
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
            .padding(16.dp)
    ) {
        Text(
            text = "Saved Workflows (${workflows.size})",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "Successful commands are automatically saved here with every executed step.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(14.dp))

        if (workflows.isEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = NovaSurfaceVariant)
            ) {
                Text(
                    text = "No workflows saved yet. Run any command (like \"Open Calculator and type 9\") from Chat to save it automatically.",
                    modifier = Modifier.padding(16.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(workflows, key = { it.id }) { wf ->
                    val expanded = expandedId == wf.id
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = NovaSurfaceVariant),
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
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(wf.goal, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        "${wf.steps.size} steps • ${wf.summary.ifBlank { "Completed" }}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = NovaGreen
                                    )
                                }
                                IconButton(onClick = {
                                    view.playSoundEffect(SoundEffectConstants.CLICK)
                                    onRunWorkflow(wf.goal)
                                }) {
                                    Icon(Icons.Default.PlayArrow, contentDescription = "Re-run", tint = NovaCyan)
                                }
                                IconButton(onClick = {
                                    view.playSoundEffect(SoundEffectConstants.CLICK)
                                    onDeleteWorkflow(wf.id)
                                }) {
                                    Icon(Icons.Default.Delete, contentDescription = "Delete")
                                }
                                Icon(
                                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                    contentDescription = null
                                )
                            }

                            if (expanded) {
                                Spacer(Modifier.height(8.dp))
                                HorizontalDivider()
                                Spacer(Modifier.height(8.dp))
                                wf.steps.forEach { st ->
                                    Text(
                                        text = "${st.step}. [${st.action.uppercase()}] ${st.target.ifBlank { st.text }} → ${st.observation.ifBlank { st.summary }}",
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.padding(vertical = 2.dp)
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
