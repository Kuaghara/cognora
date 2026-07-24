package com.eduapp.presentation.feature.recite

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun ReciteScreen(state: ReciteState, onIntent: (ReciteIntent) -> Unit) {
    LazyColumn(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Text("背诵检查", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold) }

        // Article selector
        if (state.selectedArticle == null && !state.isLoadingArticles) {
            if (state.articles.isEmpty()) item { Text("暂无背诵文章", Modifier.padding(32.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(state.articles) { article ->
                Card(modifier = Modifier.fillMaxWidth().clickable { onIntent(ReciteIntent.SelectArticle(article)) }, shape = RoundedCornerShape(12.dp)) {
                    Text(article.title, Modifier.padding(16.dp), fontWeight = FontWeight.Bold)
                }
            }
        }

        if (state.selectedArticle != null) {
            item { Text(state.selectedArticle!!.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
            item { Card(shape = RoundedCornerShape(12.dp)) { Text(state.referenceText, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium) } }

            // Recording
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = { onIntent(if (state.isRecording) ReciteIntent.StopRecording else ReciteIntent.StartRecording) }, modifier = Modifier.weight(1f),
                        colors = if (state.isRecording) ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                        else ButtonDefaults.buttonColors()) {
                        Text(if (state.isRecording) "停止录音" else "开始录音")
                    }
                }
            }

            item { OutlinedTextField(state.recognizedText, { onIntent(ReciteIntent.SetRecognizedText(it)) }, label = { Text("识别文本") }, minLines = 3, modifier = Modifier.fillMaxWidth()) }

            item { Button({ onIntent(ReciteIntent.Analyze(0)) }, Modifier.fillMaxWidth(), enabled = !state.isAnalyzing && state.recognizedText.isNotBlank()) { Text(if (state.isAnalyzing) "分析中..." else "提交分析") } }

            // Result
            state.resultAccuracy?.let {
                item {
                    Card(shape = RoundedCornerShape(12.dp), colors = CardDefaults.cardColors(containerColor = if (it >= 0.8) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer)) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("准确率: ${"%.1f".format(it * 100)}%", fontWeight = FontWeight.Bold)
                            if (state.resultMissing.isNotEmpty()) Text("缺少: ${state.resultMissing.joinToString("、")}")
                            if (state.resultWrong.isNotEmpty()) Text("错误: ${state.resultWrong.joinToString("、")}")
                            Text(state.resultSuggestion)
                        }
                    }
                }
            }
        }

        state.error?.let { item { Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) { Text(it, Modifier.padding(16.dp)) } } }
    }
}

private fun Modifier.clickable(onClick: () -> Unit) = then(clickable(onClick = onClick))
