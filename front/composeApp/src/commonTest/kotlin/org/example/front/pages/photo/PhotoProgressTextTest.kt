package org.example.front.pages.photo

import kotlin.test.Test
import kotlin.test.assertEquals

class PhotoProgressTextTest {
    @Test
    fun maps_backend_stage_token_to_thinking_text() {
        assertEquals("AI正在思考中", localizePhotoProgressText("generate_explanation"))
    }

    @Test
    fun keeps_chinese_progress_text_unchanged() {
        assertEquals("正在连接流式判题服务...", localizePhotoProgressText("正在连接流式判题服务..."))
    }
}
