# 背诵文章按学习空间路由 Implementation Plan

> **For agentic workers:** REQUIRED: Use superpowers:subagent-driven-development (if subagents available) or superpowers:executing-plans to implement this plan. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 让背诵文章按当前激活学习空间返回，并将默认文章收敛为四六级、考研各一篇。

**Architecture:** 后端在 `recite_articles` 中补 `space_id`，服务层通过当前激活学习空间筛选文章。初始化数据只为 demo 账号的 `CET` 与 `POSTGRAD` 空间各写入一篇默认背诵文章，避免不同场景文章混杂。

**Tech Stack:** Kotlin、Spring Boot、Exposed、MySQL、MockK、JUnit5

---

### Task 1: 测试先行锁定行为

**Files:**
- Modify: `backen/src/test/kotlin/com/eduapp/backen/service/ReciteArticleServiceTest.kt`

- [ ] **Step 1: 写失败测试，覆盖“列表按激活空间读取”**
- [ ] **Step 2: 运行单测，确认因为接口签名/实现未更新而失败**
- [ ] **Step 3: 补“创建文章写入当前空间”测试**
- [ ] **Step 4: 再次运行单测，确认失败原因正确**

### Task 2: 落地空间归属逻辑

**Files:**
- Modify: `backen/src/main/kotlin/com/eduapp/backen/repository/tables/Tables.kt`
- Modify: `backen/src/main/kotlin/com/eduapp/backen/repository/RepositoryModels.kt`
- Modify: `backen/src/main/kotlin/com/eduapp/backen/repository/ReciteArticleRepository.kt`
- Modify: `backen/src/main/kotlin/com/eduapp/backen/service/ReciteArticleService.kt`
- Modify: `backen/src/main/kotlin/com/eduapp/backen/config/DatabaseConfig.kt`
- Modify: `backen/src/main/resources/sql/edu_app_schema.sql`

- [ ] **Step 1: 为 `recite_articles` 补 `space_id` 字段定义**
- [ ] **Step 2: 调整仓储查询与插入逻辑，统一要求 `space_id`**
- [ ] **Step 3: 在服务层接入当前激活空间**
- [ ] **Step 4: 写数据库迁移，回填旧数据并补索引/外键**
- [ ] **Step 5: 运行单测，确认变更通过**

### Task 3: 重写默认背诵文章数据

**Files:**
- Modify: `backen/src/main/resources/sql/edu_app_seed_data.sql`

- [ ] **Step 1: 删除旧的批量背诵文章生成段**
- [ ] **Step 2: 仅保留 demo 用户 CET/POSTGRAD 各一篇默认文章**
- [ ] **Step 3: 检查字段与新 schema 对齐**

### Task 4: 验证

**Files:**
- Verify: `backen/src/test/kotlin/com/eduapp/backen/service/ReciteArticleServiceTest.kt`

- [ ] **Step 1: 运行背诵文章相关单测**
- [ ] **Step 2: 检查关键 diff，确认只改动背诵文章链路与 seed**
- [ ] **Step 3: 向用户说明数据库需要重新初始化或执行更新**
