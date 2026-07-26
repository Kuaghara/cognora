package com.eduapp.backen.dto.request

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonSetter
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Size

data class PhotoAnalyzeRequest(
    @field:Min(1, message = "用户编号必须大于等于 1")
    val userId: Long,
    @field:NotBlank(message = "题目内容不能为空")
    val questionText: String,
    @field:NotBlank(message = "识别文本不能为空")
    val ocrText: String,
    val standardAnswer: String? = null
)

data class ReciteAnalyzeRequest(
    @field:Min(1, message = "用户编号必须大于等于 1")
    val userId: Long,
    @field:NotBlank(message = "标准文本不能为空")
    val standardText: String,
    @field:NotBlank(message = "识别文本不能为空")
    val asrText: String
)

data class WrongBookPhotoAddRequest(
    @field:Min(1, message = "用户编号必须大于等于 1")
    val userId: Long,
    @field:NotBlank(message = "题目原文不能为空")
    val questionTextRaw: String,
    @field:NotBlank(message = "错误答案原文不能为空")
    val wrongAnswerRaw: String,
    @field:NotBlank(message = "正确答案原文不能为空")
    val correctAnswerRaw: String,
    val knowledgeTag: String? = null,
    val sourceRecordId: Long? = null
)

data class RecommendationGenerateRequest(
    @field:Min(1, message = "用户编号必须大于等于 1")
    val userId: Long,
    @field:Size(min = 1, max = 20, message = "知识点标签数量必须在 1 到 20 个之间")
    val knowledgeTags: List<@NotBlank(message = "知识点标签不能为空") String>,
    @field:Min(1, message = "生成数量必须大于等于 1")
    @field:Max(10, message = "生成数量必须小于等于 10")
    val count: Int = 3
)

class WrongBookPatchRequest {
    @field:NotNull(message = "用户编号不能为空")
    @field:Min(1, message = "用户编号必须大于等于 1")
    var userId: Long? = null

    @get:JsonIgnore
    var hasKnowledgeTag: Boolean = false
        private set

    @set:JsonSetter("knowledgeTag")
    var knowledgeTag: String? = null
        set(value) {
            field = value
            hasKnowledgeTag = true
        }

    @get:JsonIgnore
    var hasPriority: Boolean = false
        private set

    @field:Min(1, message = "优先级必须在 1 到 5 之间")
    @field:Max(5, message = "优先级必须在 1 到 5 之间")
    @set:JsonSetter("priority")
    var priority: Int? = null
        set(value) {
            field = value
            hasPriority = true
        }

    @get:JsonIgnore
    var hasNote: Boolean = false
        private set

    @field:Size(max = 500, message = "备注长度不能超过 500 个字符")
    @set:JsonSetter("note")
    var note: String? = null
        set(value) {
            field = value
            hasNote = true
        }
}
