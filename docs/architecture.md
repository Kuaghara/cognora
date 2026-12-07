# 知间 · 总体架构设计

> 文档状态：目标架构
> 最后修订：2026-11-22
> 当前实现为 Go `business-api` + Python `ai-service`；`backen-ktor/` 与 `inference/` 仅保留为迁移基线。

## 1. 系统全貌

```text
┌──────────────────────────────────────────────────────┐
│ front/  Kotlin Multiplatform + Compose + MVI          │
│  commonMain  UI / MVI / Repository / Network          │
│  androidMain 相机、麦克风、文件、DataStore             │
│  edgeModel   端侧多模态模型管理器（可选）               │
│  iosMain     编译与平台接口                           │
└───────────────────────┬──────────────────────────────┘
                        │ HTTP / SSE / WebSocket
┌───────────────────────▼──────────────────────────────┐
│ business-api (Go)                                    │
│  Router → Handler → Service → Repository              │
│  business_db（独立 MySQL 实例）                        │
│  认证、空间、计划、判题、背诵、错题、推荐、周报          │
│  OCR/ASR 业务编排、结果校验与持久化                    │
│  Assistant 对外 API 与 SSE 流代理                     │
│  BusinessToolService（供 AI Service 回调）             │
└───────────────────────┬──────────────────────────────┘
                        │ gRPC 双向
                        ▲▼
┌───────────────────────┴──────────────────────────────┐
│ ai-service (Python + LangChain + LangGraph)          │
│  Harness / Conversation / Run / Context               │
│  LangGraph Workflow / LangChain Tools                 │
│  OCR/ASR 模型推理 / LLM Provider（DeepSeek 默认）      │
│  ai_db（另一独立 MySQL 实例）                          │
│  ai-redis（TTL 临时上下文/锁/流缓冲）                  │
└──────────────────────────────────────────────────────┘
```

| 维度 | business-api | ai-service | front |
|---|---|---|---|
| 语言 | Go | Python 3.12+ | Kotlin |
| 角色 | 业务 API/BFF + OCR/ASR 编排 | AI 运行时 + 模型推理 | 客户端 + 端侧模型 |
| 数据 | `business_db` | `ai_db` | DataStore/内存 |
| 对外协议 | REST/SSE/WebSocket | 仅内网 gRPC | 只访问 business-api |
| 测试 | `go test` | `pytest` | `testDebugUnitTest` |

## 2. 服务边界

### 2.1 客户端边界

- 客户端只持有 `business-api` 地址。
- Assistant 和背诵最终结果使用 SSE；实时录音与 ASR 部分结果使用 WebSocket；普通业务使用 HTTP/JSON。
- 端侧多模态模型在 `front` 内通过模型管理器运行，不调用 `ai-service` 的模型端口。
- 客户端不引用 gRPC、AI Service 地址、模型端口或内部服务凭证。
- 统一网络层负责 JWT、超时、取消、SSE 事件映射和错误映射；协议解析使用 Ktor Client SSE/WebSocket。

### 2.2 business-api 边界

- 管理 `business_db`，不访问 `ai_db`。
- 通过 gRPC 调用 `AssistantHarnessService` 完成会话和 AI 流代理。
- 向 `ai-service` 提供 `BusinessToolService`，所有工具调用经过同一 Service 层。
- 负责 OCR/ASR 请求校验、任务状态、结果校验、持久化和业务流编排；模型执行通过 gRPC 调用 `ai-service`。
- 负责 JWT、用户/空间归属、幂等、限流、requestId 和审计。
- 不单独建设 BFF/API Gateway。

### 2.3 ai-service 边界

- 管理 `ai_db`，不访问 `business_db`。
- Harness、LangGraph、LangChain Tool、LLM Provider 和 OCR/ASR 模型推理位于同一服务。
- OCR/ASR 只返回模型层结果，不负责业务判定、错题写入或判题会话状态。
- 临时参考解、Run 快照、流缓冲和并发锁放 `ai-redis`，必须设置 TTL，不能替代 `ai_db`。
- 需要业务数据时调用 BusinessTool gRPC；不能自行构造用户身份或 SQL。
- 只有助学问答注册业务工具；拍照、背诵、周报解读、阅读器快捷问答使用确定性节点。
- 推理模块可以独立进程/GPU profile，但不新增第三个业务微服务。

## 3. business-api 分层

```text
HTTP/gRPC Request
  → Router / Interceptor
  → Handler
  → Service
  → Repository or AI gRPC Client
```

| 层 | 职责 | 禁止 |
|---|---|---|
| `transport/http` | 路由、中间件、协议适配 | 业务规则、SQL |
| `handler` | DTO、基础校验、身份注入、响应 | 直接访问数据库 |
| `service` | 权限、事务、业务规则、AI 调用编排 | HTTP/gRPC 传输类型 |
| `ocr/asr` | OCR/ASR 任务状态、结果校验、业务编排 | 模型推理实现 |
| `repository` | SQL、分页、事务、行映射 | 业务文案 |
| `util` | 时间、ID、分页、字符串、错误转换等无状态纯工具 | 业务规则、数据库、网络调用 |
| `transport/grpc` | BusinessToolService、内部认证 | 复制业务规则 |
| `ai/grpcclient` | AssistantHarness / InferenceService 调用、取消、错误映射 | 数据库访问 |

目标目录：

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
│   ├── transport/http/
│   ├── transport/grpc/
│   ├── ai/grpcclient/
│   ├── repository/
│   ├── util/
│   ├── config/
│   └── observability/
├── migrations/
└── Dockerfile
```

依赖规则：

1. Router/Handler 不直接调用 Repository。
2. Service 不接收 HTTP/gRPC 请求对象。
3. Repository 不返回 DTO，不生成用户可见文案。
4. 用户和空间作用域必须在 Service 与 SQL 条件中同时落实。
5. 写操作由 Service 控制事务；跨服务写入不由模型直接发起。

## 4. ai-service 分层

```text
gRPC AssistantHarnessService / InferenceService
  → Harness / Model Inference
  → LangGraph Workflow
  → LangChain Agent / Tool
  → BusinessToolClient / Inference / ai_db Repository
```

目标目录：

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
│   ├── config/
│   └── observability/
├── migrations/
├── tests/
├── pyproject.toml
└── Dockerfile
```

约束：

- LangGraph 节点保持小而可测；状态使用强类型 `HarnessContext`。
- LangChain Tool 必须有 Pydantic schema、权限、风险等级和幂等声明。
- 模型、数据库和工具调用通过构造函数或依赖容器注入。
- 流式 callback 只产生内部事件，由 gRPC adapter 映射为 `HarnessEvent`。
- 取消和 deadline 必须传播到模型、工具和推理模块。

## 5. 数据架构

### 5.1 business_db

用户、空间、模板、功能区、计划、拍照解题/判题会话、背诵文章/记录、错题、知识点、推荐、周报、幂等键。

### 5.2 ai_db

会话、消息、Run、工具调用和结构化会话摘要。

### 5.3 原则

1. `business_db` 与 `ai_db` 运行在两个独立 MySQL 实例中，独立账号、迁移、备份和监控。
2. 禁止共享实例、schema、表、跨库查询和分布式事务；只保存逻辑 ID。
3. AI Service 通过 BusinessTool gRPC 获取或修改业务数据。
4. 所有业务查询必须带用户和空间作用域。
5. 关键查询必须有索引和 `EXPLAIN` 依据。

## 6. 前端架构

```text
Screen → UiIntent → ViewModel/Store → UseCase → Repository
                         ↑                    ├─ Remote DataSource
                         └── UiState/UiEffect ┘
```

- `commonMain` 放共享 UI、MVI、网络、领域与数据仓库。
- `androidMain`/`iosMain` 只放平台实现，通过 `expect/actual` 暴露能力。
- Koin 管理依赖，Navigation 2 管理路由和返回栈。
- 登录拦截在导航层；SSE/WS 由共享网络层统一管理。
- UI 重新设计，但保留核心学习闭环和信息架构要求。
- UI 编码前必须先完成 `docs/spec/10-ui-design-standard.md` 和 `WP-P0-05`。

## 7. 通信与流式

| 链路 | 协议 |
|---|---|
| Client → business-api | HTTP/JSON |
| Client → business-api | SSE |
| Client → business-api | WebSocket |
| business-api → ai-service | gRPC server-streaming |
| ai-service → business-api | gRPC BusinessToolService |
| ai-service → Configured LLM Provider | HTTPS |

- Assistant 对外 SSE 由内部 gRPC `HarnessEvent` 转换；`input_required` 表示 Run 暂停等待，不是 Run 终态。Photo 和背诵最终结果由内部流转换为 SSE，背诵音频/ASR 部分结果走 WebSocket。
- 流事件包含 `event`、`requestId`、`seq`、`timestamp`；每条流有且仅有一个终态，`final` 不是终态。
- 客户端断开后停止模型和工具；写操作按取消/幂等规则处理。
- 任何事件名或载荷变化必须同步契约、服务、前端和测试。

## 8. 安全

- 移动端 JWT 只通过 `Authorization: Bearer` 发送；refresh token 存 Keystore/Keychain，不使用 Cookie 作为主方案。
- WebSocket 先申请一次性 ticket（60 秒、单次使用），不把 access JWT 放入 URL。
- 客户端 JWT access 15 分钟，refresh 30 天并轮换。
- 用户身份只从 JWT 获取，不信任请求体 `userId`。
- 内部调用使用 mTLS + 短期委托 JWT + Run Lease；leaseId 和 generation 绑定 Run、用户、空间、工具作用域和 TTL。
- 计划/删除确认由手机 UI 调用 `business-api` 的 pending-action HTTP 接口；模型不能自行确认。
- DeepSeek 密钥只在 `ai-service`，业务库凭证只在 `business-api`。
- 日志不记录 JWT、密码、完整 Prompt、完整私有资料或第三方原始错误。
- Assistant Run 使用 `RUNNING/WAITING_INPUT/WAITING_APPROVAL/INTERRUPTED/RECOVERING/COMPLETED/CANCELLED/FAILED/EXPIRED` 状态机；会话状态由 active Run 派生。
- 删除工具 preview + structured approval；审批使用 `conversationId + runId`，不暴露独立审批 ID。写工具按 `runId + toolName + argsHash` 幂等。

## 9. 部署与演进

- Docker Compose 目标包含 `business-api`、`ai-service`、`business-mysql`、`ai-mysql`、`ai-redis`；前端不用 Docker。
- `ai-service` gRPC 端口不映射公网。
- 迁移顺序：两个服务骨架 → 认证/数据库 → Go 业务闭环（含 OCR/ASR 接入）→ LangGraph Harness → 前端 MVI → 删除旧后端。
- 每次只切换一个工作包，旧实现保留到回归通过。

## 10. 配置约束

- 根目录 `config/app.yaml` 集中定义后端监听端口、服务 URL、Redis、心跳、超时、限流、模型和 OCR/ASR 参数。
- local/docker 通过同一文件内的 profile 切换；`api_key` 使用 `${ENV}` 引用，不提交真实密钥。
- 客户端与 business-api：WebSocket Ping/Pong 或 SSE heartbeat；心跳不进入 AI 上下文。
- 密钥、证书、数据库 DSN 通过环境变量或 secret 注入，不写入配置文件。
- `business-api` 的公共纯函数放 `internal/util`；不得从 util 反向依赖 Service、Repository 或传输层。

> 核心原则：客户端只认 business-api，Business 只认业务规则，AI Service 只认 Harness 与模型，Tool 只认受控业务能力。
