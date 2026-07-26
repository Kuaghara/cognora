package com.eduapp.backen.dto.request

import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size

data class ReciteArticleUpsertRequest(
    @field:Min(1, message = "用户编号必须大于等于 1")
    val userId: Long,
    @field:NotBlank(message = "标题不能为空")
    val title: String,
    @field:NotBlank(message = "内容不能为空")
    @field:Size(min = 20, message = "文章内容至少需要 20 个字符")
    val content: String
)
