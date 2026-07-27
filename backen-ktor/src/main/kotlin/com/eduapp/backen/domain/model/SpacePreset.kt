package com.eduapp.backen.domain.model

/** 学习空间预设模板，及其默认功能/名称等纯函数逻辑（供空间创建、工作区配置、精选资料、响应映射复用）。 */
enum class SpacePreset(val code: String, val defaultSpaceName: String, val label: String, val description: String) {
    POSTGRAD("POSTGRAD", "考研冲刺空间", "考研模板", "面向考研冲刺，内置考研向默认模块与资料入口。"),
    CET("CET", "英语四六级冲刺空间", "四六级模板", "面向英语四六级提分，内置词汇/听力/阅读/写作向模块。"),
    CUSTOM("CUSTOM", "自定义学习空间", "自定义模板", "自定义空间，不带预设学习场景。");

    val isPreset: Boolean get() = this != CUSTOM

    companion object {
        /** 根据原始预设类型码解析对应枚举，无法识别时返回 null。 */
        fun fromCode(raw: String?): SpacePreset? {
            val n = raw?.trim()?.uppercase().orEmpty()
            return entries.firstOrNull { it.code == n }
        }

        /** 依据空间名称关键词推断预设。 */
        /** 依据空间名称关键词推断预设类型（考研/四六级/自定义）。 */
        fun detect(spaceName: String): SpacePreset {
            val s = spaceName.trim()
            return when {
                s.contains("考研") -> POSTGRAD
                s.contains("四六级") || s.contains("四级") || s.contains("六级") || s.contains("CET", ignoreCase = true) -> CET
                else -> CUSTOM
            }
        }

        /** 解析行内的 presetType 原值，回退到按名称推断。 */
        /** 解析行内的 presetType 原值，回退到按名称推断。 */
        fun resolve(presetType: String?, name: String): SpacePreset = fromCode(presetType) ?: detect(name)

        val primaryFeaturesByPreset: Map<SpacePreset, List<String>> = mapOf(
            POSTGRAD to listOf("plan", "wrongbook", "curated_library"),
            CET to listOf("plan", "wrongbook", "curated_library"),
            CUSTOM to listOf("plan", "wrongbook"),
        )

        val defaultSecondaryByPreset: Map<SpacePreset, List<String>> = mapOf(
            POSTGRAD to listOf("photo_solve", "wrongbook_quick", "postgrad_past_exam_checkin", "postgrad_major_progress"),
            CET to listOf("cet_vocab_challenge", "cet_listening_timer", "cet_writing_templates", "cet_reading_timer"),
            CUSTOM to listOf("photo_solve", "recite_image_check", "wrongbook_quick", "common_resource_list"),
        )

        /** 副功能白名单（14 项）。 */
        val secondaryFeatureWhitelist: Set<String> = setOf(
            "photo_solve", "recite_image_check", "wrongbook_quick",
            "postgrad_past_exam_checkin", "postgrad_major_progress", "postgrad_school_card", "postgrad_politics_checklist",
            "cet_vocab_challenge", "cet_listening_timer", "cet_writing_templates", "cet_reading_timer",
            "common_pomodoro", "common_study_calendar", "common_resource_list",
        )

        /** 旧副功能码兼容映射。 */
        val secondaryFeatureAliases: Map<String, String> = mapOf(
            "voice_recognition" to "wrongbook_quick",
            "more_placeholder" to "common_resource_list",
        )

        /** 小功能数据支持的 featureCode（小写）。 */
        val featureDataCodes: Set<String> = setOf(
            "common_resource_list", "cet_writing_templates", "postgrad_school_card",
            "postgrad_past_exam_checkin", "postgrad_politics_checklist",
        )

        /** 归一化存储的副功能列表：trim、别名映射、白名单过滤、去重；结果为空则回退预设默认。 */
        /** 归一化存储的副功能列表：trim、别名映射、白名单过滤、去重；结果为空则回退预设默认。 */
        fun normalizeSecondary(stored: List<String>, preset: SpacePreset): List<String> {
            val mapped = stored.asSequence()
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .map { secondaryFeatureAliases[it] ?: it }
                .filter { it in secondaryFeatureWhitelist }
                .distinct()
                .toList()
            return mapped.ifEmpty { defaultSecondaryByPreset.getValue(preset) }
        }
    }
}
