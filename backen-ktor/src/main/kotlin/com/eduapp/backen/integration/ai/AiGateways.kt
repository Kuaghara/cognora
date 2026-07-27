package com.eduapp.backen.integration.ai

import com.eduapp.backen.domain.model.PhotoJudgeResult

/**
 * 拍照判题 AI 网关——AnalyzeService 的四级级联入口。
 *
 * ## 设计原则
 * - 所有方法失败返回 null，**绝不抛异常**，由上层自行降级到下一级或规则引擎兜底
 * - `isTemporarilyUnavailable()` 为熔断信号：密钥未配→全部返回 null→纯本地判题
 * - 换模型只需替换实现类，AnalyzeService 零改动（端口-适配器模式）
 *
 * ## 级联顺序 (AnalyzeService.analyzePhoto)
 * A. judgeWithStandard → 已有标准答案，直接判
 * B. judgeDirect → AI 自推答案并判 → 置信度<45 触发 verifyDirect 复核
 * C. solveStandardAnswer → AI 只解题（不判）→ 用解出的答案走 A
 * D. enhancePhoto → 规则引擎结论上叠加 AI 语义增强
 * D 之后 → PhotoRuleEngine 纯本地兜底，永远可用
 */
interface PhotoJudgeGateway {
    /** 依据给定标准答案判题。@return 结构化判题结果，失败返回 null */
    fun judgeWithStandard(question: String, standardAnswer: String, studentAnswer: String): PhotoJudgeResult?
    /** 未给标准答案时 AI 自行推导并判题。@return 含置信度，低分由上层触发复核 */
    fun judgeDirect(question: String, studentAnswer: String): PhotoJudgeResult?
    /** 对初判结果做二次复核，取置信度更高者。@return 复核结果，失败返回 null */
    fun verifyDirect(question: String, studentAnswer: String, prior: PhotoJudgeResult): PhotoJudgeResult?
    /** 仅解题不判题，返回 (标准答案, 简要过程)。用于 C 级：先解后判 */
    fun solveStandardAnswer(question: String): Pair<String, String>?
    /** 规则引擎结果上叠加 AI 增强，返回 (讲解, 知识点标签)。D 级语义增强 */
    fun enhancePhoto(question: String, standardAnswer: String, studentAnswer: String, ruleExplanation: String): Pair<String, List<String>>?
    /** 密钥未配置时返回 true，上层跳过所有 AI 调用直落规则引擎 */
    fun isTemporarilyUnavailable(): Boolean
}

/**
 * 背诵建议 AI 网关——AnalyzeService 的 AI 建议来源。
 *
 * ## 设计原则
 * - 失败返回 null，上层用 ReciteComparisonEngine 的规则建议兜底
 * - 非流式（DeepSeek JSON 模式），响应 <200ms
 * - 流式版本见 DeepSeekReciteAdviceGateway.streamReciteSuggestion()
 */
interface ReciteAdviceGateway {
    /** 生成一句改进建议。@param missingWords LCS 比对出的漏词列表。@return 建议文本，失败返回 null */
    fun enhanceRecite(standardText: String, asrText: String, missingWords: List<String>): String?
}
