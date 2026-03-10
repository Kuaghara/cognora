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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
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
import org.example.front.model.PhotoAnalyzeResult
import org.example.front.pages.common.LearningUiStyle
import org.example.front.pages.common.learningNoticeCardColors
import org.example.front.pages.common.learningPrimaryCardColors
import org.example.front.pages.common.learningSecondaryCardColors
import org.example.front.pages.common.learningTopCardColors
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
    onConfirmQuestionCrop: () -> Unit,
    onConfirmAnswerCrop: () -> Unit,
    onRetakeQuestion: () -> Unit,
    onRetakeAnswer: () -> Unit,
    onAnalyzeAnother: () -> Unit,
    onAddToWrongBook: () -> Unit,
    onOpenSimilarPractice: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(
                start = LearningUiStyle.pageHorizontalPadding,
                end = LearningUiStyle.pageHorizontalPadding,
                bottom = LearningUiStyle.pageBottomSafePadding
            ),
        verticalArrangement = Arrangement.spacedBy(LearningUiStyle.pageSectionSpacing)
    ) {
        TopBar(userId = userId, onBack = onBack)

        if (!uiState.errorMessage.isNullOrBlank()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(LearningUiStyle.secondaryCardCorner),
                colors = learningNoticeCardColors()
            ) {
                Text(
                    text = uiState.errorMessage,
                    modifier = Modifier.padding(LearningUiStyle.cardInnerPadding),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            when (uiState.step) {
                PhotoJudgeStep.CaptureQuestion -> CaptureStep(
                    modifier = Modifier.fillMaxSize(),
                    title = "第一步：拍摄题目",
                    description = "已自动打开相机，可重新拍摄或从相册导入",
                    status = uiState.statusMessage,
                    isBusy = uiState.isBusy,
                    onCapture = onCaptureQuestion,
                    onPickFromGallery = onPickQuestionFromGallery
                )

                PhotoJudgeStep.CropQuestion -> CropStep(
                    modifier = Modifier.fillMaxSize(),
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
                    modifier = Modifier.fillMaxSize(),
                    title = "第三步：拍摄手写答案",
                    description = "继续拍摄你的作答区域",
                    status = uiState.statusMessage,
                    isBusy = uiState.isBusy,
                    onCapture = onCaptureAnswer,
                    onPickFromGallery = onPickAnswerFromGallery
                )

                PhotoJudgeStep.CropAnswer -> CropStep(
                    modifier = Modifier.fillMaxSize(),
                    title = "第四步：框选手写答案区域",
                    status = uiState.statusMessage,
                    isBusy = uiState.isBusy,
                    preview = answerPreview,
                    cropBox = uiState.answerCropBox,
                    onCropBoxChange = onAnswerCropChange,
                    onRetake = onRetakeAnswer,
                    onConfirm = onConfirmAnswerCrop
                )

                PhotoJudgeStep.Result -> ResultStep(
                    modifier = Modifier.fillMaxSize(),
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

@Composable
private fun TopBar(userId: Long, onBack: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(LearningUiStyle.topCardCorner),
        colors = learningTopCardColors(),
        elevation = CardDefaults.cardElevation(defaultElevation = LearningUiStyle.lowElevation)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(LearningUiStyle.cardInnerPadding),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(
                onClick = onBack,
                modifier = Modifier.height(LearningUiStyle.buttonHeight),
                shape = RoundedCornerShape(LearningUiStyle.buttonCorner)
            ) { Text("返回") }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("拍照解析", fontWeight = FontWeight.Bold)
                Text("步骤化判题流程", style = MaterialTheme.typography.bodySmall)
            }
            Text("用户 $userId", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun CaptureStep(
    modifier: Modifier = Modifier,
    title: String,
    description: String,
    status: String,
    isBusy: Boolean,
    onCapture: () -> Unit,
    onPickFromGallery: () -> Unit
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(LearningUiStyle.primaryCardCorner),
        colors = learningPrimaryCardColors()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(LearningUiStyle.cardInnerPaddingLarge),
            verticalArrangement = Arrangement.spacedBy(LearningUiStyle.pageSectionSpacing)
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(description, style = MaterialTheme.typography.bodySmall)

            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                shape = RoundedCornerShape(LearningUiStyle.secondaryCardCorner),
                colors = learningSecondaryCardColors()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(LearningUiStyle.cardInnerPadding),
                    contentAlignment = Alignment.Center
                ) {
                    if (isBusy) {
                        ProcessingPlaceholder()
                    } else {
                        Text(status, textAlign = TextAlign.Center)
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(LearningUiStyle.sectionSpacing)
            ) {
                Button(
                    modifier = Modifier.weight(1f),
                    onClick = onCapture,
                    enabled = !isBusy,
                    shape = RoundedCornerShape(LearningUiStyle.buttonCorner)
                ) { Text("拍照") }
                OutlinedButton(
                    modifier = Modifier.weight(1f),
                    onClick = onPickFromGallery,
                    enabled = !isBusy,
                    shape = RoundedCornerShape(LearningUiStyle.buttonCorner)
                ) { Text("相册导入") }
            }
        }
    }
}

@Composable
private fun ProcessingPlaceholder() {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(LearningUiStyle.sectionSpacing)
    ) {
        CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
        Text("处理中，请稍候...", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun CropStep(
    modifier: Modifier = Modifier,
    title: String,
    status: String,
    isBusy: Boolean,
    preview: ImageBitmap?,
    cropBox: CropBox,
    onCropBoxChange: (CropBox) -> Unit,
    onRetake: () -> Unit,
    onConfirm: () -> Unit
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(LearningUiStyle.primaryCardCorner),
        colors = learningPrimaryCardColors()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(LearningUiStyle.cardInnerPaddingLarge),
            verticalArrangement = Arrangement.spacedBy(LearningUiStyle.pageSectionSpacing)
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(status, style = MaterialTheme.typography.bodySmall)

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(LearningUiStyle.secondaryCardCorner),
                colors = learningSecondaryCardColors()
            ) {
                Text(
                    text = "拖动四个边角调整大小，拖动中间按钮可整体移动",
                    modifier = Modifier.padding(LearningUiStyle.cardInnerPadding),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                if (preview == null) {
                    Card(
                        modifier = Modifier.fillMaxSize(),
                        shape = RoundedCornerShape(LearningUiStyle.secondaryCardCorner),
                        colors = learningSecondaryCardColors()
                    ) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text("图片加载失败，请重拍")
                        }
                    }
                } else {
                    CropEditor(
                        modifier = Modifier.fillMaxSize(),
                        image = preview,
                        cropBox = cropBox,
                        onCropBoxChange = onCropBoxChange
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(LearningUiStyle.sectionSpacing)
            ) {
                OutlinedButton(
                    modifier = Modifier.weight(1f),
                    onClick = onRetake,
                    enabled = !isBusy,
                    shape = RoundedCornerShape(LearningUiStyle.buttonCorner)
                ) { Text("重拍") }
                Button(
                    modifier = Modifier.weight(1f),
                    onClick = onConfirm,
                    enabled = !isBusy,
                    shape = RoundedCornerShape(LearningUiStyle.buttonCorner)
                ) {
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
    modifier: Modifier = Modifier,
    image: ImageBitmap,
    cropBox: CropBox,
    onCropBoxChange: (CropBox) -> Unit
) {
    var parentSize by remember { mutableStateOf(IntSize.Zero) }
    val imageRect = remember(parentSize, image) { calculateImageRect(parentSize, image) }

    Box(
        modifier = modifier
            .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.48f))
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
                drawLine(color = frameColor, start = Offset(x, y), end = Offset(x + horizontalDirection * cornerLength, y), strokeWidth = cornerStroke)
                drawLine(color = frameColor, start = Offset(x, y), end = Offset(x, y + verticalDirection * cornerLength), strokeWidth = cornerStroke)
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

    Box(
        modifier = Modifier
            .offset { IntOffset(x - 21, y - 21) }
            .size(42.dp)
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
private fun ResultStep(
    modifier: Modifier = Modifier,
    uiState: PhotoJudgeUiState,
    onRetakeQuestion: () -> Unit,
    onRetakeAnswer: () -> Unit,
    onAnalyzeAnother: () -> Unit,
    onAddToWrongBook: () -> Unit,
    onOpenSimilarPractice: () -> Unit
) {
    val result = uiState.result
    val isLoading = uiState.isBusy || uiState.isQuestionOcrLoading || uiState.isAnswerOcrLoading
    val isSavingWrongBook = uiState.isSavingWrongBook

    if (result == null) {
        Card(
            modifier = modifier.fillMaxSize(),
            shape = RoundedCornerShape(LearningUiStyle.primaryCardCorner),
            colors = learningPrimaryCardColors()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(LearningUiStyle.cardInnerPaddingLarge),
                verticalArrangement = Arrangement.spacedBy(LearningUiStyle.pageSectionSpacing)
            ) {
                Text("第五步：自动识别并判题", fontWeight = FontWeight.Bold)
                Text(uiState.statusMessage, style = MaterialTheme.typography.bodySmall)
                if (!uiState.streamProgress.isNullOrBlank()) {
                    Text(
                        text = "阶段：${uiState.streamProgress}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(LearningUiStyle.secondaryCardCorner),
                    colors = learningSecondaryCardColors()
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 18.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        if (isLoading) {
                            ProcessingPlaceholder()
                        } else {
                            Text("等待识别结果")
                        }
                    }
                }

                if (!uiState.questionOcrError.isNullOrBlank()) {
                    Text(uiState.questionOcrError.orEmpty(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                if (!uiState.answerOcrError.isNullOrBlank()) {
                    Text(uiState.answerOcrError.orEmpty(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }

                if (uiState.streamDelta.isNotBlank()) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(LearningUiStyle.secondaryCardCorner),
                        colors = learningSecondaryCardColors()
                    ) {
                        Column(
                            modifier = Modifier.padding(LearningUiStyle.cardInnerPadding),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text("实时解析", fontWeight = FontWeight.SemiBold)
                            Text(uiState.streamDelta)
                        }
                    }
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(LearningUiStyle.sectionSpacing)) {
                    OutlinedButton(
                        modifier = Modifier.weight(1f),
                        onClick = onRetakeQuestion,
                        enabled = !isLoading,
                        shape = RoundedCornerShape(LearningUiStyle.buttonCorner)
                    ) { Text("重拍题目") }
                    OutlinedButton(
                        modifier = Modifier.weight(1f),
                        onClick = onRetakeAnswer,
                        enabled = !isLoading,
                        shape = RoundedCornerShape(LearningUiStyle.buttonCorner)
                    ) { Text("重拍答案") }
                }
            }
        }
        return
    }

    var selectedPanel by rememberSaveable(
        result.isCorrect,
        result.score,
        result.errorType,
        result.explanation
    ) {
        mutableStateOf(PhotoResultPanel.JudgeAndAnswer)
    }

    val standardAnswerText = result.standardAnswer?.trim()?.takeIf { it.isNotBlank() }
        ?: "后端暂未返回独立标准答案，可先参考下方解析。"

    val analysisText = result.analysis?.trim()?.takeIf { it.isNotBlank() } ?: result.explanation

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(LearningUiStyle.pageSectionSpacing),
        contentPadding = PaddingValues(bottom = LearningUiStyle.cardInnerPadding)
    ) {
        item {
            ResultPanelSelector(selectedPanel = selectedPanel, onSelect = { selectedPanel = it })
        }

        item {
            when (selectedPanel) {
                PhotoResultPanel.JudgeAndAnswer -> JudgeAndAnswerCard(
                    result = result,
                    standardAnswerText = standardAnswerText
                )

                PhotoResultPanel.Analysis -> AnalysisCard(
                    result = result,
                    analysisText = analysisText
                )
            }
        }

        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(LearningUiStyle.sectionSpacing)) {
                Button(
                    modifier = Modifier.weight(1f),
                    onClick = onAnalyzeAnother,
                    enabled = !isSavingWrongBook,
                    shape = RoundedCornerShape(LearningUiStyle.buttonCorner)
                ) { Text("再拍一题") }
                OutlinedButton(
                    modifier = Modifier.weight(1f),
                    onClick = onOpenSimilarPractice,
                    enabled = !isSavingWrongBook,
                    shape = RoundedCornerShape(LearningUiStyle.buttonCorner)
                ) { Text("同类练习") }
            }
        }

        if (!result.isCorrect) {
            item {
                OutlinedButton(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onAddToWrongBook,
                    enabled = !isSavingWrongBook,
                    shape = RoundedCornerShape(LearningUiStyle.buttonCorner)
                ) {
                    if (isSavingWrongBook) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(LearningUiStyle.sectionSpacing),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Text("正在清洗并保存...")
                        }
                    } else {
                        Text("加入错题本")
                    }
                }
            }
        }
    }
}

private enum class PhotoResultPanel {
    JudgeAndAnswer,
    Analysis
}

@Composable
private fun ResultPanelSelector(
    selectedPanel: PhotoResultPanel,
    onSelect: (PhotoResultPanel) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(LearningUiStyle.sectionSpacing)
    ) {
        val panels = listOf(
            PhotoResultPanel.JudgeAndAnswer to "判题结果 + 解题答案",
            PhotoResultPanel.Analysis to "解析"
        )
        panels.forEach { (panel, title) ->
            if (selectedPanel == panel) {
                Button(
                    modifier = Modifier.weight(1f),
                    onClick = { onSelect(panel) },
                    shape = RoundedCornerShape(LearningUiStyle.buttonCorner)
                ) {
                    Text(title)
                }
            } else {
                OutlinedButton(
                    modifier = Modifier.weight(1f),
                    onClick = { onSelect(panel) },
                    shape = RoundedCornerShape(LearningUiStyle.buttonCorner)
                ) {
                    Text(title)
                }
            }
        }
    }
}

@Composable
private fun JudgeAndAnswerCard(
    result: PhotoAnalyzeResult,
    standardAnswerText: String
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(LearningUiStyle.primaryCardCorner),
        colors = CardDefaults.cardColors(
            containerColor = if (result.isCorrect) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = LearningUiStyle.subtleAlpha)
            } else {
                MaterialTheme.colorScheme.errorContainer.copy(alpha = LearningUiStyle.subtleAlpha)
            }
        )
    ) {
        Column(
            modifier = Modifier.padding(LearningUiStyle.cardInnerPaddingLarge),
            verticalArrangement = Arrangement.spacedBy(LearningUiStyle.sectionSpacing)
        ) {
            Text(
                text = if (result.isCorrect) "判题结果：正确" else "判题结果：需要订正",
                fontWeight = FontWeight.Bold
            )
            Text("得分：${result.score}  ·  错误类型：${result.errorType}")

            HorizontalDivider()
            Text("解题答案", fontWeight = FontWeight.SemiBold)
            Text(standardAnswerText)

            if (result.knowledgeTags.isNotEmpty()) {
                Text(
                    text = "知识点：${result.knowledgeTags.joinToString("、")}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun AnalysisCard(
    result: PhotoAnalyzeResult,
    analysisText: String
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(LearningUiStyle.primaryCardCorner),
        colors = learningPrimaryCardColors()
    ) {
        Column(
            modifier = Modifier.padding(LearningUiStyle.cardInnerPaddingLarge),
            verticalArrangement = Arrangement.spacedBy(LearningUiStyle.sectionSpacing)
        ) {
            Text("解析", fontWeight = FontWeight.Bold)
            Text(analysisText)
            if (result.knowledgeTags.isNotEmpty()) {
                Text(
                    text = "相关知识点：${result.knowledgeTags.joinToString("、")}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
