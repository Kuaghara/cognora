package org.example.front.platform

import android.graphics.BitmapFactory
import android.util.Base64
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import kotlinx.coroutines.tasks.await

actual class MlKitOcrBridge {
    actual suspend fun recognizeFromBase64(base64Image: String): Result<String> {
        return runCatching {
            require(base64Image.isNotBlank()) { "图片Base64不能为空" }

            // 1) Base64 -> Bitmap
            val bytes = Base64.decode(base64Image, Base64.DEFAULT)
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                ?: error("无法解析图片数据")

            // 2) Bitmap -> ML Kit InputImage
            val image = InputImage.fromBitmap(bitmap, 0)

            // 3) 调 ML Kit 文本识别
            val recognizer = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
            val result = recognizer.process(image).await()

            // 4) 返回识别文本
            result.text
        }
    }
}
