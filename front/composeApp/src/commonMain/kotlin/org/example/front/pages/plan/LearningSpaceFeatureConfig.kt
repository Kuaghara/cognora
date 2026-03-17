package org.example.front.pages.plan

data class SecondaryFeatureMeta(
    val code: String,
    val title: String,
    val subtitle: String,
    val isReserved: Boolean = false
)

const val SecondaryFeaturePhotoSolve = "photo_solve"
const val SecondaryFeatureReciteImageCheck = "recite_image_check"
const val SecondaryFeatureWrongbookQuick = "wrongbook_quick"
const val SecondaryFeatureReservedSlot = "reserved_slot"

private const val LegacySecondaryFeatureWrongbookQuick = "voice_recognition"
private const val LegacySecondaryFeatureReservedSlot = "more_placeholder"

private val supportedSecondaryFeatures = listOf(
    SecondaryFeatureMeta(
        code = SecondaryFeaturePhotoSolve,
        title = "拍题解析",
        subtitle = "拍照识别与讲解"
    ),
    SecondaryFeatureMeta(
        code = SecondaryFeatureReciteImageCheck,
        title = "背诵检查",
        subtitle = "朗读评测与纠错"
    ),
    SecondaryFeatureMeta(
        code = SecondaryFeatureWrongbookQuick,
        title = "小计划排程",
        subtitle = "进入计划编排与执行"
    ),
    SecondaryFeatureMeta(
        code = SecondaryFeatureReservedSlot,
        title = "目标日设置",
        subtitle = "新增或更新学习目标日",
        isReserved = true
    )
)

fun supportedSecondaryFeatureMeta(): List<SecondaryFeatureMeta> = supportedSecondaryFeatures

fun defaultVisibleSecondaryFeatureCodes(): List<String> {
    return listOf(
        SecondaryFeaturePhotoSolve,
        SecondaryFeatureReciteImageCheck,
        SecondaryFeatureWrongbookQuick,
        SecondaryFeatureReservedSlot
    )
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

fun normalizeSecondaryFeatureCodes(codes: List<String>): List<String> {
    val whitelist = supportedSecondaryFeatures.map { it.code }.toSet()
    val normalized = codes
        .map { it.trim() }
        .filter { it in whitelist }
        .distinct()
    return if (normalized.isEmpty()) {
        defaultVisibleSecondaryFeatureCodes()
    } else {
        normalized
    }
}

fun secondaryFeatureMetaByCode(code: String): SecondaryFeatureMeta? {
    return supportedSecondaryFeatures.firstOrNull { it.code == code }
}

fun toDisplaySecondaryFeatureCodes(codes: List<String>): List<String> {
    val normalized = codes
        .map { raw -> raw.trim() }
        .map(::toDisplaySecondaryFeatureCode)
    return normalizeSecondaryFeatureCodes(normalized)
}

fun toApiSecondaryFeatureCodes(codes: List<String>): List<String> {
    val normalizedDisplay = normalizeSecondaryFeatureCodes(codes)
    return normalizedDisplay.map(::toApiSecondaryFeatureCode)
}

private fun toDisplaySecondaryFeatureCode(code: String): String {
    return when (code) {
        LegacySecondaryFeatureWrongbookQuick -> SecondaryFeatureWrongbookQuick
        LegacySecondaryFeatureReservedSlot -> SecondaryFeatureReservedSlot
        else -> code
    }
}

private fun toApiSecondaryFeatureCode(code: String): String {
    return when (code) {
        SecondaryFeatureWrongbookQuick -> LegacySecondaryFeatureWrongbookQuick
        SecondaryFeatureReservedSlot -> LegacySecondaryFeatureReservedSlot
        else -> code
    }
}
