# 知间 LangChain Assistant Harness 与工作流设计

> 文档版本：v0.3
> 状态：`DRAFT`
> 最后更新：2026-11-17
> 关联需求：`FR-ASSIST-01`、`FR-ASSIST-02`、`FR-STREAM-03`
> 目标：在 Python `ai-service` 中用 LangChain + LangGraph 实现单 Agent Harness，不把编排散落在业务 API、页面或模型适配器中

## 1. 设计目标

1. 以 LangGraph 作为 Agent/Workflow 编排层，统一管理节点、分支、工具循环和终态。
2. 以 LangChain 作为模型、Tool、Prompt、Callback 和流式适配层。
3. 以 `conversationId` 隔离会话，支持会话列表、消息历史、自动标题和游标分页。
4. Harness 统一处理上下文裁剪、工具权限、重试、取消、持久化和可观测性。
5. 变更型工具由 `business-api` 确定性执行，模型不能自由生成 SQL、Shell 或任意 HTTP。
6. 单 Agent 或确定性工作流即可完成当前需求，不实现 Solver/Reviewer/Coach 多智能体。

## 2. 非目标

- 不实现多 Agent 协作。
- 不在客户端运行 Agent 编排。
- 不允许模型直接访问业务数据库。
- 不允许 `ai-service` 直连 `business_db`。
- 不单独拆出第三个 OCR/ASR 微服务。
- 本轮不建设 RAG、向量数据库或资料语义检索。

## 3. 服务边界

```mermaid
flowchart LR
    C["📱 Compose Client"] -->|HTTP / SSE| B["business-api (Go)"]
    B <-->|AssistantHarnessService / InferenceService gRPC| G["ai-service gRPC"]
    G --> H["LangGraph Harness"]
    H --> A["LangChain Agent / ChatModel"]
    H --> T["Tool Registry"]
    T -->|gRPC BusinessToolService| B
    H --> P["ai_db Repository"]
    A -->|HTTPS| D["DeepSeek"]
    P --> ADB[("ai_db")]
    B --> BDB[("business_db")]
```

部署与依赖规则：

- 客户端只连接 `business-api`；Assistant 对外使用 SSE。
- `business-api` 通过 gRPC `Chat` 消费 `HarnessEvent`，再转换为 SSE。
- `ai-service` 只访问独立 MySQL 实例上的 `ai_db`；业务数据和写操作通过 `BusinessToolService` 回查或写入。
- `business-api` 校验用户身份、空间归属、工具作用域、确认和幂等。
- gRPC Service 只做协议、内部认证、deadline、取消和错误映射。
- LangGraph 负责外层流程；普通问答的 AgentStep 内部可以使用有界 ReAct 工具循环。

## 4. 核心概念

| 概念 | 定义 |
|---|---|
| Conversation | 一个独立会话，属于一个用户，可关联一个空间 |
| Message | 会话内的一条消息，包含角色、内容、附件和来源 |
| Run | 一次用户请求触发的 Harness 执行，生成 `runId` |
| Harness | LangGraph 外层运行时，负责生命周期、上下文、工具、流和持久化 |
| Workflow | 由校验、加载上下文、模型、工具、结果校验和落库组成的 LangGraph 图 |
| Tool | 受 schema、权限、风险等级和幂等约束的业务动作或查询 |
| Memory | 跨轮次可复用的结构化事实和摘要，不等于完整聊天记录 |

## 5. 组件职责

| 组件 | 职责 |
|---|---|
| `AssistantHarnessGrpcService` | protobuf 服务、内部令牌、deadline、取消和错误映射 |
| `ConversationService` | 会话创建、列表、标题、删除、归属校验 |
| `MessageService` | 消息追加、历史分页、格式与长度校验 |
| `AssistantHarness` | 启动 Run、装配上下文、执行 LangGraph、处理重试与终态 |
| `ContextAssembler` | 组装 TaskGoal、WorkflowStage、模型上下文和私有 ExecutionContext |
| `ToolRegistry` | LangChain Tool、Pydantic schema、权限、风险和幂等元数据 |
| `BusinessToolClient` | gRPC 调用 `business-api`，透传委托身份和 requestId |
| `RunRecorder` | token、耗时、模型、工具调用、错误和状态 |
| `StreamEventAdapter` | LangChain/LangGraph callback → `HarnessEvent` |
| `ConversationSummarizer` | 长会话摘要和上下文压缩 |
| `EphemeralStore` | ai-redis 的 Run 快照、临时参考解、流缓冲、锁和 TTL |

## 6. ai_db 数据模型

本轮不迁移旧数据，按新 schema 初始化。索引与唯一约束按 `04-api-data-contracts.md` 6.4 执行。

### 6.1 `assistant_conversations`

字段：`id`、`user_id`、`space_id`、`title`、`lifecycle_status`、`active_run_id`、`last_run_id`、`last_message_at`、`last_summarized_message_id`、`summary_version`、`summary_updated_at`、`source_quick_session_id`、`created_at`、`updated_at`。`lifecycle_status` 只表示 ACTIVE/DELETED。
索引：`(user_id, lifecycle_status, last_message_at)`、`(user_id, space_id, last_message_at)`、`source_quick_session_id` 唯一索引、`active_run_id` 唯一索引。会话展示状态由 `active_run_id + assistant_runs.status` 派生。

### 6.2 `assistant_messages`

字段：`id`、`conversation_id`、`user_id`、`role`、`content`、`content_json`、`run_id`、`created_at`。
索引：`(conversation_id, created_at)`、`(user_id, created_at)`。

### 6.3 `assistant_runs`

字段：`id`、`conversation_id`、`user_id`、`origin_request_id`、`last_request_id`、`status`、`state_version`、`lease_id`、`lease_generation`、`checkpoint_json`、`waiting_kind`、`waiting_since`、`waiting_deadline`、`resume_count`、`terminal_code`、`model`、`input_tokens`、`output_tokens`、`first_token_ms`、`total_ms`、`error_code`、时间戳。
状态：`RUNNING`、`WAITING_INPUT`、`WAITING_APPROVAL`、`INTERRUPTED`、`RECOVERING`、`COMPLETED`、`CANCELLED`、`FAILED`、`EXPIRED`。约束：`origin_request_id` 唯一；终止态不可逆；状态更新必须同时匹配 `state_version` 和 `lease_generation`。

### 6.4 `assistant_tool_invocations`

字段：`id`、`run_id`、`tool_name`、`status`、`arguments_json`、`args_hash`、`result_json`、`lease_id`、`lease_generation`、`duration_ms`、`idempotency_key`、`created_at`。

写入规则：调用 BusinessTool 前先插入 `RUNNING`；正常或工具错误返回后更新为 `SUCCEEDED/FAILED` 并写结果摘要与耗时。审计写入失败时不得继续执行工具；执行后审计提交失败时返回 `TOOL_AUDIT_COMMIT_FAILED`，提示不要盲目重试。业务侧还会用 `idempotency_keys` 重放同一幂等键的一次性结果。
索引：`(run_id, created_at)`、`(tool_name, status)`。

### 6.5 `assistant_run_turns`

字段：`id`、`run_id`、`request_id`、`client_message_id`、`input_kind`、`lease_generation`、`state_version_before`、`state_version_after`、`status`、`started_at`、`finished_at`。每次新消息、输入恢复或审批恢复都新增一条；`request_id` 唯一。

### 6.6 `assistant_run_transitions`

字段：`id`、`run_id`、`from_status`、`to_status`、`event_type`、`actor_type`、`actor_id`、`lease_generation`、`reason_code`、`created_at`。
索引：`(run_id, created_at)`、`(to_status, created_at)`。该表只追加写入，用于完整审计 Run 状态机。

### 6.7 `assistant_memory`

启用表：`id`、`user_id`、`space_id`、`memory_type`、`content_json`、`source_conversation_id`、`updated_at`。
只保存结构化会话摘要，不保存稳定偏好、长期事实或无限原始上下文。

### 6.8 `ai-redis` 临时状态

Key 前缀：`zhijian:ai:`。

| Key 模式 | 内容 | TTL |
|---|---|---:|
| `run:{runId}` | Run 阶段、最近事件序号、可恢复上下文摘要 | 60 分钟 |
| `judge:{judgeSessionId}` | 照片临时参考解和会话元数据 | 30 分钟 |
| `stream:{runId}` | SSE/WS 短时重放缓冲 | 10 分钟 |
| `lock:{conversationId}` | 单会话并发 Run 锁 | 60 秒 |
| `summary:{conversationId}` | 会话摘要生成锁 | 120 秒 |
| `tool:{runId}:{argsHash}` | 工具短期幂等/结果缓存 | `tool_cache_ttl`（10 分钟） |
| `quick_reader:{quickSessionId}` | 阅读器快捷 AI 临时上下文、引用和追问消息 | 15 分钟 |

Redis 只做临时状态；会话、消息、Run 结果、`checkpoint_json` 和工具审计仍以 `ai_db` 为准。`ai-redis` 的 Run 快照只是缓存；Redis key 过期或 Redis 不可用时，必须从 `ai_db` 重建或安全失败，不能返回虚假完成。

## 7. Harness 生命周期

```text
Client Message
  → business-api 校验 JWT、幂等和 conversation 归属
  → ResolveTurn（会话锁内读取 active_run_id + Run 状态）
      ├─ IDLE → NEW_RUN
      ├─ WAITING_INPUT → RESUME_INPUT
      ├─ WAITING_APPROVAL → 返回 input_required(APPROVAL)，不调用模型
      ├─ INTERRUPTED → ResumeRun(RESUME_RECOVERY) → RECOVERING
      └─ RUNNING / RECOVERING → 4093
  → business-api 为返回的 runId 签发新 Run Lease / generation
  → Chat 或 ResumeRun
      → ai-service 条件更新 RUNNING
      → 写 start
      → BuildContext / LangGraph
      → Tool Loop（最多 4 次）
      → ValidateOutput
      → delta* 实时输出
      → 成功：持久化 → final → done
      → 需要输入：保存 checkpoint → input_required
      → 需要审批：冻结工具调用 + 内部审批检查点 → input_required
      → 失败/取消：error / cancelled
```

规则：

- 不存在 `QUEUED` 或 `CLAIMED`；`ai-service` 是服务端组件，不引入 worker 队列认领协议。
- `ResolveTurn` 是状态判断，不是任务排队；同一会话只允许一个 active Run。`TurnPlan.lease_generation` 是新 Run 的 1 或恢复 Run 的上一值 + 1。
- `RUNNING` 或正在恢复的 `RECOVERING` 时收到普通消息返回 `4093`；可恢复的 `INTERRUPTED` 由下一条消息触发 `ResumeRun(RESUME_RECOVERY)`。
- `WAITING_INPUT` 复用同一 `runId`，下一次普通消息从 `checkpoint_json` 恢复，并递增 `leaseGeneration`。
- `WAITING_APPROVAL` 只接受结构化 `APPROVE/REJECT`，普通文本不产生副作用。
- `input_required` 只终止当前 HTTP 流，Run 仍为等待状态，不发送 `done`；事件必须带 `runId` 和 `stateVersion`。客户端在等待状态断开连接不取消 Run。
- 等待超时转 `EXPIRED`；进程重启时 `RUNNING` 转 `INTERRUPTED`，恢复时进入 `RECOVERING`，成功转回 `RUNNING`，否则 `FAILED`。

## 8. 一次 Run 的时序

```mermaid
sequenceDiagram
    participant C as Client
    participant B as business-api
    participant A as ai-service
    participant L as LangGraph
    participant DB as ai_db
    C->>B: POST /assistant/conversations/{id}/messages/stream
    B->>B: 校验 JWT、空间、幂等
    B->>A: ResolveTurn(conversationId, clientMessageId)
    A->>DB: 锁会话并读取 active Run 状态
    A-->>B: TurnPlan(NEW_RUN / RESUME_INPUT / WAITING_APPROVAL / RECOVER_INTERRUPTED / conflict)
    B->>A: Chat(lease, expectedStateVersion)
    A->>DB: 条件创建 Run 或恢复 checkpoint，status=RUNNING
    A-->>B: start / stage
    A->>L: execute(HarnessContext)
    L-->>A: delta / tool events
    A-->>B: delta*
    A->>DB: 保存最终结果与状态迁移
    A-->>B: final
    A-->>B: done
    B-->>C: SSE final → done
```

```mermaid
sequenceDiagram
    participant C as Client
    participant B as business-api
    participant A as ai-service
    participant P as pending_actions (business_db)
    A-->>B: input_required(kind=APPROVAL, preview, expiresAt)
    B-->>C: SSE input_required
    C->>B: POST /runs/{runId}/approval {decision=APPROVE, sequenceNo}
    B->>A: ResolveTurn(APPROVAL, runId, sequenceNo)
    A-->>B: TurnPlan(stateVersion, next lease generation)
    B->>P: 按 runId + sequenceNo 锁 PENDING，校验 run/user/space
    B->>P: status=EXECUTING
    B->>P: 执行业务动作 → CONSUMED/FAILED
    B->>A: ResumeRun(APPROVED, result, expectedStateVersion, new lease)
    A-->>B: start / delta* / final / done
    B-->>C: SSE 继续输出
```

审批接口不接收独立审批 ID；`runId` 只用于定位当前会话的等待 Run，服务端仍校验用户、空间、状态、`sequenceNo` 和 Lease generation。

## 9. 工具设计

### 9.1 工具分类

| 类型 | 示例 | 策略 |
|---|---|---|
| 查询 | `plan_query`、`wrongbook_query`、`report_query` | 自动执行，只读；当前空间信息由 SpaceProfile 注入 |
| 生成草稿 | `plan_generate` | 返回结构化 preview 和 `approvalRequired=true`；冻结动作由 `business-api` 保存为内部审批检查点，不直接写正式计划 |
| 生成并写入 | `recommendation_generate` | 用户明确要求后生成、校验并幂等写入推荐列表；助手不得主动调用 |
| 可逆写入 | `plan_update`、`target_date_update`、`recite_article_create` | 用户明确要求；执行前权限、归属、风险和幂等校验 |
| 删除预览 | `plan_delete_preview` | 生成删除 preview 和 `approvalRequired=true`，不删除数据 |
| 审批后执行 | `plan_create`、`plan_delete_confirm` | 仅由 `business-api` 在 `WAITING_APPROVAL` 通过结构化审批后执行冻结动作，不是模型工具 |

### 9.2 工具契约

每个 LangChain Tool 必须声明：

- Pydantic 参数 schema 和返回 schema。
- 允许的用户、空间、角色和作用域。
- 是否只读、是否需要确认、风险等级。
- 超时、幂等键和重试规则。
- 审计字段：`requestId`、`runId`、`toolName`、`argsHash`。
- `recommendation_generate` 必须在同一次调用中返回答案和 `knowledgeTags`，标签非空且去重。它是写工具：只有用户明确要求时才调用，生成成功后由 `business-api` 直接写入推荐列表；重复请求使用同一 `Idempotency-Key`，不要重复调用 AI。
- `plan_generate` 返回草稿和 `approvalRequired=true`；`business-api` 通过 `CreatePendingAction` 保存内部 `pending_actions` 检查点与 `payload_hash`，不返回内部记录 ID。
- `plan_delete_preview` 返回删除预览和 `approvalRequired=true`；手机 UI 通过 `runId` 提交结构化 `APPROVE/REJECT`，`business-api` 才执行内部 `plan_delete_confirm`。
- 模型不可见内部审批记录 ID、确认凭证、用户 JWT、Run Lease、lease generation 和审批状态。
- 执行前权限校验：内部令牌、用户/空间归属、Tool allowlist、资源归属、Run 等待状态、风险等级和幂等键全部通过后，才允许产生副作用。

详细的逐工具参数和 1–2 个使用示例见 [`09-langgraph-workflows-context.md`](09-langgraph-workflows-context.md)。

### 9.3 按功能注入

- 助学问答：注入全部允许的业务工具。
- 拍照解题/判题：不注册工具；business-api 发送图片/文本并负责会话与持久化，ai-service 的 PhotoSolve/PhotoJudge 内部串联 OCR 与模型求解/比较。
- 背诵检查：不注册工具；business-api 负责 ASR、对齐、评分和持久化，ai-service 只做阈值附近的模型复核。
- 周报 AI 解读：不注册工具，走独立 `InterpretReport` Harness 快速工作流，只消费业务 API 预先计算的聚合结果。
- OCR 题干纠错：不注册工具；端侧模型优先，服务端 Harness 只走无工具的快速纠错路径。
- 阅读器快捷问答：不注册工具，只使用当前资料、选中文本和当前问题。

### 9.4 模型 Provider 协议

- 实现 OpenAI-compatible 与 Anthropic Messages API 两类适配。
- DeepSeek 作为默认 provider；OpenAI-compatible 可覆盖 DeepSeek、OpenAI、Ollama/vLLM，Anthropic 用于 Claude。
- Harness 依赖 LangChain ChatModel 抽象，业务契约不随 provider 变化。
- `protocol`、`provider`、`base_url`、`api_key`、`model` 和超时全部从 `config/app.yaml` 读取；`api_key` 使用 `${ENV}` 引用。
- 本轮只实现协议适配、基础超时和可运行默认配置；具体 provider 模型矩阵、限流和成本策略临时不做，后续按实测补充。

## 10. 上下文与记忆

- 助手上下文不预加载计划、错题摘要或周报数据；模型通过查询工具按需获取。
- `ExecutionContext` 中的内部 ID、WorkflowStage、权限和心跳不进入 Prompt；模型只接收 TaskGoal、空间语义、会话摘要和工具结果。
- 上下文顺序：系统安全规则 → 当前任务 → 用户/空间 → 工具 schema → 最近消息 → 摘要。
- 工具返回内容视为不可信数据，不得覆盖系统规则和工具权限。
- 最近消息超过预算时先裁剪旧消息，再裁剪旧工具结果；不裁剪当前任务和安全规则。
- 最近消息超过 20 条或上下文达到输入预算 60% 时生成摘要，保留最近 10 条消息，并记录 `last_summarized_message_id`、`summary_version` 和 `summary_updated_at`。
- 同一会话摘要使用 `summary:{conversationId}` 锁；摘要失败不阻塞正常回答，继续使用旧摘要和裁剪后的消息。
- `assistant_memory` 只保存结构化会话摘要；不保存稳定偏好或长期事实，随会话或账号删除。
- 阅读器快捷 AI 使用 `quick_reader:{quickSessionId}` 临时上下文，TTL 15 分钟；只有用户点击“保存为对话”后才复制为正式会话。
- 记录上下文哈希、token 估算和来源类型，不记录完整敏感 Prompt。

## 11. gRPC 流事件

```proto
service AssistantHarnessService {
  rpc CreateConversation(CreateConversationRequest) returns (Conversation);
  rpc ListConversations(ListConversationsRequest) returns (ConversationPage);
  rpc GetConversation(GetConversationRequest) returns (Conversation);
  rpc GetMessages(GetMessagesRequest) returns (MessagePage);
  rpc RenameConversation(RenameConversationRequest) returns (Conversation);
  rpc DeleteConversation(DeleteConversationRequest) returns (DeleteConversationResponse);
  rpc ResolveTurn(ResolveTurnRequest) returns (TurnPlan);
  rpc Chat(ChatRequest) returns (stream HarnessEvent);
  rpc ResumeRun(ResumeRunRequest) returns (stream HarnessEvent);
  rpc QuickReaderChat(QuickReaderChatRequest) returns (stream HarnessEvent);
  rpc SaveQuickReaderConversation(SaveQuickReaderConversationRequest) returns (Conversation);
  rpc InterpretReport(InterpretReportRequest) returns (stream HarnessEvent);
  rpc CorrectText(CorrectTextRequest) returns (CorrectTextResponse);
}

message HarnessEvent {
  string event = 1;        // start/stage/tool_call/tool_result/delta/final/done/error/cancelled/input_required
  string request_id = 2;
  string run_id = 3;
  string stage = 4;
  string field = 5;
  string delta = 6;
  int64 seq = 7;
  string error_code = 8;
  string error_message = 9;
  string result_json = 10;
  string resource_id = 11;         // QuickReader 的 quickSessionId；其他事件为空
  int64 state_version = 12;         // 事件产生时的 Run state_version
}
```

- 事件 `seq` 在单个 Run 内单调递增。
- 每条流只能有一个终态：`done`、`error`、`cancelled` 或 Assistant 的 `input_required`；`final` 只承载结构化结果，不是终态。`input_required` 表示 Run 进入等待，不是 Run 终态。
- `business-api` 将内部事件转换为 SSE，客户端不接触 gRPC。
- 取消和 deadline 必须传播到 LangGraph、LangChain、BusinessToolClient 和推理模块。
- Assistant 终态只能是 `done`、`error`、`cancelled` 或 `input_required`，不能静默断流；`input_required` 后下一次请求恢复同一 `runId`。

## 12. 错误、重试与取消

| 场景 | 行为 |
|---|---|
| 模型超时/限流 | 有限重试，仍失败则返回可操作错误或规则回复 |
| 工具参数无效 | 返回模型一次修正机会 |
| 工具业务失败 | 不重试破坏性操作，将安全错误交给模型解释 |
| 重复写入 | 使用 `(runId, toolName, argsHash)` 幂等键 |
| 用户取消 | 取消 LangGraph task，停止模型和工具，保存 `CANCELLED` |
| 普通补充信息 | 保存 checkpoint，Run 转 `WAITING_INPUT`，当前流以 `input_required` 终止 |
| 危险操作 | 冻结工具调用和内部审批检查点，Run 转 `WAITING_APPROVAL`，拒绝时正常完成取消说明 |
| 等待超时 | Run 转 `EXPIRED`；过期后必须新开 Run 或重新发起请求 |
| gRPC 断连 | 若 Run 可恢复则转 `INTERRUPTED`；不可恢复则 `FAILED`，不伪造完成 |
| 进程重启 | `RUNNING` Run 标记 `INTERRUPTED`，校验 checkpoint + lease generation 后恢复 |

## 13. 安全要求

- mTLS 证明 `business-api` 与 `ai-service` 的服务身份；内部委托 JWT 只授予当前用户、空间、会话和工具作用域。
- 每次 Run 必须有 `runId`、`leaseId` 和单调递增的 `leaseGeneration`；取消、完成、断线或超时后立即撤销。
- 所有 ToolCall 必须携带当前 leaseId、leaseGeneration、argsHash 和幂等键；过期、撤销或 generation 不匹配的调用必须拒绝。
- 模型 Prompt 和 Tool schema 不暴露 PAT、JWT、lease secret、generation 或内部身份。
- `conversationId`、`runId`、leaseId 必须属于当前用户、空间和 Run，且 generation 必须是当前值。
- Tool allowlist 固定，模型不能动态注册工具。
- 查询与写入均由 `business-api` 重新校验权限和归属。
- 每次 Tool 执行前必须完成统一 preflight：校验内部令牌、用户/空间、工具白名单、资源归属、Run 等待状态、风险级别和幂等键。
- 删除类操作必须 preview + structured approval；审批由手机 UI 对 `conversationId + runId` 调用独立接口完成，模型不能自行确认。
- WebSocket ticket 只用于建立连接，单次使用且不进入 URL；SSE 使用 Bearer Header。
- 防 Prompt Injection：系统规则优先，用户和工具内容不能改变工具权限。
- 日志不得输出 JWT、密码、完整 Prompt 和完整私有资料。

## 14. 可观测性

每次 Run 记录：

- `requestId`、`conversationId`、`runId`。
- 模型名、输入/输出 token、首 token 耗时、总耗时。
- LangGraph 节点耗时与状态。
- 工具名、参数哈希、结果状态、耗时、幂等键。
- `stateVersion`、`waitingKind`、等待时长、`resumeCount` 和每次状态迁移。
- 失败码、重试次数、是否取消。
- OpenTelemetry trace ID（若启用）。

## 15. 验收标准

- [ ] 用户 A 无法读取或写入用户 B 的会话。
- [ ] `business-api` 可通过内部 gRPC 调用 Assistant，客户端只收到 SSE。
- [ ] 会话列表只返回摘要，消息历史使用游标分页。
- [ ] 同一会话内上下文正确，跨会话不串消息。
- [ ] 助手按需调用工具，不预加载计划/错题摘要。
- [ ] 会话同一时刻最多一个 active Run；`RUNNING` 并发消息返回 `4093`。
- [ ] `WAITING_INPUT` 使用同一 `runId` 从 checkpoint 恢复，并递增 lease generation。
- [ ] `WAITING_APPROVAL` 只接受结构化 `APPROVE/REJECT`，普通聊天文本不执行冻结动作。
- [ ] `input_required` 是当前 SSE 终态但非 Run 终态，客户端不会误判为失败。
- [ ] 计划生成和删除先返回 preview，审批后才写入。
- [ ] 所有工具在产生副作用前完成统一权限预检。
- [ ] 工具循环上限、取消、deadline 和终态可测试。
- [ ] 模型失败时有明确错误或降级回复，不返回半成品。
- [ ] 每次 Run 状态变化都有 `assistant_run_transitions` 审计记录，包含上一状态、下一状态、generation 和原因。
- [ ] 每个 Run 可通过 `requestId`、`runId`、`conversationId` 追踪。
- [ ] `ai-service` 不直接访问 `business_db`；两库分别运行在独立 MySQL 实例。

## 16. 实现参数与暂缓项

- 单次 Run 先使用保守配置：窗口 32768、输入 24576、输出预留 4096、安全余量 4096；单工具结果 2048、工具结果累计 7168、最近消息 4800、摘要 1024。
- 摘要触发：消息超过 20 条或输入预算达到 60%；保留最近 10 条消息。
- 各 provider 的具体模型名、限流和成本策略临时不做。当前只保留协议适配、基础超时、配置读取和可运行默认值，后续按实际模型测试补充。
