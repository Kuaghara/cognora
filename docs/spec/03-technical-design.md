# 知间技术设计说明书

> 文档版本：v0.3
> 状态：`DRAFT`
> 最后更新：2026-11-17
> 说明：本文件定义目标架构。当前 `backen-ktor/` 与 `inference/` 是迁移前基线，不能按旧目录继续扩展。

## 1. 技术基线

| 项目 | 目标 |
|---|---|
| 对外入口 | `business-api`：Go |
| AI 服务 | `ai-service`：Python + LangChain + LangGraph |
| 客户端 | Kotlin Multiplatform、Compose Multiplatform、Koin、Navigation 2、MVI |
| 平台 | Android 为 P0；iOS 保持编译与平台接口完整 |
| 对外通信 | 客户端 ↔ `business-api`：REST、SSE、WebSocket |
| 内部通信 | `business-api` ↔ `ai-service`：gRPC |
| 数据库 | 两个独立 MySQL 8 实例；`business_db` 与 `ai_db` 物理隔离 |
| 临时状态 | 独立 `ai-redis`；只存带 TTL 的上下文、锁、缓冲和临时参考解 |
| AI 模型 | LLM Provider 默认 DeepSeek，支持 OpenAI-compatible 与 Anthropic Messages API；OCR/ASR 模型推理位于 `ai-service`；端侧多模态模型位于 `front` |
| 部署 | 后端两个 Docker 服务 + 两个独立 MySQL 实例 + `ai-redis`；前端不使用 Docker |

## 2. 系统架构

```mermaid
flowchart LR
    subgraph C["📱 Compose Multiplatform Client"]
        UI["Screen"]
        VM["MVI ViewModel / StateFlow"]
        DATA["Repository / Remote DataSource"]
        EDGE["端侧模型管理器（可选）"]
        UI -->|UiIntent| VM
        VM -->|端侧推理| EDGE
        VM -->|UiState / UiEffect| UI
        VM --> DATA
    end

    subgraph B["⚙️ business-api (Go)"]
        R["HTTP Router / Handler"]
        OCR["OCR/ASR Business Orchestration"]
        S["Business Service"]
        REPO["Repository"]
        AIG["AI gRPC Client"]
        TOOL["BusinessTool gRPC Service"]
        R --> S
        S --> OCR
        OCR --> AIG
        S --> REPO
        S --> AIG
        TOOL --> S
    end

    subgraph A["🧠 ai-service (Python)"]
        G["AssistantHarness gRPC Service"]
        H["LangGraph Harness"]
        CTX["Context / Prompt / Tool Registry"]
        INF["OCR / ASR Model Inference / LLM Adapters"]
        AIR["ai_db Repository"]
        REDIS[("ai-redis")]
        G --> H
        H --> CTX
        H --> INF
        H --> AIR
        H -->|TTL 临时状态| REDIS
        H -->|gRPC Tool Call| TOOL
    end

    DB[("🗄️ business-mysql / business_db")]
    ADB[("🗄️ ai-mysql / ai_db")]
    DS["🤖 Configured LLM Provider"]

    DATA -->|HTTP / SSE / WebSocket| R
    AIG <-->|AssistantHarnessService / InferenceService| G
    REPO --> DB
    AIR --> ADB
    INF -->|HTTPS| DS
```

### 2.1 通信边界

| 链路 | 协议 | 说明 |
|---|---|---|
| 客户端 → `business-api` | HTTP/JSON | 认证、用户、空间、计划、错题、背诵、推荐、周报 |
| 客户端 → `business-api` | SSE | 拍照解题/可选判题、Assistant 流式回答、背诵最终结果、周报解读、资料快捷问答 |
| 客户端 → `business-api` | WebSocket | 背诵实时录音、ASR 部分结果和 `reciteSessionId` |
| `business-api` → `ai-service` | gRPC unary / server-streaming | Assistant Run、PhotoSolve/PhotoJudge、OCR/ASR 模型推理、模型事件 |
| `ai-service` → `business-api` | gRPC | 业务查询与受控写入工具 |
| `ai-service` → LLM Provider | HTTPS | 默认 DeepSeek；仅 AI Service 持有云端模型密钥 |
| 客户端 → `ai-service` | 禁止直连 | 客户端不能访问 AI、OCR、ASR 或模型端口 |

### 2.2 部署拓扑

- `business-api` 监听 HTTP 与内部 gRPC；`ai-service` 监听 gRPC 与健康检查。所有监听端口和服务 URL 统一从 `config/app.yaml` 读取，代码中禁止硬编码。
- 默认 topology：`business-api` 容器内 HTTP `0.0.0.0:8080`、内部 gRPC `0.0.0.0:9092`；`ai-service` gRPC `0.0.0.0:9090`、健康检查 `0.0.0.0:9091`。Compose 默认只把 `business-api` HTTP 发布到宿主 `18080`，避免与 Windows 本机服务常用的 `8080` 冲突；容器内端口仍由 `config/app.yaml` 决定。
- `business-api` 与 `ai-service` 各自连接独立 MySQL 实例；不共享实例、账号、schema、迁移目录或备份策略。
- OCR/ASR 业务编排归 `business-api`；模型常驻 `ai-service` 进程或由其内部 worker 管理，不建立独立业务服务。
- 端侧多模态模型只运行在 Compose 客户端，不属于服务端推理链路。
- `ai-redis` 独立部署，只保存 AI Run 临时状态、临时参考解、流缓冲、分布式锁和阅读器快捷 AI 临时上下文；不保存业务主数据或长期会话。
- `ai_db.assistant_runs.checkpoint_json` 是恢复权威源；`ai-redis` 的 Run 快照只是加速缓存，丢失时必须从 `ai_db` 重建。
- 开发环境通过 Docker Compose 启动 `business-api`、`ai-service`、`business-mysql`、`ai-mysql`、`ai-redis`；前端仍通过 Gradle 安装到设备。
- 生产环境不把 `ai-service` gRPC 端口映射到公网。

## 3. business-api 设计

### 3.1 分层

```text
HTTP Router → Handler → Service → Repository → business_db
                         └────→ AI gRPC Client → ai-service
gRPC BusinessToolService → Tool Handler → Service
```

| 层 | 职责 | 禁止 |
|---|---|---|
| `transport/http` | 路由注册、中间件、协议适配 | 业务规则、SQL |
| `handler` | DTO 绑定、基础校验、身份注入、响应封装 | 直接访问数据库 |
| `service` | 权限、事务、业务规则、跨仓储编排、AI 调用编排 | HTTP/gRPC 传输类型 |
| `repository` | SQL 查询、分页、事务内操作、行映射 | 业务文案、HTTP 状态码 |
| `util` | 时间、ID、分页、字符串、错误转换等无状态纯工具 | 业务规则、数据库、网络调用、跨层依赖 |
| `transport/grpc` | BusinessToolService、协议转换、内部认证 | 复制业务规则 |
| `ai/grpcclient` | 调用 AssistantHarnessService 与 InferenceService、取消与错误映射 | 直接持有数据库 |

### 3.2 目标目录

```text
business-api/
├── cmd/business-api/main.go
├── internal/
│   ├── auth/
│   ├── user/
│   ├── space/
│   ├── plan/
│   ├── wrongbook/
│   ├── recite/
│   ├── recommendation/
│   ├── report/
│   ├── assistant/
│   ├── ocr/
│   ├── asr/
│   ├── transport/
│   │   ├── http/
│   │   └── grpc/
│   ├── ai/grpcclient/
│   ├── repository/
│   ├── util/
│   ├── config/
│   └── observability/
├── migrations/
├── Dockerfile
└── go.mod
```

根目录 `api/proto/` 是唯一 protobuf 来源；两个后端只生成各自语言的 stub，不保留 proto 副本。

### 3.3 请求生命周期

```text
HTTP/gRPC Request
  → Auth / RequestId / RateLimit
  → Handler
  → Service
  → Repository or AI gRPC Client
  → Response / Stream Event
```

固定规则：

- Handler 只从已验证身份上下文读取 `userId`，不接受请求体覆盖。
- Service 负责空间归属、资源归属、幂等和事务。
- Repository 查询必须显式带用户/空间作用域；列表必须有上限或分页。
- Assistant HTTP API 由 `business-api` 代理到 `ai-service`，包括会话 CRUD 和消息流。
- 拍照解题/判题的业务状态、结果校验和持久化在 `business-api`；图片直接交给 `ai-service` 的 PhotoSolve/PhotoJudge，OCR 在 AI 内部串联，不把中间文本回传 business。
- 背诵检查的音频/ASR 由 `business-api` 编排；最终比对和建议通过 SSE 返回客户端。
- BusinessToolService 调用同一 Service 层，不允许工具绕过权限。

## 4. ai-service 设计

### 4.1 模块职责

| 模块 | 职责 |
|---|---|
| `grpc` | 实现 AssistantHarnessService 与 InferenceService、内部认证、deadline、取消和事件映射 |
| `harness` | Run 生命周期、重试、状态机、持久化、流式事件 |
| `agents` | LangGraph 图、AgentStep、工具循环和结果校验 |
| `context` | 强类型上下文装配、裁剪、预算和隔离 |
| `tools` | LangChain Tool、schema、权限、幂等与 BusinessTool gRPC client |
| `inference/ocr` | 仅执行 RapidOCR 模型推理、图片预处理和识别；供 PhotoSolve/PhotoJudge 内部使用 |
| `inference/asr` | 仅执行 SenseVoice/Paraformer 模型推理、VAD 和流式部分结果 |
| `inference/llm` | OpenAI-compatible 与 Anthropic Messages API 适配；DeepSeek 默认 |
| `repositories` | `ai_db` 的会话、消息、Run、工具调用和记忆 |
| `ephemeral` | `ai-redis` 的临时上下文、锁、流缓冲、参考解和 TTL 管理 |
| `config` | 模型、超时、并发、数据库和内部认证配置 |

### 4.2 目标目录

```text
ai-service/
├── app/
│   ├── main.py
│   ├── grpc/
│   ├── harness/
│   ├── agents/
│   ├── context/
│   ├── tools/
│   ├── inference/
│   │   ├── ocr/
│   │   ├── asr/
│   │   └── llm/
│   ├── repositories/
│   ├── ephemeral/
│   ├── config/
│   └── observability/
├── migrations/
├── tests/
├── pyproject.toml
└── Dockerfile
```

### 4.3 Harness 原则

- Harness 是 `ai-service` 内的业务运行时，不是第三个微服务。
- LangGraph 负责外层流程与分支；普通问答的 AgentStep 可包含有界 ReAct 工具循环。
- LangChain 负责模型调用、Tool schema、Prompt、callback 和流式输出。
- 每次 Run 有 `requestId`、`conversationId`、`runId`、`stateVersion` 和 `leaseGeneration`；取消和 deadline 必须传递到模型与工具。
- Run 状态固定为 `RUNNING/WAITING_INPUT/WAITING_APPROVAL/INTERRUPTED/RECOVERING/COMPLETED/CANCELLED/FAILED/EXPIRED`；不存在 `QUEUED/CLAIMED`。
- Run 快照、临时参考解、流缓冲、并发锁和阅读器快捷上下文可写入 `ai-redis`，必须设置 TTL；Redis 丢失时以 `ai_db` 状态为准并安全失败。
- 变更型工具由确定性后端执行；模型只能选择工具和参数，不能生成 SQL。
- 工具按功能注入：助学问答拥有工具；拍照解题/判题、背诵检查、周报解读、错题文本纠错、阅读器快捷问答不注册工具。周报解读和 OCR 文本纠错属于 Harness 的固定快速工作流，只接收预先校验的输入，不查询业务库。
- 模型可见计划工具为 `plan_query`、`plan_generate`、`plan_update`、`plan_delete_preview`；`plan_create`、`plan_delete_confirm` 仅由 `business-api` 在 `WAITING_APPROVAL` 的结构化审批后执行。
- 普通补充信息进入 `WAITING_INPUT`，由下一次普通消息恢复；`input_required` 只终止当前 SSE，不是 Run 终态。
- 阅读器快捷 AI 使用 `QuickReaderChat` 和 `SaveQuickReaderConversation`；前者只消费 business-api 装配的选区与邻接文本，后者在用户明确保存时创建正式会话。
- 本轮不使用 RAG、向量数据库或多智能体协作。

详细设计见 [`07-langchain-harness-workflow.md`](07-langchain-harness-workflow.md) 与 [`09-langgraph-workflows-context.md`](09-langgraph-workflows-context.md)。

## 5. 安全设计

### 5.1 身份与令牌

- 客户端通过 `Authorization: Bearer <access JWT>` 访问 `business-api`。
- access token 15 分钟且无状态；refresh token 30 天并轮换。`business_db` 保存 refresh token 哈希和设备撤销状态，但不建立 access session 表。
- 用户对外标识使用不可变 `publicId`，内部数字 ID 不暴露。
- 所有资源访问必须校验用户和空间归属，不能信任 body/query 中的 `userId`。

### 5.2 内部认证

- `business-api → ai-service` 使用 mTLS + 短期委托 JWT；令牌包含调用方、用户、空间、会话、允许工具、requestId 和有效期。
- `ai-service → business-api` 使用委托令牌，限定用户、空间、允许的工具和过期时间。
- 内部令牌不返回客户端；日志不记录完整 token。
- mTLS 提供链路加密和双向服务身份：双方出示并校验 X.509 证书；服务端还必须校验客户端证书 CN，客户端必须用配置的 `peer_server_name` 校验服务端 SAN，不能只依赖共享 CA。
- 每个服务在 profile 的 `internal_auth` 中固定 `identity`、`peer_identity` 和 `peer_server_name`：`business-api` 只接受 `ai-service`，`ai-service` 只接受 `business-api`。开发证书的 CN 与 Compose 服务名一致，TLS 1.2 起步。
- Compose 不挂载整个证书目录：`business-api` 只挂载自己的证书/私钥和 `dev-ca.crt`；`ai-service` 同理。CA 私钥只留在宿主机，不进入任何服务容器。
- 生产环境确定使用 mTLS + 短期委托 JWT；开发环境同样启用 mTLS，使用独立的开发 CA 和短期内部 JWT，不能把开发证书用于生产。
- Run Lease 默认 TTL 为 `10m`，时钟偏差容忍 `30s`；超过 TTL、已撤销或 generation 不匹配的调用必须拒绝。

### 5.3 数据保护

- DeepSeek、JWT 签名和内部服务密钥只从环境变量或 secret 注入。
- 日志不记录密码、JWT、完整 Prompt、完整私有资料和第三方原始错误。
- 工具参数和结果记录摘要、哈希和状态，不默认记录全文。
- Prompt Injection 防护：系统规则优先；工具返回内容视为不可信数据。
- 删除类操作必须 preview + structured approval；写工具使用 `(runId, toolName, argsHash)` 幂等。
- 每次 Run 必须有 `leaseId` 和单调递增的 `leaseGeneration`；ToolCall 必须携带当前 generation、`argsHash` 和幂等键，过期或旧 generation 一律拒绝。
- Tool 执行前必须校验内部令牌、用户/空间、工具白名单、资源归属、Run 等待状态和风险等级。

## 6. 数据所有权

### 6.1 `business_db`

用户、refresh token 轮换/撤销记录、空间、模板、功能区、计划、拍照解题/判题会话、背诵文章/记录、错题、知识点、推荐、周报和幂等键。

### 6.2 `ai_db`

| 表 | 说明 |
|---|---|
| `assistant_conversations` | 会话归属、空间、标题、状态和最近消息时间 |
| `assistant_messages` | 消息、角色、内容、附件和来源 |
| `assistant_runs` | 一次 Run 的状态、模型、token、耗时和错误 |
| `assistant_tool_invocations` | 工具名、参数摘要、结果、耗时和幂等键 |
| `assistant_memory` | 结构化会话摘要；不保存稳定偏好或长期事实 |

约束：

- 会话 CRUD 由 `ai-service` 执行，`business-api` 只代理，不直接查询 `ai_db`。
- `ai-service` 访问业务数据必须通过 Tool gRPC。
- 两库不建立跨库外键、跨库查询或分布式事务；使用 `userId`、`spaceId`、`conversationId` 作为逻辑关联，跨服务数据只经 gRPC 获取。
- 索引矩阵见 `04-api-data-contracts.md` 6.4。

## 7. 客户端设计

### 7.1 KMP MVI

统一链路：

```text
Screen → UiIntent → ViewModel/Store → UseCase → Repository
                         ↑                    ├─ Remote DataSource
                         └── UiState/UiEffect ┘
```

- `UiState` 不可变，通过 `StateFlow` 暴露。
- `UiEffect` 承载导航、Toast、权限请求等一次性副作用。
- Reducer 保持纯函数，可在 `commonTest` 测试。
- ViewModel 不持有 Android `Context`；平台能力通过 `expect/actual`。

### 7.2 目标目录

```text
front/composeApp/src/
├── commonMain/kotlin/org/example/front/
│   ├── app/
│   ├── navigation/
│   ├── core/
│   │   ├── network/
│   │   ├── storage/
│   │   └── di/
│   ├── data/
│   │   ├── remote/
│   │   ├── repository/
│   │   └── local/
│   ├── domain/
│   └── feature/
│       └── <feature>/
│           ├── data/
│           ├── domain/
│           └── presentation/
├── androidMain/
├── iosMain/
└── commonTest/
```

### 7.3 网络与导航

- 普通业务通过唯一 `ApiClient` 调用 `business-api`。
- Assistant 使用 SSE；实时录音使用 WebSocket；客户端不引入 gRPC 依赖。
- 客户端使用 Ktor Client SSE 插件和内置 WebSocket；共享网络层只做事件映射、重连、取消和终态处理，不手写 SSE 线协议解析器。
- 使用 Navigation 2 的类型安全路由和 `NavHost`，不再维护手写根状态机。
- 登录拦截在导航层完成，成功后恢复原目标路由。
- Koin 注入网络、Repository、UseCase 和 ViewModel；页面不手工 new 依赖。

## 8. 流式与错误处理

- 对外 SSE 帧必须是单行 JSON，包含 `event`、`requestId`、`seq`、`timestamp`；每条流有且仅有一个终态，`final` 不是终态。
- `business-api` 使用 Go `net/http`、`context` 和 `http.Flusher` 输出 SSE，并将 Assistant、PhotoSolve/PhotoJudge、背诵最终结果和周报解读的 gRPC 流进行事件映射；背诵音频/ASR 部分结果使用 WebSocket；取消与 deadline 双向传播。
- WebSocket 每 25 秒 Ping，45 秒未 Pong 关闭；SSE 每 15 秒发送 `heartbeat`，45 秒无事件由客户端重连。心跳不进入 AI 上下文。
- Assistant 事件顺序：`start → stage* → (tool_call → tool_result)* → delta* → final → done/error/cancelled`；Photo/Recite 结果事件顺序：`meta → progress* → delta* → final → done/error/cancelled`。
- gRPC 状态映射为业务错误码，不把 Python traceback 或第三方原文返回客户端。
- 所有非流式 HTTP 响应使用统一信封：`code/message/data/requestId/timestamp`；SSE/WebSocket 事件使用各自流契约，不套 REST 信封。
- 任何事件名或载荷变更必须同步契约、Business 代理、前端解析器和测试。

## 9. 性能与可观测性

- 不设硬性 p95 门槛，但记录 API 延迟、SSE 首增量、ASR 首字、总耗时和取消率。
- 列表必须分页或设置硬上限；消息历史使用游标。
- 关键查询必须有索引依据，慢查询使用 `EXPLAIN` 验证。
- 每个请求生成 `requestId`，贯穿 `business-api`、`ai-service`、日志、错误和流事件。
- AI Run 记录模型、token、工具调用、重试、上下文哈希和耗时，不记录敏感全文。
- OCR/ASR 记录模型版本、设备/provider、置信度和处理耗时，便于比较升级效果。

## 10. 配置与环境

所有监听端口、服务 URL、超时、限流、模型、OCR/ASR 参数统一放在根目录 `config/app.yaml`。服务启动时读取该文件，不在代码中散落 `localhost`、端口或上游 URL。

```yaml
app_profile: docker

profiles:
  docker:
    business_api:
      http_addr: "0.0.0.0:8080"
      grpc_addr: "0.0.0.0:9092"
      ai_service_grpc_url: "ai-service:9090"
      database_dsn_env: "BUSINESS_DB_DSN"
      internal_auth:
        identity: "business-api"
        peer_identity: "ai-service"
        peer_server_name: "ai-service"
      heartbeat:
        websocket_ping_interval: "25s"
        websocket_pong_timeout: "45s"
        sse_interval: "15s"
        client_timeout: "45s"
    ai_service:
      grpc_addr: "0.0.0.0:9090"
      health_addr: "0.0.0.0:9091"
      business_api_grpc_url: "business-api:9092"
      database_dsn_env: "AI_DB_DSN"
      internal_auth:
        identity: "ai-service"
        peer_identity: "business-api"
        peer_server_name: "business-api"
      redis_url: "redis://ai-redis:6379/0"
      redis:
        key_prefix: "zhijian:ai:"
        run_ttl: "60m"
        judge_session_ttl: "30m"
        stream_buffer_ttl: "10m"
        quick_reader_session_ttl: "15m"
        tool_cache_ttl: "10m"
      llm:
        active_provider: "deepseek"
        timeout: "60s"
        budget:
          context_window_tokens: 32768
          input_token_budget: 24576
          output_token_reserve: 4096
          safety_headroom: 4096
          tool_result_single_max_tokens: 2048
          tool_results_total_max_tokens: 7168
          recent_messages_max_tokens: 4800
          summary_max_tokens: 1024
          summary_trigger_message_count: 20
          summary_trigger_input_ratio: 0.60
          summary_keep_recent_messages: 10
          max_tool_loops: 4
          system_rules_tokens: 3600
          task_tokens: 4800
          remaining_tokens: 3184
        providers:
          deepseek:
            protocol: "openai_compatible"
            base_url: "https://api.deepseek.com"
            api_key: "${DEEPSEEK_API_KEY}"
            model: "deepseek-chat"
          openai:
            protocol: "openai_compatible"
            base_url: "https://api.openai.com/v1"
            api_key: "${OPENAI_API_KEY}"
            model: "gpt-4.1-mini"
          claude:
            protocol: "anthropic"
            base_url: "https://api.anthropic.com"
            api_key: "${ANTHROPIC_API_KEY}"
            model: "claude-sonnet-4-5"
      ocr:
        provider: "rapidocr"
        device: "auto"
      asr:
        provider: "sensevoice"
        device: "cpu"

shared:
  request_timeout: "30s"
  stream_idle_timeout: "45s"
  rate_limit_rps: 20
  auth:
    access_token_ttl: "15m"
    refresh_token_ttl: "30d"
    websocket_ticket_ttl: "60s"
    websocket_ticket_max_uses: 1
    rate_limit_rps: 5
  internal_auth:
    mtls_enabled: true
    run_lease_ttl: "10m"
    clock_skew: "30s"
    cert_path: "${MTLS_CERT_PATH}"
    key_path: "${MTLS_KEY_PATH}"
    ca_cert_path: "${MTLS_CA_CERT_PATH}"
  locks:
    conversation_run_ttl: "60s"
    summary_ttl: "120s"
  pending_actions:
    ttl: "15m"
  assistant:
    waiting_input_ttl: "30m"
    waiting_approval_ttl: "15m"
    transition_retention: "90d"
```

`local` profile 使用相同字段，只替换为 `127.0.0.1` 和 `redis://127.0.0.1:6379/0`。

读取规则：

- `business-api` 只读取 `business_api` 与 `shared`；`ai-service` 只读取 `ai_service` 与 `shared`。
- `ai-service` 的 LLM 协议、provider、Base URL、模型名、API Key 字段、Redis TTL、OCR/ASR provider 和 device 均来自配置；`business-api` 的心跳参数也来自配置。
- 通过配置文件路径或 `APP_PROFILE` 切换 local/docker；启动参数只决定读取哪个 profile，不覆盖散落的业务 URL。
- 真实密钥不写入配置文件：`api_key` 字段使用 `${DEEPSEEK_API_KEY}` 等环境引用；数据库 DSN、JWT 密钥、内部服务证书和私钥同样通过环境变量或 secret 注入。
- `BUSINESS_DB_DSN` 与 `AI_DB_DSN` 必须指向两个独立 MySQL 实例，不能仅切换 schema；`ai-redis` 只保存带 TTL 的临时状态。
- 测试必须覆盖配置缺失、非法地址、端口冲突、profile 不存在、Redis 不可用、provider 缺失和密钥未注入的错误。
- `/health`、超时、重试和限流参数同样纳入配置，禁止在 Handler 或组件内硬编码。

前端：

- `front/local.properties` 保存 Android SDK 路径，不提交。
- 后端地址通过 `front/gradle.properties` 或 `-PbackendBaseUrl=...` 注入。
- 客户端不配置 DeepSeek 或内部服务密钥。

## 11. 迁移策略

1. 新建 `business-api/`、`ai-service/` 与共享 protobuf 目录，不立即删除旧代码。
2. 先建立认证、用户、空间和数据库迁移骨架。
3. 按模块迁移计划、判题、背诵、错题、推荐、周报。
4. 先接入 OCR/ASR 推理和照片/背诵业务链路，再接入 Assistant Harness 与统一流式代理。
5. 前端逐步切换到新 API；旧 `backen-ktor/` 仅在回归期保留。
6. 目标功能全部通过后删除旧后端与 `inference/` 独立运行说明，保留历史 POC 结果。

## 12. 技术验收

- 客户端只能访问 `business-api`，代码中不存在 AI Service 地址。
- `business-api`、`ai-service` 可独立启动和测试，gRPC 契约版本化。
- `ai-service` 不直接连接 `business_db`，Tool 调用经过认证和权限校验。
- 会话、消息、Run 和工具调用持久化在独立的 `ai_db` 实例。
- 两库不共享实例、账号或 schema，不存在跨库连接。
- `ai-redis` 只存 TTL 临时状态；Redis 不可用或 key 过期时，不产生虚假完成状态。
- LangGraph 分支、工具循环上限、上下文隔离和 token 预算有测试。
- 流式正常、空结果、异常、取消和 deadline 均进入明确终态。
- `business-api` 的 Service/Repository 边界可审查；Handler 不直接写 SQL；公共纯函数集中在 `internal/util`。
- 服务代码中不存在硬编码端口或上游 URL，全部来自 `config/app.yaml`。
- 前端每个功能具备 Screen/UiIntent/UiState/UiEffect/ViewModel，测试不依赖真实网络或 MySQL。
