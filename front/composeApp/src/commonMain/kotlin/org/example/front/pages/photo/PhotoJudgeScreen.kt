package org.example.front.pages.photo

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun PhotoJudgeScreen(
    userId: Long,
    uiState: PhotoJudgeUiState,
    questionPreview: ImageBitmap?,
    answerPreview: ImageBitmap?,
    onBack: () -> Unit,
    onCaptureQuestion: () -> Unit,
    onPickQuestionFromGallery: () -> Unit,
    onCaptureAnswer: () -> Unit,
    onPickAnswerFromGallery: () -> Unit,
    onQuestionCropChange: (CropBox) -> Unit,
    onAnswerCropChange: (CropBox) -> Unit,
    onConfirmQuestionCrop: () -> Unit,
    onConfirmAnswerCrop: () -> Unit,
    onRetakeQuestion: () -> Unit,
    onRetakeAnswer: () -> Unit,
    onAnalyzeAnother: () -> Unit,
    onAddToWrongBook: () -> Unit,
    onOpenSimilarPractice: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(onClick = onBack) { Text("返回") }
                    Text("拍照判题", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("UID: $userId", style = MaterialTheme.typography.labelSmall)
                }
            }
        }

        item {
            if (!uiState.errorMessage.isNullOrBlank()) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
                ) {
                    Text(
                        text = uiState.errorMessage.orEmpty(),
                        modifier = Modifier.padding(10.dp),
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
            } else if (uiState.statusMessage.isNotBlank()) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
                ) {
                    Text(
                        text = uiState.statusMessage,
                        modifier = Modifier.padding(10.dp),
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
            }
        }

        when (uiState.step) {
            PhotoJudgeStep.CaptureQuestion -> {
                item {
                    CaptureBlock(
                        title = "1. 拍摄题目",
                        preview = questionPreview,
                        onCapture = onCaptureQuestion,
                        onPickFromGallery = onPickQuestionFromGallery
                    )
                }
            }

            PhotoJudgeStep.CropQuestion -> {
                item {
                    CropBlock(
                        title = "2. 调整题目裁剪框",
                        box = uiState.questionCropBox,
                        onBoxChange = onQuestionCropChange,
                        onConfirm = onConfirmQuestionCrop
                    )
                }
            }

            PhotoJudgeStep.CaptureAnswer -> {
                item {
                    CaptureBlock(
                        title = "3. 拍摄答案",
                        preview = answerPreview,
                        onCapture = onCaptureAnswer,
                        onPickFromGallery = onPickAnswerFromGallery
                    )
                }
                item {
                    OutlinedTextField(
                        modifier = Modifier.fillMaxWidth(),
                        value = uiState.questionText,
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("识别题目") }
                    )
                }
            }

            PhotoJudgeStep.CropAnswer -> {
                item {
                    CropBlock(
                        title = "4. 调整答案裁剪框",
                        box = uiState.answerCropBox,
                        onBoxChange = onAnswerCropChange,
                        onConfirm = onConfirmAnswerCrop
                    )
                }
            }

            PhotoJudgeStep.Result -> {
                item {
                    ResultBlock(
                        uiState = uiState,
                        onRetakeQuestion = onRetakeQuestion,
                        onRetakeAnswer = onRetakeAnswer,
                        onAnalyzeAnother = onAnalyzeAnother,
                        onAddToWrongBook = onAddToWrongBook,
                        onOpenSimilarPractice = onOpenSimilarPractice
                    )
                }
            }
        }
    }
}

@Composable
private fun CaptureBlock(
    title: String,
    preview: ImageBitmap?,
    onCapture: () -> Unit,
    onPickFromGallery: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            if (preview != null) {
                Image(
                    bitmap = preview,
                    contentDescription = null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp),
                    contentScale = ContentScale.Crop
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("尚未选择图片", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onCapture, modifier = Modifier.weight(1f)) { Text("拍照") }
                OutlinedButton(onClick = onPickFromGallery, modifier = Modifier.weight(1f)) { Text("相册") }
            }
        }
    }
}

@Composable
private fun CropBlock(
    title: String,
    box: CropBox,
    onBoxChange: (CropBox) -> Unit,
    onConfirm: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(
                text = "left=${box.left.format2()} top=${box.top.format2()} right=${box.right.format2()} bottom=${box.bottom.format2()}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { onBoxChange(box.copy(left = (box.left - 0.03f).coerceAtLeast(0f))) },
                    modifier = Modifier.weight(1f)
                ) { Text("左-") }
                OutlinedButton(
                    onClick = { onBoxChange(box.copy(right = (box.right + 0.03f).coerceAtMost(1f))) },
                    modifier = Modifier.weight(1f)
                ) { Text("右+") }
            }
            Button(onClick = onConfirm, modifier = Modifier.fillMaxWidth()) { Text("确认裁剪并继续") }
        }
    }
}

@Composable
private fun ResultBlock(
    uiState: PhotoJudgeUiState,
    onRetakeQuestion: () -> Unit,
    onRetakeAnswer: () -> Unit,
    onAnalyzeAnother: () -> Unit,
    onAddToWrongBook: () -> Unit,
    onOpenSimilarPractice: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("判题结果", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            if (uiState.isBusy || uiState.isStreaming || uiState.isSavingWrongBook) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text(uiState.streamProgress ?: "处理中...")
                }
            }
            uiState.result?.let { result ->
                Text("得分：${result.score}")
                Text("判定：${if (result.isCorrect) "正确" else "需改进"}")
                Text("错误类型：${result.errorType}")
                Text("讲解：${result.explanation}")
                if (!result.standardAnswer.isNullOrBlank()) {
                    Text("参考答案：${result.standardAnswer}")
                }
            }
            if (uiState.streamDelta.isNotBlank()) {
                Text("流式内容：${uiState.streamDelta}")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onRetakeQuestion, modifier = Modifier.weight(1f)) { Text("重拍题目") }
                OutlinedButton(onClick = onRetakeAnswer, modifier = Modifier.weight(1f)) { Text("重拍答案") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onAnalyzeAnother, modifier = Modifier.weight(1f)) { Text("再来一题") }
                Button(onClick = onAddToWrongBook, modifier = Modifier.weight(1f)) { Text("加入错题本") }
            }
            OutlinedButton(onClick = onOpenSimilarPractice, modifier = Modifier.fillMaxWidth()) {
                Text("相似题练习")
            }
        }
    }
}

private fun Float.format2(): String = ((this * 100).toInt() / 100f).toString()
