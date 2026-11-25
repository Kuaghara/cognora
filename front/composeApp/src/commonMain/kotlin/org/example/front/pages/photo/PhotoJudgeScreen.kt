package org.example.front.pages.photo

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material3.TextButton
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
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import org.example.front.model.PhotoAnalyzeResult
import front.composeapp.generated.resources.ic_v10_spark
import front.composeapp.generated.resources.ic_feature_checklist
import front.composeapp.generated.resources.Res
import front.composeapp.generated.resources.ic_feature_photo
import front.composeapp.generated.resources.ic_v10_close
import org.example.front.pages.common.V10AppBar
import org.example.front.pages.common.V10Card
import org.example.front.pages.common.V10IconBadge
import org.example.front.pages.common.V10Pill
import org.example.front.pages.common.V10PrimaryButton
import org.example.front.ui.components.AppButtonVariant
import org.example.front.ui.theme.UiTokens

@Composable
fun PhotoJudgeScreen(
    userId: Long,
    uiState: PhotoJudgeUiState,
    transientMessage: String?,
    questionPreview: ImageBitmap?,
    answerPreview: ImageBitmap?,
    onIntent: (PhotoJudgeIntent) -> Unit
) {
    val isResult = uiState.step == PhotoJudgeStep.Result
    val appBarTitle = if (isResult) {
        if (uiState.result?.mode == "JUDGE") "判题结果" else "解题结果"
    } else {
        "拍照解题"
    }
    val degradedSourceLabel = uiState.result?.resultSource
        ?.trim()
        ?.takeIf { it.isNotBlank() && !it.equals("SERVER_AI", ignoreCase = true) }
        ?.let(::photoResultSourceLabel)
    val appBarSubtitle = if (isResult) {
        if (degradedSourceLabel != null) {
            "降级结果 · $degradedSourceLabel"
        } else {
            if (uiState.result?.mode == "JUDGE") "错因与知识点" else "AI 推导与参考答案"
        }
    } else {
        "先拍题目，解答可选"
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(UiTokens.Colors.background)
    ) {
        V10AppBar(
            title = appBarTitle,
            subtitle = appBarSubtitle,
            actionIcon = Res.drawable.ic_v10_close,
            actionDescription = "关闭",
            onActionClick = { onIntent(PhotoJudgeIntent.Back) },
        )
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                start = UiTokens.Spacing.pageHorizontal,
                top = UiTokens.Spacing.space18,
                end = UiTokens.Spacing.pageHorizontal,
                bottom = UiTokens.Spacing.space24,
            ),
            verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space16),
        ) {
            if (uiState.step != PhotoJudgeStep.Result) {
                item {
                    PhotoSteps(step = uiState.step)
                }
            }
            if (!transientMessage.isNullOrBlank()) {
                item {
                    InlineNotice(
                        text = transientMessage,
                        tone = PhotoNoticeTone.Info,
                    )
                }
            }
            if (!uiState.errorMessage.isNullOrBlank()) {
                item {
                    InlineNotice(
                        text = uiState.errorMessage.orEmpty(),
                        tone = PhotoNoticeTone.Error,
                    )
                }
            } else if (
                uiState.statusMessage.isNotBlank() &&
                uiState.step != PhotoJudgeStep.CaptureQuestion &&
                (uiState.step != PhotoJudgeStep.Result || degradedSourceLabel != null)
            ) {
                item {
                    InlineNotice(
                        text = uiState.statusMessage,
                        tone = PhotoNoticeTone.Info,
                        action = if (uiState.isBusy || uiState.isStreaming) {
                            "停止" to { onIntent(PhotoJudgeIntent.Cancel) }
                        } else {
                            null
                        },
                    )
                }
            }
            when (uiState.step) {
                PhotoJudgeStep.CaptureQuestion -> item {
                    CaptureQuestionPanel(
                        preview = questionPreview,
                        onCapture = {
                            onIntent(PhotoJudgeIntent.CaptureQuestion(fromGallery = false))
                        },
                        onPickFromGallery = {
                            onIntent(PhotoJudgeIntent.CaptureQuestion(fromGallery = true))
                        },
                    )
                }

                PhotoJudgeStep.CropQuestion -> item {
                    CropBlock(
                        title = "调整题目范围",
                        preview = questionPreview,
                        box = uiState.questionCropBox,
                        onBoxChange = { onIntent(PhotoJudgeIntent.UpdateQuestionCrop(it)) },
                        onConfirm = { onIntent(PhotoJudgeIntent.ConfirmQuestionCrop) },
                    )
                }

                PhotoJudgeStep.CaptureAnswer -> {
                    item {
                        RecognizedQuestionCard(
                            text = uiState.questionText,
                            loading = uiState.isQuestionOcrLoading,
                            engine = uiState.questionOcrEngine,
                            onTextChange = {
                                onIntent(PhotoJudgeIntent.UpdateQuestionText(it))
                            },
                        )
                    }
                    item {
                        CaptureAnswerPanel(
                            preview = answerPreview,
                            onCapture = {
                                onIntent(PhotoJudgeIntent.CaptureAnswer(fromGallery = false))
                            },
                            onPickFromGallery = {
                                onIntent(PhotoJudgeIntent.CaptureAnswer(fromGallery = true))
                            },
                            onSkip = { onIntent(PhotoJudgeIntent.SolveQuestionOnly) },
                            skipEnabled = uiState.questionText.isNotBlank() &&
                                !uiState.isQuestionOcrLoading &&
                                !uiState.isBusy,
                        )
                    }
                }

                PhotoJudgeStep.CropAnswer -> item {
                    CropBlock(
                        title = "调整手写解答范围",
                        preview = answerPreview,
                        box = uiState.answerCropBox,
                        onBoxChange = { onIntent(PhotoJudgeIntent.UpdateAnswerCrop(it)) },
                        onConfirm = { onIntent(PhotoJudgeIntent.ConfirmAnswerCrop) },
                    )
                }

                PhotoJudgeStep.ConfirmAnswer -> {
                    item {
                        V10Card(contentPadding = androidx.compose.foundation.layout.PaddingValues(UiTokens.Spacing.space16)) {
                            Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space14)) {
                                Text(
                                    text = "确认识别文字",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = UiTokens.Colors.text,
                                )
                                OutlinedTextField(
                                    modifier = Modifier.fillMaxWidth(),
                                    value = uiState.questionText,
                                    onValueChange = {
                                        onIntent(PhotoJudgeIntent.UpdateQuestionText(it))
                                    },
                                    readOnly = uiState.isQuestionOcrLoading,
                                    label = { Text("题目") },
                                    minLines = 3,
                                    shape = RoundedCornerShape(UiTokens.Radius.control),
                                )
                                if (containsMathMarkup(uiState.questionText)) {
                                    MathPreviewChip(
                                        label = "题目公式预览",
                                        rawText = uiState.questionText
                                    )
                                }
                                OutlinedTextField(
                                    modifier = Modifier.fillMaxWidth(),
                                    value = uiState.answerText,
                                    onValueChange = {
                                        onIntent(PhotoJudgeIntent.UpdateAnswerText(it))
                                    },
                                    readOnly = uiState.isAnswerOcrLoading,
                                    label = { Text("我的解答") },
                                    minLines = 3,
                                    shape = RoundedCornerShape(UiTokens.Radius.control),
                                )
                                if (containsMathMarkup(uiState.answerText)) {
                                    MathPreviewChip(
                                        label = "解答公式预览",
                                        rawText = uiState.answerText
                                    )
                                }
                                V10PrimaryButton(
                                    text = "确认并开始判题",
                                    onClick = {
                                        onIntent(PhotoJudgeIntent.ConfirmRecognizedText)
                                    },
                                    enabled = uiState.questionText.isNotBlank() &&
                                        uiState.answerText.isNotBlank() &&
                                        !uiState.isQuestionOcrLoading &&
                                        !uiState.isAnswerOcrLoading &&
                                        !uiState.isBusy,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                }

                PhotoJudgeStep.Result -> item {
                    ResultBlock(
                        uiState = uiState,
                        onIntent = onIntent,
                    )
                }
            }
        }
    }
}

@Composable
private fun PhotoSteps(step: PhotoJudgeStep) {
    val firstActive = step in setOf(
        PhotoJudgeStep.CaptureQuestion,
        PhotoJudgeStep.CropQuestion,
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StepBadge(index = "1", label = "拍题目", active = firstActive)
        Text("→", color = UiTokens.Colors.hint)
        StepBadge(index = "2", label = "拍解答 · 可选", active = !firstActive)
    }
}

@Composable
private fun StepBadge(index: String, label: String, active: Boolean) {
    Row(
        modifier = Modifier
            .background(
                if (active) UiTokens.Colors.primarySoft else UiTokens.Colors.surface,
                RoundedCornerShape(UiTokens.Radius.pill),
            )
            .padding(
                horizontal = UiTokens.Spacing.space12,
                vertical = UiTokens.Spacing.space8,
            ),
        horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space6),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(UiTokens.Spacing.space18)
                .background(
                    if (active) UiTokens.Colors.primary else UiTokens.Colors.surfaceMuted,
                    RoundedCornerShape(UiTokens.Radius.pill),
                ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = index,
                style = MaterialTheme.typography.labelSmall,
                color = if (active) UiTokens.Colors.onPrimary else UiTokens.Colors.hint,
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = if (active) UiTokens.Colors.primaryStrong else UiTokens.Colors.hint,
        )
    }
}

@Composable
private fun CaptureQuestionPanel(
    preview: ImageBitmap?,
    onCapture: () -> Unit,
    onPickFromGallery: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space16)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(310.dp)
                .background(UiTokens.Colors.camera, RoundedCornerShape(UiTokens.Radius.radius22)),
            contentAlignment = Alignment.Center,
        ) {
            if (preview != null) {
                Image(
                    bitmap = preview,
                    contentDescription = "题目照片",
                    modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(UiTokens.Radius.radius22)),
                    contentScale = ContentScale.Crop,
                )
            } else {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space12),
                ) {
                    V10IconBadge(
                        icon = Res.drawable.ic_feature_photo,
                        contentDescription = null,
                        tint = UiTokens.Colors.camera,
                        background = UiTokens.Colors.cameraText,
                        size = 58.dp,
                    )
                    Text(
                        text = "保持题目完整，避免反光",
                        style = MaterialTheme.typography.bodySmall,
                        color = UiTokens.Colors.cameraText,
                    )
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10),
        ) {
            V10PrimaryButton(
                text = "从相册选择",
                onClick = onPickFromGallery,
                modifier = Modifier.weight(1f),
                variant = AppButtonVariant.SECONDARY,
            )
            V10PrimaryButton(
                text = "拍照识别",
                onClick = onCapture,
                modifier = Modifier.weight(1f),
            )
        }
        V10Card(
            color = UiTokens.Colors.surface,
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                UiTokens.Spacing.space16
            ),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space12),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                V10IconBadge(
                    icon = Res.drawable.ic_feature_photo,
                    contentDescription = null,
                    size = UiTokens.Spacing.space40,
                )
                Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space2)) {
                    Text(
                        text = "只拍题目也能继续",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = UiTokens.Colors.text,
                    )
                    Text(
                        text = "AI 会自行求解；补充解答后再进行判题。",
                        style = MaterialTheme.typography.bodySmall,
                        color = UiTokens.Colors.hint,
                    )
                }
            }
        }
        V10Card(contentPadding = androidx.compose.foundation.layout.PaddingValues(UiTokens.Spacing.space16)) {
            Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10)) {
                Text(
                    text = "拍摄建议",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = UiTokens.Colors.text,
                )
                CaptureTip("题目完整入框，四角不要被裁掉")
                CaptureTip("避免屏幕反光、阴影和手指遮挡")
                CaptureTip("一次只拍一道题，识别会更稳定")
            }
        }
    }
}

@Composable
private fun CaptureTip(text: String) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(5.dp)
                .background(UiTokens.Colors.primary, RoundedCornerShape(UiTokens.Radius.pill))
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = UiTokens.Colors.textSecondary,
        )
    }
}

@Composable
private fun RecognizedQuestionCard(
    text: String,
    loading: Boolean,
    engine: String?,
    onTextChange: (String) -> Unit,
) {
    V10Card(contentPadding = androidx.compose.foundation.layout.PaddingValues(UiTokens.Spacing.space16)) {
        Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "题目已识别",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = UiTokens.Colors.text,
                )
                V10Pill(
                    text = if (loading) "服务端识别中" else ocrEngineLabel(engine),
                    foreground = UiTokens.Colors.success,
                    background = UiTokens.Colors.successSoft,
                )
            }
            OutlinedTextField(
                value = text,
                onValueChange = onTextChange,
                modifier = Modifier.fillMaxWidth(),
                readOnly = loading,
                minLines = 3,
                shape = RoundedCornerShape(UiTokens.Radius.control),
            )
            if (!loading && containsMathMarkup(text)) {
                MathPreviewChip(label = "公式预览", rawText = text)
            }
        }
    }
}

@Composable
private fun MathPreviewChip(label: String, rawText: String) {
    val preview = remember(rawText) { formatMathPreview(rawText) }
    if (preview.isBlank() || preview == rawText.trim()) return
    V10Card(
        color = UiTokens.Colors.surface,
        borderColor = UiTokens.Colors.borderCard,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(UiTokens.Spacing.space12),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space4)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = UiTokens.Colors.hint,
            )
            SelectionContainer {
                Text(
                    text = preview,
                    style = MaterialTheme.typography.bodyMedium,
                    color = UiTokens.Colors.text,
                )
            }
        }
    }
}

private fun ocrEngineLabel(engine: String?): String {
    return when {
        engine.isNullOrBlank() -> "服务端 OCR"
        engine.contains("pix2text", ignoreCase = true) ||
            engine.contains("math", ignoreCase = true) -> "公式增强 OCR"
        else -> "服务端 OCR"
    }
}

@Composable
private fun CaptureAnswerPanel(
    preview: ImageBitmap?,
    onCapture: () -> Unit,
    onPickFromGallery: () -> Unit,
    onSkip: () -> Unit,
    skipEnabled: Boolean,
) {
    V10Card(contentPadding = androidx.compose.foundation.layout.PaddingValues(UiTokens.Spacing.space16)) {
        Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space14)) {
            Text(
                text = "补充我的解答",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = UiTokens.Colors.text,
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(190.dp)
                    .background(
                        UiTokens.Colors.surface,
                        RoundedCornerShape(UiTokens.Radius.radius18),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (preview != null) {
                    Image(
                        bitmap = preview,
                        contentDescription = "手写解答照片",
                        modifier = Modifier.fillMaxSize().clip(
                            RoundedCornerShape(UiTokens.Radius.radius18)
                        ),
                        contentScale = ContentScale.Crop,
                    )
                } else {
                    Text(
                        text = "拍摄手写解答，确保步骤完整、字迹清晰",
                        style = MaterialTheme.typography.bodySmall,
                        color = UiTokens.Colors.hint,
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
            ) {
                V10PrimaryButton(
                    text = "相册",
                    onClick = onPickFromGallery,
                    modifier = Modifier.weight(1f),
                    variant = AppButtonVariant.SECONDARY,
                )
                V10PrimaryButton(
                    text = "拍照并判题",
                    onClick = onCapture,
                    modifier = Modifier.weight(1f),
                )
            }
            V10PrimaryButton(
                text = "跳过，仅保留解题结果",
                onClick = onSkip,
                enabled = skipEnabled,
                modifier = Modifier.fillMaxWidth(),
                variant = AppButtonVariant.TEXT,
            )
        }
    }
}

private enum class PhotoNoticeTone { Info, Error }

@Composable
private fun InlineNotice(
    text: String,
    tone: PhotoNoticeTone,
    action: Pair<String, () -> Unit>? = null,
) {
    val foreground = if (tone == PhotoNoticeTone.Error) {
        UiTokens.Colors.error
    } else {
        UiTokens.Colors.info
    }
    val background = if (tone == PhotoNoticeTone.Error) {
        UiTokens.Colors.errorSoft
    } else {
        UiTokens.Colors.infoSoft
    }
    V10Card(
        color = background,
        borderColor = foreground.copy(alpha = 0.2f),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            horizontal = UiTokens.Spacing.space14,
            vertical = UiTokens.Spacing.space10,
        ),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = text,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = foreground,
            )
            action?.let { (label, onClick) ->
                Text(
                    text = label,
                    modifier = Modifier
                        .clickable(onClick = onClick)
                        .padding(UiTokens.Spacing.space4),
                    style = MaterialTheme.typography.labelMedium,
                    color = UiTokens.Colors.primaryStrong,
                )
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
        shape = RoundedCornerShape(UiTokens.Radius.card),
        colors = CardDefaults.cardColors(containerColor = UiTokens.Colors.background),
        border = androidx.compose.foundation.BorderStroke(
            UiTokens.Sizes.hairline,
            UiTokens.Colors.borderCard
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = UiTokens.Elevation.none)
    ) {
        Column(
            modifier = Modifier.padding(UiTokens.Spacing.space16),
            verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10)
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ResultBlock(
    uiState: PhotoJudgeUiState,
    onIntent: (PhotoJudgeIntent) -> Unit
) {
    val result = uiState.result
    val isWorking = uiState.isBusy || uiState.isStreaming || uiState.isSavingWrongBook

    Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space18)) {
        if (isWorking) {
            ResultProgressCard(uiState)
        }

        if (result != null) {
            ResultHero(result)
            ResultAnswerCard(result)
            ResultAnalysisCard(result)
            ResultCheckCard(result)
            ResultKnowledgeCard(result)
        } else if (!isWorking) {
            ResultEmptyCard()
        }

        if (result == null && uiState.streamDelta.isNotBlank()) {
            val streamText = uiState.streamDelta.trim()
            val looksStructured = streamText.startsWith("{") || streamText.startsWith("[")
            V10Card(
                color = UiTokens.Colors.surface,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    UiTokens.Spacing.space16
                ),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8)) {
                    Text(
                        text = if (looksStructured) "结果未完整返回" else "已生成内容",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = UiTokens.Colors.textSecondary,
                    )
                    Text(
                        text = if (looksStructured) {
                            "AI 已生成内容，但结构化结果未完整返回。可以重试当前分析。"
                        } else {
                            streamText
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = UiTokens.Colors.readerText,
                    )
                }
            }
        }

        if (result != null || (!isWorking && uiState.errorMessage != null)) {
            ResultActions(uiState = uiState, onIntent = onIntent)
        }
    }
}

@Composable
private fun ResultProgressCard(uiState: PhotoJudgeUiState) {
    V10Card(
        color = UiTokens.Colors.primarySoft,
        borderColor = UiTokens.Colors.primary.copy(alpha = 0.18f),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(UiTokens.Spacing.space16),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space12),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(22.dp),
                strokeWidth = 2.dp,
                color = UiTokens.Colors.primary,
            )
            Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space2)) {
                Text(
                    text = if (uiState.isSavingWrongBook) "正在保存到错题本" else "AI 正在分析",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = UiTokens.Colors.primaryStrong,
                )
                Text(
                    text = localizePhotoProgressText(uiState.streamProgress)
                        ?: "结果会实时生成，请稍候。",
                    style = MaterialTheme.typography.bodySmall,
                    color = UiTokens.Colors.hint,
                )
            }
        }
    }
}

@Composable
private fun ResultHero(result: PhotoAnalyzeResult) {
    val correct = result.isCorrect
    val statusTitle = when (correct) {
        true -> "结论正确，过程清晰"
        false -> "结果已分析，还能再完善"
        null -> "题目解析完成"
    }
    val statusLabel = when (correct) {
        true -> "正确"
        false -> "需改进"
        null -> "已完成"
    }
    val statusForeground = when (correct) {
        true -> UiTokens.Colors.primaryStrong
        false -> UiTokens.Colors.warning
        null -> UiTokens.Colors.primaryStrong
    }
    val statusBackground = when (correct) {
        true -> UiTokens.Colors.accent
        false -> UiTokens.Colors.warningSoft
        null -> UiTokens.Colors.accent
    }
    val heroBackground = if (correct == true) {
        UiTokens.Colors.primaryStrong
    } else {
        UiTokens.Colors.darkSurface
    }

    V10Card(
        color = heroBackground,
        borderColor = heroBackground,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(UiTokens.Spacing.space20),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space16)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space12),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                V10IconBadge(
                    icon = Res.drawable.ic_v10_spark,
                    contentDescription = null,
                    tint = UiTokens.Colors.accent,
                    background = UiTokens.Colors.onDarkBorder.copy(alpha = 0.36f),
                    size = UiTokens.Sizes.touchTarget,
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space4),
                ) {
                    Text(
                        text = "分析完成",
                        style = MaterialTheme.typography.labelMedium,
                        color = UiTokens.Colors.accent,
                    )
                    Text(
                        text = statusTitle,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = UiTokens.Colors.darkText,
                    )
                }
                if (result.score != null) {
                    Column(horizontalAlignment = Alignment.End) {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(
                                text = result.score.toString(),
                                style = MaterialTheme.typography.displaySmall,
                                fontWeight = FontWeight.Bold,
                                color = UiTokens.Colors.darkText,
                            )
                            Spacer(modifier = Modifier.width(UiTokens.Spacing.space4))
                            Text(
                                text = "分",
                                style = MaterialTheme.typography.labelMedium,
                                color = UiTokens.Colors.darkMuted,
                                modifier = Modifier.padding(bottom = UiTokens.Spacing.space4),
                            )
                        }
                    }
                } else {
                    V10Pill(
                        text = statusLabel,
                        foreground = statusForeground,
                        background = statusBackground,
                    )
                }
            }

            HorizontalDivider(
                color = UiTokens.Colors.onDarkBorder.copy(alpha = 0.45f),
                thickness = UiTokens.Sizes.hairline,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(UiTokens.Spacing.space6)
                            .background(UiTokens.Colors.accent, RoundedCornerShape(UiTokens.Radius.pill))
                    )
                    Text(
                        text = result.resultSource
                            ?.takeIf { it.isNotBlank() }
                            ?.let(::photoResultSourceLabel)
                            ?: "AI 分析",
                        style = MaterialTheme.typography.labelSmall,
                        color = UiTokens.Colors.darkMuted,
                    )
                }
                Text(
                    text = if (result.mode == "JUDGE") "判题结论" else "解题结论",
                    style = MaterialTheme.typography.labelSmall,
                    color = UiTokens.Colors.onDarkSoft,
                )
            }
        }
    }
}

@Composable
private fun ResultAnswerCard(result: PhotoAnalyzeResult) {
    val answer = result.standardAnswer?.trim().orEmpty()
    if (answer.isBlank()) return
    val formattedAnswer = remember(answer) { formatMathPreview(answer) }

    V10Card(
        color = UiTokens.Colors.primarySoft,
        borderColor = UiTokens.Colors.primary.copy(alpha = 0.18f),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(UiTokens.Spacing.space18),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space12)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                V10IconBadge(
                    icon = Res.drawable.ic_feature_checklist,
                    contentDescription = null,
                    tint = UiTokens.Colors.primaryStrong,
                    background = UiTokens.Colors.background,
                    size = UiTokens.Spacing.space40,
                )
                Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space2)) {
                    Text(
                        text = "参考答案",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = UiTokens.Colors.primaryStrong,
                    )
                    Text(
                        text = if (result.mode == "JUDGE") "标准结论" else "最终结果",
                        style = MaterialTheme.typography.bodySmall,
                        color = UiTokens.Colors.hint,
                    )
                }
            }
            SelectionContainer {
                Text(
                    text = formattedAnswer,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = UiTokens.Colors.primaryStrong,
                )
            }
        }
    }
}

@Composable
private fun ResultAnalysisCard(result: PhotoAnalyzeResult) {
    val analysis = result.analysis?.trim()?.takeIf { it.isNotBlank() }
        ?: result.explanation.trim().takeIf { it.isNotBlank() }
        ?: return
    val formattedAnalysis = remember(analysis) { formatMathPreview(analysis) }

    V10Card(
        contentPadding = androidx.compose.foundation.layout.PaddingValues(UiTokens.Spacing.space18),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space14)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "详细解析",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = UiTokens.Colors.text,
                )
                V10Pill(
                    text = "逐步推导",
                    foreground = UiTokens.Colors.info,
                    background = UiTokens.Colors.infoSoft,
                )
            }
            HorizontalDivider(
                color = UiTokens.Colors.border,
                thickness = UiTokens.Sizes.hairline,
            )
            SelectionContainer {
                Text(
                    text = formattedAnalysis,
                    style = MaterialTheme.typography.bodyLarge,
                    color = UiTokens.Colors.readerText,
                )
            }
        }
    }
}

@Composable
private fun ResultCheckCard(result: PhotoAnalyzeResult) {
    val checkText = result.errorType.trim()
    if (checkText.isBlank() && result.isCorrect == null) return

    val correct = result.isCorrect
    val foreground = when (correct) {
        true -> UiTokens.Colors.success
        false -> UiTokens.Colors.warning
        null -> UiTokens.Colors.info
    }
    val background = when (correct) {
        true -> UiTokens.Colors.successSoft
        false -> UiTokens.Colors.warningSoft
        null -> UiTokens.Colors.infoSoft
    }
    val title = when (correct) {
        true -> "表现不错"
        false -> "需要留意"
        null -> "分析提示"
    }
    val body = checkText.ifBlank {
        if (correct == true) "结论和过程均通过检查，继续保持步骤完整。" else "本次没有发现需要特别说明的问题。"
    }
    val formattedBody = remember(body) { formatMathPreview(body) }

    V10Card(
        color = background,
        borderColor = foreground.copy(alpha = 0.18f),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(UiTokens.Spacing.space16),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space12),
            verticalAlignment = Alignment.Top,
        ) {
            V10IconBadge(
                icon = Res.drawable.ic_v10_spark,
                contentDescription = null,
                tint = foreground,
                background = UiTokens.Colors.background,
                size = UiTokens.Spacing.space40,
            )
            Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space6)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = foreground,
                )
                Text(
                    text = formattedBody,
                    style = MaterialTheme.typography.bodyMedium,
                    color = UiTokens.Colors.readerText,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ResultKnowledgeCard(result: PhotoAnalyzeResult) {
    val tags = result.knowledgeTags
        .map(String::trim)
        .filter(String::isNotBlank)
        .distinct()
        .take(8)
    if (tags.isEmpty()) return

    V10Card(
        contentPadding = androidx.compose.foundation.layout.PaddingValues(UiTokens.Spacing.space16),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space12)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "知识点",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = UiTokens.Colors.text,
                )
                Text(
                    text = "共 ${tags.size} 个",
                    style = MaterialTheme.typography.labelMedium,
                    color = UiTokens.Colors.hint,
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
                verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
            ) {
                tags.forEachIndexed { index, tag ->
                    val colors = when (index % 3) {
                        0 -> UiTokens.Colors.primaryStrong to UiTokens.Colors.primarySoft
                        1 -> UiTokens.Colors.info to UiTokens.Colors.infoSoft
                        else -> UiTokens.Colors.math to UiTokens.Colors.mathSoft
                    }
                    V10Pill(
                        text = tag,
                        foreground = colors.first,
                        background = colors.second,
                    )
                }
            }
        }
    }
}

@Composable
private fun ResultEmptyCard() {
    V10Card(
        color = UiTokens.Colors.surface,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(UiTokens.Spacing.space18),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8)) {
            Text(
                text = "本次没有拿到结构化结果",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = UiTokens.Colors.text,
            )
            Text(
                text = "可以重试当前分析，或重拍题目后再试一次。",
                style = MaterialTheme.typography.bodyMedium,
                color = UiTokens.Colors.textSecondary,
            )
        }
    }
}

@Composable
private fun ResultActions(
    uiState: PhotoJudgeUiState,
    onIntent: (PhotoJudgeIntent) -> Unit
) {
    val result = uiState.result
    val judged = result?.mode == "JUDGE"

    Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10)) {
        HorizontalDivider(
            color = UiTokens.Colors.border,
            thickness = UiTokens.Sizes.hairline,
        )
        Text(
            text = "接下来",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = UiTokens.Colors.textSecondary,
        )
        if (judged) {
            V10PrimaryButton(
                text = if (uiState.isSavingWrongBook) "保存中…" else "保存到错题本",
                onClick = { onIntent(PhotoJudgeIntent.AddToWrongBook) },
                modifier = Modifier.fillMaxWidth(),
                enabled = !uiState.isSavingWrongBook,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
            ) {
                V10PrimaryButton(
                    text = "再来一题",
                    onClick = { onIntent(PhotoJudgeIntent.AnalyzeAnother) },
                    modifier = Modifier.weight(1f),
                    variant = AppButtonVariant.SECONDARY,
                )
                V10PrimaryButton(
                    text = "生成同类练习",
                    onClick = { onIntent(PhotoJudgeIntent.OpenSimilarPractice) },
                    modifier = Modifier.weight(1f),
                    variant = AppButtonVariant.SECONDARY,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
            ) {
                V10PrimaryButton(
                    text = "重拍题目",
                    onClick = { onIntent(PhotoJudgeIntent.RetakeQuestion) },
                    modifier = Modifier.weight(1f),
                    variant = AppButtonVariant.TEXT,
                )
                V10PrimaryButton(
                    text = "重拍答案",
                    onClick = { onIntent(PhotoJudgeIntent.RetakeAnswer) },
                    modifier = Modifier.weight(1f),
                    variant = AppButtonVariant.TEXT,
                )
            }
        } else {
            if (result != null) {
                if (result.judgeSessionId.isNotBlank()) {
                    V10PrimaryButton(
                        text = "追加手写解答判题",
                        onClick = { onIntent(PhotoJudgeIntent.RetakeAnswer) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                V10PrimaryButton(
                    text = if (uiState.isSavingWrongBook) "保存中…" else "保存到错题本",
                    onClick = { onIntent(PhotoJudgeIntent.AddToWrongBook) },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !uiState.isSavingWrongBook,
                    variant = if (result.judgeSessionId.isNotBlank()) {
                        AppButtonVariant.SECONDARY
                    } else {
                        AppButtonVariant.PRIMARY
                    },
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
            ) {
                V10PrimaryButton(
                    text = "再来一题",
                    onClick = { onIntent(PhotoJudgeIntent.AnalyzeAnother) },
                    modifier = Modifier.weight(1f),
                    variant = if (result != null) AppButtonVariant.SECONDARY else AppButtonVariant.PRIMARY,
                )
                V10PrimaryButton(
                    text = "生成同类练习",
                    onClick = { onIntent(PhotoJudgeIntent.OpenSimilarPractice) },
                    modifier = Modifier.weight(1f),
                    variant = AppButtonVariant.SECONDARY,
                )
            }
            V10PrimaryButton(
                text = "重拍题目",
                onClick = { onIntent(PhotoJudgeIntent.RetakeQuestion) },
                modifier = Modifier.fillMaxWidth(),
                variant = AppButtonVariant.TEXT,
            )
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
