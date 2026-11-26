package org.example.front.platform

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.coroutines.resume
import kotlin.math.roundToInt

actual object PhotoInputBridge {
    private const val TAG = "PhotoInputBridge"
    private const val CAPTURE_KEY = "photo_input_take_picture"
    private const val CONTENT_KEY = "photo_input_get_content"
    private const val PERMISSION_KEY = "photo_input_camera_permission"
    private const val PREVIEW_MAX_EDGE = 1600

    private data class Host(
        val owner: ComponentActivity,
        val takePicture: ActivityResultLauncher<Uri>,
        val getContent: ActivityResultLauncher<String>,
        val requestPermission: ActivityResultLauncher<String>,
    )

    private data class PendingCapture(
        val output: File,
        val result: CompletableDeferred<Boolean>,
    )

    private val lock = Any()
    private var host: Host? = null
    private var pendingCapture: PendingCapture? = null
    private var pendingContent: CompletableDeferred<Uri?>? = null
    private var pendingPermission: CompletableDeferred<Boolean>? = null

    /**
     * Must be called from Activity.onCreate, before the activity reaches STARTED.
     * Activity Result launchers are lifecycle-owned objects and cannot be registered
     * safely each time the camera button is pressed.
     */
    fun install(activity: ComponentActivity) {
        val registry = activity.activityResultRegistry
        val takePicture = registry.register(
            CAPTURE_KEY,
            ActivityResultContracts.TakePicture(),
        ) { success -> completeCapture(success) }
        val getContent = registry.register(
            CONTENT_KEY,
            ActivityResultContracts.GetContent(),
        ) { uri ->
            val pending = synchronized(lock) {
                pendingContent?.also { pendingContent = null }
            }
            pending?.complete(uri)
        }
        val requestPermission = registry.register(
            PERMISSION_KEY,
            ActivityResultContracts.RequestPermission(),
        ) { granted ->
            val pending = synchronized(lock) {
                pendingPermission?.also { pendingPermission = null }
            }
            pending?.complete(granted)
        }

        synchronized(lock) {
            host = Host(
                owner = activity,
                takePicture = takePicture,
                getContent = getContent,
                requestPermission = requestPermission,
            )
        }
        Log.d(TAG, "photo activity-result launchers installed")
    }

    fun detach(activity: ComponentActivity) {
        synchronized(lock) {
            if (host?.owner === activity) {
                host = null
            }
        }
    }
    /**
     * Some OEM camera implementations return RESULT_OK without delivering the
     * Activity Result callback. Once the host resumes, the output file is the
     * authoritative signal that the photo was actually captured.
     */

    fun onHostResumed() {
        val pending = synchronized(lock) { pendingCapture }
        if (pending == null) return
        Handler(Looper.getMainLooper()).postDelayed({
            val written = pending.output.exists() && pending.output.length() > 0L
            val current = synchronized(lock) {
                pendingCapture?.takeIf { it === pending }?.also {
                    pendingCapture = null
                }
            }
            if (current != null) {
                Log.d(TAG, "capture resumed, outputWritten=$written")
                current.result.complete(written)
            }
        }, 350L)
    }

    actual suspend fun captureByCameraBase64(): Result<String> = runCatching {
        val activity = ActivityHolder.currentActivity ?: error("相机不可用：未获取到 Activity")
        val granted = ensureCameraPermission(activity)
        check(granted) { "未授予相机权限" }

        val (output, uri) = createTempCaptureUri(activity)
        try {
            val captured = launchTakePicture(activity, output, uri)
            check(captured) { "已取消拍照" }
            check(output.exists() && output.length() > 0L) { "相机未生成照片" }
            uri.toBase64(activity)
        } finally {
            output.delete()
        }
    }

    actual suspend fun pickImageFromGalleryBase64(): Result<String> = runCatching {
        val activity = ActivityHolder.currentActivity ?: error("相册不可用：未获取到 Activity")
        val uri = launchGetContent(activity) ?: error("已取消相册选择")
        uri.toBase64(activity)
    }

    actual fun decodeBase64ToImageBitmap(base64Image: String): ImageBitmap? {
        return runCatching {
            val bytes = Base64.decode(base64Image, Base64.DEFAULT)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)

            var sampleSize = 1
            while (
                bounds.outWidth / sampleSize > PREVIEW_MAX_EDGE ||
                bounds.outHeight / sampleSize > PREVIEW_MAX_EDGE
            ) {
                sampleSize *= 2
            }
            val options = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
            }
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                ?: return null
            bitmap.asImageBitmap()
        }.getOrNull()
    }

    actual suspend fun cropBase64(
        base64Image: String,
        leftRatio: Float,
        topRatio: Float,
        rightRatio: Float,
        bottomRatio: Float
    ): Result<String> = runCatching {
        val bytes = Base64.decode(base64Image, Base64.DEFAULT)
        val src = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: error("无法解析原图")

        val l = (leftRatio.coerceIn(0f, 1f) * src.width).roundToInt().coerceIn(0, src.width - 2)
        val t = (topRatio.coerceIn(0f, 1f) * src.height).roundToInt().coerceIn(0, src.height - 2)
        val r = (rightRatio.coerceIn(0f, 1f) * src.width).roundToInt().coerceIn(l + 1, src.width)
        val b = (bottomRatio.coerceIn(0f, 1f) * src.height).roundToInt().coerceIn(t + 1, src.height)

        val width = (r - l).coerceAtLeast(1)
        val height = (b - t).coerceAtLeast(1)
        Bitmap.createBitmap(src, l, t, width, height).toBase64Lossless()
    }

    private suspend fun launchGetContent(activity: ComponentActivity): Uri? {
        val launcher = synchronized(lock) { host?.getContent }
            ?: error("图片选择器尚未初始化")
        val pending = CompletableDeferred<Uri?>()
        synchronized(lock) {
            check(pendingContent == null) { "已有图片选择任务正在进行" }
            pendingContent = pending
        }
        return try {
            withContext(Dispatchers.Main.immediate) {
                launcher.launch("image/*")
            }
            pending.await()
        } finally {
            synchronized(lock) {
                if (pendingContent === pending) {
                    pendingContent = null
                }
            }
        }
    }

    private suspend fun launchTakePicture(
        activity: ComponentActivity,
        output: File,
        photoUri: Uri,
    ): Boolean {
        val launcher = synchronized(lock) { host?.takePicture }
            ?: error("相机组件尚未初始化")
        val pending = PendingCapture(
            output = output,
            result = CompletableDeferred(),
        )
        synchronized(lock) {
            check(pendingCapture == null) { "已有拍照任务正在进行" }
            pendingCapture = pending
        }
        return try {
            withContext(Dispatchers.Main.immediate) {
                launcher.launch(photoUri)
            }
            pending.result.await()
        } finally {
            synchronized(lock) {
                if (pendingCapture === pending) {
                    pendingCapture = null
                }
            }
        }
    }

    private suspend fun ensureCameraPermission(activity: ComponentActivity): Boolean {
        val granted = ContextCompat.checkSelfPermission(
            activity,
            Manifest.permission.CAMERA,
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) return true

        val launcher = synchronized(lock) { host?.requestPermission }
            ?: error("相机权限组件尚未初始化")
        val pending = CompletableDeferred<Boolean>()
        synchronized(lock) {
            check(pendingPermission == null) { "已有相机权限请求正在进行" }
            pendingPermission = pending
        }
        return try {
            withContext(Dispatchers.Main.immediate) {
                launcher.launch(Manifest.permission.CAMERA)
            }
            pending.await()
        } finally {
            synchronized(lock) {
                if (pendingPermission === pending) {
                    pendingPermission = null
                }
            }
        }
    }

    private fun completeCapture(callbackSuccess: Boolean) {
        val pending = synchronized(lock) {
            pendingCapture?.also { pendingCapture = null }
        } ?: return
        val outputWritten = pending.output.exists() && pending.output.length() > 0L
        Log.d(
            TAG,
            "capture callback success=$callbackSuccess outputWritten=$outputWritten",
        )
        pending.result.complete(callbackSuccess || outputWritten)
    }

    private fun Uri.toBase64(activity: ComponentActivity): String {
        val bytes = activity.contentResolver.openInputStream(this)?.use { it.readBytes() }
            ?: error("无法读取所选图片")
        return Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    private fun Bitmap.toBase64Lossless(): String {
        val output = ByteArrayOutputStream()
        // 文字识别场景优先保真，避免二次有损压缩导致文字发糊。
        val ok = compress(Bitmap.CompressFormat.PNG, 100, output)
        check(ok) { "图片压缩失败" }
        return Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP)
    }

    private fun createTempCaptureUri(activity: ComponentActivity): Pair<File, Uri> {
        val dir = File(activity.cacheDir, "camera")
        if (!dir.exists()) {
            dir.mkdirs()
        }
        val file = File(dir, "capture_${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(
            activity,
            "${activity.packageName}.fileprovider",
            file,
        )
        return file to uri
    }

    actual suspend fun recognizeTextOffline(base64Image: String): Result<String> =
        withContext(Dispatchers.Default) {
            runCatching {
                val bytes = Base64.decode(base64Image, Base64.DEFAULT)
                val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    ?: error("无法解码待识别图片")
                val inputImage = InputImage.fromBitmap(bitmap, 0)
                val recognizer = TextRecognition.getClient(
                    ChineseTextRecognizerOptions.Builder().build()
                )
                try {
                    suspendCancellableCoroutine<String> { continuation ->
                        recognizer.process(inputImage)
                            .addOnSuccessListener { visionText ->
                                if (continuation.isActive) {
                                    continuation.resume(visionText.text.trim())
                                }
                            }
                            .addOnFailureListener { error ->
                                if (continuation.isActive) {
                                    continuation.resumeWith(Result.failure(error))
                                }
                            }
                    }
                } finally {
                    runCatching { recognizer.close() }
                }
            }
        }
}

