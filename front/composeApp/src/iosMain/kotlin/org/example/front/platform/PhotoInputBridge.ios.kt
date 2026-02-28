package org.example.front.platform

import androidx.compose.ui.graphics.ImageBitmap

actual object PhotoInputBridge {
    actual suspend fun captureByCameraBase64(): Result<String> {
        return Result.failure(UnsupportedOperationException("iOS 暂未实现相机拍题"))
    }

    actual suspend fun pickImageFromGalleryBase64(): Result<String> {
        return Result.failure(UnsupportedOperationException("iOS 暂未实现相册选图"))
    }

    actual fun decodeBase64ToImageBitmap(base64Image: String): ImageBitmap? = null

    actual suspend fun cropBase64(
        base64Image: String,
        leftRatio: Float,
        topRatio: Float,
        rightRatio: Float,
        bottomRatio: Float
    ): Result<String> {
        return Result.failure(UnsupportedOperationException("iOS 暂未实现框选裁剪"))
    }
}
