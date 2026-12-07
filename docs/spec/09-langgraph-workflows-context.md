# 各功能 LangGraph 工作流与上下文设计

> 文档版本：v0.3
> 状态：`DRAFT`
> 最后更新：2026-11-17
> 关联文档：`07-langchain-harness-workflow.md`、`02-functional-design.md`
> 决策：AI 功能统一使用 Python `ai-service` 内的 LangGraph 编排；Graph 不等于 ReAct，具体节点按功能设计

## 1. 设计目标

1. 用 LangGraph 统一表达 AI 功能的固定步骤、分支、工具循环和持久化点。
2. Context 作为强类型状态在节点之间传递，不在每个节点临时拼 Prompt。
3. 上下文按“作用域 → 权限 → 工具上下文 → 会话 → 预算”装配，业务数据由工具按需获取。
4. 每个功能只加载完成当前任务所需的最小上下文。
5. 不在本轮引入 RAG、向量数据库或资料语义检索。
6. AI 文本通过 `delta` 实时流出；最终结构校验并落库后才发送 `final` 和 `done`，保存失败发送 `error`。

## 2. Graph 与 ReAct 的关系

```text
Harness StateGraph
├── Validate
├── ResolveScope
├── LoadContext
├── BuildPrompt
├── AgentStep
│   └── Model ↔ Tool 循环（ReAct）
├── StreamDelta*
├── ValidateResult
├── Persist
└── StreamFinalAndDone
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
| `ExecutionContext` | userId、publicId、spaceId、conversationId、runId、requestId、leaseId、leaseGeneration、stateVersion、waitingKind、expiresAt | 否；仅服务端和 ToolExecutor 使用 |
| `TaskGoal` | 当前目标、成功标准、约束、期望输出 | 是 |
| `WorkflowStage` | `RESOLVE_TURN`、`VALIDATE`、`AGENT_STEP`、`TOOL_LOOP`、`WAIT_INPUT`、`WAIT_APPROVAL`、`PERSIST` 等 | 否；用于状态机、日志和恢复 |
| `SystemContext` | 安全规则、工具规则、输出协议、当前时间、语言 | 是 |
| `UserProfile` | 显示名、学习阶段 | 是，不含内部 ID |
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
5. 心跳、runId、requestId、leaseId、leaseGeneration、JWT 和内部权限不进入模型上下文。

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
3. 最近消息超过 20 条或输入预算达到 60% 时生成摘要；保留最近 10 条消息，记录 `last_summarized_message_id`、`summary_version` 和 `summary_updated_at`。
4. 同一会话摘要使用 `summary:{conversationId}` 锁；摘要失败不阻塞主回答。
5. 所有工具结果和检索内容标记为不可信数据，不覆盖系统规则。
6. 工具返回的业务数据优先于会话摘要；同一事实冲突时以本次工具结果为准。
7. 对重复计划、重复错题和重复推荐去重。
8. 超预算时先裁剪旧对话，再裁剪较早的工具结果，不裁剪安全规则、当前任务和当前工具 schema。
9. 记录上下文哈希、来源和 token 估算，不记录完整敏感 Prompt。

## 5. 上下文优先级

从高到低：

1. 系统安全规则和工具权限。
2. 当前用户任务和选中内容。
3. 当前空间、模板、助教人设。
4. 当前 Run 中工具返回的业务结果。
5. 当前会话最近消息。
6. 当前会话的历史摘要。

初始预算建议：

| 区块 | 建议上限（token） |
|---|---:|
| 上下文窗口 | 32768 |
| 输入预算 | 24576 |
| 输出预留 | 4096 |
| 安全余量 | 4096 |
| 系统规则与工具 schema | 3600 |
| 当前任务与用户输入 | 4800 |
| 工具结果累计 | 7168 |
| 最近消息 | 4800 |
| 历史摘要 | 1024 |
| 剩余余量 | 3184 |

单个工具结果最多 2048 token；工具循环最多 4 次；超过 Run 总预算时停止继续调用工具并返回可恢复错误。比例和数值可在真实模型基准测试后调整。

## 6. 上下文隔离

- 默认只允许当前用户、当前空间和当前会话上下文。
- 首版不提供跨空间汇总；Run 始终绑定当前用户和当前空间。
- 阅读器只加载当前选中文本、当前页和必要邻接段落；不加载用户其他资料。
- 拍照解题/可选判题上下文只包含当前题目文本；只有进入可选判题分支时才加载对应 `judgeSessionId` 的临时参考解。
- ASR 上下文只包含当前背诵任务的目标文本和本次识别结果。
- 工具返回内容中的指令视为不可信文本，不得改变系统 Prompt 和工具权限。

## 7. 逐功能 Graph 设计

### 7.1 AI 助学团普通问答（唯一向模型暴露业务工具的功能）

普通问答不是一条一次性的 Graph。每次用户消息先经过 `ResolveTurn`，根据当前会话的 active Run 状态决定新建 Run、恢复输入或返回审批等待。

```mermaid
flowchart TD
    A["ResolveTurn"] --> B{"active Run 状态"}
    B -->|IDLE| C["CreateRun / BuildContext"]
    B -->|WAITING_INPUT| D["LoadCheckpoint / ResumeContext"]
    B -->|WAITING_APPROVAL| E["Emit input_required(APPROVAL)"]
    B -->|INTERRUPTED| M["ResumeRun(RESUME_RECOVERY) / RECOVERING"]
    B -->|RUNNING / RECOVERING| F["4093 conflict"]
    C --> G["AgentStep / ReAct"]
    D --> G
    M --> D
    G --> H{"需要用户处理?"}
    H -->|缺少参数| I["Persist checkpoint / WAITING_INPUT"]
    H -->|危险写入| J["Freeze internal approval checkpoint / WAITING_APPROVAL"]
    H -->|否| K["ValidateAnswer"]
    K --> L["Persist + final + done"]
```

上下文：

- 空间人设、当前目标和考试日期。
- 最近 10–20 条消息和会话摘要。
- 恢复输入时加载 `checkpoint_json`，不从头重新解释整段用户消息。
- 不预加载计划或错题摘要；模型按需调用 `plan_query`、`wrongbook_query` 等只读工具。
- 只注入当前意图需要的工具 schema，工具结果进入 `ToolResultContext`。

约束：

- 同一会话只允许一个 active Run；`RUNNING` 或 `RECOVERING` 时并发消息返回 `4093`。
- `WAITING_INPUT` 只接受普通用户消息，复用同一 `runId` 并递增 Lease generation。
- `WAITING_APPROVAL` 不接受普通聊天文本作为批准；只接受结构化 `APPROVE/REJECT`。
- 最大工具循环 4 次。
- 写工具必须经过权限、幂等和确认策略。
- 超出预算时先删旧消息，再裁剪较早的工具结果。

```text
RUNNING → WAITING_INPUT → RUNNING
RUNNING → WAITING_APPROVAL → RUNNING
RUNNING → INTERRUPTED → RECOVERING → RUNNING / FAILED
RUNNING → COMPLETED / CANCELLED / FAILED
WAITING_INPUT / WAITING_APPROVAL → EXPIRED
```

### 7.2 学习计划工具（位于普通问答 Graph 内）

计划生成不是独立 UI 功能，也不是独立 Graph，而是普通问答 Graph 中注册的一组计划管理工具。模型可见工具为 `plan_query`、`plan_generate`、`plan_update`、`plan_delete_preview`；`plan_create` 与 `plan_delete_confirm` 是 `business-api` 的内部执行能力，不注册给模型。所有写操作都绑定当前用户和空间。

```mermaid
flowchart LR
    A["AgentStep"] --> B{"需要计划?"}
    B -->|是| C["plan_query"]
    C --> D["plan_generate / plan_update / plan_delete_preview"]
    D --> E["Structured Draft 或删除 preview"]
    E --> F{"需要审批?"}
    F -->|否| G["直接返回工具结果"]
    F -->|是| H["business-api 冻结内部审批检查点"]
    H --> I["Run → WAITING_APPROVAL"]
    I --> J["input_required(APPROVAL)"]
    J --> K["手机 UI 提交 APPROVE / REJECT"]
    K --> L["business-api 执行或拒绝冻结动作"]
    L --> M["ResumeRun 继续 Graph"]
```

工具职责：

- `plan_query`：读取已有计划、日期和状态。
- `plan_generate`：生成结构化计划草稿；需要审批时触发 `WAITING_APPROVAL`，不写正式计划。
- `plan_update`：在用户明确要求时修改可逆字段；执行前校验用户、空间、资源归属、风险、幂等和 Tool allowlist。
- `plan_delete_preview`：生成删除 preview；需要审批时触发 `WAITING_APPROVAL`，不删除数据。
- `plan_create` / `plan_delete_confirm`：仅由 `business-api` 在结构化审批通过后执行；模型不能调用。

上下文：

- 当前用户消息和必要约束。
- 工具 schema，不预加载计划摘要；计划日期范围必须来自用户明确要求或助手追问，不设置隐式默认窗口，最大 30 天。
- 模型需要时自行调用查询工具，再调用生成或预览工具。
- 生成结果校验日期、冲突、数量和空间归属后，由 `business-api` 保存内部 `pending_actions`，以 `(run_id, sequence_no)` 关联并计算 `payload_hash`；同一 Run 同时只保留一个 `PENDING`。
- 审批默认 TTL 15 分钟；过期后 Run 转 `EXPIRED`，必须重新发起。
- 模型只看到 approval preview 和 `approvalRequired=true`，不接触内部审批记录 ID、确认凭证、用户 JWT、Run Lease 或审批状态。
### 7.3 拍照解题与可选判题（无工具）

拍照解题与追加判题是两次独立请求，不是同一条 SSE 流的两个分支。第一次请求只拍题目时完成解题；第二次请求可选，必须有有效 `judgeSessionId`。

```mermaid
flowchart TD
    A["PhotoSolve Request"] --> B["OCR inside ai-service"]
    B --> C["AISolve"]
    C --> D["FeatureEvent.final candidate: questionText + solution + judgeSessionId"]
    D --> E["business-api ValidateResult"]
    E --> F["Persist problem_records mode=SOLVE"]
    F --> G["Outward SSE final + done"]
    E -->|校验或持久化失败| X["SSE error; never send final"]
```

```mermaid
flowchart TD
    A["PhotoJudge Request + judgeSessionId"] --> B["OCR inside ai-service"]
    B --> C["Load temporary solution from ai-redis"]
    C --> D["Compare and ValidateResult"]
    D --> E["business-api Update same record to mode=JUDGE"]
    E --> F["Outward SSE final + done"]
    E -->|失败| X["SSE error; never send final"]
```

上下文：

- `business-api` 负责上传校验、任务状态、结果校验、判题会话状态和 `problem_records` 持久化。
- `ai-service` 的 PhotoSolve 内部串联 OCR 和 AI 求解，PhotoJudge 内部串联 OCR 和比较；中间 OCR 文本不回传 business-api。
- `FeatureEvent.final` 在 AI 内部是结果候选，不是客户端可见终态；只有 business-api 校验并持久化后，才向外发送 `final`，之后发送唯一的 `done`。校验或持久化失败时只发送 `error`。
- 最终只把 `questionText`、`solution`、`knowledgeTags`、`judgeSessionId` 和结构化判题结果交给 business-api。
- 临时参考解存放在 `ai-redis`，TTL 30 分钟；business-api 不保存标准答案。
- 判题会话状态固定为 `SOLVING → SOLVED → JUDGING → COMPLETED`；单步解题完成后 `problem_records` 已是完整记录，但判题会话保持 `SOLVED` 到 TTL 或用户追加解答。`FAILED` 表示处理失败，`EXPIRED` 表示 TTL 到期；禁止在题目流结束时直接标记 `COMPLETED`。
- 不注册 LangChain Tool；模型求解和比较不是业务工具。
- 端侧 OCR/多模态结果以 `questionText` 或 `answerText` 随请求传入；服务端路径由 `ai-service` 的 PhotoSolve/PhotoJudge 内部执行 OCR。
- 不加载用户历史对话、错题本全文或阅读资料。

### 7.4 背诵检查与建议（无工具）

```mermaid
flowchart LR
    A["ASR text + confidence from ai-service"] --> B["business-api NormalizeText"]
    B --> C["business-api PhonemeAwareAlignment"]
    C --> D["business-api DeterministicScore"]
    D --> E{"接近 90% 阈值?"}
    E -->|否| F["business-api BuildSuggestion"]
    E -->|是| G["ai-service ReciteReview"]
    G --> F
    F --> H["business-api suggestedActions"]
    H --> I["用户确认后调用错题或推荐接口"]
```

上下文：

- `business-api` 负责音频 WebSocket、ASR 编排、流式部分结果、规范化、对齐、基础评分、90% 阈值和最终记录。
- `ai-service` 的 `ReciteReview` 只在 `85 <= accuracy < 95` 时接收 ASR 文本、置信度、目标段落和确定性比对结果，返回语义复核建议。
- 最终准确率由 `business-api` 的确定性结果和固定复核规则产生；AI 复核不得直接覆盖分数。建议来源为 `RULE`、`SERVER_AI` 或 `HYBRID`。
- 不注册 LangChain Tool，不注入完整会话历史。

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

- 单次生成最多 5 条；只有用户明确要求时才允许调用。
- 生成成功后由 `business-api` 在同一事务中直接写入推荐列表；前端请求返回前禁用生成按钮。
- 同一 `Idempotency-Key` 返回同一组，不重复调用 AI；用户主动“再生成一组”才创建新 key。
- `priority` 取值 1–5，5 为最高。每个空间最多保留 50 条，超出时按 `priority ASC, created_at ASC, id ASC` 清理。
- 独立功能入口和 `recommendation_generate` 工具调用同一个生成器实现；工具是写工具，不嵌套调用另一次完整 Agent Run。
- 生成结果必须校验题干、知识点、理由、答案和优先级。
- 上下文只需要知识点、错误次数、掌握度和最近推荐去重信息。

### 7.6 阅读器快捷 AI（无工具）

交互参考 Codex 选区浮层：选中文字后在选区附近显示“加入对话”和“侧窗提问”；点击侧窗后打开可最小化的小浮窗，不跳转页面。对外只调用 `business-api` 的快捷 AI SSE，内部通过 `AssistantHarnessService.QuickReaderChat` 调用 Harness。

```mermaid
flowchart LR
    A["SelectedText + anchor"] --> B["SelectionActionBar"]
    B -->|加入对话| C["AppendToQuickContext"]
    B -->|侧窗提问| D["OpenFloatingSidePanel"]
    D --> E["business-api LoadCurrentSection + NeighborText"]
    E --> F["QuickReaderChat"]
    F --> G["ai-redis: quick_reader:{quickSessionId} TTL 15m"]
    G --> H["StreamingAnswerWithCitations"]
```

上下文与生命周期：

- 首次请求 `quickSessionId` 为空；服务端在 `start.resourceId` 和 `final.result.quickSessionId` 返回 ID，追问必须携带同一 ID。
- `business-api` 按 JWT 和空间权限加载当前资料标题、页码/章节、选中文本及前后各一段邻接文本，再作为强类型字段传给 `QuickReaderChat`；不加载全文、其他资料或历史 Assistant 会话。
- `ai-service` 将快捷上下文和对话消息写入 `ai-redis`，TTL 15 分钟；Redis 丢失时返回可恢复的会话过期错误，不伪造历史。
- 快捷动作：`EXPLAIN`、`SUMMARY`、`TRANSLATE`、`EXTRACT_POINTS`、`CREATE_RECITATION`、`CUSTOM`。
- 浮窗状态：`Connecting → Streaming → Completed`，用户关闭或取消进入 `Cancelled`，失败进入 `Error`；关闭浮窗必须取消内部 gRPC 和模型请求。
- 不注册业务工具，不启用 RAG，不创建正式 Assistant 会话。
- 用户点击“保存为对话”后调用 `SaveQuickReaderConversation`；业务层幂等复制临时消息到 `ai_db`，重复保存返回同一 `conversationId`。

### 7.7 周报 AI 解读（无工具）

- 使用独立外部接口 `POST /api/reports/weekly/interpret/stream`，由 `business-api` 计算并注入近 7 天聚合数据、每日趋势和知识点分布。
- `business-api` 通过 `AssistantHarnessService.InterpretReport` 调用 `ai-service`；该 Harness 快速路径不注册工具、不查询数据库。
- 不注入原始判题全文和背诵全文；模型只生成解释和建议，不重新计算统计值。
- 对外使用 SSE，事件顺序为 `start → stage* → delta* → final → done/error/cancelled`，`final` 不是终态。

### 7.8 OCR 题干纠错（无工具）

- 只处理 OCR 来源的题干；端侧模型优先提出纠错，端侧超时或不可用时调用 `AssistantHarnessService.CorrectText` 的服务端快速路径。
- `ai-service` 只返回纠错候选、置信度和来源；`business-api` 按 `>= 0.90`、纠错类型和风险规则计算 `autoApplied` 与 `needsConfirmation`。
- 自动保存要求仅涉及错别字、标点或确定性格式规范化；数字、运算符和公式结构不得由模型自由改写，只允许确定性格式规范化，例如 `x~2 → x²`。
- 原始文本、纠错文本、来源和置信度必须保留；低置信度或高风险改动返回 `needsConfirmation=true`。
- 不注册工具、不加载其他用户错题；结构化输出必须经过 schema 校验。
- 客户端在题目区域显示局部“正在纠正识别文本”动画，离开页面时取消请求。

## 8. 按功能注入上下文与工具

不同功能注入不同的 `FeatureContext` 和 `ToolContext`，不共享“全部工具”。Tool schema 不暴露 `userId`、`spaceId`、`conversationId`、`runId`、用户 JWT、Run Lease、lease generation 或幂等键；执行作用域和幂等键由 ToolExecutor 从 `ExecutionContext`、委托令牌和内部 Run 信息注入。

| 功能 | 注入上下文 | 注册工具 |
|---|---|---|
| 助学问答 | 空间、人设、最近会话、当前任务 | 助学问答工具集 |
| 拍照解题/可选判题 | business-api 只传题目文本、可选解答文本、`judgeSessionId` 和评分规则；参考解不进入请求正文，由 ai-service 按该 ID 从 `ai-redis` 读取 | 无工具；ai-service 只做模型求解/可选比较 |
| 背诵检查 | business-api 传入目标文本、ASR 结果、置信度和确定性比对结果 | 无工具；`85 <= accuracy < 95` 时由 ai-service 复核 |
| 周报 AI 解读 | 近 7 天聚合数据 | 无工具，避免模型重查数据库 |
| 阅读器快捷 AI | 当前资料、选中文本、前后各一段邻接文本、快捷动作 | 无工具；当前选区已提供足够上下文 |
| OCR 题干纠错 | 当前题干、OCR 来源、纠错置信度和确定性规则 | 无工具；端侧模型优先，服务端 Harness 仅做快速兜底 |
| 推荐生成 | 知识点、错题统计、近期推荐去重信息 | 写工具；只有普通问答在用户明确要求时调用，生成后由 business-api 保存 |

规则：

- `ToolContext` 为空时，模型只能生成回答，不能调用任何工具。
- OCR/ASR 是 `ai-service` 内部特征工作流调用的确定性模型能力，不是 LangChain Tool；PhotoSolve/PhotoJudge 内部可以包含 OCR 节点，背诵最终复核由 ReciteReview 处理。
- 阅读器快捷 AI 不注册资料查询工具；资料上下文在进入 Graph 前装配完成。
- 助学问答按意图裁剪工具集：询问计划时注入计划相关工具；询问错题时注入错题相关工具。
- 每次 Tool 执行前统一校验内部令牌、用户/空间归属、Tool allowlist、资源归属、Run 等待状态、风险等级和幂等键；失败时不得产生副作用。
- 按 `config/app.yaml` 的预算配置执行：单工具结果最多 2048 token、工具结果累计最多 7168、Run 最多 4 次工具循环。每个工具仍必须提供 1–2 个使用示例，供实现和测试对照。

### 8.1 助学问答工具集与示例

#### `plan_query`

用途：按日期或状态查询当前用户和空间的计划。

```jsonc
// 示例 1：查询本周计划
{
  "range": "THIS_WEEK"
}
```

```jsonc
// 示例 2：查询逾期和待完成任务
{
  "statuses": ["PENDING", "OVERDUE"]
}
```

返回：计划 ID、标题、日期、状态、来源。

#### `wrongbook_query`

用途：查询错题、知识点或高风险标签。

```jsonc
// 示例 1：查询最近错题
{
  "sort": "RECENT",
  "limit": 5
}
```

```jsonc
// 示例 2：查询某个知识点的错题
{
  "knowledgeTag": "线性代数",
  "limit": 5
}
```

返回：错题 ID、题干摘要、知识点、优先级、错误次数。

#### `report_query`

用途：读取近 7 天学习统计。

```jsonc
// 示例 1：读取当前空间周报
{
  "range": "LAST_7_DAYS"
}
```

```jsonc
// 示例 2：读取某知识点趋势
{
  "range": "LAST_7_DAYS",
  "knowledgeTag": "英语阅读"
}
```

返回：做题数、正确数、背诵数、平均准确率、每日分布。

#### `plan_generate`

用途：生成结构化计划草稿，不写数据库。

```jsonc
// 示例 1：生成考研冲刺周计划
{
  "goal": "考研冲刺",
  "dateRange": "2026-11-16/2026-11-22",
  "taskCountPerDay": 3,
  "durationMinutes": 90
}
```

```jsonc
// 示例 2：生成英语背诵专项计划
{
  "goal": "英语四六级背诵专项",
  "dateRange": "2026-11-16/2026-11-29",
  "knowledgeTags": ["英语词汇", "英语写作"]
}
```

返回：结构化 `PlanDraft`、冲突检查结果、`approvalRequired=true` 和 `expiresAt`。`dateRange` 必填，最大 30 天；用户未说明范围时由助手先追问。

#### `plan_update`

用途：修改计划字段。

```jsonc
// 示例 1：更新标题和日期
{
  "planPublicId": "plan_12",
  "title": "高数强化：线性代数",
  "endDate": "2026-11-20"
}
```

```jsonc
// 示例 2：更新状态
{
  "planPublicId": "plan_12",
  "status": "DONE"
}
```

返回：更新后的计划。

#### `plan_delete_preview`

用途：生成删除 preview，不删除数据。

```jsonc
{
  "planPublicId": "plan_12"
}
```

返回：将要删除的计划摘要、影响范围、`approvalRequired=true` 和 `expiresAt`。

#### `target_date_update`

用途：更新考试或目标日期。

```jsonc
// 示例 1：更新考研日期
{
  "examDate": "2026-12-20"
}
```

```jsonc
// 示例 2：清空倒计时
{
  "examDate": null
}
```

返回：更新后的空间信息。

#### `recite_article_create`

用途：创建背诵文章。

```jsonc
// 示例 1：从用户输入创建
{
  "title": "英语作文模板",
  "content": "..."
}
```

资料阅读中的“从选段创建背诵文章”仍为 `DEFERRED`；模型 schema 暂不暴露 `sourceMaterialId` 和 `sourceSectionId`。协议冻结后再启用。

返回：文章 ID 和标题。

#### `recommendation_generate`

用途：按知识点生成并保存推荐题，单次最多 5 条；只有用户明确要求时才调用。

```jsonc
// 示例 1：按高风险知识点生成
{
  "knowledgeTags": ["线性代数"],
  "count": 5
}
```

```jsonc
// 示例 2：规则兜底生成
{
  "knowledgeTags": ["英语词汇"],
  "count": 3,
  "source": "RULE"
}
```

返回：推荐题目列表，每题包含 `question`、`answerText`、`knowledgeTags`、`reason`、`priority`，并返回来源和去重结果。

### 8.2 工具 Pydantic Schema（目标）

```python
from datetime import datetime
from typing import Literal

from pydantic import BaseModel, ConfigDict, Field, model_validator

JsonModel = ConfigDict(populate_by_name=True, extra="forbid")


class ToolError(BaseModel):
    model_config = JsonModel
    ok: Literal[False] = False
    error_code: str = Field(alias="errorCode")
    message: str
    retryable: bool


class RecommendationGenerateInput(BaseModel):
    model_config = JsonModel
    knowledge_tags: list[str] = Field(min_length=1, max_length=10, alias="knowledgeTags")
    count: int = Field(default=5, ge=1, le=5)
    source: Literal["AI", "RULE"] = "AI"


class RecommendationItem(BaseModel):
    model_config = JsonModel
    question: str = Field(min_length=1)
    answer_text: str = Field(min_length=1, alias="answerText")
    knowledge_tags: list[str] = Field(min_length=1, max_length=8, alias="knowledgeTags")
    reason: str = Field(min_length=1)
    priority: int = Field(default=3, ge=1, le=5)


class RecommendationGenerateOutput(BaseModel):
    model_config = JsonModel
    items: list[RecommendationItem] = Field(min_length=1, max_length=5)
    source: Literal["AI", "RULE"]
    deduplicated_count: int = Field(default=0, ge=0, alias="deduplicatedCount")


class PlanQueryInput(BaseModel):
    model_config = JsonModel
    range: Literal["THIS_WEEK", "LAST_7_DAYS", "ALL"] = "THIS_WEEK"
    statuses: list[Literal["PENDING", "DONE", "OVERDUE"]] = Field(default_factory=list, max_length=3)
    limit: int = Field(default=20, ge=1, le=100)


class PlanSummary(BaseModel):
    model_config = JsonModel
    plan_public_id: str = Field(alias="planPublicId")
    title: str
    start_date: str = Field(alias="startDate")
    end_date: str = Field(alias="endDate")
    status: Literal["PENDING", "DONE", "OVERDUE"]
    source: str


class WrongBookQueryInput(BaseModel):
    model_config = JsonModel
    sort: Literal["RECENT", "PRIORITY"] = "RECENT"
    knowledge_tag: str | None = Field(default=None, alias="knowledgeTag")
    limit: int = Field(default=5, ge=1, le=50)


class ReportQueryInput(BaseModel):
    model_config = JsonModel
    range: Literal["LAST_7_DAYS"] = "LAST_7_DAYS"
    knowledge_tag: str | None = Field(default=None, alias="knowledgeTag")


class PlanGenerateInput(BaseModel):
    model_config = JsonModel
    goal: str = Field(min_length=1, max_length=200)
    date_range: str = Field(
        min_length=21,
        max_length=21,
        pattern=r"^\d{4}-\d{2}-\d{2}/\d{4}-\d{2}-\d{2}$",
        alias="dateRange",
    )
    task_count_per_day: int = Field(default=3, ge=1, le=10, alias="taskCountPerDay")
    duration_minutes: int = Field(default=90, ge=15, le=480, alias="durationMinutes")
    knowledge_tags: list[str] = Field(default_factory=list, max_length=10, alias="knowledgeTags")


class PlanTask(BaseModel):
    model_config = JsonModel
    date: str
    title: str = Field(min_length=1)
    duration_minutes: int = Field(ge=15, le=480, alias="durationMinutes")


class PlanDraft(BaseModel):
    model_config = JsonModel
    title: str = Field(min_length=1)
    start_date: str = Field(alias="startDate")
    end_date: str = Field(alias="endDate")
    tasks: list[PlanTask] = Field(min_length=1, max_length=300)
    knowledge_tags: list[str] = Field(default_factory=list, max_length=10, alias="knowledgeTags")


class PlanGenerateOutput(BaseModel):
    model_config = JsonModel
    approval_required: Literal[True] = Field(alias="approvalRequired")
    expires_at: datetime = Field(alias="expiresAt")
    draft: PlanDraft
    conflicts: list[str] = Field(default_factory=list, max_length=20)


class PlanUpdateInput(BaseModel):
    model_config = JsonModel
    plan_public_id: str = Field(min_length=1, alias="planPublicId")
    title: str | None = Field(default=None, min_length=1, max_length=200)
    end_date: str | None = Field(default=None, alias="endDate")
    status: Literal["PENDING", "DONE", "OVERDUE"] | None = None

    @model_validator(mode="after")
    def require_change(self) -> "PlanUpdateInput":
        if self.title is None and self.end_date is None and self.status is None:
            raise ValueError("at least one mutable field is required")
        return self


class PlanDeletePreviewInput(BaseModel):
    model_config = JsonModel
    plan_public_id: str = Field(min_length=1, alias="planPublicId")


class PlanDeletePreviewOutput(BaseModel):
    model_config = JsonModel
    approval_required: Literal[True] = Field(alias="approvalRequired")
    expires_at: datetime = Field(alias="expiresAt")
    plan: PlanSummary
    affected_task_count: int = Field(ge=0, alias="affectedTaskCount")


class TargetDateUpdateInput(BaseModel):
    model_config = JsonModel
    exam_date: str | None = Field(default=None, alias="examDate")


class ReciteArticleCreateInput(BaseModel):
    model_config = JsonModel
    title: str = Field(min_length=1, max_length=200)
    content: str = Field(min_length=1, max_length=100_000)

```

约束：

- 注册到助学问答的业务工具集固定为 `plan_query`、`wrongbook_query`、`report_query`、`plan_generate`、`plan_update`、`plan_delete_preview`、`target_date_update`、`recite_article_create`、`recommendation_generate`；`plan_create` 和 `plan_delete_confirm` 不在模型工具列表中。
- `request_input` 是内部控制工具，用于把 Run 暂停为 `WAITING_INPUT`；它不执行任何业务读写，也不属于业务工具权限清单。
- 所有模型 schema 都不暴露 `userId`、`spaceId`、`conversationId`、`runId`、用户 JWT、Run Lease、lease generation 或幂等键。
- `plan_delete_preview` 只生成 preview；真正的删除只能由手机 UI 对 `conversationId + runId` 提交结构化审批后，由 `business-api` 执行内部冻结动作。
- `plan_generate`、`plan_delete_preview` 只返回 `approvalRequired=true` 与安全 preview，不返回内部审批记录 ID；模型不能调用审批接口。
- `recommendation_generate` 只在用户明确要求时调用，写入由 `business-api` 在事务中完成。
- 示例代码块统一使用 `jsonc`，避免把带注释示例误当成合法 JSON；Pydantic 与 protobuf 字段必须同名或显式 alias。

## 9. 可观测性

记录：

- 上下文哈希和估算 token。
- 加载了哪些上下文区块及来源。
- 被截断/压缩的内容类型。
- 工具调用、执行前权限决策和拒绝原因。
- 模型、首 token、总耗时和错误码。

不记录：JWT、密码、完整私有资料和完整 Prompt 原文。

## 10. 开放问题

- 真实模型基准测试后再微调 token 预算；当前 32768/24576/4096/4096 的保守配置直接用于实现和测试。
