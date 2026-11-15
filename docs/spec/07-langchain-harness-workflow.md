# 知间 LangChain Assistant Harness 与工作流设计

> 文档版本：v0.3  
> 状态：`DRAFT`  
> 最后更新：2026-11-15  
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

字段：`id`、`user_id`、`space_id`、`title`、`status`、`last_message_at`、`created_at`、`updated_at`。  
索引：`(user_id, status, last_message_at)`、`(user_id, space_id, last_message_at)`。

### 6.2 `assistant_messages`

字段：`id`、`conversation_id`、`user_id`、`role`、`content`、`content_json`、`run_id`、`created_at`。  
索引：`(conversation_id, created_at)`、`(user_id, created_at)`。

### 6.3 `assistant_runs`

字段：`id`、`conversation_id`、`user_id`、`request_id`、`status`、`model`、`input_tokens`、`output_tokens`、`first_token_ms`、`total_ms`、`error_code`、时间戳。  
约束：`request_id` 唯一。索引：`(conversation_id, created_at)`、`(user_id, status, created_at)`。

### 6.4 `assistant_tool_invocations`

字段：`id`、`run_id`、`tool_name`、`status`、`arguments_json`、`result_json`、`duration_ms`、`idempotency_key`、`created_at`。  
索引：`(run_id, created_at)`、`(tool_name, status)`。

### 6.5 `assistant_memory`

启用表：`id`、`user_id`、`space_id`、`memory_type`、`content_json`、`source_conversation_id`、`updated_at`。  
只保存明确长期事实或结构化摘要，不保存无限原始上下文。

### 6.6 `ai-redis` 临时状态

Key 前缀：`zhijian:ai:`。

| Key 模式 | 内容 | TTL |
|---|---|---:|
| `run:{runId}` | Run 阶段、最近事件序号、可恢复上下文摘要 | 60 分钟 |
| `judge:{judgeSessionId}` | 照片临时参考解和会话元数据 | 30 分钟 |
| `stream:{runId}` | SSE/WS 短时重放缓冲 | 10 分钟 |
| `lock:{conversationId}` | 单会话并发 Run 锁 | 60 秒 |
| `tool:{runId}:{argsHash}` | 工具短期幂等/结果缓存 | 10 分钟 |

Redis 只做临时状态；会话、消息、Run 结果和工具审计仍以 `ai_db` 为准。Redis key 过期或 Redis 不可用时，必须安全失败或从 `ai_db` 重建，不能返回虚假完成。

## 7. Harness 生命周期

```text
Request
  → AuthenticateInternalToken
  → ValidateScope
  → LoadConversation
  → LoadRunSnapshot (optional Redis)
  → BuildContext
  → LangGraph Workflow
      → AgentStep
      → Tool Loop (max 4, only if tools enabled)
      → ValidateOutput
  → PersistMessage / Run / ToolInvocation
  → UpdateRunSnapshot (optional Redis)
  → StreamEvent
  → Done / Error / Cancelled
```

规则：

- 同一个 Run 内只允许一个 `conversationId`、一个用户、一个空间作用域。
- 工具循环最大 4 次；超限返回可恢复失败，不继续自循环。
- 工具错误最多回传模型一次以修正参数；破坏性写入不得自动重试。
- 结果通过 schema 校验后才能写入 `final.result`；`done` 只表示正常终态，不承载业务结果。
- 用户取消或 gRPC deadline 后停止模型、工具和流写入，并清理对应 Redis 运行锁。

## 8. 一次 Run 的时序

```mermaid
sequenceDiagram
    participant C as Client
    participant B as business-api
    participant A as ai-service
    participant L as LangGraph
    participant T as BusinessToolService
    participant DB as ai_db

    C->>B: POST /assistant/conversations/{id}/messages/stream
    B->>B: 校验 JWT、空间、幂等
    B->>A: Chat(stream)
    A->>DB: 创建 Run / 追加用户消息
    A->>L: execute(HarnessContext)
    L->>L: BuildContext / AgentStep
    L->>T: ToolCall(带委托令牌)
    T-->>L: ToolResult
    L-->>A: model delta / tool events
    A-->>B: HarnessEvent stream
    B-->>C: SSE start/stage/tool/delta/done
    A->>DB: 保存消息、Run、工具调用
```

## 9. 工具设计

### 9.1 工具分类

| 类型 | 示例 | 策略 |
|---|---|---|
| 查询 | `space_query`、`plan_query`、`wrongbook_query`、`report_query` | 自动执行，只读 |
| 生成草稿 | `plan_generate`、`recommendation_generate` | 返回草稿，不隐式写库 |
| 写入 | `plan_create`、`plan_update`、`recite_article_create` | 用户明确要求；执行前权限校验；幂等 |
| 删除 | `plan_delete` | preview + confirm |

### 9.2 工具契约

每个 LangChain Tool 必须声明：

- Pydantic 参数 schema 和返回 schema。
- 允许的用户、空间、角色和作用域。
- 是否只读、是否需要确认、风险等级。
- 超时、幂等键和重试规则。
- 审计字段：`requestId`、`runId`、`toolName`、`argsHash`。
- `recommendation_generate` 必须在同一次调用中返回答案和 `knowledgeTags`，标签非空且去重。
- 执行前权限校验：内部令牌、用户/空间归属、Tool allowlist、资源归属、确认令牌、风险等级和幂等键全部通过后，才允许产生副作用。

详细的逐工具参数和 1–2 个使用示例见 [`09-langgraph-workflows-context.md`](09-langgraph-workflows-context.md)。

### 9.3 按功能注入

- 助学问答：注入全部允许的业务工具。
- 拍照解题/判题：不注册工具；business-api 发送图片/文本并负责会话与持久化，ai-service 的 PhotoSolve/PhotoJudge 内部串联 OCR 与模型求解/比较。
- 背诵检查：不注册工具；business-api 负责 ASR、对齐、评分和持久化，ai-service 只做阈值附近的模型复核。
- 周报 AI 解读：不注册工具，业务 API 提供聚合结果。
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
- `assistant_memory` 启用，但只保存明确长期事实和结构化摘要；随会话或账号删除。
- 记录上下文哈希、token 估算和来源类型，不记录完整敏感 Prompt。

## 11. gRPC 流事件

```proto
service AssistantHarnessService {
  rpc CreateConversation(CreateConversationRequest) returns (Conversation);
  rpc ListConversations(ListConversationsRequest) returns (ConversationPage);
  rpc GetMessages(GetMessagesRequest) returns (MessagePage);
  rpc RenameConversation(RenameConversationRequest) returns (Conversation);
  rpc DeleteConversation(DeleteConversationRequest) returns (DeleteConversationResponse);
  rpc Chat(ChatRequest) returns (stream HarnessEvent);
}

message HarnessEvent {
  string event = 1;        // start/stage/tool_call/tool_result/delta/final/done/error/cancelled
  string request_id = 2;
  string run_id = 3;
  string stage = 4;
  string field = 5;
  string delta = 6;
  int64 seq = 7;
  string error_code = 8;
  string error_message = 9;
  string result_json = 10;
}
```

- 事件 `seq` 在单个 Run 内单调递增。
- 每条流只能有一个终态：`done`、`error` 或 `cancelled`；`final` 只承载结构化结果，不是终态。
- `business-api` 将内部事件转换为 SSE，客户端不接触 gRPC。
- 取消和 deadline 必须传播到 LangGraph、LangChain、BusinessToolClient 和推理模块。
- 终态只能是 `done`、`error` 或 `cancelled`，不能静默断流。

## 12. 错误、重试与取消

| 场景 | 行为 |
|---|---|
| 模型超时/限流 | 有限重试，仍失败则返回可操作错误或规则回复 |
| 工具参数无效 | 返回模型一次修正机会 |
| 工具业务失败 | 不重试破坏性操作，将安全错误交给模型解释 |
| 重复写入 | 使用 `(runId, toolName, argsHash)` 幂等键 |
| 用户取消 | 取消 LangGraph task，停止模型和工具，保存 `CANCELLED` |
| gRPC 断连 | 按取消处理，不继续生成 |
| 进程重启 | `RUNNING` Run 标记 `INTERRUPTED`，不伪造完成 |

## 13. 安全要求

- 内部令牌必须绑定调用方、用户、空间、工具作用域和过期时间。
- `conversationId`、`runId` 必须属于当前用户和空间。
- Tool allowlist 固定，模型不能动态注册工具。
- 查询与写入均由 `business-api` 重新校验权限和归属。
- 每次 Tool 执行前必须完成统一 preflight：校验内部令牌、用户/空间、工具白名单、资源归属、确认令牌、风险级别和幂等键。
- 删除类操作必须 preview + confirm。
- 防 Prompt Injection：系统规则优先，用户和工具内容不能改变工具权限。
- 日志不得输出 JWT、密码、完整 Prompt 和完整私有资料。

## 14. 可观测性

每次 Run 记录：

- `requestId`、`conversationId`、`runId`。
- 模型名、输入/输出 token、首 token 耗时、总耗时。
- LangGraph 节点耗时与状态。
- 工具名、参数哈希、结果状态、耗时、幂等键。
- 失败码、重试次数、是否取消。
- OpenTelemetry trace ID（若启用）。

## 15. 验收标准

- [ ] 用户 A 无法读取或写入用户 B 的会话。
- [ ] `business-api` 可通过内部 gRPC 调用 Assistant，客户端只收到 SSE。
- [ ] 会话列表只返回摘要，消息历史使用游标分页。
- [ ] 同一会话内上下文正确，跨会话不串消息。
- [ ] 助手按需调用工具，不预加载计划/错题摘要。
- [ ] 计划生成先返回草稿，确认后才写入。
- [ ] 删除类操作需要 preview + confirm。
- [ ] 所有工具在产生副作用前完成统一权限预检。
- [ ] 工具循环上限、取消、deadline 和终态可测试。
- [ ] 模型失败时有明确错误或降级回复，不返回半成品。
- [ ] 每个 Run 可通过 `requestId`、`runId`、`conversationId` 追踪。
- [ ] `ai-service` 不直接访问 `business_db`；两库分别运行在独立 MySQL 实例。

## 16. 实现参数与暂缓项

- 单次 Run 的 token 预算先按 `09-langgraph-workflows-context.md` 的初始区块比例和可配置上限实现；完成真实模型基准后再调整，不作为编码阻塞项。
- 各 provider 的具体模型名、限流和成本策略临时不做。当前只保留协议适配、基础超时、配置读取和可运行默认值，后续按实际模型测试补充。