package org.example.front.pages.photo

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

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
    onQuestionTextChange: (String) -> Unit,
    onAnswerTextChange: (String) -> Unit,
    onConfirmQuestionCrop: () -> Unit,
    onConfirmAnswerCrop: () -> Unit,
    onAnalyze: () -> Unit,
    onRetakeQuestion: () -> Unit,
    onRetakeAnswer: () -> Unit,
    onAnalyzeAnother: () -> Unit,
    onAddToWrongBook: () -> Unit,
    onOpenSimilarPractice: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        TopBar(userId = userId, onBack = onBack)

        if (!uiState.errorMessage.isNullOrBlank()) {
            Text(
                text = uiState.errorMessage,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 6.dp)
            )
        }

        when (uiState.step) {
            PhotoJudgeStep.CaptureQuestion -> CaptureStep(
                title = "第一步：拍摄题目",
                description = "已自动打开相机，可重新拍摄或从相册导入",
                status = uiState.statusMessage,
                isBusy = uiState.isBusy,
                onCapture = onCaptureQuestion,
                onPickFromGallery = onPickQuestionFromGallery
            )

            PhotoJudgeStep.CropQuestion -> CropStep(
                title = "第二步：框选题目区域",
                status = uiState.statusMessage,
                isBusy = uiState.isBusy,
                preview = questionPreview,
                cropBox = uiState.questionCropBox,
                onCropBoxChange = onQuestionCropChange,
                onRetake = onRetakeQuestion,
                onConfirm = onConfirmQuestionCrop
            )

            PhotoJudgeStep.CaptureAnswer -> CaptureStep(
                title = "第三步：拍摄手写答案",
                description = "继续拍摄你的作答区域",
                status = uiState.statusMessage,
                isBusy = uiState.isBusy,
                onCapture = onCaptureAnswer,
                onPickFromGallery = onPickAnswerFromGallery
            )

            PhotoJudgeStep.CropAnswer -> CropStep(
                title = "第四步：框选手写答案区域",
                status = uiState.statusMessage,
                isBusy = uiState.isBusy,
                preview = answerPreview,
                cropBox = uiState.answerCropBox,
                onCropBoxChange = onAnswerCropChange,
                onRetake = onRetakeAnswer,
                onConfirm = onConfirmAnswerCrop
            )

            PhotoJudgeStep.Review -> ReviewStep(
                uiState = uiState,
                onQuestionTextChange = onQuestionTextChange,
                onAnswerTextChange = onAnswerTextChange,
                onRetakeQuestion = onRetakeQuestion,
                onRetakeAnswer = onRetakeAnswer,
                onAnalyze = onAnalyze
            )

            PhotoJudgeStep.Result -> ResultStep(
                uiState = uiState,
                onAnalyzeAnother = onAnalyzeAnother,
                onAddToWrongBook = onAddToWrongBook,
                onOpenSimilarPractice = onOpenSimilarPractice
            )
        }
    }
}

@Composable
private fun TopBar(userId: Long, onBack: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(onClick = onBack) { Text("返回") }
            Text("拍照判题", fontWeight = FontWeight.Bold)
            Text("用户 $userId", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun CaptureStep(
    title: String,
    description: String,
    status: String,
    isBusy: Boolean,
    onCapture: () -> Unit,
    onPickFromGallery: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(description, style = MaterialTheme.typography.bodySmall)

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(300.dp)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center
            ) {
                if (isBusy) {
                    CircularProgressIndicator()
                } else {
                    Text(status, textAlign = TextAlign.Center)
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onCapture, enabled = !isBusy) { Text("拍照") }
                OutlinedButton(onClick = onPickFromGallery, enabled = !isBusy) { Text("相册导入") }
            }
        }
    }
}

@Composable
private fun CropStep(
    title: String,
    status: String,
    isBusy: Boolean,
    preview: ImageBitmap?,
    cropBox: CropBox,
    onCropBoxChange: (CropBox) -> Unit,
    onRetake: () -> Unit,
    onConfirm: () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(status, style = MaterialTheme.typography.bodySmall)
            Text("拖动四个边角调整大小，拖动中间按钮可整体移动", style = MaterialTheme.typography.bodySmall)

            if (preview == null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(320.dp)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    contentAlignment = Alignment.Center
                ) {
                    Text("图片加载失败，请重拍")
                }
            } else {
                CropEditor(image = preview, cropBox = cropBox, onCropBoxChange = onCropBoxChange)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onRetake, enabled = !isBusy) { Text("重拍") }
                Button(onClick = onConfirm, enabled = !isBusy) {
                    if (isBusy) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Text("确认框选")
                    }
                }
            }
        }
    }
}

@Composable
private fun CropEditor(
    image: ImageBitmap,
    cropBox: CropBox,
    onCropBoxChange: (CropBox) -> Unit
) {
    var parentSize by remember { mutableStateOf(IntSize.Zero) }
    val imageRect = remember(parentSize, image) { calculateImageRect(parentSize, image) }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(320.dp)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .onSizeChanged { parentSize = it }
    ) {
        Image(
            bitmap = image,
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Fit
        )

        Canvas(modifier = Modifier.fillMaxSize()) {
            val rect = imageRect ?: return@Canvas

            val l = rect.left + cropBox.left * rect.width
            val t = rect.top + cropBox.top * rect.height
            val r = rect.left + cropBox.right * rect.width
            val b = rect.top + cropBox.bottom * rect.height

            val overlay = Color(0x66000000)
            drawRect(color = overlay, topLeft = Offset(rect.left, rect.top), size = Size(rect.width, t - rect.top))
            drawRect(color = overlay, topLeft = Offset(rect.left, t), size = Size(l - rect.left, b - t))
            drawRect(color = overlay, topLeft = Offset(r, t), size = Size(rect.left + rect.width - r, b - t))
            drawRect(color = overlay, topLeft = Offset(rect.left, b), size = Size(rect.width, rect.top + rect.height - b))

            val frameColor = Color(0xFF42A5F5)
            val frameStroke = 3.5f
            val cornerStroke = 8f
            val cornerLength = 26f

            drawRect(
                color = frameColor,
                topLeft = Offset(l, t),
                size = Size(r - l, b - t),
                style = Stroke(width = frameStroke)
            )

            fun drawCorner(x: Float, y: Float, horizontalDirection: Float, verticalDirection: Float) {
                drawLine(
                    color = frameColor,
                    start = Offset(x, y),
                    end = Offset(x + horizontalDirection * cornerLength, y),
                    strokeWidth = cornerStroke
                )
                drawLine(
                    color = frameColor,
                    start = Offset(x, y),
                    end = Offset(x, y + verticalDirection * cornerLength),
                    strokeWidth = cornerStroke
                )
            }

            drawCorner(l, t, 1f, 1f)
            drawCorner(r, t, -1f, 1f)
            drawCorner(l, b, 1f, -1f)
            drawCorner(r, b, -1f, -1f)
        }

        MoveHandle(
            cropBox = cropBox,
            imageRect = imageRect,
            onMove = { dx, dy -> onCropBoxChange(moveCropBox(cropBox, dx, dy)) }
        )

        CornerHandle(cropBox.left, cropBox.top, imageRect) { dx, dy ->
            onCropBoxChange(cropBox.copy(left = cropBox.left + dx, top = cropBox.top + dy).normalized())
        }
        CornerHandle(cropBox.right, cropBox.top, imageRect) { dx, dy ->
            onCropBoxChange(cropBox.copy(right = cropBox.right + dx, top = cropBox.top + dy).normalized())
        }
        CornerHandle(cropBox.left, cropBox.bottom, imageRect) { dx, dy ->
            onCropBoxChange(cropBox.copy(left = cropBox.left + dx, bottom = cropBox.bottom + dy).normalized())
        }
        CornerHandle(cropBox.right, cropBox.bottom, imageRect) { dx, dy ->
            onCropBoxChange(cropBox.copy(right = cropBox.right + dx, bottom = cropBox.bottom + dy).normalized())
        }
    }
}

private data class ImageRect(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float
)

private fun calculateImageRect(parentSize: IntSize, image: ImageBitmap): ImageRect? {
    if (parentSize.width <= 0 || parentSize.height <= 0 || image.width <= 0 || image.height <= 0) return null

    val parentW = parentSize.width.toFloat()
    val parentH = parentSize.height.toFloat()
    val imageRatio = image.width.toFloat() / image.height.toFloat()
    val parentRatio = parentW / parentH

    return if (imageRatio >= parentRatio) {
        val drawW = parentW
        val drawH = drawW / imageRatio
        ImageRect(left = 0f, top = (parentH - drawH) / 2f, width = drawW, height = drawH)
    } else {
        val drawH = parentH
        val drawW = drawH * imageRatio
        ImageRect(left = (parentW - drawW) / 2f, top = 0f, width = drawW, height = drawH)
    }
}

@Composable
private fun MoveHandle(
    cropBox: CropBox,
    imageRect: ImageRect?,
    onMove: (dxRatio: Float, dyRatio: Float) -> Unit
) {
    val rect = imageRect ?: return
    if (rect.width <= 0f || rect.height <= 0f) return

    val centerX = (rect.left + (cropBox.left + cropBox.right) * 0.5f * rect.width).roundToInt()
    val centerY = (rect.top + (cropBox.top + cropBox.bottom) * 0.5f * rect.height).roundToInt()
    val latestOnMove by rememberUpdatedState(onMove)

    Box(
        modifier = Modifier
            .offset { IntOffset(centerX - 28, centerY - 14) }
            .width(56.dp)
            .height(28.dp)
            .background(Color(0xAA1E88E5), RoundedCornerShape(8.dp))
            .border(1.dp, Color.White, RoundedCornerShape(8.dp))
            .pointerInput(rect.width, rect.height) {
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    latestOnMove(dragAmount.x / rect.width, dragAmount.y / rect.height)
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Text("拖动", color = Color.White, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun CornerHandle(
    xRatio: Float,
    yRatio: Float,
    imageRect: ImageRect?,
    onDrag: (dxRatio: Float, dyRatio: Float) -> Unit
) {
    val rect = imageRect ?: return
    val x = (rect.left + xRatio * rect.width).roundToInt()
    val y = (rect.top + yRatio * rect.height).roundToInt()
    val latestOnDrag by rememberUpdatedState(onDrag)
    val touchSize = 42.dp

    Box(
        modifier = Modifier
            .offset { IntOffset(x - 21, y - 21) }
            .size(touchSize)
            .pointerInput(rect.width, rect.height) {
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    latestOnDrag(dragAmount.x / rect.width, dragAmount.y / rect.height)
                }
            }
    )
}

private fun moveCropBox(cropBox: CropBox, dx: Float, dy: Float): CropBox {
    val width = (cropBox.right - cropBox.left).coerceAtLeast(0.05f)
    val height = (cropBox.bottom - cropBox.top).coerceAtLeast(0.05f)
    val newLeft = (cropBox.left + dx).coerceIn(0f, 1f - width)
    val newTop = (cropBox.top + dy).coerceIn(0f, 1f - height)
    return CropBox(
        left = newLeft,
        top = newTop,
        right = (newLeft + width).coerceIn(0f, 1f),
        bottom = (newTop + height).coerceIn(0f, 1f)
    ).normalized()
}

@Composable
private fun ReviewStep(
    uiState: PhotoJudgeUiState,
    onQuestionTextChange: (String) -> Unit,
    onAnswerTextChange: (String) -> Unit,
    onRetakeQuestion: () -> Unit,
    onRetakeAnswer: () -> Unit,
    onAnalyze: () -> Unit
) {
    val isAnyOcrLoading = uiState.isQuestionOcrLoading || uiState.isAnswerOcrLoading
    val canAnalyze = !uiState.isBusy && !isAnyOcrLoading

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 12.dp)
    ) {
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("第五步：确认识别结果", fontWeight = FontWeight.Bold)

                    if (uiState.isQuestionOcrLoading) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Text("题目识别中...", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    if (!uiState.questionOcrError.isNullOrBlank()) {
                        Text(
                            text = uiState.questionOcrError.orEmpty(),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    OutlinedTextField(
                        modifier = Modifier.fillMaxWidth(),
                        value = uiState.questionText,
                        onValueChange = onQuestionTextChange,
                        enabled = !uiState.isBusy && !uiState.isQuestionOcrLoading,
                        label = { Text("题目文本（OCR）") },
                        placeholder = {
                            if (uiState.isQuestionOcrLoading) {
                                Text("正在识别题目...")
                            }
                        },
                        minLines = 3,
                        maxLines = 8
                    )

                    if (uiState.isAnswerOcrLoading) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Text("答案识别中...", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    if (!uiState.answerOcrError.isNullOrBlank()) {
                        Text(
                            text = uiState.answerOcrError.orEmpty(),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    OutlinedTextField(
                        modifier = Modifier.fillMaxWidth(),
                        value = uiState.answerText,
                        onValueChange = onAnswerTextChange,
                        enabled = !uiState.isBusy && !uiState.isAnswerOcrLoading,
                        label = { Text("手写答案（OCR）") },
                        placeholder = {
                            if (uiState.isAnswerOcrLoading) {
                                Text("正在识别答案...")
                            }
                        },
                        minLines = 3,
                        maxLines = 8
                    )

                    Text("标准答案将由 AI 自动求解后参与判题。", style = MaterialTheme.typography.bodySmall)

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onRetakeQuestion, enabled = !uiState.isBusy) { Text("重拍题目") }
                        OutlinedButton(onClick = onRetakeAnswer, enabled = !uiState.isBusy) { Text("重拍答案") }
                    }

                    Button(onClick = onAnalyze, enabled = canAnalyze, modifier = Modifier.fillMaxWidth()) {
                        if (uiState.isBusy) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else if (isAnyOcrLoading) {
                            Text("识别中，请稍候...")
                        } else {
                            Text("第六步：提交 AI 判题")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ResultStep(
    uiState: PhotoJudgeUiState,
    onAnalyzeAnother: () -> Unit,
    onAddToWrongBook: () -> Unit,
    onOpenSimilarPractice: () -> Unit
) {
    val result = uiState.result

    if (result == null) {
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            CircularProgressIndicator()
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 12.dp)
    ) {
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = if (result.isCorrect) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.errorContainer
                    }
                )
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = if (result.isCorrect) "判题结果：正确" else "判题结果：需要订正",
                        fontWeight = FontWeight.Bold
                    )
                    Text("得分：${result.score}")
                    Text("错误类型：${result.errorType}")
                }
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("解析", fontWeight = FontWeight.Bold)
                    Text(result.explanation)
                    Text("知识点：${result.knowledgeTags.joinToString("、")}")
                }
            }
        }

        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(modifier = Modifier.weight(1f), onClick = onAnalyzeAnother) { Text("再拍一题") }
                OutlinedButton(modifier = Modifier.weight(1f), onClick = onAddToWrongBook) { Text("加入错题本") }
            }
        }

        item {
            OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = onOpenSimilarPractice) {
                Text("同类练习")
            }
        }
    }
}
