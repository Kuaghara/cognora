package com.eduapp.presentation.feature.assistant

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun AssistantScreen(state: AssistantState, onIntent: (AssistantIntent) -> Unit) {
    val listState = rememberLazyListState()
    LaunchedEffect(state.messages.size) { if (state.messages.isNotEmpty()) listState.animateScrollToItem(state.messages.size - 1) }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        // Messages
        LazyColumn(Modifier.weight(1f).padding(horizontal = 12.dp), state = listState, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(state.messages, key = { it.id }) { msg ->
                Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalAlignment = if (msg.role == AssistantRole.User) Alignment.End else Alignment.Start) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = if (msg.role == AssistantRole.User) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.widthIn(max = 340.dp).clickable(enabled = msg.role == AssistantRole.Assistant) { onIntent(AssistantIntent.ToggleTrace(msg.id)) },
                    ) {
                        Column(Modifier.padding(12.dp)) {
                            if (msg.content.isBlank() && state.isStreaming) {
                                Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp); Spacer(Modifier.width(8.dp)); Text("思考中...", style = MaterialTheme.typography.bodySmall) }
                            } else {
                                Text(msg.content.ifBlank { "..." }, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
            }
            if (state.isStreaming) { item { Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp); Spacer(Modifier.width(8.dp)); state.statusMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall) } } } }
            state.fallbackNotice?.let { item { Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) { Text(it, Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall) } } }
        }

        // Input
        Surface(tonalElevation = 4.dp) {
            Row(Modifier.padding(12.dp).navigationBarsPadding(), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    state.inputText, { onIntent(AssistantIntent.InputChanged(it)) }, modifier = Modifier.weight(1f),
                    placeholder = { Text("输入题目或问题...") }, maxLines = 3, singleLine = false,
                    shape = RoundedCornerShape(24.dp),
                )
                Spacer(Modifier.width(8.dp))
                if (state.isStreaming) IconButton({ onIntent(AssistantIntent.CancelStreaming) }) { Text("⏹") }
                else IconButton({ onIntent(AssistantIntent.Send) }, enabled = state.inputText.isNotBlank()) { Text("▶") }
            }
        }
    }
}
