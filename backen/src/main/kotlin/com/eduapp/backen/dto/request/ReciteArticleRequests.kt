package com.eduapp.backen.dto.request

import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size

data class ReciteArticleUpsertRequest(
    @field:Min(1, message = "userId \u5fc5\u987b\u5927\u4e8e\u7b49\u4e8e 1")
    val userId: Long,
    @field:NotBlank(message = "\u6807\u9898\u4e0d\u80fd\u4e3a\u7a7a")
    val title: String,
    @field:NotBlank(message = "\u5185\u5bb9\u4e0d\u80fd\u4e3a\u7a7a")
    @field:Size(min = 20, message = "\u6587\u7ae0\u5185\u5bb9\u81f3\u5c11\u9700\u8981 20 \u4e2a\u5b57")
    val content: String
)
