# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project Overview

**知间 (ZhiJian)** — An AI-powered learning app for exam prep (postgrad entrance, CET-4/6). Features template-based learning spaces, multi-agent AI assistant, photo question judging, recitation checking, wrong book, study plans, and streaming analysis feedback.

## Repository Structure

Two independent Gradle projects (not a multi-module build):

- **`backen/`** — Original Spring Boot backend (legacy, no longer maintained)
- **`backen-ktor/`** — **Current backend**: Kotlin + Ktor + Koin + Exposed (JDK 21, Gradle 9.6.1, MySQL 8). Clean/hexagonal architecture.
- **`front/`** — Kotlin Multiplatform + Compose Multiplatform frontend (Android + iOS, Ktor Client)

Each has its own `gradlew.bat` / `gradlew` — always run Gradle commands from within the respective directory.

## Build & Run Commands

### Backend (backen-ktor)

```powershell
cd backen-ktor
.\gradlew.bat compileKotlin     # Compile
.\gradlew.bat build -x test     # Build jar + dist (skip tests)
.\gradlew.bat run               # Start server on localhost:8080
```

Environment variables for running (see `application.conf` for defaults):
- `DEEPSEEK_API_KEY` (required for AI features; unset → graceful fallback)
- `DEEPSEEK_BASE_URL` (default: `https://api.deepseek.com`)
- `MYSQL_URL`, `MYSQL_USER`, `MYSQL_PASSWORD` (database)
- `SERVER_PORT` (default: 8080)

A local run script `backen-ktor/run-local.sh` sets these for development (git-ignored, contains secrets).

### Frontend

```powershell
cd front
.\gradlew.bat :composeApp:installDebug    # Build & install Android debug APK
.\gradlew.bat test                         # Run common tests
```

Frontend needs `local.properties` with `sdk.dir` and `backendBaseUrl`.

## Architecture (backen-ktor)

Clean/hexagonal architecture with dependency inversion:

```
api/dto/            — Request/Response DTOs (@Serializable, presentation layer)
domain/model/       — Domain entities (pure data, no framework dependencies)
domain/repository/  — Repository interfaces (ports that use cases depend on)
domain/usecase/     — Business logic (depends only on repository interfaces, not on data layer)
domain/service/     — Pure algorithm engines (TextCleaner, PhotoRuleEngine, ReciteComparisonEngine)
domain/exception/   — AppException hierarchy
data/repository/    — Repository implementations (Exposed ORM, implementing domain interfaces)
data/database/      — Exposed Table definitions + DatabaseFactory (auto-migration)
integration/ai/     — AI ports + adapters (DeepSeek HTTP client, gateways, orchestrator)
plugin/             — Ktor plugins (RequestId, SessionAuth, ExceptionHandler)
routing/            — HTTP route definitions (thin handlers, call.di<T>() for DI)
config/             — AppConfig (reads application.conf), DeepSeekConfig, SessionConfig
di/                 — Koin modules (wires interfaces → implementations)
```

Key design decisions:
- **Repository interfaces in domain, implementations in data** — use cases never import data layer
- **`call.di<T>()`** reified helper replaces verbose `call.application.getKoin().get<T>()` in routes
- **`respondOk<T>(data)`** reified helper (in `routing/ApiResponses.kt`) preserves generic type for serialization
- **SSE streaming** via hand-rolled `SseSession` in `routing/Sse.kt` (no external SSE dependency)
- User IDs are manually assigned BIGINT (not auto-increment)
- Session-based auth with `SessionTokenService` (in-memory) + BCrypt passwords
- `DeepSeekChatAdapter` implements `ChatCompletionPort` / `JsonCompletionPort` / `StreamingCompletionPort`
- AI key only via `DEEPSEEK_API_KEY` env var (never in code or tracked config)

## AI 架构（面试重点）

### 整体设计：端口-适配器模式

AI 能力通过接口（端口）抽象，DeepSeek 作为适配器实现。**换模型只需实现端口，不碰业务逻辑**：

```
┌─────────────────────────────────────┐
│  领域用例层 (AnalyzeService 等)      │  只依赖端口接口
├─────────────────────────────────────┤
│  端口接口 (Ports.kt / AiGateways.kt) │  三个核心端口:
│  - ChatCompletionPort               │    通用对话
│  - JsonCompletionPort               │    结构化 JSON 输出
│  - StreamingCompletionPort          │    Token 级流式
│  - PhotoJudgeGateway                │    拍照判题专用
│  - ReciteAdviceGateway              │    背诵建议专用
├─────────────────────────────────────┤
│  适配器 (DeepSeekChatAdapter 等)     │  用 Ktor CIO 引擎直调 HTTP API
│  - SSE 流式解析 (readUTF8Line)       │    手写，零第三方 SSE 依赖
│  - 指数退避重试 (最多 N 次)          │
│  - 错误分类: TIMEOUT/AUTH/NETWORK/   │
│    SERVICE_UNAVAILABLE              │
└─────────────────────────────────────┘
```

### 拍照判题：四级级联降级

```
Route → AnalyzeService.analyzePhoto()
  │
  ├─ 级别 A: AI 带标准答案判题  → judgeWithStandard()
  │   └─ DeepSeek JSON 模式, confidence 不足触发二次复核
  │
  ├─ 级别 B: AI 自行推导判题    → judgeDirect()
  │   └─ AI 先推标准答案再判，置信度不足→复核
  │
  ├─ 级别 C: AI 解题+判题       → solveStandardAnswer()
  │   └─ AI 只解题(不判)，再用解出的答案判
  │
  └─ 级别 D: 规则引擎兜底       → PhotoRuleEngine
      └─ 关键词提取 + Levenshtein 相似度 + 公式计算
         零 AI 依赖，永远可用
```

每一级失败自动降级，上层抛异常被 catch 后不中断流程。结果持久化到 `problem_records` 表。

**流式版本** (`POST /photo/stream`)：跳过级联，直接用 `StreamingCompletionPort.streamText()` 实现 DeepSeek 原生 token 级实时输出。失败时退化到阻塞式级联。

### 背诵检查：LCS + AI 增强

```
Route → AnalyzeService.analyzeRecite()
  │
  ├─ LCS 比对: ReciteComparisonEngine.compare()
  │   └─ 最长公共子序列 DP 算法 O(mn)
  │      提取 missingWords / wrongWords
  │      计算 accuracy = LCS 长度 / 原文长度 × 100%
  │      分级建议: 95%+ 鼓励 / 漏读补全 / 易混词提示
  │
  └─ AI 建议: DeepSeekReciteAdviceGateway.enhanceRecite()
      └─ JSON 模式输出 {"suggestion": "..."}
         失败→规则建议兜底
         低分(<90%) 自动写入错题本 + 刷新推荐
```

**流式版本** (`POST /recite/stream`)：LCS 瞬间完成，AI 建议部分用 `StreamingCompletionPort` 真流式输出。

### 助学团：多智能体编排

```
Route → AssistantOrchestrator.chat() / chatStream()
  │
  ├─ 关键词工具 (AssistantToolExecutor, 8 个工具)
  │   ├─ context 型: plan_query / wrongbook_query   → 注入 LLM 上下文
  │   └─ mutating 型: plan_create|update|delete /
  │       target_date_update / recite_article_create /
  │       recommendation_generate                   → 直接回复，跳过 LLM
  │
  ├─ 并行 Solver + Reviewer
  │   ├─ Solver: "提取已知条件→2~4步可执行步骤"
  │   └─ Reviewer: "识别1~3条风险/易错点"
  │   └─ 两者同时调用 coroutineScope { async { ... } }，非串行
  │
  ├─ Coach 综合
  │   └─ 流式 SSE (DeepSeekTokenStreamResult)
  │       实时推送增量 token
  │   └─ 失败→单 Agent fallback
  │
  └─ 延迟计划创建
      └─ LLM 输出中检测计划草稿→解析→持久化
         支持日期表达式: "明天"/"下周"/"第3天"/"1月15日"
```

**自定义助教人设**：每个空间可配置 AI 名称/头像/人设描述，所有 prompt 都注入用户设定。

### 通用 HTTP 客户端 (DeepSeekChatAdapter)

- 单一适配器实现三个端口 (`ChatCompletionPort` + `JsonCompletionPort` + `StreamingCompletionPort`)
- Ktor CIO 引擎，纯异步非阻塞
- 流式: `preparePost` → `execute` → `readUTF8Line` 循环解析 SSE
- 错误分类: `classify(ex)` 按异常类型映射到 `TIMEOUT/AUTH/NETWORK/SERVICE_UNAVAILABLE`
- 指数退避: `sleepBackoff(attempt)` → `backoffMillis * attempt`
- 推理模型检测: `isReasonerModel()` 自动禁用 temperature 参数

### 配置与安全性

- API key: 仅从 `DEEPSEEK_API_KEY` 环境变量注入，代码和配置文件中不留明文
- `enabled = apiKey.isNotBlank()`: 未配置时所有 AI 调用返回 null，上层优雅降级
- 每个 AI 调用都有独立超时: connect / read / request / streamIdle

## Testing

- 后端: 7 个测试文件 (50+ 用例) — 引擎算法、Auth/Session 用例、工具类
- 前端: 21 个测试文件 — SSE 解析器、倒计时、FeatureConfig、StateHolder 等
- 运行: `cd backen-ktor && ./gradlew.bat test` / `cd front && ./gradlew.bat test`

## Key Environment

- Windows — use `.\gradlew.bat` (not `./gradlew`)
- Shell is bash, but Gradle commands are Windows batch
- Gradle wrapper 9.6.1, JDK 21 at `D:\jdk`
- Backend URL for Android emulator: `http://10.0.2.2:8080`
