package org.example.front.platform

import androidx.compose.ui.graphics.ImageBitmap

expect object PhotoInputBridge {
    suspend fun captureByCameraBase64(): Result<String>
    suspend fun pickImageFromGalleryBase64(): Result<String>
    fun decodeBase64ToImageBitmap(base64Image: String): ImageBitmap?
    suspend fun cropBase64(
        base64Image: String,
        leftRatio: Float,
        topRatio: Float,
        rightRatio: Float,
        bottomRatio: Float
    ): Result<String>
    suspend fun recognizeTextOffline(base64Image: String): Result<String>
}
