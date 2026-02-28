package com.example.mlkitdemo

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    private val recognizer by lazy {
        TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    }

    override fun onDestroy() {
        recognizer.close()
        super.onDestroy()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContent {
            var sourceBitmap by remember { mutableStateOf<Bitmap?>(null) }
            var croppedBitmap by remember { mutableStateOf<Bitmap?>(null) }
            var resultText by remember { mutableStateOf("请先拍照或选择照片") }
            var pendingCameraUri by remember { mutableStateOf<Uri?>(null) }
            var processing by remember { mutableStateOf(false) }

            var leftFrac by remember { mutableStateOf(0.10f) }
            var topFrac by remember { mutableStateOf(0.10f) }
            var rightFrac by remember { mutableStateOf(0.90f) }
            var bottomFrac by remember { mutableStateOf(0.90f) }

            fun resetCropBox() {
                leftFrac = 0.10f
                topFrac = 0.10f
                rightFrac = 0.90f
                bottomFrac = 0.90f
            }

            val photoPickerLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.PickVisualMedia()
            ) { uri: Uri? ->
                if (uri == null) {
                    resultText = "已取消选择照片"
                    return@rememberLauncherForActivityResult
                }
                val bitmap = decodeBitmapFromUri(uri)
                if (bitmap == null) {
                    resultText = "读取图片失败，请重试"
                    return@rememberLauncherForActivityResult
                }
                sourceBitmap = bitmap
                croppedBitmap = null
                resetCropBox()
                resultText = "已加载图片，请直接拖拽边框裁剪后识别"
                Log.d("MLKIT_DEMO", "gallery image loaded: $uri")
            }

            val takePictureLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.TakePicture()
            ) { success: Boolean ->
                if (!success) {
                    resultText = "拍照取消或失败"
                    return@rememberLauncherForActivityResult
                }
                val uri = pendingCameraUri
                if (uri == null) {
                    resultText = "拍照结果丢失，请重试"
                    return@rememberLauncherForActivityResult
                }
                val bitmap = decodeBitmapFromUri(uri)
                if (bitmap == null) {
                    resultText = "读取拍照图片失败，请重试"
                    return@rememberLauncherForActivityResult
                }
                sourceBitmap = bitmap
                croppedBitmap = null
                resetCropBox()
                resultText = "拍照成功，请直接拖拽边框裁剪后识别"
                Log.d("MLKIT_DEMO", "camera image loaded: $uri")
            }

            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text("手写文本识别（拍照/选图 + 拖拽边框裁剪）")

                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Button(
                                onClick = {
                                    val uri = createTempImageUri()
                                    pendingCameraUri = uri
                                    takePictureLauncher.launch(uri)
                                }
                            ) {
                                Text("拍照")
                            }

                            Button(
                                onClick = {
                                    photoPickerLauncher.launch(
                                        PickVisualMediaRequest(
                                            ActivityResultContracts.PickVisualMedia.ImageOnly
                                        )
                                    )
                                }
                            ) {
                                Text("选择照片")
                            }
                        }

                        val bitmap = sourceBitmap
                        if (bitmap != null) {
                            Text("在下图直接拖动边框/角点进行裁剪（拖框内可整体移动）")
                            DraggableCropImage(
                                bitmap = bitmap,
                                leftFrac = leftFrac,
                                topFrac = topFrac,
                                rightFrac = rightFrac,
                                bottomFrac = bottomFrac,
                                onCropChange = { l, t, r, b ->
                                    leftFrac = l
                                    topFrac = t
                                    rightFrac = r
                                    bottomFrac = b
                                }
                            )

                            Button(
                                enabled = !processing,
                                onClick = {
                                    val cropped = cropBitmap(bitmap, leftFrac, topFrac, rightFrac, bottomFrac)
                                    if (cropped == null) {
                                        resultText = "裁剪区域无效，请调整边框后重试"
                                        return@Button
                                    }
                                    croppedBitmap = cropped
                                    processing = true
                                    resultText = "识别中..."

                                    val inputImage = InputImage.fromBitmap(cropped, 0)
                                    recognizer.process(inputImage)
                                        .addOnSuccessListener { result ->
                                            val text = result.text.trim()
                                            resultText = if (text.isEmpty()) {
                                                "未识别到文字。建议：边框更贴近文字、提高亮度、避免反光。"
                                            } else {
                                                text
                                            }
                                            processing = false
                                            Log.d("MLKIT_DEMO", "text recognition success")
                                        }
                                        .addOnFailureListener { e ->
                                            val detail = "${e.javaClass.simpleName}: ${e.message ?: "unknown"}"
                                            resultText = "识别失败: $detail"
                                            processing = false
                                            Log.e("MLKIT_DEMO", "text recognition failed: $detail", e)
                                        }
                                }
                            ) {
                                Text(if (processing) "识别中..." else "识别裁剪区域")
                            }
                        }

                        croppedBitmap?.let { bitmapResult ->
                            Text("裁剪预览")
                            Image(
                                bitmap = bitmapResult.asImageBitmap(),
                                contentDescription = "cropped preview",
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 240.dp),
                                contentScale = ContentScale.Fit
                            )
                        }

                        Text("识别结果")
                        Text(resultText)
                    }
                }
            }
        }
    }

    private fun createTempImageUri(): Uri {
        val imageDir = File(cacheDir, "camera_images").apply { mkdirs() }
        val imageFile = File(imageDir, "shot_${System.currentTimeMillis()}.jpg")
        return FileProvider.getUriForFile(
            this,
            "$packageName.fileprovider",
            imageFile
        )
    }

    private fun decodeBitmapFromUri(uri: Uri): Bitmap? {
        return try {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            val sample = calculateInSampleSize(opts.outWidth, opts.outHeight, 2048, 2048)
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, decodeOpts) }
        } catch (e: Exception) {
            Log.e("MLKIT_DEMO", "decode bitmap failed", e)
            null
        }
    }

    private fun calculateInSampleSize(
        width: Int,
        height: Int,
        reqWidth: Int,
        reqHeight: Int
    ): Int {
        if (width <= 0 || height <= 0) return 1
        var inSampleSize = 1
        val halfWidth = width / 2
        val halfHeight = height / 2
        while (halfWidth / inSampleSize >= reqWidth && halfHeight / inSampleSize >= reqHeight) {
            inSampleSize *= 2
        }
        return max(1, inSampleSize)
    }

    private fun cropBitmap(
        source: Bitmap,
        leftFrac: Float,
        topFrac: Float,
        rightFrac: Float,
        bottomFrac: Float
    ): Bitmap? {
        val x = (leftFrac * source.width).roundToInt().coerceIn(0, source.width - 1)
        val y = (topFrac * source.height).roundToInt().coerceIn(0, source.height - 1)
        val right = (rightFrac * source.width).roundToInt().coerceIn(x + 1, source.width)
        val bottom = (bottomFrac * source.height).roundToInt().coerceIn(y + 1, source.height)
        val width = right - x
        val height = bottom - y
        if (width <= 1 || height <= 1) return null
        return Bitmap.createBitmap(source, x, y, width, height)
    }
}

private enum class DragHandle {
    NONE,
    MOVE,
    LEFT,
    TOP,
    RIGHT,
    BOTTOM,
    TOP_LEFT,
    TOP_RIGHT,
    BOTTOM_LEFT,
    BOTTOM_RIGHT
}

@Composable
private fun DraggableCropImage(
    bitmap: Bitmap,
    leftFrac: Float,
    topFrac: Float,
    rightFrac: Float,
    bottomFrac: Float,
    onCropChange: (Float, Float, Float, Float) -> Unit
) {
    val maxHeight: Dp = 420.dp
    val density = LocalDensity.current
    var activeHandle by remember { mutableStateOf(DragHandle.NONE) }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF101010))
    ) {
        val containerWidth = maxWidth
        val aspect = bitmap.width.toFloat() / bitmap.height.toFloat()
        val naturalHeight = containerWidth / aspect
        val displayHeight = if (naturalHeight > maxHeight) maxHeight else naturalHeight
        val widthPx = with(density) { containerWidth.toPx() }
        val heightPx = with(density) { displayHeight.toPx() }
        val minSizeFrac = 0.05f
        val handleThresholdPx = with(density) { 24.dp.toPx() }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(displayHeight)
                .pointerInput(leftFrac, topFrac, rightFrac, bottomFrac) {
                    fun detectHandle(x: Float, y: Float): DragHandle {
                        val left = leftFrac * widthPx
                        val top = topFrac * heightPx
                        val right = rightFrac * widthPx
                        val bottom = bottomFrac * heightPx

                        val nearLeft = abs(x - left) <= handleThresholdPx
                        val nearRight = abs(x - right) <= handleThresholdPx
                        val nearTop = abs(y - top) <= handleThresholdPx
                        val nearBottom = abs(y - bottom) <= handleThresholdPx
                        val inside = x in left..right && y in top..bottom

                        return when {
                            nearLeft && nearTop -> DragHandle.TOP_LEFT
                            nearRight && nearTop -> DragHandle.TOP_RIGHT
                            nearLeft && nearBottom -> DragHandle.BOTTOM_LEFT
                            nearRight && nearBottom -> DragHandle.BOTTOM_RIGHT
                            nearLeft && y in (top - handleThresholdPx)..(bottom + handleThresholdPx) -> DragHandle.LEFT
                            nearRight && y in (top - handleThresholdPx)..(bottom + handleThresholdPx) -> DragHandle.RIGHT
                            nearTop && x in (left - handleThresholdPx)..(right + handleThresholdPx) -> DragHandle.TOP
                            nearBottom && x in (left - handleThresholdPx)..(right + handleThresholdPx) -> DragHandle.BOTTOM
                            inside -> DragHandle.MOVE
                            else -> DragHandle.NONE
                        }
                    }

                    detectDragGestures(
                        onDragStart = { offset ->
                            activeHandle = detectHandle(offset.x, offset.y)
                        },
                        onDragEnd = { activeHandle = DragHandle.NONE },
                        onDragCancel = { activeHandle = DragHandle.NONE }
                    ) { change, dragAmount ->
                        change.consume()

                        val dx = if (widthPx > 0f) dragAmount.x / widthPx else 0f
                        val dy = if (heightPx > 0f) dragAmount.y / heightPx else 0f

                        var l = leftFrac
                        var t = topFrac
                        var r = rightFrac
                        var b = bottomFrac

                        when (activeHandle) {
                            DragHandle.LEFT -> l = (l + dx).coerceIn(0f, r - minSizeFrac)
                            DragHandle.RIGHT -> r = (r + dx).coerceIn(l + minSizeFrac, 1f)
                            DragHandle.TOP -> t = (t + dy).coerceIn(0f, b - minSizeFrac)
                            DragHandle.BOTTOM -> b = (b + dy).coerceIn(t + minSizeFrac, 1f)
                            DragHandle.TOP_LEFT -> {
                                l = (l + dx).coerceIn(0f, r - minSizeFrac)
                                t = (t + dy).coerceIn(0f, b - minSizeFrac)
                            }

                            DragHandle.TOP_RIGHT -> {
                                r = (r + dx).coerceIn(l + minSizeFrac, 1f)
                                t = (t + dy).coerceIn(0f, b - minSizeFrac)
                            }

                            DragHandle.BOTTOM_LEFT -> {
                                l = (l + dx).coerceIn(0f, r - minSizeFrac)
                                b = (b + dy).coerceIn(t + minSizeFrac, 1f)
                            }

                            DragHandle.BOTTOM_RIGHT -> {
                                r = (r + dx).coerceIn(l + minSizeFrac, 1f)
                                b = (b + dy).coerceIn(t + minSizeFrac, 1f)
                            }

                            DragHandle.MOVE -> {
                                val boxWidth = r - l
                                val boxHeight = b - t
                                val newL = (l + dx).coerceIn(0f, 1f - boxWidth)
                                val newT = (t + dy).coerceIn(0f, 1f - boxHeight)
                                l = newL
                                t = newT
                                r = newL + boxWidth
                                b = newT + boxHeight
                            }

                            DragHandle.NONE -> Unit
                        }

                        onCropChange(l, t, r, b)
                    }
                }
        ) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = "source",
                modifier = Modifier
                    .fillMaxSize(),
                contentScale = ContentScale.FillBounds
            )

            Canvas(modifier = Modifier.fillMaxSize()) {
                val l = leftFrac * size.width
                val t = topFrac * size.height
                val r = rightFrac * size.width
                val b = bottomFrac * size.height

                drawRect(
                    color = Color(0x88000000),
                    topLeft = Offset(0f, 0f),
                    size = Size(size.width, t)
                )
                drawRect(
                    color = Color(0x88000000),
                    topLeft = Offset(0f, b),
                    size = Size(size.width, size.height - b)
                )
                drawRect(
                    color = Color(0x88000000),
                    topLeft = Offset(0f, t),
                    size = Size(l, b - t)
                )
                drawRect(
                    color = Color(0x88000000),
                    topLeft = Offset(r, t),
                    size = Size(size.width - r, b - t)
                )

                drawRect(
                    color = Color.Yellow,
                    topLeft = Offset(l, t),
                    size = Size(r - l, b - t),
                    style = Stroke(width = 4f)
                )

                drawLine(Color.Yellow, Offset(l, t), Offset(l + 36f, t), strokeWidth = 6f, cap = StrokeCap.Round)
                drawLine(Color.Yellow, Offset(l, t), Offset(l, t + 36f), strokeWidth = 6f, cap = StrokeCap.Round)

                drawLine(Color.Yellow, Offset(r, t), Offset(r - 36f, t), strokeWidth = 6f, cap = StrokeCap.Round)
                drawLine(Color.Yellow, Offset(r, t), Offset(r, t + 36f), strokeWidth = 6f, cap = StrokeCap.Round)

                drawLine(Color.Yellow, Offset(l, b), Offset(l + 36f, b), strokeWidth = 6f, cap = StrokeCap.Round)
                drawLine(Color.Yellow, Offset(l, b), Offset(l, b - 36f), strokeWidth = 6f, cap = StrokeCap.Round)

                drawLine(Color.Yellow, Offset(r, b), Offset(r - 36f, b), strokeWidth = 6f, cap = StrokeCap.Round)
                drawLine(Color.Yellow, Offset(r, b), Offset(r, b - 36f), strokeWidth = 6f, cap = StrokeCap.Round)
            }
        }
    }
}
