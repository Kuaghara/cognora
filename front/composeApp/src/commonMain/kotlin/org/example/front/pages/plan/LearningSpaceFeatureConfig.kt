package org.example.front.pages.plan

enum class LearningSpacePreset {
    Postgrad,
    Cet,
    Custom
}

data class SecondaryFeatureMeta(
    val code: String,
    val title: String,
    val subtitle: String,
    val iconKey: String,
    val presetScopes: Set<LearningSpacePreset>,
    val isCommon: Boolean = false
)

const val SecondaryFeaturePhotoSolve = "photo_solve"
const val SecondaryFeatureReciteImageCheck = "recite_image_check"
const val SecondaryFeatureWrongbookQuick = "wrongbook_quick"

const val SecondaryFeaturePostgradPastExamCheckin = "postgrad_past_exam_checkin"
const val SecondaryFeaturePostgradMajorProgress = "postgrad_major_progress"
const val SecondaryFeaturePostgradSchoolCard = "postgrad_school_card"
const val SecondaryFeaturePostgradPoliticsChecklist = "postgrad_politics_checklist"

const val SecondaryFeatureCetVocabChallenge = "cet_vocab_challenge"
const val SecondaryFeatureCetListeningTimer = "cet_listening_timer"
const val SecondaryFeatureCetWritingTemplates = "cet_writing_templates"
const val SecondaryFeatureCetReadingTimer = "cet_reading_timer"

const val SecondaryFeatureCommonPomodoro = "common_pomodoro"
const val SecondaryFeatureCommonStudyCalendar = "common_study_calendar"
const val SecondaryFeatureCommonResourceList = "common_resource_list"

const val SecondaryFeatureArrangePlaceholder = "feature_arrange_placeholder"

private const val LegacySecondaryFeatureWrongbookQuick = "voice_recognition"
private const val LegacySecondaryFeatureReservedSlot = "more_placeholder"

private val supportedSecondaryFeatures = listOf(
    SecondaryFeatureMeta(
        code = SecondaryFeaturePhotoSolve,
        title = "拍题解析",
        subtitle = "拍照识别与讲解",
        iconKey = "photo",
        presetScopes = setOf(LearningSpacePreset.Postgrad, LearningSpacePreset.Cet, LearningSpacePreset.Custom)
    ),
    SecondaryFeatureMeta(
        code = SecondaryFeatureReciteImageCheck,
        title = "背诵检查",
        subtitle = "朗读评测与纠错",
        iconKey = "mic",
        presetScopes = setOf(LearningSpacePreset.Postgrad, LearningSpacePreset.Cet, LearningSpacePreset.Custom)
    ),
    SecondaryFeatureMeta(
        code = SecondaryFeatureWrongbookQuick,
        title = "AI推荐错题",
        subtitle = "进入AI推荐错题训练",
        iconKey = "assistant",
        presetScopes = setOf(LearningSpacePreset.Postgrad, LearningSpacePreset.Cet, LearningSpacePreset.Custom)
    ),
    SecondaryFeatureMeta(
        code = SecondaryFeaturePostgradPastExamCheckin,
        title = "真题年份打卡",
        subtitle = "按年份勾选完成",
        iconKey = "checklist",
        presetScopes = setOf(LearningSpacePreset.Postgrad)
    ),
    SecondaryFeatureMeta(
        code = SecondaryFeaturePostgradMajorProgress,
        title = "专业课章节进度",
        subtitle = "章节清单与进度",
        iconKey = "progress",
        presetScopes = setOf(LearningSpacePreset.Postgrad)
    ),
    SecondaryFeatureMeta(
        code = SecondaryFeaturePostgradSchoolCard,
        title = "院校信息卡",
        subtitle = "目标院校与科目",
        iconKey = "school",
        presetScopes = setOf(LearningSpacePreset.Postgrad)
    ),
    SecondaryFeatureMeta(
        code = SecondaryFeaturePostgradPoliticsChecklist,
        title = "政治背诵清单",
        subtitle = "关键词复习打勾",
        iconKey = "bookmark",
        presetScopes = setOf(LearningSpacePreset.Postgrad)
    ),
    SecondaryFeatureMeta(
        code = SecondaryFeatureCetVocabChallenge,
        title = "词汇闯关卡",
        subtitle = "每日词汇目标",
        iconKey = "vocab",
        presetScopes = setOf(LearningSpacePreset.Cet)
    ),
    SecondaryFeatureMeta(
        code = SecondaryFeatureCetListeningTimer,
        title = "精听计时",
        subtitle = "开始暂停完成",
        iconKey = "timer",
        presetScopes = setOf(LearningSpacePreset.Cet)
    ),
    SecondaryFeatureMeta(
        code = SecondaryFeatureCetWritingTemplates,
        title = "写作模板库",
        subtitle = "开头中段结尾",
        iconKey = "template",
        presetScopes = setOf(LearningSpacePreset.Cet)
    ),
    SecondaryFeatureMeta(
        code = SecondaryFeatureCetReadingTimer,
        title = "阅读计时训练",
        subtitle = "阅读倒计时",
        iconKey = "reading",
        presetScopes = setOf(LearningSpacePreset.Cet)
    ),
    SecondaryFeatureMeta(
        code = SecondaryFeatureCommonPomodoro,
        title = "番茄钟",
        subtitle = "25/5 固定循环",
        iconKey = "pomodoro",
        presetScopes = setOf(LearningSpacePreset.Postgrad, LearningSpacePreset.Cet, LearningSpacePreset.Custom),
        isCommon = true
    ),
    SecondaryFeatureMeta(
        code = SecondaryFeatureCommonStudyCalendar,
        title = "学习打卡日历",
        subtitle = "按天打勾",
        iconKey = "calendar",
        presetScopes = setOf(LearningSpacePreset.Postgrad, LearningSpacePreset.Cet, LearningSpacePreset.Custom),
        isCommon = true
    ),
    SecondaryFeatureMeta(
        code = SecondaryFeatureCommonResourceList,
        title = "资料清单",
        subtitle = "链接与文件列表",
        iconKey = "resource",
        presetScopes = setOf(LearningSpacePreset.Postgrad, LearningSpacePreset.Cet, LearningSpacePreset.Custom),
        isCommon = true
    )
)

private val secondaryFeatureWhitelist = supportedSecondaryFeatures.map { it.code }.toSet()

fun detectLearningSpacePreset(spaceName: String): LearningSpacePreset {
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

fun curatedLibraryTitle(preset: LearningSpacePreset): String? {
    return when (preset) {
        LearningSpacePreset.Postgrad -> "上岸经验库"
        LearningSpacePreset.Cet -> "通关资料库"
        LearningSpacePreset.Custom -> "资料库"
    }
}

fun supportedSecondaryFeatureMeta(): List<SecondaryFeatureMeta> = supportedSecondaryFeatures

fun recommendedSecondaryFeatureMeta(preset: LearningSpacePreset): List<SecondaryFeatureMeta> {
    return supportedSecondaryFeatures.filter { meta ->
        !meta.isCommon && meta.presetScopes.contains(preset)
    }
}

fun commonSecondaryFeatureMeta(): List<SecondaryFeatureMeta> {
    return supportedSecondaryFeatures.filter { it.isCommon }
}

fun defaultVisibleSecondaryFeatureCodes(preset: LearningSpacePreset = LearningSpacePreset.Custom): List<String> {
    return when (preset) {
        LearningSpacePreset.Postgrad -> listOf(
            SecondaryFeaturePhotoSolve,
            SecondaryFeatureWrongbookQuick,
            SecondaryFeaturePostgradPastExamCheckin,
            SecondaryFeaturePostgradMajorProgress
        )

        LearningSpacePreset.Cet -> listOf(
            SecondaryFeatureCetVocabChallenge,
            SecondaryFeatureCetListeningTimer,
            SecondaryFeatureCetWritingTemplates,
            SecondaryFeatureCetReadingTimer
        )

        LearningSpacePreset.Custom -> listOf(
            SecondaryFeaturePhotoSolve,
            SecondaryFeatureReciteImageCheck,
            SecondaryFeatureWrongbookQuick,
            SecondaryFeatureCommonResourceList
        )
    }
}

fun visibleTopSecondaryFeatureCodes(codes: List<String>, topCount: Int = 4): List<String> {
    return codes.take(topCount.coerceAtLeast(0))
}

fun moveSecondaryFeatureCode(codes: List<String>, fromIndex: Int, toIndex: Int): List<String> {
    if (codes.isEmpty()) return emptyList()
    val safeFrom = fromIndex.coerceIn(0, codes.lastIndex)
    val safeTo = toIndex.coerceIn(0, codes.lastIndex)
    if (safeFrom == safeTo) return codes

    val mutable = codes.toMutableList()
    val removed = mutable.removeAt(safeFrom)
    mutable.add(safeTo, removed)
    return mutable
}

fun normalizeSecondaryFeatureCodes(
    codes: List<String>,
    preset: LearningSpacePreset = LearningSpacePreset.Custom
): List<String> {
    val normalized = codes
        .map { it.trim() }
        .filter { it in secondaryFeatureWhitelist }
        .distinct()
    return if (normalized.isEmpty()) defaultVisibleSecondaryFeatureCodes(preset) else normalized
}

fun secondaryFeatureMetaByCode(code: String): SecondaryFeatureMeta? {
    return supportedSecondaryFeatures.firstOrNull { it.code == code }
}

fun toDisplaySecondaryFeatureCodes(
    codes: List<String>,
    preset: LearningSpacePreset = LearningSpacePreset.Custom
): List<String> {
    val normalized = codes
        .map { raw -> raw.trim() }
        .map(::toDisplaySecondaryFeatureCode)
    return normalizeSecondaryFeatureCodes(normalized, preset)
}

fun toApiSecondaryFeatureCodes(codes: List<String>): List<String> {
    return codes.map(::toApiSecondaryFeatureCode)
}

private fun toDisplaySecondaryFeatureCode(code: String): String {
    return when (code) {
        LegacySecondaryFeatureWrongbookQuick -> SecondaryFeatureWrongbookQuick
        LegacySecondaryFeatureReservedSlot -> SecondaryFeatureCommonResourceList
        else -> code
    }
}

private fun toApiSecondaryFeatureCode(code: String): String {
    return when (code) {
        SecondaryFeatureWrongbookQuick -> LegacySecondaryFeatureWrongbookQuick
        SecondaryFeatureCommonResourceList -> LegacySecondaryFeatureReservedSlot
        else -> code
    }
}
