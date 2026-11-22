package org.example.front.pages.photo

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp

@Composable
fun PhotoJudgeScreen(
    userId: Long,
    uiState: PhotoJudgeUiState,
    transientMessage: String?,
    questionPreview: ImageBitmap?,
    answerPreview: ImageBitmap?,
    onIntent: (PhotoJudgeIntent) -> Unit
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
                    OutlinedButton(onClick = { onIntent(PhotoJudgeIntent.Back) }) { Text("返回") }
                    Text("拍照判题", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("UID: $userId", style = MaterialTheme.typography.labelSmall)
                }
            }
        }

        if (!transientMessage.isNullOrBlank()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)
                ) {
                    Text(
                        text = transientMessage,
                        modifier = Modifier.padding(10.dp),
                        color = MaterialTheme.colorScheme.onTertiaryContainer
                    )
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
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = uiState.statusMessage,
                            modifier = Modifier.weight(1f),
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                        if (uiState.isBusy || uiState.isStreaming) {
                            OutlinedButton(
                                onClick = { onIntent(PhotoJudgeIntent.Cancel) }
                            ) { Text("停止") }
                        }
                    }
                }
            }
        }

        when (uiState.step) {
            PhotoJudgeStep.CaptureQuestion -> {
                item {
                    CaptureBlock(
                        title = "1. 拍摄题目",
                        preview = questionPreview,
                        onCapture = {
                            onIntent(PhotoJudgeIntent.CaptureQuestion(fromGallery = false))
                        },
                        onPickFromGallery = {
                            onIntent(PhotoJudgeIntent.CaptureQuestion(fromGallery = true))
                        }
                    )
                }
            }

            PhotoJudgeStep.CropQuestion -> {
                item {
                    CropBlock(
                        title = "2. 调整题目裁剪框",
                        preview = questionPreview,
                        box = uiState.questionCropBox,
                        onBoxChange = { onIntent(PhotoJudgeIntent.UpdateQuestionCrop(it)) },
                        onConfirm = { onIntent(PhotoJudgeIntent.ConfirmQuestionCrop) }
                    )
                }
            }

            PhotoJudgeStep.CaptureAnswer -> {
                item {
                    CaptureBlock(
                        title = "3. 拍摄答案",
                        preview = answerPreview,
                        onCapture = {
                            onIntent(PhotoJudgeIntent.CaptureAnswer(fromGallery = false))
                        },
                        onPickFromGallery = {
                            onIntent(PhotoJudgeIntent.CaptureAnswer(fromGallery = true))
                        }
                    )
                }
                item {
                    OutlinedTextField(
                        modifier = Modifier.fillMaxWidth(),
                        value = uiState.questionText,
                        onValueChange = { onIntent(PhotoJudgeIntent.UpdateQuestionText(it)) },
                        readOnly = uiState.isQuestionOcrLoading,
                        label = { Text("识别题目") },
                        trailingIcon = if (uiState.isQuestionOcrLoading) {
                            {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp
                                )
                            }
                        } else {
                            null
                        },
                        supportingText = if (uiState.isQuestionOcrLoading) {
                            { Text("正在纠正识别文本…") }
                        } else {
                            null
                        }
                    )
                }
                item {
                    OutlinedButton(
                        onClick = { onIntent(PhotoJudgeIntent.SolveQuestionOnly) },
                        enabled = uiState.questionText.isNotBlank() &&
                            !uiState.isQuestionOcrLoading &&
                            !uiState.isBusy
                    ) {
                        Text("只拍题目，直接解题")
                    }
                }
            }

            PhotoJudgeStep.CropAnswer -> {
                item {
                    CropBlock(
                        title = "4. 调整答案裁剪框",
                        preview = answerPreview,
                        box = uiState.answerCropBox,
                        onBoxChange = { onIntent(PhotoJudgeIntent.UpdateAnswerCrop(it)) },
                        onConfirm = { onIntent(PhotoJudgeIntent.ConfirmAnswerCrop) }
                    )
                }
            }

            PhotoJudgeStep.Result -> {
                item {
                    ResultBlock(
                        uiState = uiState,
                        onIntent = onIntent
                    )
                }
            }

            PhotoJudgeStep.ConfirmAnswer -> {
                item {
                    OutlinedTextField(
                        modifier = Modifier.fillMaxWidth(),
                        value = uiState.questionText,
                        onValueChange = { onIntent(PhotoJudgeIntent.UpdateQuestionText(it)) },
                        readOnly = uiState.isQuestionOcrLoading,
                        label = { Text("确认题目文字") },
                        supportingText = {
                            Text(
                                if (uiState.isQuestionOcrLoading) {
                                    "正在识别题目…"
                                } else {
                                    "可直接修改 OCR 错字，确认后再判题"
                                }
                            )
                        }
                    )
                }
                item {
                    OutlinedTextField(
                        modifier = Modifier.fillMaxWidth(),
                        value = uiState.answerText,
                        onValueChange = { onIntent(PhotoJudgeIntent.UpdateAnswerText(it)) },
                        readOnly = uiState.isAnswerOcrLoading,
                        label = { Text("确认答案文字") },
                        supportingText = {
                            Text(
                                if (uiState.isAnswerOcrLoading) {
                                    "正在识别答案…"
                                } else {
                                    "可直接修改手写答案的识别结果"
                                }
                            )
                        }
                    )
                }
                item {
                    Button(
                        onClick = { onIntent(PhotoJudgeIntent.ConfirmRecognizedText) },
                        enabled = uiState.questionText.isNotBlank() &&
                            uiState.answerText.isNotBlank() &&
                            !uiState.isQuestionOcrLoading &&
                            !uiState.isAnswerOcrLoading &&
                            !uiState.isBusy,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("确认文字并开始判题")
                    }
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
    preview: ImageBitmap?,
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
            if (preview != null) {
                CropEditor(
                    preview = preview,
                    box = box,
                    onBoxChange = onBoxChange
                )
                Text(
                    text = "拖动四角调整范围，拖动框内可整体移动",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("未获取到预览图，请返回重拍", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Button(onClick = onConfirm, modifier = Modifier.fillMaxWidth()) { Text("确认裁剪并继续") }
        }
    }
}

@Composable
private fun CropEditor(
    preview: ImageBitmap,
    box: CropBox,
    onBoxChange: (CropBox) -> Unit
) {
    val aspectRatio = remember(preview.width, preview.height) {
        if (preview.height <= 0) 1f else preview.width.toFloat() / preview.height.toFloat()
    }
    val overlayColor = MaterialTheme.colorScheme.scrim.copy(alpha = 0.46f)
    val frameColor = MaterialTheme.colorScheme.primary
    val handleFillColor = MaterialTheme.colorScheme.surface
    val latestBox by rememberUpdatedState(box)
    val latestOnBoxChange by rememberUpdatedState(onBoxChange)
    var activeHandle by remember { mutableStateOf(CropDragHandle.None) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(aspectRatio)
            .clip(RoundedCornerShape(12.dp))
    ) {
        Image(
            bitmap = preview,
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.FillBounds
        )

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { canvasSize = it }
                .pointerInput(canvasSize) {
                    detectDragGestures(
                        onDragStart = { offset ->
                            val width = canvasSize.width.toFloat()
                            val height = canvasSize.height.toFloat()
                            if (width <= 0f || height <= 0f) {
                                activeHandle = CropDragHandle.None
                                return@detectDragGestures
                            }
                            val xRatio = (offset.x / width).coerceIn(0f, 1f)
                            val yRatio = (offset.y / height).coerceIn(0f, 1f)
                            activeHandle = resolveCropDragHandle(latestBox, xRatio, yRatio)
                        },
                        onDragCancel = { activeHandle = CropDragHandle.None },
                        onDragEnd = { activeHandle = CropDragHandle.None },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            if (activeHandle == CropDragHandle.None) return@detectDragGestures
                            val width = canvasSize.width.toFloat()
                            val height = canvasSize.height.toFloat()
                            if (width <= 0f || height <= 0f) return@detectDragGestures
                            val currentBox = latestBox
                            val next = applyCropDragDelta(
                                box = currentBox,
                                handle = activeHandle,
                                dxRatio = dragAmount.x / width,
                                dyRatio = dragAmount.y / height
                            )
                            if (next != currentBox) {
                                latestOnBoxChange(next)
                            }
                        }
                    )
                }
        ) {
            val left = (box.left * size.width).coerceIn(0f, size.width)
            val top = (box.top * size.height).coerceIn(0f, size.height)
            val right = (box.right * size.width).coerceIn(left, size.width)
            val bottom = (box.bottom * size.height).coerceIn(top, size.height)
            val cropWidth = (right - left).coerceAtLeast(0f)
            val cropHeight = (bottom - top).coerceAtLeast(0f)

            if (top > 0f) {
                drawRect(color = overlayColor, topLeft = Offset.Zero, size = Size(size.width, top))
            }
            if (bottom < size.height) {
                drawRect(
                    color = overlayColor,
                    topLeft = Offset(0f, bottom),
                    size = Size(size.width, size.height - bottom)
                )
            }
            if (left > 0f && cropHeight > 0f) {
                drawRect(
                    color = overlayColor,
                    topLeft = Offset(0f, top),
                    size = Size(left, cropHeight)
                )
            }
            if (right < size.width && cropHeight > 0f) {
                drawRect(
                    color = overlayColor,
                    topLeft = Offset(right, top),
                    size = Size(size.width - right, cropHeight)
                )
            }

            drawRect(
                color = frameColor,
                topLeft = Offset(left, top),
                size = Size(cropWidth.coerceAtLeast(1f), cropHeight.coerceAtLeast(1f)),
                style = Stroke(width = 3f)
            )

            val handleRadius = 7.dp.toPx()
            val corners = listOf(
                Offset(left, top),
                Offset(right, top),
                Offset(left, bottom),
                Offset(right, bottom)
            )
            corners.forEach { center ->
                drawCircle(color = handleFillColor, radius = handleRadius, center = center)
                drawCircle(color = frameColor, radius = handleRadius, center = center, style = Stroke(width = 2f))
            }
        }
    }
}

@Composable
private fun ResultBlock(
    uiState: PhotoJudgeUiState,
    onIntent: (PhotoJudgeIntent) -> Unit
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
                if (result.score != null) {
                    Text("得分：${result.score}")
                }
                if (result.isCorrect != null) {
                    Text("判定：${if (result.isCorrect == true) "正确" else "需改进"}")
                } else {
                    Text("模式：解题")
                }
                result.resultSource?.takeIf { it.isNotBlank() }?.let { source ->
                    Text("结果来源：${photoResultSourceLabel(source)}")
                }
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
                OutlinedButton(
                    onClick = { onIntent(PhotoJudgeIntent.RetakeQuestion) },
                    modifier = Modifier.weight(1f)
                ) { Text("重拍题目") }
                OutlinedButton(
                    onClick = { onIntent(PhotoJudgeIntent.RetakeAnswer) },
                    modifier = Modifier.weight(1f)
                ) { Text("重拍答案") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { onIntent(PhotoJudgeIntent.AnalyzeAnother) },
                    modifier = Modifier.weight(1f)
                ) { Text("再来一题") }
                Button(
                    onClick = { onIntent(PhotoJudgeIntent.AddToWrongBook) },
                    modifier = Modifier.weight(1f)
                ) { Text("加入错题本") }
            }
            OutlinedButton(
                onClick = { onIntent(PhotoJudgeIntent.OpenSimilarPractice) },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("相似题练习")
            }
        }
    }
}

private fun photoResultSourceLabel(source: String): String {
    return when (source.trim().uppercase()) {
        "SERVER_AI" -> "服务端 AI"
        "EDGE_MODEL" -> "端侧模型"
        "RULE" -> "规则兜底"
        else -> source
    }
}
