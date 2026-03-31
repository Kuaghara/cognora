package org.example.front.pages.plan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LearningSpaceSummaryNarrativeTest {

    @Test
    fun `rule based conclusion should reflect real weekly facts`() {
        val facts = buildSummaryNarrativeFacts(
            dailyMetrics = listOf(
                SummaryV1DailyMetric(parseIsoDate("2026-03-24")!!, photoWrongbookAddedCount = 3, reciteCount = 0, completedTaskCount = 1),
                SummaryV1DailyMetric(parseIsoDate("2026-03-25")!!, photoWrongbookAddedCount = 4, reciteCount = 0, completedTaskCount = 1),
                SummaryV1DailyMetric(parseIsoDate("2026-03-26")!!, photoWrongbookAddedCount = 1, reciteCount = 0, completedTaskCount = 0),
                SummaryV1DailyMetric(parseIsoDate("2026-03-27")!!, photoWrongbookAddedCount = 0, reciteCount = 0, completedTaskCount = 0),
                SummaryV1DailyMetric(parseIsoDate("2026-03-28")!!, photoWrongbookAddedCount = 0, reciteCount = 1, completedTaskCount = 0),
                SummaryV1DailyMetric(parseIsoDate("2026-03-29")!!, photoWrongbookAddedCount = 0, reciteCount = 0, completedTaskCount = 0),
                SummaryV1DailyMetric(parseIsoDate("2026-03-30")!!, photoWrongbookAddedCount = 0, reciteCount = 0, completedTaskCount = 1)
            ),
            photoCount = 8,
            reciteCount = 1,
            completedTaskCount = 3
        )

        val conclusion = buildRuleBasedSummaryConclusion(
            preset = LearningSpacePreset.Postgrad,
            facts = facts
        )

        assertTrue(conclusion.highlight.contains("拍题") || conclusion.highlight.contains("错题"))
        assertTrue(conclusion.highlight.contains("8"))
        assertTrue(conclusion.risk.contains("背诵") || conclusion.risk.contains("复盘"))
        assertEquals(3, conclusion.nextActions.size)
        assertTrue(conclusion.nextActions.any { it.contains("背诵") })
        assertTrue(conclusion.nextActions.any { it.contains("拍题") || it.contains("错题") })
    }
}
