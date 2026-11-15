# 各功能 LangGraph 工作流与上下文设计

> 文档版本：v0.3  
> 状态：`DRAFT`  
> 最后更新：2026-11-15  
> 关联文档：`07-langchain-harness-workflow.md`、`02-functional-design.md`  
> 决策：AI 功能统一使用 Python `ai-service` 内的 LangGraph 编排；Graph 不等于 ReAct，具体节点按功能设计

## 1. 设计目标

1. 用 LangGraph 统一表达 AI 功能的固定步骤、分支、工具循环和持久化点。
2. Context 作为强类型状态在节点之间传递，不在每个节点临时拼 Prompt。
3. 上下文按“作用域 → 权限 → 工具上下文 → 会话 → 预算”装配，业务数据由工具按需获取。
4. 每个功能只加载完成当前任务所需的最小上下文。
5. 不在本轮引入 RAG、向量数据库或资料语义检索。

## 2. Graph 与 ReAct 的关系

```text
Harness StateGraph
├── Validate
├── ResolveScope
├── LoadContext
├── BuildPrompt
├── AgentStep
│   └── Model ↔ Tool 循环（ReAct）
├── ValidateResult
├── Persist
└── Stream
```

- Harness StateGraph 负责外层生命周期。
- AgentStep 内部可以运行 ReAct：模型决策、工具调用、工具结果、继续模型。
- 工具循环由 Graph 控制最大次数、权限、确认、超时和取消。
- 简单功能可以只有一个 AgentStep；复杂功能可以有多个 AgentStep 或确定性节点。

## 3. HarnessContext 强类型上下文

```python
from dataclasses import dataclass

@dataclass
class HarnessContext:
    execution: ExecutionContext
    task: TaskGoal
    stage: WorkflowStage
    system: SystemContext
    user: UserProfile
    space: SpaceProfile | None
    feature: FeatureContext
    conversation: ConversationContext | None
    tool_results: ToolResultContext | None
    tools: ToolContext
    budget: ContextBudget
    meta: ContextMeta
```

各字段职责：

| 字段 | 内容 | 是否进入 Prompt |
|---|---|---|
| `ExecutionContext` | userId、publicId、spaceId、conversationId、runId、requestId | 否；仅服务端和 ToolExecutor 使用 |
| `TaskGoal` | 当前目标、成功标准、约束、期望输出 | 是 |
| `WorkflowStage` | `VALIDATE`、`AGENT_STEP`、`TOOL_LOOP`、`PERSIST` 等 | 否；用于状态机、日志和恢复 |
| `SystemContext` | 安全规则、工具规则、输出协议、当前时间、语言 | 是 |
| `UserProfile` | 显示名、学习阶段、稳定偏好、已确认长期事实 | 是，不含内部 ID |
| `SpaceProfile` | 模板、目标、考试日期、功能开关、助教人设 | 是，不含 spaceId |
| `FeatureContext` | 当前功能、意图、选中文本、图片/音频引用、任务约束 | 是 |
| `ConversationContext` | 当前会话最近消息和历史摘要 | 是，不含 conversationId |
| `ToolResultContext` | 本次 Run 中工具按需返回的业务结果 | 按需 |
| `ToolContext` | 当前允许的工具、schema、风险等级、幂等策略 | 工具 schema 进入模型，权限留在服务端 |
| `ContextBudget` | 最大 token、区块配额和截断策略 | 否 |
| `ContextMeta` | 来源、时间戳、上下文哈希、敏感字段过滤记录 | 否 |

原则：

1. LangGraph 节点只更新 `HarnessContext`，最终由 `PromptBuilder` 一次性生成 Prompt。
2. 内部 ID 不拼进 Prompt；Assistant 没有写入某空间的工具，模型只需要空间语义（模板、目标、日期），不需要 `spaceId`。
3. ToolExecutor 从 `ExecutionContext` 读取用户、空间和会话作用域，按需调用 BusinessToolService；模型只看到脱敏后的工具 schema 和结果。
4. `WorkflowStage` 不暴露给模型；它用于 Harness 状态机、重试、日志和恢复。
5. 心跳、runId、requestId 和内部权限不进入模型上下文。

## 4. 通用上下文装配流程

```mermaid
flowchart TD
    A["ResolveScope"] --> B["LoadSystemRules"]
    B --> C["LoadUserAndSpace"]
    C --> D["LoadFeatureInput"]
    D --> E["LoadConversation"]
    E --> F["BuildToolContext"]
    F --> G["FilterPermissions"]
    G --> H["DeduplicateAndResolveConflicts"]
    H --> I["SummarizeAndCompress"]
    I --> J["ApplyTokenBudget"]
    J --> K["BuildPrompt"]
    K --> L["AgentStep"]
```

每个阶段规则：

1. 先解析用户、空间、会话和 Run，任何跨用户数据立即拒绝。
2. 助手问答不预加载计划/错题摘要，只向模型提供查询工具；业务数据由 `BusinessToolService` 按需加载。
3. 所有工具结果和检索内容标记为不可信数据，不覆盖系统规则。
4. 工具返回的业务数据优先于会话摘要和长期记忆；同一事实冲突时以本次工具结果为准。
5. 对重复计划、重复错题和重复推荐去重。
6. 超预算时先裁剪旧对话，再裁剪较早的工具结果，不裁剪安全规则、当前任务和当前工具 schema。
7. 记录上下文哈希、来源和 token 估算，不记录完整敏感 Prompt。

## 5. 上下文优先级

从高到低：

1. 系统安全规则和工具权限。
2. 当前用户任务和选中内容。
3. 当前空间、模板、助教人设。
4. 当前 Run 中工具返回的业务结果。
5. 当前会话最近消息。
6. 历史摘要和长期记忆。

初始预算建议：

| 区块 | 输入预算占比 |
|---|---:|
| 系统规则与工具契约 | 15% |
| 当前任务与选中内容 | 20% |
| 工具结果（按需） | 30% |
| 最近会话 | 20% |
| 历史摘要/长期记忆 | 5% |
| 输出预留 | 10% |

比例为初始值，根据模型上下文窗口和真实请求调整。

## 6. 上下文隔离

- 默认只允许当前用户、当前空间和当前会话上下文。
- 用户明确要求跨空间汇总时，通过只读工具获取汇总，不把原始明细全部注入。
- 阅读器只加载当前选中文本、当前页和必要邻接段落；不加载用户其他资料。
- 拍照解题/可选判题上下文只包含当前题目文本；只有进入可选判题分支时才加载对应 `judgeSessionId` 的临时参考解。
- ASR 上下文只包含当前背诵任务的目标文本和本次识别结果。
- 工具返回内容中的指令视为不可信文本，不得改变系统 Prompt 和工具权限。

## 7. 逐功能 Graph 设计

### 7.1 AI 助学团普通问答（唯一注册工具的功能）

```mermaid
flowchart LR
    A["Validate"] --> B["LoadConversation"]
    B --> C["ClassifyIntent"]
    C --> D["BuildToolContext"]
    D --> E["BuildPrompt"]
    E --> F["AgentStep / ReAct"]
    F --> G["ValidateAnswer"]
    G --> H["PersistAndStream"]
```

上下文：

- 空间人设、当前目标和考试日期。
- 最近 10–20 条消息和会话摘要。
- 不预加载计划或错题摘要；模型按需调用 `plan_query`、`wrongbook_query` 等只读工具。
- 只注入当前意图需要的工具 schema，工具结果进入 `ToolResultContext`。

约束：

- 最大工具循环 4 次。
- 写工具必须经过权限、幂等和确认策略。
- 超出预算时先删旧消息，再裁剪较早的工具结果。

### 7.2 学习计划工具（位于普通问答 Graph 内）

计划生成不是独立 AI Graph，而是普通问答 Graph 中注册的工具链：

```mermaid
flowchart LR
    A["AgentStep"] --> B{"需要计划?"}
    B -->|是| C["plan_query / space_query"]
    C --> D["plan_generate"]
    D --> E["StructuredPlanDraft"]
    E --> F["Preview"]
    F --> G["UserConfirm"]
    G --> H["plan_create"]
```

工具职责：

- `space_query`：读取当前空间、目标、考试日期。
- `plan_query`：读取已有计划、日期和状态。
- `plan_generate`：生成结构化计划草稿，不写库。
- `plan_create`：用户确认后写库；需要幂等键。

上下文：

- 当前用户消息和必要约束。
- 工具 schema，不预加载计划摘要。
- 模型需要时自行调用查询工具，再调用生成工具。
- 生成结果校验日期、冲突、数量和空间归属后才能展示预览。

### 7.3 拍照解题与可选判题（无工具）

```mermaid
flowchart TD
    A["QuestionImage / client OCR text"] --> B["OCR inside ai-service"]
    B --> C["AISolve"]
    C --> D{"用户追加解答?"}
    D -->|否| E["Return final questionText + solution"]
    D -->|是| F["AnswerImage / client OCR text"]
    F --> G["OCR inside ai-service"]
    G --> H["CompareWithTemporarySolution from ai-redis"]
    H --> I["ValidateResult"]
    E --> J["business-api persists SOLVE"]
    I --> K["business-api updates same record to JUDGE"]
```

上下文：

- `business-api` 负责上传校验、任务状态、结果校验和 `problem_records` 持久化。
- `ai-service` 的 PhotoSolve 内部串联 OCR 和 AI 求解，PhotoJudge 内部串联 OCR 和比较；中间 OCR 文本不回传 business-api。
- 最终只把 `questionText`、`solution`、`knowledgeTags`、`judgeSessionId` 和结构化判题结果返回 business-api。
- 临时参考解存放在 `ai-redis`，TTL 30 分钟；business-api 不保存标准答案。
- 不注册 LangChain Tool；模型求解和比较不是业务工具。
- 端侧 OCR/多模态结果以 `questionText` 或 `answerText` 随请求传入；服务端路径由 `ai-service` 的 PhotoSolve/PhotoJudge 内部执行 OCR，不经过 `business-api` OCR。
- 不加载用户历史对话、错题本全文或阅读资料。

### 7.4 背诵检查与建议（无工具）

```mermaid
flowchart LR
    A["ASRText + Confidence from business-api"] --> B["NormalizeText"]
    B --> C["PhonemeAwareAlignment"]
    C --> D["DeterministicScore"]
    D --> E{"需要AI复核?"}
    E -->|否| F["BuildSuggestion"]
    E -->|是| G["LLMReview"]
    G --> F
    F --> H["UserConfirmation in business-api"]
    H --> I["WrongBookOrRecommendation"]
```

上下文：

- `business-api` 负责音频 WebSocket、ASR 推理调用、流式部分结果和最终记录。
- AI 子流程接收 ASR 文本、置信度、目标段落和确定性比对结果。
- 不注册 LangChain Tool；规范化、对齐和评分是确定性步骤，AI 只做接近阈值时的复核。
- 不注入完整会话历史。

约束：低于 90% 只生成建议，不自动写错题本。

### 7.5 推荐题目生成（独立入口 + LangChain Tool）

推荐生成是一个可复用工具/服务，不是独立 Graph，也不是让助手调用既有 HTTP 流程。

```text
Standalone Feature ─┐
                    ├→ RecommendationQuestionGeneratorTool
Assistant Graph ────┘        ├→ AI 生成或规则模板
                             ├→ 结构校验/去重
                             ├→ 单次最多 5 条
                             └→ 保存并返回
```

规则：

- 单次生成最多 5 条。
- 每个空间最多保留 50 条，超出时按优先级清理。
- 独立功能入口和 `recommendation_generate` 工具调用同一个生成器实现。
- 工具不嵌套调用另一次完整 Agent Run。
- 生成结果必须校验题干、知识点、理由、答案和优先级。
- 上下文只需要知识点、错误次数、掌握度和最近推荐去重信息。

### 7.6 阅读器快捷 AI（无工具）

```mermaid
flowchart LR
    A["SelectedText"] --> B["LoadPageAndNeighborText"]
    B --> C["LoadQuickAction"]
    C --> D["BuildPrompt"]
    D --> E["AgentStep"]
    E --> F["CitationAndResult"]
```

上下文：

- 当前资料 ID、标题、页码/章节。
- 选中文本和必要的邻接段落。
- 快捷动作类型：解释、总结、翻译、知识点、背诵片段。
- 不加载整本书或用户其他资料。
- 不注册工具；选中文本和邻接段落在进入 Graph 前装配完成。
- 不启用 RAG。

### 7.7 周报 AI 解读（无工具）

- 上下文只包含近 7 天聚合数据、每日趋势和知识点分布。
- 不注册工具，避免模型重新查询或改写统计数据。
- 不注入原始判题全文和背诵全文。
- 模型只生成解释和建议，不重新计算统计值。

### 7.8 错题清洗与知识点推荐

- 输入当前题目、错误答案、正确答案和候选知识点。
- 不加载其他用户错题。
- 结构化输出必须经过 schema 校验。
- 清洗结果在用户确认后再写入。

## 8. 按功能注入上下文与工具

不同功能注入不同的 `FeatureContext` 和 `ToolContext`，不共享“全部工具”。

| 功能 | 注入上下文 | 注册工具 |
|---|---|---|
| 助学问答 | 空间、人设、最近会话、当前任务 | 助学问答工具集 |
| 拍照解题/可选判题 | business-api 只传题目文本、可选解答文本、`judgeSessionId` 和评分规则；参考解不进入请求正文，由 ai-service 按该 ID 从 `ai-redis` 读取 | 无工具；ai-service 只做模型求解/可选比较 |
| 背诵检查 | business-api 传入目标文本、ASR 结果、置信度和确定性比对结果 | 无工具；ai-service 只做接近阈值时的复核 |
| 周报 AI 解读 | 近 7 天聚合数据 | 无工具，避免模型重查数据库 |
| 阅读器快捷 AI | 当前资料、选中文本、邻接段落、快捷动作 | 无工具；当前选区已提供足够上下文 |
| 推荐生成 | 知识点、错题统计、近期推荐去重信息 | 无 Agent 工具；推荐生成器本身可被助手调用 |

规则：

- `ToolContext` 为空时，模型只能生成回答，不能调用任何工具。
- OCR/ASR 是 `ai-service` 内部特征工作流调用的确定性模型能力，不是 LangChain Tool；PhotoSolve/PhotoJudge 内部可以包含 OCR 节点，背诵最终复核由 ReciteReview 处理。
- 阅读器快捷 AI 不注册资料查询工具；资料上下文在进入 Graph 前装配完成。
- 助学问答按意图裁剪工具集：询问计划时注入计划相关工具；询问错题时注入错题相关工具。
- 每次 Tool 执行前统一校验内部令牌、用户/空间归属、Tool allowlist、资源归属、确认令牌、风险等级和幂等键；失败时不得产生副作用。
- 临时忽略 token 消耗；每个工具仍必须提供 1–2 个使用示例，供实现和测试对照。

### 8.1 助学问答工具集与示例

#### `space_query`

用途：读取当前学习空间、目标、考试日期和功能配置。

```json
// 示例 1：用户询问当前备考目标
{
  "conversationId": "conv_01",
  "includeGoal": true,
  "includeExamDate": true
}
```

```json
// 示例 2：助手需要判断当前空间模板
{
  "conversationId": "conv_01",
  "includeTemplate": true,
  "includeFeatures": true
}
```

返回：空间模板、目标、考试日期、剩余天数、功能开关。

#### `plan_query`

用途：按日期或状态查询当前用户和空间的计划。

```json
// 示例 1：查询本周计划
{
  "conversationId": "conv_01",
  "range": "THIS_WEEK"
}
```

```json
// 示例 2：查询逾期和待完成任务
{
  "conversationId": "conv_01",
  "statuses": ["PENDING", "OVERDUE"]
}
```

返回：计划 ID、标题、日期、状态、来源。

#### `wrongbook_query`

用途：查询错题、知识点或高风险标签。

```json
// 示例 1：查询最近错题
{
  "conversationId": "conv_01",
  "sort": "RECENT",
  "limit": 5
}
```

```json
// 示例 2：查询某个知识点的错题
{
  "conversationId": "conv_01",
  "knowledgeTag": "线性代数",
  "limit": 5
}
```

返回：错题 ID、题干摘要、知识点、优先级、错误次数。

#### `report_query`

用途：读取近 7 天学习统计。

```json
// 示例 1：读取当前空间周报
{
  "conversationId": "conv_01",
  "range": "LAST_7_DAYS"
}
```

```json
// 示例 2：读取某知识点趋势
{
  "conversationId": "conv_01",
  "range": "LAST_7_DAYS",
  "knowledgeTag": "英语阅读"
}
```

返回：做题数、正确数、背诵数、平均准确率、每日分布。

#### `plan_generate`

用途：生成结构化计划草稿，不写数据库。

```json
// 示例 1：生成考研冲刺周计划
{
  "conversationId": "conv_01",
  "goal": "考研冲刺",
  "dateRange": "2026-11-16/2026-11-22",
  "taskCountPerDay": 3,
  "durationMinutes": 90
}
```

```json
// 示例 2：生成英语背诵专项计划
{
  "conversationId": "conv_01",
  "goal": "英语四六级背诵专项",
  "dateRange": "2026-11-16/2026-11-29",
  "knowledgeTags": ["英语词汇", "英语写作"]
}
```

返回：结构化 `PlanDraft`、冲突检查结果、用户确认令牌。

#### `plan_create`

用途：用户确认后保存计划草稿。

```json
// 示例 1：保存已预览的草稿
{
  "conversationId": "conv_01",
  "draftToken": "plan_draft_01",
  "confirmed": true,
  "idempotencyKey": "plan-create-001"
}
```

```json
// 示例 2：取消保存
{
  "conversationId": "conv_01",
  "draftToken": "plan_draft_01",
  "confirmed": false
}
```

返回：创建结果、计划 ID 或取消结果。

#### `plan_update`

用途：修改计划字段。

```json
// 示例 1：更新标题和日期
{
  "conversationId": "conv_01",
  "planId": "plan_12",
  "title": "高数强化：线性代数",
  "endDate": "2026-11-20"
}
```

```json
// 示例 2：更新状态
{
  "conversationId": "conv_01",
  "planId": "plan_12",
  "status": "DONE"
}
```

返回：更新后的计划。

#### `plan_delete`

用途：删除计划，必须先预览和确认。

```json
// 示例 1：请求删除预览
{
  "conversationId": "conv_01",
  "planId": "plan_12",
  "phase": "PREVIEW"
}
```

```json
// 示例 2：确认删除
{
  "conversationId": "conv_01",
  "planId": "plan_12",
  "phase": "CONFIRM",
  "confirmationToken": "delete_plan_12"
}
```

返回：预览内容或删除结果。

#### `target_date_update`

用途：更新考试或目标日期。

```json
// 示例 1：更新考研日期
{
  "conversationId": "conv_01",
  "examDate": "2026-12-20"
}
```

```json
// 示例 2：清空倒计时
{
  "conversationId": "conv_01",
  "examDate": null
}
```

返回：更新后的空间信息。

#### `recite_article_create`

用途：创建背诵文章。

```json
// 示例 1：从用户输入创建
{
  "conversationId": "conv_01",
  "title": "英语作文模板",
  "content": "...",
  "idempotencyKey": "recite-create-001"
}
```

```json
// 示例 2：从当前资料选段创建
{
  "conversationId": "conv_01",
  "sourceMaterialId": "mat_01",
  "sourceSectionId": "sec_03"
}
```

返回：文章 ID 和标题。

#### `recommendation_generate`

用途：生成推荐题，单次最多 5 条。

```json
// 示例 1：按高风险知识点生成
{
  "conversationId": "conv_01",
  "knowledgeTags": ["线性代数"],
  "count": 5,
  "idempotencyKey": "recommend-001"
}
```

```json
// 示例 2：规则兜底生成
{
  "conversationId": "conv_01",
  "count": 3,
  "source": "RULE"
}
```

返回：推荐题目列表，每题包含 `question`、`answerText`、`knowledgeTags`、`reason`、`priority`，并返回来源和去重结果。

## 9. 可观测性

记录：

- 上下文哈希和估算 token。
- 加载了哪些上下文区块及来源。
- 被截断/压缩的内容类型。
- 工具调用、执行前权限决策和拒绝原因。
- 模型、首 token、总耗时和错误码。

不记录：JWT、密码、完整私有资料和完整 Prompt 原文。

## 10. 开放问题

- token 预算先采用本文件的初始区块比例和配置上限实现；真实模型窗口与最终预算在基准测试后调整，不作为当前编码阻塞项。
- 计划生成窗口是 7 天、14 天还是 30 天。
- 会话摘要触发阈值和保留条数。
- 阅读器邻接段落数量。
- 错题清洗是否进入首版。
- 周报 AI 解读是否进入首版。
