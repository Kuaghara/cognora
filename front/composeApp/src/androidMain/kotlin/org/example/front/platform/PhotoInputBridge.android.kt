package org.example.front.platform

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Looper
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.coroutines.resume
import kotlin.math.roundToInt

actual object PhotoInputBridge {
    actual suspend fun captureByCameraBase64(): Result<String> = runCatching {
        val activity = ActivityHolder.currentActivity ?: error("相机不可用：未获取到 Activity")
        val granted = ensureCameraPermission(activity)
        check(granted) { "未授予相机权限" }

        val (file, uri) = createTempCaptureUri(activity)
        val captured = launchTakePicture(activity, uri)
        check(captured) { "已取消拍照" }

        val base64 = uri.toBase64(activity)
        if (file.exists()) {
            file.delete()
        }
        base64
    }

    actual suspend fun pickImageFromGalleryBase64(): Result<String> = runCatching {
        val activity = ActivityHolder.currentActivity ?: error("相册不可用：未获取到 Activity")
        val uri = launchGetContent(activity) ?: error("已取消相册选择")
        uri.toBase64(activity)
    }

    actual fun decodeBase64ToImageBitmap(base64Image: String): ImageBitmap? {
        return runCatching {
            val bytes = Base64.decode(base64Image, Base64.DEFAULT)
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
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
        val crop = Bitmap.createBitmap(src, l, t, width, height)
        crop.toBase64Lossless()
    }

    private suspend fun launchGetContent(activity: ComponentActivity): Uri? =
        suspendCancellableCoroutine { continuation ->
            val key = "photo_get_${System.nanoTime()}"
            activity.runOnUiThread {
                lateinit var launcher: ActivityResultLauncher<String>
                launcher = activity.activityResultRegistry.register(
                    key,
                    ActivityResultContracts.GetContent()
                ) { uri ->
                    launcher.unregister()
                    if (continuation.isActive) continuation.resume(uri)
                }

                continuation.invokeOnCancellation { launcher.unregister() }
                launcher.launch("image/*")
            }
        }

    private suspend fun launchTakePicture(activity: ComponentActivity, photoUri: Uri): Boolean =
        suspendCancellableCoroutine { continuation ->
            val key = "photo_capture_${System.nanoTime()}"
            activity.runOnUiThread {
                lateinit var launcher: ActivityResultLauncher<Uri>
                launcher = activity.activityResultRegistry.register(
                    key,
                    ActivityResultContracts.TakePicture()
                ) { success ->
                    launcher.unregister()
                    if (continuation.isActive) continuation.resume(success)
                }

                continuation.invokeOnCancellation { launcher.unregister() }
                launcher.launch(photoUri)
            }
        }

    private suspend fun ensureCameraPermission(activity: ComponentActivity): Boolean {
        val granted = ContextCompat.checkSelfPermission(activity, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        if (granted) return true

        return suspendCancellableCoroutine { continuation ->
            val key = "camera_permission_${System.nanoTime()}"
            val block = {
                lateinit var launcher: ActivityResultLauncher<String>
                launcher = activity.activityResultRegistry.register(
                    key,
                    ActivityResultContracts.RequestPermission()
                ) { allow ->
                    launcher.unregister()
                    if (continuation.isActive) continuation.resume(allow)
                }
                continuation.invokeOnCancellation { launcher.unregister() }
                launcher.launch(Manifest.permission.CAMERA)
            }

            if (Looper.myLooper() == Looper.getMainLooper()) block() else activity.runOnUiThread(block)
        }
    }

    private fun Uri.toBase64(activity: ComponentActivity): String {
        val bytes = activity.contentResolver.openInputStream(this)?.use { it.readBytes() }
            ?: error("无法读取所选图片")
        return Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    private fun Bitmap.toBase64Lossless(): String {
        val output = ByteArrayOutputStream()
        // OCR 场景优先保真，避免二次 JPEG 压缩导致文字发糊。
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
            file
        )
        return file to uri
    }
}
