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
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(UiTokens.Colors.background)
    ) {
        V10AppBar(
            title = "拍照解题",
            subtitle = "先拍题目，解答可选",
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
            item {
                PhotoSteps(step = uiState.step)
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
                uiState.step != PhotoJudgeStep.CaptureQuestion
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
                    text = if (loading) "纠正中" else "RapidOCR",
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
        }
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

@Composable
private fun ResultBlock(
    uiState: PhotoJudgeUiState,
    onIntent: (PhotoJudgeIntent) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space16)) {
        if (uiState.isBusy || uiState.isStreaming || uiState.isSavingWrongBook) {
            V10Card(
                color = UiTokens.Colors.primarySoft,
                borderColor = UiTokens.Colors.primary.copy(alpha = 0.18f),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    UiTokens.Spacing.space16
                ),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = UiTokens.Colors.primary,
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space2)) {
                        Text(
                            text = if (uiState.isSavingWrongBook) {
                                "正在保存到错题本…"
                            } else {
                                "AI 正在判题"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = UiTokens.Colors.primaryStrong,
                        )
                        Text(
                            text = localizePhotoProgressText(uiState.streamProgress)
                                ?: "请稍候，结果会实时显示。",
                            style = MaterialTheme.typography.bodySmall,
                            color = UiTokens.Colors.hint,
                        )
                    }
                }
            }
        }

        uiState.result?.let { result ->
            val correct = result.isCorrect
            V10Card(
                color = UiTokens.Colors.darkSurface,
                borderColor = UiTokens.Colors.darkSurface,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    UiTokens.Spacing.space20
                ),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "判题结果",
                            style = MaterialTheme.typography.labelLarge,
                            color = UiTokens.Colors.darkMuted,
                        )
                        V10Pill(
                            text = when (correct) {
                                true -> "正确"
                                false -> "需改进"
                                null -> "解题完成"
                            },
                            foreground = UiTokens.Colors.accent,
                            background = UiTokens.Colors.darkSurface,
                        )
                    }
                    if (result.score != null) {
                        Text(
                            text = "${result.score} 分",
                            style = MaterialTheme.typography.displaySmall,
                            fontWeight = FontWeight.Bold,
                            color = UiTokens.Colors.darkText,
                        )
                    }
                    Text(
                        text = result.explanation.ifBlank { "已完成本次分析。" },
                        style = MaterialTheme.typography.bodyMedium,
                        color = UiTokens.Colors.darkText,
                    )
                    result.resultSource?.takeIf { it.isNotBlank() }?.let { source ->
                        Text(
                            text = "来源：${photoResultSourceLabel(source)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = UiTokens.Colors.darkMuted,
                        )
                    }
                }
            }

            V10Card(contentPadding = androidx.compose.foundation.layout.PaddingValues(UiTokens.Spacing.space16)) {
                Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space14)) {
                    Text(
                        text = "过程检查",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = UiTokens.Colors.text,
                    )
                    if (result.errorType.isNotBlank()) {
                        Text(
                            text = result.errorType,
                            style = MaterialTheme.typography.bodyMedium,
                            color = UiTokens.Colors.textSecondary,
                        )
                    }
                    if (!result.standardAnswer.isNullOrBlank()) {
                        V10Card(
                            color = UiTokens.Colors.surface,
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                                UiTokens.Spacing.space14
                            ),
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space6)) {
                                Text(
                                    text = "参考思路",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = UiTokens.Colors.primaryStrong,
                                )
                                Text(
                                    text = result.standardAnswer,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = UiTokens.Colors.readerText,
                                )
                            }
                        }
                    }
                }
            }
        }

        if (!uiState.result?.errorType.isNullOrBlank()) {
            V10Card(contentPadding = androidx.compose.foundation.layout.PaddingValues(UiTokens.Spacing.space16)) {
                Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10)) {
                    Text(
                        text = "知识点",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = UiTokens.Colors.text,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space6)) {
                        uiState.result.errorType
                            .split("·", "/", "、")
                            .map { it.trim() }
                            .filter { it.isNotBlank() }
                            .take(3)
                            .forEach { tag ->
                                V10Pill(
                                    text = tag,
                                    foreground = UiTokens.Colors.info,
                                    background = UiTokens.Colors.infoSoft,
                                )
                            }
                    }
                }
            }
        }

        if (uiState.streamDelta.isNotBlank()) {
            V10Card(
                color = UiTokens.Colors.surface,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(UiTokens.Spacing.space16),
            ) {
                Text(
                    text = uiState.streamDelta,
                    style = MaterialTheme.typography.bodyMedium,
                    color = UiTokens.Colors.readerText,
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
        ) {
            V10PrimaryButton(
                text = "重拍题目",
                onClick = { onIntent(PhotoJudgeIntent.RetakeQuestion) },
                modifier = Modifier.weight(1f),
                variant = AppButtonVariant.SECONDARY,
            )
            V10PrimaryButton(
                text = "重拍答案",
                onClick = { onIntent(PhotoJudgeIntent.RetakeAnswer) },
                modifier = Modifier.weight(1f),
                variant = AppButtonVariant.SECONDARY,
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
                variant = AppButtonVariant.SECONDARY,
            )
            V10PrimaryButton(
                text = if (uiState.isSavingWrongBook) "保存中…" else "保存错题",
                onClick = { onIntent(PhotoJudgeIntent.AddToWrongBook) },
                modifier = Modifier.weight(1f),
                enabled = uiState.result != null && !uiState.isSavingWrongBook,
            )
        }
        V10PrimaryButton(
            text = "生成同类练习",
            onClick = { onIntent(PhotoJudgeIntent.OpenSimilarPractice) },
            modifier = Modifier.fillMaxWidth(),
            variant = AppButtonVariant.TEXT,
        )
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
