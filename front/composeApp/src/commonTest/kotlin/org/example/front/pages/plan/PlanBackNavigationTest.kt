package org.example.front.pages.plan

import kotlin.test.Test
import kotlin.test.assertEquals

class PlanBackNavigationTest {
    @Test
    fun `overlays are dismissed before navigating back`() {
        assertEquals(
            PlanSystemBackAction.DismissAddMenu,
            resolvePlanSystemBackAction(PlanUiState(), isAddMenuExpanded = true)
        )
        assertEquals(
            PlanSystemBackAction.DismissPlanEditor,
            resolvePlanSystemBackAction(
                PlanUiState(
                    editor = PlanEditorState(
                        mode = AddPlanMode.Today,
                        selectedDate = currentPlanDate(),
                    )
                ),
                isAddMenuExpanded = false,
            )
        )
        assertEquals(
            PlanSystemBackAction.DismissCountdownEditor,
            resolvePlanSystemBackAction(
                PlanUiState(isCountdownEditorOpen = true),
                isAddMenuExpanded = false,
            )
        )
        assertEquals(
            PlanSystemBackAction.CollapseSwipe,
            resolvePlanSystemBackAction(
                PlanUiState(openedSwipeKey = "task:1"),
                isAddMenuExpanded = false,
            )
        )
    }

    @Test
    fun `base page navigates back`() {
        assertEquals(
            PlanSystemBackAction.NavigateBack,
            resolvePlanSystemBackAction(PlanUiState(), isAddMenuExpanded = false)
        )
    }
}