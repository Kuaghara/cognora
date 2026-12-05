package org.example.front.pages.photo

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PhotoProgressTextTest {
    @Test
    fun maps_backend_stage_token_to_thinking_text() {
        assertEquals("AI正在思考中", localizePhotoProgressText("generate_explanation"))
    }

    @Test
    fun keeps_chinese_progress_text_unchanged() {
        assertEquals("正在连接流式判题服务...", localizePhotoProgressText("正在连接流式判题服务..."))
    }

    @Test
    fun normalizes_expired_judge_session_error_to_friendly_chinese_copy() {
        assertTrue(isExpiredJudgeSessionError("4094: judge session expired"))
        assertTrue(isExpiredJudgeSessionError("题目参考已过期，请重试"))
        assertEquals(
            "判题参考已过期，请重新拍照解题",
            normalizePhotoErrorMessage("HTTP 4094 photo_solve_session expired"),
        )
        assertFalse(isExpiredJudgeSessionError("网络连接超时，请重试"))
        assertEquals("网络连接超时，请重试", normalizePhotoErrorMessage("网络连接超时，请重试"))
        assertNull(normalizePhotoErrorMessage("   "))
    }
}
