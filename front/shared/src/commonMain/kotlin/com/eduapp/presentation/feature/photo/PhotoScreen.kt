package com.eduapp.presentation.feature.photo

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhotoScreen(state: PhotoState, onIntent: (PhotoIntent) -> Unit) {
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("拍题评判", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)

        OutlinedTextField(
            value = state.questionText,
            onValueChange = { onIntent(PhotoIntent.SetQuestion(it)) },
            label = { Text("题目") },
            minLines = 3,
            modifier = Modifier.fillMaxWidth(),
            enabled = !state.isAnalyzing,
        )
        OutlinedTextField(
            value = state.ocrText,
            onValueChange = { onIntent(PhotoIntent.SetOcrText(it)) },
            label = { Text("OCR 识别文本") },
            minLines = 2,
            modifier = Modifier.fillMaxWidth(),
            enabled = !state.isAnalyzing,
        )
        OutlinedTextField(
            value = state.standardAnswer,
            onValueChange = { onIntent(PhotoIntent.SetStandardAnswer(it)) },
            label = { Text("标准答案 (可选)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            enabled = !state.isAnalyzing,
        )

        // Action buttons
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(
                onClick = { onIntent(PhotoIntent.Analyze(0)) },
                modifier = Modifier.weight(1f),
                enabled = !state.isAnalyzing && state.questionText.isNotBlank(),
            ) {
                if (state.isAnalyzing) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                else Text("开始分析")
            }
            if (state.isAnalyzing) {
                OutlinedButton(onClick = { onIntent(PhotoIntent.CancelAnalysis) }) { Text("取消") }
            }
            OutlinedButton(onClick = { onIntent(PhotoIntent.Reset) }, enabled = !state.isAnalyzing) { Text("清空") }
        }

        // Progress
        if (state.isAnalyzing && state.progressText != null) {
            Card(shape = RoundedCornerShape(12.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(12.dp))
                    Text(state.progressText!!, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }

        // Stream content
        if (state.streamContent.isNotBlank()) {
            Card(shape = RoundedCornerShape(12.dp)) {
                Text(state.streamContent, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
            }
        }

        // Result
        state.result?.let { result ->
            Card(shape = RoundedCornerShape(12.dp), colors = CardDefaults.cardColors(containerColor = if (result.isCorrect) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (result.isCorrect) "✅ 正确" else "❌ 错误 — ${result.errorType}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("得分: ${result.score}", style = MaterialTheme.typography.bodyMedium)
                    result.explanation.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    if (result.knowledgeTags.isNotEmpty()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            result.knowledgeTags.forEach { tag -> Surface(shape = RoundedCornerShape(4.dp), color = MaterialTheme.colorScheme.secondaryContainer) { Text(tag, Modifier.padding(horizontal = 6.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall) } }
                        }
                    }
                }
            }
        }

        // Error
        state.error?.let { error ->
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                Text(error, Modifier.padding(16.dp))
            }
        }
    }
}
