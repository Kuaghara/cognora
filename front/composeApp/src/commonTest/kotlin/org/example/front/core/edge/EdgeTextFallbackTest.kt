package org.example.front.core.edge

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.example.front.model.DailyStat
import org.example.front.model.KnowledgeTagStat
import org.example.front.model.WeeklyReport
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class EdgeTextFallbackTest {
    @Test
    fun disabledFallbackSwitchShortCircuitsAllFourAiFeatures(): Unit = runBlocking {
        val manager = EdgeModelManager(
            platform = ReadyFakeEdgePlatform(),
            dispatcher = Dispatchers.Unconfined
        )
        val fallback = ManagedEdgeTextFallback(
            manager = manager,
            isFallbackAllowed = { false }
        )

        assertFalse(fallback.isEnabled())
        assertIs<EdgeTextOutcome.Unavailable>(
            fallback.answerQuickReader("微积分", "导数定义", "EXPLAIN", "请讲解")
        )
        assertIs<EdgeTextOutcome.Unavailable>(
            fallback.answerAssistantOffline("怎么复习函数？")
        )
        assertIs<EdgeTextOutcome.Unavailable>(
            fallback.interpretWeeklyReport(sampleReport())
        )
        assertIs<EdgeRecommendationsOutcome.Unavailable>(
            fallback.generateRecommendations(listOf("二次函数"), count = 2)
        )
    }

    @Test
    fun enabledFallbackServesQuickReaderAssistantWeeklyReportAndRecommendations(): Unit = runBlocking {
        val platform = ReadyFakeEdgePlatform(
            responses = ArrayDeque(
                listOf(
                    EdgeInferenceResult.Success(
                        text = "导数表示函数在某一点的瞬时变化率。",
                        loadMs = 0,
                        firstTokenMs = 120,
                        tokensPerSecond = 28.0,
                        peakMemoryMb = 760
                    ),
                    EdgeInferenceResult.Success(
                        text = "建议先按错题标签整理，再每天做 3 道变式题巩固。",
                        loadMs = 0,
                        firstTokenMs = 110,
                        tokensPerSecond = 30.0,
                        peakMemoryMb = 760
                    ),
                    EdgeInferenceResult.Success(
                        text = "1. 本周正确率 75%，保持稳定。\n2. 薄弱点集中在二次函数。\n3. 下周优先完成 3 道函数综合题。",
                        loadMs = 0,
                        firstTokenMs = 115,
                        tokensPerSecond = 29.0,
                        peakMemoryMb = 760
                    ),
                    EdgeInferenceResult.Success(
                        text = """[{"questionText":"已知 y=x^2-2x-3，求顶点坐标","knowledgeTag":"二次函数","reason":"巩固配方法","answerText":"顶点为 (1,-4)","priority":3}]""",
                        loadMs = 0,
                        firstTokenMs = 130,
                        tokensPerSecond = 27.0,
                        peakMemoryMb = 780
                    )
                )
            )
        )
        val manager = EdgeModelManager(platform = platform, dispatcher = Dispatchers.Unconfined)
        val fallback = ManagedEdgeTextFallback(
            manager = manager,
            isFallbackAllowed = { true },
            idSeedProvider = { 1000L }
        )

        val reader = assertIs<EdgeTextOutcome.Success>(
            fallback.answerQuickReader("微积分", "导数定义", "EXPLAIN", "请讲解")
        )
        assertTrue(reader.text.contains("导数"))

        val assistant = assertIs<EdgeTextOutcome.Success>(
            fallback.answerAssistantOffline("怎么复习错题？", listOf("学生" to "我最近总粗心"))
        )
        assertTrue(assistant.text.contains("变式题"))

        val report = assertIs<EdgeTextOutcome.Success>(
            fallback.interpretWeeklyReport(sampleReport())
        )
        assertTrue(report.text.contains("二次函数"))

        val recs = assertIs<EdgeRecommendationsOutcome.Success>(
            fallback.generateRecommendations(listOf("二次函数"), count = 3)
        )
        assertEquals(1, recs.items.size)
        val item = recs.items.first()
        assertTrue(item.id < 0L)
        assertEquals("二次函数", item.knowledgeTag)
        assertTrue(item.reason.contains("端侧模型离线生成"))
        assertEquals("顶点为 (1,-4)", item.answerText)
    }

    @Test
    fun recommendationParserSalvagesPlainNumberedLinesAndRuleReportFallbackIsDeterministic() {
        val salvaged = parseEdgeRecommendations(
            raw = "1. 求方程 x^2 - 5x + 6 = 0 的两个实数根。\n2. 画出抛物线 y = (x-1)^2 的对称轴。",
            fallbackTags = listOf("一元二次方程", "二次函数"),
            maxCount = 2,
            idSeed = 500L
        )
        assertEquals(2, salvaged.size)
        assertTrue(salvaged.all { it.id < 0L && it.reason.contains("端侧模型离线生成") })

        val ruleSummary = buildRuleWeeklyReportInterpretation(sampleReport())
        assertTrue(ruleSummary.contains("本周总体表现"))
        assertTrue(ruleSummary.contains("二次函数"))
        assertTrue(ruleSummary.contains("下周建议"))
    }

    private fun sampleReport() = WeeklyReport(
        weekStart = "2026-11-23",
        weekEnd = "2026-11-29",
        totalProblems = 20,
        correctProblems = 15,
        totalRecites = 4,
        avgReciteAccuracy = 0.86,
        dailyStats = listOf(
            DailyStat("2026-11-23", 10, 8, 2, 0.85),
            DailyStat("2026-11-24", 10, 7, 2, 0.87)
        ),
        knowledgeTags = listOf(
            KnowledgeTagStat("二次函数", problemCount = 8, wrongCount = 3),
            KnowledgeTagStat("三角函数", problemCount = 6, wrongCount = 1)
        )
    )
}

private class ReadyFakeEdgePlatform(
    private val responses: ArrayDeque<EdgeInferenceResult> = ArrayDeque()
) : EdgeModelPlatform {
    private var metadata = EdgePersistedMetadata(
        installedVersion = EdgeModelCatalog.MINICPM_V_4_7_1B_INT4.version,
        verifiedSha256 = EdgeModelCatalog.MINICPM_V_4_7_1B_INT4.sha256,
        benchmark = EdgeBenchmarkResult(
            loadMs = 800,
            firstTokenMs = 150,
            tokensPerSecond = 30.0,
            peakMemoryMb = 780,
            passed = true
        )
    )

    override fun probeCapabilities() = EdgeDeviceCapabilities(
        is64Bit = true,
        osApiLevel = 36,
        totalRamMb = 15_500,
        isLowRamDevice = false,
        availableStorageMb = 70_000,
        cpuCores = 8,
        supportsVulkan = true,
        deviceModel = "23117RK66C"
    )

    override fun loadMetadata(): EdgePersistedMetadata = metadata
    override fun saveMetadata(metadata: EdgePersistedMetadata) {
        this.metadata = metadata
    }

    override fun clearMetadata() {
        metadata = EdgePersistedMetadata()
    }

    override fun isModelFilePresent(fileName: String): Boolean = true
    override fun modelFileSize(fileName: String): Long = EdgeModelCatalog.MINICPM_V_4_7_1B_INT4.sizeBytes
    override suspend fun verifyFileSha256(fileName: String, expectedSha256: String): Boolean = true
    override suspend fun downloadModel(
        spec: EdgeModelSpec,
        onProgress: (EdgeDownloadProgress) -> Unit
    ): Result<Unit> = Result.success(Unit)

    override fun deleteModel(fileName: String): Boolean = true

    override suspend fun runInference(
        fileName: String,
        prompt: String,
        maxTokens: Int,
        timeoutMs: Long
    ): EdgeInferenceResult {
        return responses.removeFirstOrNull()
            ?: EdgeInferenceResult.Failed("no fake response configured")
    }

    override fun releaseRuntime() = Unit
}
