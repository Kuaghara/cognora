# Home Space Dedup Implementation Plan

> **For agentic workers:** REQUIRED: Use superpowers:subagent-driven-development (if subagents available) or superpowers:executing-plans to implement this plan. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Remove overlapping responsibilities between Home, Learning Space, and Assistant so each page has a single clear purpose.

**Architecture:** Keep the current root-tab routing, but trim entry points. Home remains execution-first (photo/recite/wrongbook/plan). Learning Space becomes configuration + context hub only (AI persona + jump to Assistant). Assistant remains the only AI conversation surface.

**Tech Stack:** Kotlin Multiplatform, Jetpack Compose Multiplatform, Kotlin test, Gradle.

---

## Chunk 1: Define Navigation/UI Boundaries with Tests

### Task 1: Add failing tests for the new boundary contract

**Files:**
- Create: `front/composeApp/src/commonTest/kotlin/org/example/front/pages/main/HomeEntryPolicyTest.kt`
- Create: `front/composeApp/src/commonMain/kotlin/org/example/front/pages/main/HomeEntryPolicy.kt`

- [ ] **Step 1: Write failing test**
  - Assert home quick entries do not include assistant.
  - Assert home action cards do not include assistant.

- [ ] **Step 2: Run test to verify it fails**
  - Run: `./gradlew.bat :composeApp:testDebugUnitTest --tests org.example.front.pages.main.HomeEntryPolicyTest`
  - Expected: FAIL because `HomeEntryPolicy` symbols are missing.

## Chunk 2: Home Refactor (No Assistant Shortcut)

### Task 2: Implement minimal code to pass tests and wire into UI

**Files:**
- Modify: `front/composeApp/src/commonMain/kotlin/org/example/front/pages/main/MainPageRoute.kt`
- Modify: `front/composeApp/src/commonMain/kotlin/org/example/front/pages/main/MainPageScreen.kt`
- Modify: `front/composeApp/src/commonMain/kotlin/org/example/front/pages/main/MainPageComponents.kt`
- Modify: `front/composeApp/src/commonMain/kotlin/org/example/front/pages/root/AppRootRoute.kt`

- [ ] **Step 1: Implement `HomeEntryPolicy`**
  - Add entry metadata used by UI (`homeQuickEntries`, `homePriorityActions`) without assistant option.

- [ ] **Step 2: Update home page signatures**
  - Remove `onAskAssistant` from route/screen/components parameter chain.
  - Render quick-entry/action cards from policy metadata.

- [ ] **Step 3: Re-run unit tests**
  - Run: `./gradlew.bat :composeApp:testDebugUnitTest --tests org.example.front.pages.main.HomeEntryPolicyTest`
  - Expected: PASS.

## Chunk 3: Learning Space Refactor (Control Tower Only)

### Task 3: Remove execution/quick-ask overlap and keep AI configuration surface

**Files:**
- Modify: `front/composeApp/src/commonMain/kotlin/org/example/front/pages/plan/LearningSpaceRoute.kt`
- Modify: `front/composeApp/src/commonMain/kotlin/org/example/front/pages/root/AppRootRoute.kt`

- [ ] **Step 1: Simplify Learning Space API**
  - Remove `onOpenPlan`, `onGoWrongBook`, `onGoPhoto`, `onGoRecite`.
  - Rename `onAskAssistant` to `onOpenAssistant` and use it only as explicit jump action.

- [ ] **Step 2: Simplify page sections**
  - Delete large execution cards and mini-feature grid.
  - Delete quick question input and “save & ask” behavior.
  - Keep persona config and save action.
  - Add single “进入 AI 助教团” action after save state.

- [ ] **Step 3: Verify compile**
  - Run: `./gradlew.bat :composeApp:compileDebugKotlinAndroid --no-daemon`
  - Expected: BUILD SUCCESSFUL.

## Chunk 4: Final Verification

### Task 4: Fresh full verification before completion claim

**Files:**
- Modify: none

- [ ] **Step 1: Run focused tests**
  - Run: `./gradlew.bat :composeApp:testDebugUnitTest --tests org.example.front.pages.main.HomeEntryPolicyTest --tests org.example.front.pages.plan.LearningSpaceAiPersonaTest`
  - Expected: PASS.

- [ ] **Step 2: Run compile gate**
  - Run: `./gradlew.bat :composeApp:compileDebugKotlinAndroid --no-daemon`
  - Expected: BUILD SUCCESSFUL.
