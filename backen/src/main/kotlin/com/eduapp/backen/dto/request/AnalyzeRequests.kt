package com.eduapp.backen.dto.request

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonSetter
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Size

data class PhotoAnalyzeRequest(
    @field:Min(1, message = "userId \u5fc5\u987b\u5927\u4e8e\u7b49\u4e8e 1")
    val userId: Long,
    @field:NotBlank(message = "questionText cannot be blank")
    val questionText: String,
    @field:NotBlank(message = "ocrText cannot be blank")
    val ocrText: String,
    val standardAnswer: String? = null
)

data class ReciteAnalyzeRequest(
    @field:Min(1, message = "userId \u5fc5\u987b\u5927\u4e8e\u7b49\u4e8e 1")
    val userId: Long,
    @field:NotBlank(message = "\u6807\u51c6\u6587\u672c\u4e0d\u80fd\u4e3a\u7a7a")
    val standardText: String,
    @field:NotBlank(message = "\u8bc6\u522b\u6587\u672c\u4e0d\u80fd\u4e3a\u7a7a")
    val asrText: String
)

data class WrongBookPhotoAddRequest(
    @field:Min(1, message = "userId must be >= 1")
    val userId: Long,
    @field:NotBlank(message = "questionTextRaw cannot be blank")
    val questionTextRaw: String,
    @field:NotBlank(message = "wrongAnswerRaw cannot be blank")
    val wrongAnswerRaw: String,
    @field:NotBlank(message = "correctAnswerRaw cannot be blank")
    val correctAnswerRaw: String,
    val knowledgeTag: String? = null,
    val sourceRecordId: Long? = null
)

data class RecommendationGenerateRequest(
    @field:Min(1, message = "userId must be >= 1")
    val userId: Long,
    @field:Size(min = 1, max = 20, message = "knowledgeTags size must be between 1 and 20")
    val knowledgeTags: List<@NotBlank(message = "knowledgeTag cannot be blank") String>,
    @field:Min(1, message = "count must be >= 1")
    @field:Max(10, message = "count must be <= 10")
    val count: Int = 3
)

class WrongBookPatchRequest {
    @field:NotNull(message = "userId cannot be null")
    @field:Min(1, message = "userId must be >= 1")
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

    @field:Min(1, message = "priority must be between 1 and 5")
    @field:Max(5, message = "priority must be between 1 and 5")
    @set:JsonSetter("priority")
    var priority: Int? = null
        set(value) {
            field = value
            hasPriority = true
        }

    @get:JsonIgnore
    var hasNote: Boolean = false
        private set

    @field:Size(max = 500, message = "note length must be <= 500")
    @set:JsonSetter("note")
    var note: String? = null
        set(value) {
            field = value
            hasNote = true
        }
}
