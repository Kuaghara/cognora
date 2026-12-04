# 知间（Cognora）架构与 AI 工作流设计

> 关联文档：[文档导航](README.md) ｜ [产品与功能规格](01-product-and-functional-spec.md) ｜ [接口与数据契约](03-api-and-data-contracts.md)  
> 状态：**已定稿**

---

## 1. 总体拓扑与服务边界

知间（Cognora）后端严格保留两个业务微服务：**`business-api`（Go）** 与 **`ai-service`（Python 3.12 + LangChain/LangGraph）**，配合单个 MySQL 8.4 实例（单库 `cognora`）和开启混合持久化的 Go 专属 Redis。

```text
客户端 (front: KMP Compose + MVI + 可选端侧 MiniCPM-V)
   │ HTTP/JSON · SSE (id: <seq>) · WebSocket (Ping/Pong)
   ▼
business-api (Go) ──────────────────────────────▶ cognora (单个 MySQL 8.4 实例与库，分表存储)
   │   │                                           ├─ 业务表（users, learning_spaces, study_plans, ...）
   │   │                                           └─ 助手表（assistant_conversations, assistant_runs,
   │   │                                              assistant_pending_actions, ...）
   │   └────────────────────────────────────────▶ redis（AOF 混合持久化 + 256MB + volatile-lru）
   │                                               └─ 6 类 TTL 场景（prefix: cognora:）
   │
   │ 1. 正向 gRPC (mTLS + 短期委托 JWT; grpc.aio)
   ▼
ai-service (Python 3.12 · 彻底无状态 · 不连 MySQL 也不连 Redis)
   │   ├─ LangGraph 编排 & DeepSeek V4.1-Flash (deepseek-flash, 显式 thinking / reasoning_effort)
   │   └─ 本地推理隔离池 (RapidOCR · MathOCR · FunASR SenseVoiceSmall)
   │
   │ 2. 反向 gRPC (BusinessToolService: 3 个只读查询 + 4 个低风险 AUTO 写工具)
   ▼
business-api (Go)
```

### 硬性边界

1. **客户端只访问 `business-api`**：客户端不包含 `ai-service` 地址、gRPC 依赖或云端 LLM 密钥；端侧多模态仅在 `front/` 运行。
2. **只有 `business-api` 读写 MySQL 与 Redis**：单库 `cognora` 按表前缀区分业务域与助手域；Python `ai-service` 不持数据库 DSN、不装 `pymysql` / `redis`、不存长期或临时状态。
3. **不拆第三个推理微服务**：OCR/ASR 业务编排、上传校验、结果校验与持久化归 `business-api`；模型推理位于 `ai-service` 同进程隔离池内。
4. **内部双向认证**：`business-api ↔ ai-service` 生产与开发环境均启用 **mTLS**（双向 X.509 校验 CN 与 `peer_server_name` SAN）+ `Authorization: Bearer <internal-delegated-jwt>`（绑定调用方、用户、空间、允许工具集与过期时间），取消原有的 `RunLease` 表与租约协议。

---

## 2. 六大架构核心设计

### 2.1 单库合表、统一状态归属与单事务审批（节点 1）

- **单库分表**：合并原双 MySQL 实例为单个 MySQL 8.4 实例单库 `cognora`，所有迁移统一收口到 `business-api/migrations/`。
- **合并审批表**：整合为唯一的 **`assistant_pending_actions`** 表，通过 `(run_id, sequence_no)` 唯一索引和 `payload_hash` 防重复与防篡改；删除冗余的 `approval_grants` 与 `run_leases` 表。
- **统一无状态执行流 RPC（`ExecuteTurn`）**：删除 `ResolveTurn` 与会话 CRUD gRPC。Go 端本地查库完成会话归属校验、单会话并发锁、历史与摘要加载，然后调用 `AssistantHarnessService.ExecuteTurn` 并传入 `turn_mode`：
  - `NEW_MESSAGE`：新用户消息，注入匹配意图的业务工具集；
  - `RESUME_INPUT`：用户回复 `WAITING_INPUT`（`request_input` 追问），继续携带业务工具集跑完原任务；
  - `APPROVAL_SUMMARY`：Go 端在本地单事务执行完审批动作并提交后，传入已提交的执行结果，`ai-service` **不注入任何写/审批工具**，仅流式生成自然语言总结，随后 Go 置 Run 为 `COMPLETED`。

#### 单事务审批执行时序（1 次跨进程 + 单事务强一致）

```mermaid
sequenceDiagram
    participant C as "客户端"
    participant B as "business-api (Go)"
    participant DB as "cognora MySQL (单库)"
    participant A as "ai-service (Python)"

    C->>B: "POST /approval (APPROVE / REJECT, sequenceNo)"
    B->>DB: "开启本地事务 (5s 超时)"
    B->>DB: "SELECT ... FOR UPDATE 锁待审批行 (PENDING + payload_hash)"
    alt "APPROVE"
        B->>DB: "写入或删除 study_plans / plan_tasks"
    end
    B->>DB: "置 pending_actions 为 CONSUMED/REJECTED，更新 assistant_runs 与 transitions"
    B->>DB: "提交事务"
    B->>A: "ExecuteTurn(turn_mode=APPROVAL_SUMMARY, execution_result)"
    A-->>B: "HarnessEvent delta* (纯总结，无写工具)"
    B->>DB: "事务写入 assistant_messages，置 Run 为 COMPLETED"
    B-->>C: "SSE 写入 id + final + done"
```

- **异常边界**：事务提交失败则业务写入与审批状态一起回滚；若本地事务已提交但后续调 `ai-service` 总结失败，业务结果已在库中一致落盘，用户重试只需重新生成总结，绝不重复写入或删除计划。

---

### 2.2 连接与执行解耦 + 内存 `RunStream` 续传（节点 2）

- **业务唯一键替代流式中间件**：删除 HTTP 流式幂等表与中间件（`api_idempotency_stream`）以及 Python 流缓冲；发送消息由 `assistant_runs` 唯一索引 `(conversation_id, client_message_id)` 幂等，审批由 `(run_id, sequence_no)` 幂等。已完成任务重放直接从 MySQL 拼出 `start → final → done`。
- **同会话并发保护与后台执行**：收到消息后，Go 先在 MySQL 事务中通过 `assistant_conversations` 行锁与 `active_run_id` 唯一约束抢占单会话互斥，再使用独立超时的后台上下文启动协程调 `ai-service`；当前 HTTP SSE 只作为第一个订阅者。手机切后台或断网**仅关闭订阅连接**，后台继续跑到结束并写入 MySQL；只有显式调用 `POST /api/assistant/runs/{runId}/cancel` 才取消后台任务。
- **先落库，后推 `final + done`**：后台协程拿到完整回复后，必须先以独立 5 秒上下文提交 MySQL 事务（写入 `assistant_messages`、审计、清空 `active_run_id` 并更新 Run 终态），确认提交成功后再写入 `RunStream` 的 `final` 与 `done`；若写库事务失败，必须向 `RunStream` 写入 `error` 终态事件并关闭流。
- **共享增量缓冲与标准 SSE 输出**：
  - `RunStream` 内部维护受 `sync.Mutex` 保护的 `events []StreamEvent`，每个订阅者持本地 `cursor` 与容量为 `1` 的非阻塞通知通道 `notify chan struct{}`；
  - 后台消费 Python `delta` 时按约 **40ms** 窗口用 `strings.Builder` 合并文本片段后分配递增 `seq`，遇到 `stage`、`final`、`input_required`、`done`、`error`、`cancelled` 立刻刷出；
  - 统一输出标准 SSE 帧 `id: <seq>\nevent: <type>\ndata: <json>\n\n` 并使用 `http.NewResponseController(w).Flush()`。
- **三道内存硬上限与重连协议（单机峰值约 25 MB 封顶）**：
  1. **单 Run 缓冲上限 `256 KB`**：维护 `bufferedBytes` 与 `minSeq`，超限淘汰最早事件。当客户端重连 `GET /api/assistant/runs/{runId}/stream?after_seq=N`（支持 `Last-Event-ID`）且 `after_seq < minSeq` 时，**保持当前 SSE 连接不中断**，先推送 `stage(stage="resyncing")`，跳过已淘汰的残缺片段，待任务完成后直接推完整的 `final`（含完整 `reply`）与 `done`。
  2. **全局并发、短保留与写超时**：运行中最多 **50** 个并发 Run，结束后在内存保留 **60 秒**（最多 **50** 个）供刚断线客户端补齐，超 60 秒后查 MySQL 回放终态或待输入提示；单次 SSE 写操作超时 **10 秒**即主动断开慢连接，释放 `*RunStream` 引用。
  3. **单次 Run 最长运行时间**：全局硬上限 **60–120 秒**（可配置），防止下游挂起；`SIGTERM` 停服时 `RunManager.Shutdown` 取消活跃上下文并用 `WaitGroup` 等后台把库中 `RUNNING` 统一改写为 `INTERRUPTED` 后退出。

---

### 2.3 异步 gRPC 与推理隔离（节点 3）

不拆第三个推理微服务，在 `ai-service` 内落地 5 项硬隔离：

1. **原生异步服务端**：全面使用 `grpc.aio.server()`，对话、周报、快捷问答全协程运行，移除 32 线程同步 gRPC 池与跨线程 `AsyncStreamBridge`。
2. **协程前置限流**：在 `app/inference/executor.py` 为 OCR 与 ASR 各自配置独立 `asyncio.Semaphore`（并发 `1–2`）、最大排队数（`4`，超限直接返回 `RESOURCE_EXHAUSTED`）与排队等待超时（`5s`），取消或超限在协程层直接退出。
3. **专用小型推理池与底层线程限额**：使用独立 `ThreadPoolExecutor(max_workers=2, thread_name_prefix="inference")`，并显式限制 ONNX Runtime（`intra_op_num_threads`）与 PyTorch（`torch.set_num_threads`）上限为 `min(cpu_count // 2, 4)`，避免算子抢满 CPU 拖慢对话与健康检查。
4. **持锁前二次校验**：工作线程取得推理适配器 `self._lock` 后，调用引擎前先核对截止时间与取消标记，已失效立即返回。
5. **入口体量与尺寸保护**：图片 `<= 5 MB`，解码前超限拒收，长边超过 `2048px` 等比缩放；音频 `<= 10 MB` 且时长 `<= 120s`，超限返回 `INVALID_ARGUMENT`。

---

### 2.4 有界 `EventBus`、取消语义与统一资源清理（节点 4）

- **`EventBus(maxsize=256)` 背压**：`emit()` 改为 `async def emit(...)` 并 `await self._queue.put(item)`；消费者慢读时自动背压限速，不爆内存、不因 `QueueFull` 报错；`close()` 先停止后台生产者协程再标记关闭，防止阻塞。
- **修复取消与异常日志**：`HarnessRunner` 捕获 `asyncio.CancelledError` 时仅清理生产者并直接 `raise` 向上传播（绝不在 `except CancelledError` 内继续 `yield` 事件；客户端取消终态由 Go 端 `RunManager` 统一发送）；通用 `except Exception` 必须调用 `logger.exception(...)` 记录堆栈，对外只返回安全错误码与 `"internal service error"`，绝不拼接原始 `exc`。
- **唯一逆序关闭入口**：`app/runtime.py` 抽取统一 `async def _close_resources()`，按创建逆序关闭 gRPC 服务 → HTTP 健康检查 → 推理专用线程池 → 下游 `BusinessToolClient` 通道，启动回滚与正常停服共用。

---

### 2.5 Go 端统一持久化 Redis 与 6 类跨请求场景（节点 5）

Docker 中 Redis 7.4 开启混合持久化与内存淘汰保护：`--appendonly yes --appendfsync everysec --aof-use-rdb-preamble yes --maxmemory 256mb --maxmemory-policy volatile-lru`。Go 端统一使用 `cognora:` 前缀承担以下 6 类带 TTL 场景（不存二进制图片/音频）：

| # | 场景 | Key 模式与操作 | TTL | 与 MySQL 关系 |
|---|---|---|---|---|
| 1 | 活跃对话上下文缓存 | `cognora:conv_ctx:{convId}`（人设、摘要、最近消息窗口） | `30–60m` | Cache-Aside；写新消息时更新/失效，未命中回源 MySQL |
| 2 | 拍照判题临时参考解 | `cognora:photo_ref:{judgeSessionId}`（题目、参考答案、解析、标签） | **`30m`** | 仅用于第二步 `PhotoJudge`（Go 取出通过 gRPC 传给无状态 Python，判完立即 `DEL`）；错题本保存不依赖该缓存 |
| 3 | 背诵 WS 一次性票据 | `cognora:ws_ticket:{hash}`，`SET EX 60` 签发，校验用原子 **`GETDEL`** | `60s` | 彻底替代 MySQL `ws_tickets` 表与清理任务 |
| 4 | 当前空间与助教人设热缓存 | `cognora:user_space:{userId}` | `15–30m` | 切换/更新空间或更新人设时主动 `DEL` |
| 5 | AI / OCR / ASR 成本限流 | `cognora:rl:{bucket}:{userId}:{win}`（`INCR+EXPIRE` 或 Lua 滑动窗口） | 按分钟/天 | 保护 DeepSeek 费用与推理 CPU，重启不丢失 |
| 6 | 普通写接口防重复提交 | `SET cognora:dedup:{userId}:{key} <token> NX EX 60`；冲突返 `409` | `60s` | 业务失败用 **token 比对 Lua 脚本**安全释放；替代 MySQL `idempotency_keys` 与 8 MB 快照表 |

- **明确不存 Redis**：阅读器快捷 AI 彻底无状态（追问历史由客户端传入，无 `quick_reader` 会话与“保存为对话”）；待审批动作与正式对话历史完全在 MySQL。

---

### 2.6 DeepSeek V4 官方对接规范（节点 6）

1. **模型名与思考预算配置**：[config/app.yaml](../config/app.yaml) 统一配置 `model: "deepseek-flash"` 与 `pro_model: "deepseek-flash"`（DeepSeek-V4.1-Flash），并配置 `reasoning_effort: "medium"` 与 `budget.thinking_max_tokens: 8192`；`budget.context_window_tokens: 32768` 为成本控制预算上限（DeepSeek V4 实际窗口支持 1M）。
2. **结构化 JSON 输出双重保障**：启用 `response_format={"type": "json_object"}`，Prompt 显式含 `"json"` 与示例；解析先 `strip()` 判空（防范全空格响应），提取首个代码块或最外层 `{...}`；Pydantic 校验失败时携带字段级错误信息最多重试 **1 次**。
3. **显式思考模式与工具纠错**：按工作流显式传递 `thinking`：`QuickReaderChat`、`CorrectText`、`ReciteReview`、`ExecuteTurn(APPROVAL_SUMMARY)`、`GenerateRecommendations`、`InterpretReport` 传 `thinking={"type":"disabled"}` 并保留 `temperature`；`PhotoSolve`、`PhotoJudge`、`ExecuteTurn(NEW_MESSAGE|RESUME_INPUT)` 传 `thinking={"type":"enabled"}`、`reasoning_effort: "medium"`、`max_tokens: 8192` 且省略 `temperature`。思考模式带 `tools` 时，多轮工具历史必须完整保留 `reasoning_content`（否则 HTTP 400）。工具参数缺必填字段时将清晰错误回传模型自纠；同一 Run 内用请求局部字典去重（不写 Redis），工具循环硬上限 **4 次**。
4. **前缀缓存优化与隐私隔离**：Prompt 按“固定系统安全规则 → 工具定义 → 输出协议 → 精确到天 `YYYY-MM-DD` 的日期 → 动态上下文”顺序拼接，提高第 0 token 起的硬盘缓存命中率；请求传入脱敏哈希后的 `user_id`，日志记录 `prompt_cache_hit_tokens` 与 `prompt_cache_miss_tokens`。
5. **流式保活与错误分级重试**：忽略 SSE `: keep-alive` 与空行；仅对 `429 / 500 / 503 / 504` 做最多 2 次指数退避重试，对 `400 / 401 / 402 / 413 / 422` 立即失败不重试。

---

## 3. LangGraph 工作流、上下文装配与工具矩阵

### 3.1 `HarnessContext` 强类型上下文分层

| 上下文区块 | 内容 | 是否进 Prompt |
|---|---|---|
| `ExecutionContext` | `userPublicId`、`spacePublicId`、`conversationId`、`runId`、`requestId`、`turnMode` | **否**（仅服务端/ToolExecutor 使用） |
| `WorkflowStage` | `VALIDATE` / `AGENT_STEP` / `TOOL_LOOP` / `VALIDATE_OUTPUT` | **否**（状态机与可观测） |
| `SystemContext` | 安全规则、输出协议、精确到天的当前日期、语言 | **是（最前，缓存前缀）** |
| `TaskGoal` | 当前目标、期望输出、约束 | **是** |
| `SpaceProfile` | 模板类型、空间名、目标、目标日期、助教人设 | **是（不含内部 ID）** |
| `FeatureContext` | 当前功能（助学/拍照/背诵/周报/阅读/纠错）、选中内容或待总结执行结果 | **是** |
| `ConversationContext` | 会话摘要 + 最近消息窗口 | **是（不含 ID）** |
| `ToolContext` / `ToolResultContext` | 允许的工具 schema 及本次按需返回结果 | **按意图注入**（工具结果视为不可信数据） |

- 超出 token 预算时，从低优先级到高优先级裁剪：先删旧历史消息 → 再裁剪较早工具结果 → 保留系统规则、当前任务与当前工具 schema。

### 3.2 按功能工具注入矩阵

| 功能 | 注入工具集 | 说明 |
|---|---|---|
| **助学问答（`NEW_MESSAGE` / `RESUME_INPUT`）** | 按意图裁剪注入（最多 4 轮工具循环） | 唯一向模型暴露业务工具的功能 |
| **审批后总结（`APPROVAL_SUMMARY`）** | 无业务工具 | 仅根据 Go 已提交的执行结果流式输出总结 |
| **拍照解题 / 可选判题** | 无工具 | `PhotoSolve`/`PhotoJudge` 内部确定性串联 OCR → LLM |
| **背诵检查复核** | 无工具 | `85 <= accuracy < 95` 时由 `ReciteReview` 语义复核，不改分 |
| **周报 AI 解读 / 错题纠错 / 阅读器快捷 AI** | 无工具 | 仅消费 `business-api` 传入的结构化聚合或选中文本与邻接段落 |
| **独立推荐生成** | 无 Agent 工具 | 与 `recommendation_generate` 工具共用同一生成函数，不嵌套 Run |

### 3.3 助学问答工具分类与 Pydantic 约束

所有工具统一开启 `ConfigDict(populate_by_name=True, extra="forbid")`，不暴露任何内部 ID、JWT 或幂等键：

| 工具名 | 类型 | 策略与通信 | 核心参数（简述） |
|---|---|---|---|
| `request_input` | 控制 | 内部控制工具：触发 `input_required(kind=INPUT)` 进入 `WAITING_INPUT` | `prompt`, `reason?` |
| `plan_query` | 只读查询 | `AUTO`，走反向 gRPC `BusinessToolService` | `range` (`THIS_WEEK`/`LAST_7_DAYS`/`ALL`), `statuses`, `limit` |
| `wrongbook_query` | 只读查询 | `AUTO`，走反向 gRPC `BusinessToolService` | `sort` (`RECENT`/`PRIORITY`), `knowledgeTag?`, `limit` |
| `report_query` | 只读查询 | `AUTO`，走反向 gRPC `BusinessToolService` | `range` (`LAST_7_DAYS`), `knowledgeTag?` |
| `plan_update` | 低风险可逆写 | `AUTO`，走反向 gRPC `BusinessToolService` | `planPublicId`, `title?`, `endDate?`, `status?` |
| `target_date_update` | 低风险可逆写 | `AUTO`，走反向 gRPC `BusinessToolService` | `examDate` (`yyyy-MM-dd` \| `null`) |
| `recite_article_create` | 低风险可逆写 | `AUTO`，走反向 gRPC `BusinessToolService` | `title`, `content` |
| `recommendation_generate` | 低风险可逆写 | `AUTO`（仅用户明确要求时调用），走反向 gRPC | `knowledgeTags` (1..10), `count` (1..5), `source` (`AI`/`RULE`) |
| `plan_generate` | 高风险审批触发 | 返回安全 `PlanDraft`（`dateRange` ≤ 30 天）+ `approvalRequired=true`，暂停进 `WAITING_APPROVAL` | `goal`, `dateRange`, `taskCountPerDay`, `durationMinutes`, `knowledgeTags` |
| `plan_delete_preview` | 高风险审批触发 | 返回删除影响摘要 + `approvalRequired=true`，暂停进 `WAITING_APPROVAL` | `planPublicId` |

> `plan_create` 与 `plan_delete_confirm` **严禁注册在模型工具列表与 `BusinessToolService` 中**；它们仅作为 Go 端在 `WAITING_APPROVAL` 收到用户 `APPROVE` 后，在本地单事务内执行的内部领域方法。
