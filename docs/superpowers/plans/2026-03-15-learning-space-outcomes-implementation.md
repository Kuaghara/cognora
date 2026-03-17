# Learning Outcomes Space Implementation Plan

> **For agentic workers:** REQUIRED: Use superpowers:subagent-driven-development (if subagents available) or superpowers:executing-plans to implement this plan. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Implement the “学习成果空间（B方案）” UI and data wiring based on the approved design spec.

**Architecture:** Extend the existing space domain model with workspace-config payloads, fetch and persist per-space secondary feature configuration through `SpaceStateHolder`, and rebuild `LearningSpaceRoute` around outcomes cards + primary feature cards + configurable secondary cards. Keep navigation boundaries: no chat input, no plan scheduling entry in this page.

**Tech Stack:** Kotlin Multiplatform, Compose Multiplatform, Kotlin test, Ktor client, Gradle.

---

## Chunk 1: Domain Helpers + TDD Red

### Task 1: Add failing tests for workspace feature config behavior

**Files:**
- Create: `front/composeApp/src/commonTest/kotlin/org/example/front/pages/plan/LearningSpaceFeatureConfigTest.kt`
- Create: `front/composeApp/src/commonMain/kotlin/org/example/front/pages/plan/LearningSpaceFeatureConfig.kt`

- [ ] **Step 1: Write failing tests**
  - Define expected defaults: photo/recite/wrongbook_quick/reserved.
  - Define ordering behavior for move operation.
  - Define top-4 projection behavior.

- [ ] **Step 2: Run test to verify failure**
  - Run: `./gradlew.bat :composeApp:testDebugUnitTest --tests org.example.front.pages.plan.LearningSpaceFeatureConfigTest`
  - Expected: FAIL due missing symbols.

## Chunk 2: Implement Helpers + Green

### Task 2: Implement minimal config helper code

**Files:**
- Modify: `front/composeApp/src/commonMain/kotlin/org/example/front/pages/plan/LearningSpaceFeatureConfig.kt`

- [ ] **Step 1: Implement feature metadata and ordering helpers**
  - Add supported feature codes and defaults.
  - Add `moveFeatureCode` and `visibleTopFeatures`.

- [ ] **Step 2: Run tests**
  - Run: `./gradlew.bat :composeApp:testDebugUnitTest --tests org.example.front.pages.plan.LearningSpaceFeatureConfigTest`
  - Expected: PASS.

## Chunk 3: API + State Wiring

### Task 3: Connect workspace-config API and state holder

**Files:**
- Modify: `front/composeApp/src/commonMain/kotlin/org/example/front/model/ApiModels.kt`
- Modify: `front/composeApp/src/commonMain/kotlin/org/example/front/network/EduApiClient.kt`
- Modify: `front/composeApp/src/commonMain/kotlin/org/example/front/pages/space/SpaceStateHolder.kt`

- [ ] **Step 1: Add workspace config models**
  - Add config response/update request model classes.

- [ ] **Step 2: Add API client methods**
  - Add `getSpaceWorkspaceConfig` and `updateSpaceWorkspaceConfig`.

- [ ] **Step 3: Extend `SpaceUiState` and holder methods**
  - Persist config map by space.
  - Load config on refresh.
  - Add update method for secondary features.

## Chunk 4: Learning Space UI Rebuild

### Task 4: Rebuild learning space page to outcomes layout

**Files:**
- Modify: `front/composeApp/src/commonMain/kotlin/org/example/front/pages/plan/LearningSpaceRoute.kt`
- Modify: `front/composeApp/src/commonMain/kotlin/org/example/front/pages/root/AppRootRoute.kt`

- [ ] **Step 1: Update route contract**
  - Add callbacks for wrongbook/recommendations/recite/photo.
  - Add callback to open space settings/manage.

- [ ] **Step 2: Implement outcomes page sections**
  - Header: 学习成果空间 + space tag.
  - Outcome cards with fallback note.
  - Primary feature cards (错题本/推荐题/背诵文章库).
  - Secondary feature cards (top 4 + 更多).
  - Assistant persona read-only card + 编辑助教入口.

## Chunk 5: Space Settings Config UI

### Task 5: Add hide/show + ordering settings for secondary features

**Files:**
- Modify: `front/composeApp/src/commonMain/kotlin/org/example/front/pages/space/SpacePages.kt`
- Modify: `front/composeApp/src/commonMain/kotlin/org/example/front/pages/root/AppRootRoute.kt`

- [ ] **Step 1: Add workspace config editing UI in space settings**
  - Render enabled/disabled feature list.
  - Provide show/hide toggle.
  - Provide ordering actions (up/down) to satisfy configurable order.

- [ ] **Step 2: Save config per space**
  - Wire save action to `SpaceStateHolder.updateWorkspaceConfig`.

## Chunk 6: Verification

### Task 6: Run required verification commands

**Files:**
- Modify: none

- [ ] **Step 1: Run focused tests**
  - Run: `./gradlew.bat :composeApp:testDebugUnitTest --tests org.example.front.pages.plan.LearningSpaceFeatureConfigTest --tests org.example.front.pages.plan.LearningSpaceAiPersonaTest`
  - Expected: PASS.

- [ ] **Step 2: Run compile gate**
  - Run: `./gradlew.bat :composeApp:compileDebugKotlinAndroid --no-daemon`
  - Expected: BUILD SUCCESSFUL.
