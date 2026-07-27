# CLAUDE.md

本文件为 Claude Code（claude.ai/code）在此仓库中工作时提供指引。

## 项目概述

**知间 (ZhiJian)** — AI 驱动的备考学习 App，面向考研、英语四六级等场景。功能涵盖模板化学习空间、多智能体 AI 助学团、拍照判题、背诵检查、错题本、学习计划和流式分析反馈。

## 仓库结构

三个独立的 Gradle 项目（非多模块构建）：

- **`backen-ktor/`** — 当前主力后端：Kotlin + Ktor + Koin + Exposed（JDK 21，Gradle 9.6.1，MySQL 8）。整洁架构（六边形架构）。
- **`front/`** — Kotlin Multiplatform + Compose Multiplatform 前端（Android + iOS，Ktor Client）。
- **`backen-springboot-legacy/`** — 旧 Spring Boot 后端（已归档，不再维护）。

每个目录有自己的 `gradlew.bat` / `gradlew`，Gradle 命令必须在对应目录内执行。

## 构建与运行命令

### 后端（backen-ktor）

```powershell
cd backen-ktor
.\gradlew.bat compileKotlin     # 编译
.\gradlew.bat build -x test     # 构建 jar + dist（跳过测试）
.\gradlew.bat run               # 启动服务 → localhost:8080
```

运行时环境变量（参见 `application.conf`）：
- `DEEPSEEK_API_KEY`（AI 功能所需；未设置时自动降级）
- `DEEPSEEK_BASE_URL`（默认 `https://api.deepseek.com`）
- `MYSQL_URL`、`MYSQL_USER`、`MYSQL_PASSWORD`（数据库连接）
- `SERVER_PORT`（默认 8080）

`backen-ktor/run-local.sh` 为本地开发脚本（git-ignored，含密钥）。

### 前端

```powershell
cd front
.\gradlew.bat :composeApp:installDebug    # 构建并安装 Android debug APK
.\gradlew.bat test                         # 运行通用测试
```

前端需要 `local.properties`（配置 `sdk.dir` 和 `backendBaseUrl`）。

## 后端架构（backen-ktor）

整洁架构 / 六边形架构，依赖反转：

```
api/dto/            — 请求/响应 DTO（@Serializable，表示层）
domain/model/       — 领域实体（纯数据，无框架依赖）
domain/repository/  — 仓储接口（用例层依赖的端口）
domain/usecase/     — 业务逻辑（仅依赖仓储接口，不依赖数据层）
domain/service/     — 纯算法引擎（TextCleaner、PhotoRuleEngine、ReciteComparisonEngine）
domain/exception/   — AppException 异常体系
data/repository/    — 仓储实现（Exposed ORM，实现 domain 接口）
data/database/      — Exposed 表定义 + DatabaseFactory（自动迁移）
integration/ai/     — AI 端口 + 适配器（DeepSeek HTTP 客户端、网关、编排器）
plugin/             — Ktor 插件（RequestId、SessionAuth、ExceptionHandler）
routing/            — HTTP 路由定义（薄处理层，使用 call.di<T>() 注入）
config/             — AppConfig（读取 application.conf）、DeepSeekConfig、SessionConfig
di/                 — Koin 模块（绑定接口 → 实现）
```

核心设计决策：
- **仓储接口在 domain 层，实现在 data 层**——用例层永远不引入数据层代码
- **`call.di<T>()`** 泛型实化辅助函数，替代冗长的 `call.application.getKoin().get<T>()`
- **`respondOk<T>(data)`** 泛型实化辅助函数（`routing/ApiResponses.kt`），保留泛型类型以正确序列化
- **SSE 流式**：自研 `SseSession`（`routing/Sse.kt`），零外部 SSE 依赖
- 用户 ID 为手动分配 BIGINT（非自增）
- 基于会话的认证：`SessionTokenService`（内存存储）+ BCrypt 密码哈希
- `DeepSeekChatAdapter` 同时实现 `ChatCompletionPort` / `JsonCompletionPort` / `StreamingCompletionPort`
- AI 密钥仅通过 `DEEPSEEK_API_KEY` 环境变量注入，绝不出现在代码或已跟踪的配置文件中

## AI 架构（面试重点）

### 整体设计：端口-适配器模式

AI 能力通过接口（端口）抽象，DeepSeek 作为适配器实现。**换模型只需实现端口，不碰业务逻辑**：

```
┌─────────────────────────────────────┐
│  领域用例层（AnalyzeService 等）     │  只依赖端口接口
├─────────────────────────────────────┤
│  端口接口（Ports.kt / AiGateways.kt）│  五个核心端口：
│  - ChatCompletionPort               │    通用文本对话
│  - JsonCompletionPort               │    结构化 JSON 输出
│  - StreamingCompletionPort          │    Token 级流式输出
│  - PhotoJudgeGateway                │    拍照判题专用
│  - ReciteAdviceGateway              │    背诵建议专用
├─────────────────────────────────────┤
│  适配器（DeepSeekChatAdapter 等）    │  使用 Ktor CIO 引擎直调 HTTP API
│  - SSE 流式解析（readUTF8Line）     │    手写，零第三方 SSE 依赖
│  - 指数退避重试（最多 N 次）        │
│  - 错误分类：TIMEOUT / AUTH /       │
│    NETWORK / SERVICE_UNAVAILABLE    │
└─────────────────────────────────────┘
```

### 拍照判题：四级级联降级

```
Route → AnalyzeService.analyzePhoto()
  │
  ├─ 级别 A：AI 带标准答案判题  → judgeWithStandard()
  │   └─ DeepSeek JSON 模式，confidence 不足触发二次复核
  │
  ├─ 级别 B：AI 自行推导判题    → judgeDirect()
  │   └─ AI 先推标准答案再判，置信度不足 → 复核
  │
  ├─ 级别 C：AI 解题 + 判题     → solveStandardAnswer()
  │   └─ AI 只解题（不判），再用解出的答案判
  │
  └─ 级别 D：规则引擎兜底       → PhotoRuleEngine
      └─ 关键词提取 + Levenshtein 相似度 + 公式计算
         零 AI 依赖，永远可用
```

每一级失败自动降级，上层异常被 catch 后不中断流程。结果持久化到 `problem_records` 表。

**流式版本**（`POST /photo/stream`）：跳过级联，直接用 `StreamingCompletionPort.streamText()` 实现 DeepSeek 原生 token 级实时输出。失败时退化到阻塞式级联。

### 背诵检查：LCS + AI 增强

```
Route → AnalyzeService.analyzeRecite()
  │
  ├─ LCS 比对：ReciteComparisonEngine.compare()
  │   └─ 最长公共子序列 DP 算法 O(mn)
  │      提取 missingWords / wrongWords
  │      计算 accuracy = LCS 长度 ÷ 原文长度 × 100%
  │      分级建议：95%+ 鼓励 / 漏读补全 / 易混词提示
  │
  └─ AI 建议：DeepSeekReciteAdviceGateway.enhanceRecite()
      └─ JSON 模式输出 {"suggestion": "..."}
         失败 → 规则建议兜底
         低分（< 90%）自动写入错题本 + 刷新推荐
```

**流式版本**（`POST /recite/stream`）：LCS 瞬间完成，AI 建议部分用 `StreamingCompletionPort` 真流式输出。

### 助学团：多智能体编排

```
Route → AssistantOrchestrator.chat() / chatStream()
  │
  ├─ 关键词工具（AssistantToolExecutor，8 个工具）
  │   ├─ context 型：plan_query / wrongbook_query    → 注入 LLM 上下文
  │   └─ mutating 型：plan_create|update|delete /
  │       target_date_update / recite_article_create /
  │       recommendation_generate                    → 直接回复，跳过 LLM
  │
  ├─ 并行 Solver + Reviewer
  │   ├─ Solver：「提取已知条件 → 2~4 步可执行步骤」
  │   └─ Reviewer：「识别 1~3 条风险/易错点」
  │   └─ 两者通过 coroutineScope { async { ... } } 同时调用，非串行
  │
  ├─ Coach 综合
  │   └─ 流式 SSE（DeepSeekTokenStreamResult）
  │       实时推送增量 token
  │   └─ 失败 → 单 Agent fallback
  │
  └─ 延迟计划创建
      └─ LLM 输出中检测计划草稿 → 解析 → 持久化
         支持日期表达式：「明天」「下周」「第 3 天」「1 月 15 日」
```

**自定义助教人设**：每个空间可配置 AI 名称/头像/人设描述，所有 prompt 均注入用户设定。

### 通用 HTTP 客户端（DeepSeekChatAdapter）

- 单一适配器实现三个端口（`ChatCompletionPort` + `JsonCompletionPort` + `StreamingCompletionPort`）
- Ktor CIO 引擎，纯异步非阻塞
- 流式：`preparePost` → `execute` → `readUTF8Line` 循环解析 SSE
- 错误分类：`classify(ex)` 按异常类型映射到 `TIMEOUT / AUTH / NETWORK / SERVICE_UNAVAILABLE`
- 指数退避：`sleepBackoff(attempt)` → `backoffMillis × attempt`
- 推理模型检测：`isReasonerModel()` 自动禁用 temperature 参数

### 配置与安全性

- API 密钥仅从 `DEEPSEEK_API_KEY` 环境变量注入，代码和配置文件中不留明文
- `enabled = apiKey.isNotBlank()`：未配置时所有 AI 调用返回 null，上层优雅降级
- 每个 AI 调用都有独立超时：connect / read / request / streamIdle

## 测试

- 后端：7 个测试文件（50+ 用例）——引擎算法、Auth/Session 用例、工具类
- 前端：21 个测试文件——SSE 解析器、倒计时、FeatureConfig、StateHolder 等
- 运行：`cd backen-ktor && .\gradlew.bat test` / `cd front && .\gradlew.bat test`

## 关键环境

- Windows——使用 `.\gradlew.bat`（非 `./gradlew`）
- Shell 为 bash，但 Gradle 命令是 Windows batch
- Gradle wrapper 9.6.1，JDK 21 位于 `D:\jdk`
- Android 模拟器后端地址：`http://10.0.2.2:8080`
