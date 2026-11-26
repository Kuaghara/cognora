@file:OptIn(BetaInteropApi::class, ExperimentalEncodingApi::class, ExperimentalForeignApi::class)

package org.example.front.platform

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.useContents
import kotlinx.coroutines.suspendCancellableCoroutine
import org.jetbrains.skia.Image
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.CGImageCreateWithImageInRect
import platform.Foundation.NSData
import platform.Foundation.create
import platform.UIKit.UIImage
import platform.UIKit.UIImagePickerController
import platform.UIKit.UIImagePickerControllerDelegateProtocol
import platform.UIKit.UIImagePickerControllerOriginalImage
import platform.UIKit.UIImagePickerControllerSourceType
import platform.UIKit.UIImagePNGRepresentation
import platform.UIKit.UINavigationControllerDelegateProtocol
import platform.UIKit.UIViewController
import platform.UIKit.UIApplication
import platform.darwin.NSObject
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import platform.posix.memcpy
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.math.roundToInt

actual object PhotoInputBridge {
    private var activeDelegate: ImagePickerDelegate? = null

    actual suspend fun captureByCameraBase64(): Result<String> = pickImage(
        sourceType = UIImagePickerControllerSourceType.UIImagePickerControllerSourceTypeCamera,
        unavailableMessage = "当前设备不可使用相机",
    )

    actual suspend fun pickImageFromGalleryBase64(): Result<String> = pickImage(
        sourceType = UIImagePickerControllerSourceType.UIImagePickerControllerSourceTypePhotoLibrary,
        unavailableMessage = "当前设备不可访问相册",
    )

    actual fun decodeBase64ToImageBitmap(base64Image: String): ImageBitmap? =
        runCatching {
            Image.makeFromEncoded(Base64.decode(base64Image)).toComposeImageBitmap()
        }.getOrNull()

    actual suspend fun cropBase64(
        base64Image: String,
        leftRatio: Float,
        topRatio: Float,
        rightRatio: Float,
        bottomRatio: Float,
    ): Result<String> = runCatching {
        val image = UIImage(data = Base64.decode(base64Image).toNSData())
        val size = image.size
        val width = size.useContents { width }
        val height = size.useContents { height }
        val left = (leftRatio.coerceIn(0f, 1f) * width).roundToInt()
            .coerceIn(0, width.toInt() - 2)
        val top = (topRatio.coerceIn(0f, 1f) * height).roundToInt()
            .coerceIn(0, height.toInt() - 2)
        val right = (rightRatio.coerceIn(0f, 1f) * width).roundToInt()
            .coerceIn(left + 1, width.toInt())
        val bottom = (bottomRatio.coerceIn(0f, 1f) * height).roundToInt()
            .coerceIn(top + 1, height.toInt())
        val source = image.CGImage ?: error("无法读取原图")
        val cropped = CGImageCreateWithImageInRect(
            source,
            CGRectMake(
                left.toDouble(),
                top.toDouble(),
                (right - left).toDouble(),
                (bottom - top).toDouble(),
            ),
        ) ?: error("图片裁剪失败")
        val output = UIImage.imageWithCGImage(cropped)
        (UIImagePNGRepresentation(output) ?: error("图片编码失败")).toByteArray().base64()
    }

    actual suspend fun recognizeTextOffline(base64Image: String): Result<String> =
        Result.failure(UnsupportedOperationException("当前平台暂不支持离线识图"))

    private suspend fun pickImage(
        sourceType: UIImagePickerControllerSourceType,
        unavailableMessage: String,
    ): Result<String> = runCatching {
        check(UIImagePickerController.isSourceTypeAvailable(sourceType)) {
            unavailableMessage
        }
        suspendCancellableCoroutine { continuation ->
            dispatch_async(dispatch_get_main_queue()) {
                val picker = UIImagePickerController().apply {
                    this.sourceType = sourceType
                    allowsEditing = false
                }
                val delegate = ImagePickerDelegate { result ->
                    activeDelegate = null
                    if (continuation.isActive) {
                        continuation.resumeWith(result)
                    }
                }
                activeDelegate = delegate
                picker.delegate = delegate
                continuation.invokeOnCancellation {
                    dispatch_async(dispatch_get_main_queue()) {
                        picker.dismissViewControllerAnimated(true, completion = null)
                        activeDelegate = null
                    }
                }
                topViewController().presentViewController(
                    picker,
                    animated = true,
                    completion = null,
                )
            }
        }
    }
}

private class ImagePickerDelegate(
    private val completion: (Result<String>) -> Unit,
) : NSObject(),
    UIImagePickerControllerDelegateProtocol,
    UINavigationControllerDelegateProtocol {
    override fun imagePickerController(
        picker: UIImagePickerController,
        didFinishPickingMediaWithInfo: Map<Any?, *>,
    ) {
        val image = didFinishPickingMediaWithInfo[UIImagePickerControllerOriginalImage] as? UIImage
        picker.dismissViewControllerAnimated(true, completion = null)
        if (image == null) {
            completion(Result.failure(IllegalStateException("无法读取所选图片")))
            return
        }
        runCatching {
            (UIImagePNGRepresentation(image) ?: error("图片编码失败")).toByteArray().base64()
        }.fold(
            onSuccess = { completion(Result.success(it)) },
            onFailure = { completion(Result.failure(it)) },
        )
    }

    override fun imagePickerControllerDidCancel(picker: UIImagePickerController) {
        picker.dismissViewControllerAnimated(true, completion = null)
        completion(Result.failure(IllegalStateException("已取消图片选择")))
    }
}

private fun topViewController(): UIViewController {
    val application = UIApplication.sharedApplication
    val window = application.keyWindow
        ?: application.windows.firstOrNull() as? platform.UIKit.UIWindow
        ?: error("未获取到 iOS 窗口")
    var controller = window.rootViewController ?: error("未获取到 iOS 根控制器")
    while (controller.presentedViewController != null) {
        controller = controller.presentedViewController!!
    }
    return controller
}

private fun ByteArray.toNSData(): NSData {
    if (isEmpty()) return NSData()
    return usePinned { pinned ->
        NSData.create(bytes = pinned.addressOf(0), length = size.convert())
    }
}

private fun NSData.toByteArray(): ByteArray {
    val size = length.toInt()
    if (size == 0) return ByteArray(0)
    val source = bytes ?: return ByteArray(0)
    return ByteArray(size).also { bytes ->
        bytes.usePinned { pinned ->
            memcpy(pinned.addressOf(0), source, size.convert())
        }
    }
}

private fun ByteArray.base64(): String = Base64.encode(this)
