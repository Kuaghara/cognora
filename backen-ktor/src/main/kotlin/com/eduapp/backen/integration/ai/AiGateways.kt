package com.eduapp.backen.integration.ai

import com.eduapp.backen.domain.model.PhotoJudgeResult

/** 拍照判题 AI 网关（DeepSeek 后端）。任一方法失败返回 null，交由上层级联降级。 */
interface PhotoJudgeGateway {
    /** 依据给定标准答案判题。 */
    fun judgeWithStandard(question: String, standardAnswer: String, studentAnswer: String): PhotoJudgeResult?
    /** 未给标准答案时，AI 自行推导并判题。 */
    fun judgeDirect(question: String, studentAnswer: String): PhotoJudgeResult?
    /** 对初判结果做二次复核。 */
    fun verifyDirect(question: String, studentAnswer: String, prior: PhotoJudgeResult): PhotoJudgeResult?
    /** 仅解题，返回 (标准答案, 简要过程)。 */
    fun solveStandardAnswer(question: String): Pair<String, String>?
    /** 规则层结论基础上做 AI 增强，返回 (讲解, 知识点标签)。 */
    fun enhancePhoto(question: String, standardAnswer: String, studentAnswer: String, ruleExplanation: String): Pair<String, List<String>>?
    /** AI 是否处于临时不可用（未配置密钥或熔断打开）。 */
    fun isTemporarilyUnavailable(): Boolean
}

/** 背诵建议 AI 网关（非流式）。 */
interface ReciteAdviceGateway {
    /** 生成一句背诵改进建议；失败返回 null，由上层回退到规则建议。 */
    fun enhanceRecite(standardText: String, asrText: String, missingWords: List<String>): String?
}
