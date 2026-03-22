# Home UI Refresh Implementation Plan

> **For agentic workers:** REQUIRED: Use superpowers:subagent-driven-development (if subagents available) or superpowers:executing-plans to implement this plan. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 在不改变学习主页功能、信息顺序、交互路径的前提下，完成“高级教育产品感”UI重构，并保持行为零回归。

**Architecture:** 保持现有 `Route/StateHolder/Store/API` 逻辑不动，仅调整主题 token 与主页 Composable 的视觉层。先用小范围可测试纯函数锁定原有倒计时行为，再分模块重绘页面卡片，最后做构建与行为一致性验证。

**Tech Stack:** Kotlin Multiplatform, Jetpack Compose Material3, Kotlin Test, Gradle

---

关联技能：`@compose-ui` `@verification-before-completion` `@executing-plans`

## 文件结构映射（实施前确认）

- 修改：`composeApp/src/commonMain/kotlin/org/example/front/ui/theme/EduTheme.kt`
  - 职责：统一全局色板、字体层级与形状 token。
- 修改：`composeApp/src/commonMain/kotlin/org/example/front/pages/common/LearningUiStyle.kt`
  - 职责：统一页面级间距、圆角、透明度、卡片样式 token。
- 修改：`composeApp/src/commonMain/kotlin/org/example/front/pages/main/MainPageComponents.kt`
  - 职责：主页各卡片 UI 同结构重绘（仅表现层）。
- 新增：`composeApp/src/commonMain/kotlin/org/example/front/pages/main/MainPageCountdown.kt`
  - 职责：承载倒计时文案解析纯函数，避免该逻辑继续隐含在大文件私有函数中。
- 新增：`composeApp/src/commonTest/kotlin/org/example/front/pages/main/MainPageCountdownTest.kt`
  - 职责：锁定倒计时解析语义，防止 UI 改造引发展示文本回归。

---

## Chunk 1: 视觉重构护栏（TDD锁定倒计时行为）

### Task 1: 提取并测试倒计时解析函数（行为必须不变）

**Files:**
- Create: `composeApp/src/commonMain/kotlin/org/example/front/pages/main/MainPageCountdown.kt`
- Modify: `composeApp/src/commonMain/kotlin/org/example/front/pages/main/MainPageComponents.kt`
- Test: `composeApp/src/commonTest/kotlin/org/example/front/pages/main/MainPageCountdownTest.kt`

- [ ] **Step 1: 先写失败测试（覆盖现有语义）**

```kotlin
package org.example.front.pages.main

import kotlin.test.Test
import kotlin.test.assertEquals

class MainPageCountdownTest {
    @Test
    fun parses_d_minus() {
        assertEquals("12", resolveCountdownDaysLabel("D-12"))
    }

    @Test
    fun parses_d_day() {
        assertEquals("0", resolveCountdownDaysLabel("D-Day"))
    }

    @Test
    fun parses_d_plus() {
        assertEquals("3", resolveCountdownDaysLabel("D+3"))
    }

    @Test
    fun falls_back_for_unknown() {
        assertEquals("--", resolveCountdownDaysLabel("unknown"))
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `.\gradlew.bat :composeApp:allTests --tests org.example.front.pages.main.MainPageCountdownTest`  
Expected: FAIL，提示 `resolveCountdownDaysLabel` 未定义。

- [ ] **Step 3: 最小实现并替换旧私有函数调用**

```kotlin
package org.example.front.pages.main

internal fun resolveCountdownDaysLabel(currentSpaceDday: String?): String {
    val raw = currentSpaceDday?.trim().orEmpty()
    return when {
        raw.startsWith("D-") -> raw.removePrefix("D-").ifBlank { "--" }
        raw.equals("D-Day", ignoreCase = true) -> "0"
        raw.startsWith("D+") -> raw.removePrefix("D+").ifBlank { "0" }
        else -> "--"
    }
}
```

- [ ] **Step 4: 运行测试确认通过**

Run: `.\gradlew.bat :composeApp:allTests --tests org.example.front.pages.main.MainPageCountdownTest`  
Expected: PASS（`BUILD SUCCESSFUL` 且 4 tests passed）。

- [ ] **Step 5: 提交一次小提交**

```bash
git add composeApp/src/commonMain/kotlin/org/example/front/pages/main/MainPageCountdown.kt composeApp/src/commonMain/kotlin/org/example/front/pages/main/MainPageComponents.kt composeApp/src/commonTest/kotlin/org/example/front/pages/main/MainPageCountdownTest.kt
git commit -m "test: lock countdown label behavior before home UI refactor"
```

---

## Chunk 2: 全局视觉 token 统一（不改页面逻辑）

### Task 2: 重设主题 token（颜色、字体、形状）

**Files:**
- Modify: `composeApp/src/commonMain/kotlin/org/example/front/ui/theme/EduTheme.kt`
- Modify: `composeApp/src/commonMain/kotlin/org/example/front/pages/common/LearningUiStyle.kt`
- Verify: `composeApp/src/commonMain/kotlin/org/example/front/App.kt`（无需改动，仅确认主题入口不破坏）

- [ ] **Step 1: 更新 `EduTheme.kt` 的 Light/Dark 色阶和 Typography 层级**
- [ ] **Step 2: 在 `LearningUiStyle.kt` 统一间距/圆角/透明度 token（对齐 8dp 节奏与 12/16/20 圆角）**
- [ ] **Step 3: 编译验证无语法与依赖回归**

Run: `.\gradlew.bat :composeApp:compileKotlinAndroid`  
Expected: PASS（`BUILD SUCCESSFUL`）。

- [ ] **Step 4: 提交一次小提交**

```bash
git add composeApp/src/commonMain/kotlin/org/example/front/ui/theme/EduTheme.kt composeApp/src/commonMain/kotlin/org/example/front/pages/common/LearningUiStyle.kt
git commit -m "feat: unify premium education visual tokens for home refresh"
```

---

## Chunk 3: 学习主页卡片重绘（同结构、同功能）

### Task 3: 重绘顶部摘要与今日计划区域

**Files:**
- Modify: `composeApp/src/commonMain/kotlin/org/example/front/pages/main/MainPageComponents.kt`

- [ ] **Step 1: 重绘 `MainSummaryStrip`（信息头卡、状态标签、按钮样式统一）**
- [ ] **Step 2: 重绘 `LearningHeroCard` 与 `SummaryMetric`（层级、留白、边界统一）**
- [ ] **Step 3: 优化 `TodayTaskTicker` 的可读性样式（不改轮播行为）**
- [ ] **Step 4: 运行定向编译验证**

Run: `.\gradlew.bat :composeApp:compileKotlinMetadata`  
Expected: PASS（`BUILD SUCCESSFUL`）。

- [ ] **Step 5: 提交一次小提交**

```bash
git add composeApp/src/commonMain/kotlin/org/example/front/pages/main/MainPageComponents.kt
git commit -m "feat: restyle home summary and today plan modules"
```

### Task 4: 重绘倒计时统计、薄弱点、推荐卡片

**Files:**
- Modify: `composeApp/src/commonMain/kotlin/org/example/front/pages/main/MainPageComponents.kt`
- Modify: `composeApp/src/commonMain/kotlin/org/example/front/pages/main/MainPageScreen.kt`（仅在容器层微调需要时）

- [ ] **Step 1: 重绘 `MixedSizeCards` 与 `StatSmallCard`（保持数据与语义不变）**
- [ ] **Step 2: 重绘 `WeakPointsCard`（进度条与文字对齐优化）**
- [ ] **Step 3: 重绘 `RecommendationFlowCard`（优先级强调更克制）**
- [ ] **Step 4: 若需要，仅对 `MainPageScreen.kt` 做容器级样式微调**
- [ ] **Step 5: 运行定向编译验证**

Run: `.\gradlew.bat :composeApp:compileKotlinAndroid`  
Expected: PASS（`BUILD SUCCESSFUL`）。

- [ ] **Step 6: 提交一次小提交**

```bash
git add composeApp/src/commonMain/kotlin/org/example/front/pages/main/MainPageComponents.kt composeApp/src/commonMain/kotlin/org/example/front/pages/main/MainPageScreen.kt
git commit -m "feat: restyle home metrics weak-points and recommendations cards"
```

---

## Chunk 4: 全量验证与交付

### Task 5: 回归验证与收尾提交

**Files:**
- Verify: `composeApp/src/commonMain/kotlin/org/example/front/pages/main/*`
- Verify: `composeApp/src/commonMain/kotlin/org/example/front/ui/theme/*`
- Verify: `composeApp/src/commonMain/kotlin/org/example/front/pages/common/LearningUiStyle.kt`

- [ ] **Step 1: 运行测试（含新增倒计时测试）**

Run: `.\gradlew.bat :composeApp:allTests --tests org.example.front.pages.main.MainPageCountdownTest`  
Expected: PASS。

- [ ] **Step 2: 运行模块构建验证**

Run: `.\gradlew.bat :composeApp:assembleDebug`  
Expected: PASS（`BUILD SUCCESSFUL`）。

- [ ] **Step 3: 手工行为一致性检查（不改功能路径）**
  - Loading/Error/Success 三态显示正常。
  - 刷新按钮行为与原来一致。
  - 空间切换入口行为与原来一致。
  - 今日任务轮播行为与原来一致。
  - 推荐列表展示行为与原来一致。

- [ ] **Step 4: 最终提交**

```bash
git add composeApp/src/commonMain/kotlin/org/example/front/ui/theme/EduTheme.kt composeApp/src/commonMain/kotlin/org/example/front/pages/common/LearningUiStyle.kt composeApp/src/commonMain/kotlin/org/example/front/pages/main/MainPageComponents.kt composeApp/src/commonMain/kotlin/org/example/front/pages/main/MainPageScreen.kt composeApp/src/commonMain/kotlin/org/example/front/pages/main/MainPageCountdown.kt composeApp/src/commonTest/kotlin/org/example/front/pages/main/MainPageCountdownTest.kt
git commit -m "feat: refresh learning home UI with premium visual system"
```

