package com.eduapp.backen.service

/**
 * 学习空间模板支持，定义三种预设类型（考研/四六级/自定义）及自动检测和默认配置逻辑。
 */

enum class LearningSpacePreset(val code: String) {
    Postgrad("POSTGRAD"),
    Cet("CET"),
    Custom("CUSTOM");

    companion object {
        fun fromCode(raw: String?): LearningSpacePreset? {
            val normalized = raw?.trim()?.uppercase().orEmpty()
            if (normalized.isBlank()) return null
            return entries.firstOrNull { it.code == normalized }
        }
    }
}

data class LearningSpaceTemplateOption(
    val code: String,
    val label: String,
    val defaultSpaceName: String,
    val description: String,
    val preset: LearningSpacePreset
)

// 根据空间名称自动检测预设类型（考研/四六级/自定义）
fun detectSpacePreset(spaceName: String): LearningSpacePreset {
    val normalized = spaceName.trim()
    return when {
        normalized.contains("考研") -> LearningSpacePreset.Postgrad
        normalized.contains("四六级") ||
            normalized.contains("四级") ||
            normalized.contains("六级") ||
            normalized.contains("CET", ignoreCase = true) -> LearningSpacePreset.Cet

        else -> LearningSpacePreset.Custom
    }
}

// 获取预设类型对应的默认空间名称
fun defaultSpaceNameByPreset(preset: LearningSpacePreset): String {
    return when (preset) {
        LearningSpacePreset.Postgrad -> "考研冲刺空间"
        LearningSpacePreset.Cet -> "英语四六级冲刺空间"
        LearningSpacePreset.Custom -> "自定义学习空间"
    }
}

// 获取所有可用的空间模板选项列表（考研/四六级/自定义）
fun learningSpaceTemplateOptions(): List<LearningSpaceTemplateOption> {
    return listOf(
        LearningSpaceTemplateOption(
            code = LearningSpacePreset.Postgrad.code,
            label = "考研模板",
            defaultSpaceName = defaultSpaceNameByPreset(LearningSpacePreset.Postgrad),
            description = "面向考研冲刺，内置考研向默认模块与资料入口。",
            preset = LearningSpacePreset.Postgrad
        ),
        LearningSpaceTemplateOption(
            code = LearningSpacePreset.Cet.code,
            label = "四六级模板",
            defaultSpaceName = defaultSpaceNameByPreset(LearningSpacePreset.Cet),
            description = "面向英语四六级提分，内置词汇/听力/阅读/写作向模块。",
            preset = LearningSpacePreset.Cet
        ),
        LearningSpaceTemplateOption(
            code = LearningSpacePreset.Custom.code,
            label = "自定义模板",
            defaultSpaceName = defaultSpaceNameByPreset(LearningSpacePreset.Custom),
            description = "自定义空间，不带预设学习场景。",
            preset = LearningSpacePreset.Custom
        )
    )
}
