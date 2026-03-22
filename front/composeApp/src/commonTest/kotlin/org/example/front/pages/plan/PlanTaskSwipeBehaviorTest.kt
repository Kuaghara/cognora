package org.example.front.pages.plan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlanTaskSwipeBehaviorTest {

    @Test
    fun `right swipe should resolve as complete at 50 percent threshold`() {
        val action = resolvePlanTaskSwipeEndAction(
            dragOffsetPx = 50f,
            revealThresholdPx = 42f,
            completeThresholdPx = 50f
        )

        assertEquals(PlanTaskSwipeEndAction.Complete, action)
    }

    @Test
    fun `right swipe below 50 percent threshold should collapse`() {
        val action = resolvePlanTaskSwipeEndAction(
            dragOffsetPx = 49f,
            revealThresholdPx = 42f,
            completeThresholdPx = 50f
        )

        assertEquals(PlanTaskSwipeEndAction.Collapse, action)
    }

    @Test
    fun `left swipe should resolve as reveal delete only when reaching threshold`() {
        val action = resolvePlanTaskSwipeEndAction(
            dragOffsetPx = -48f,
            revealThresholdPx = 42f,
            completeThresholdPx = 56f
        )

        assertEquals(PlanTaskSwipeEndAction.RevealDelete, action)
    }

    @Test
    fun `small left swipe should collapse and not reveal delete`() {
        val action = resolvePlanTaskSwipeEndAction(
            dragOffsetPx = -20f,
            revealThresholdPx = 42f,
            completeThresholdPx = 56f
        )

        assertEquals(PlanTaskSwipeEndAction.Collapse, action)
    }

    @Test
    fun `right swipe should hide delete action slot`() {
        assertFalse(
            shouldShowDeleteActionSlot(
                animatedOffsetPx = 36f,
                deleting = false
            )
        )
    }

    @Test
    fun `left swipe should show delete action slot`() {
        assertTrue(
            shouldShowDeleteActionSlot(
                animatedOffsetPx = -36f,
                deleting = false
            )
        )
    }

    @Test
    fun `completed status should be filtered out from active list`() {
        val tasks = listOf(
            PlanUiTask(
                id = 1L,
                type = PlanType.Review,
                title = "pending",
                startDate = parseIsoDate("2026-03-21")!!,
                endDate = parseIsoDate("2026-03-21")!!,
                isLongTerm = false,
                status = "PENDING"
            ),
            PlanUiTask(
                id = 2L,
                type = PlanType.Review,
                title = "done",
                startDate = parseIsoDate("2026-03-21")!!,
                endDate = parseIsoDate("2026-03-21")!!,
                isLongTerm = false,
                status = "COMPLETED"
            )
        )

        assertEquals(listOf(1L), toActivePlanTasks(tasks).map { it.id })
    }
}
