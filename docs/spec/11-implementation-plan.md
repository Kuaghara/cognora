# 知间重构执行计划

> 文档版本：v0.2
> 状态：`IMPLEMENTATION_IN_PROGRESS`
> 最后更新：2026-11-21
> 上游依据：`06-refactor-roadmap.md`、`08-open-decisions.md`、`04-api-data-contracts.md`、`10-ui-design-standard.md`
> 使用方式：本文件把工作包拆成可执行任务；`06` 负责战略工作包，`11` 负责落地顺序、交付物与验收。

## 1. 当前基线

### 1.1 代码状态

- 目标目录已创建：`business-api/`、`ai-service/`、`api/proto/`。
- `business-api`、`ai-service` 和 KMP 客户端主链路已实现，旧 `backen-ktor/`、`inference/` 仅保留为迁移基线。
- `front/composeApp/` 已接入 v10 设计令牌、核心网络层和 P0 页面。
- `docs/design/` 已形成 v10 原型与令牌文件，UI 标准已冻结。
- 当前分支：`codex/rebuild-p1-scaffold`。
- 工作区仍有大量未提交实现；未经用户明确要求不自动提交或推送。

### 1.2 环境状态

开发工具链安装于 D 盘并通过 `scripts/activate-dev-toolchain.ps1` 激活：Go、uv、buf、protoc、Python、Docker CLI/Compose。Android SDK、adb、Java、Git、Node、Chrome 和 ffmpeg 可用。Docker daemon 当前按要求未启动，真实容器集成验收暂缓。

### 1.3 已冻结结论

- 两服务架构：Go `business-api` + Python `ai-service`
- 双库隔离：`business_db` 与 `ai_db`
- 客户端只访问 `business-api`
- 服务间 gRPC
- mTLS + 委托 JWT + Run Lease
- LangChain / LangGraph
- Redis 只保存 TTL 临时状态
- UI v10 已冻结，`WP-P0-05` 为 `CONFIRMED`

## 2. 执行原则

1. 先环境，再骨架，再业务。
2. 契约先行：改接口先改 `04` 和 `api/proto/`。
3. 每个任务都有可验证产物。
4. 目标目录从零创建，不把旧 Ktor 结构当目标架构。
5. 两库物理隔离，禁止共享实例、账号、schema。
6. 客户端只连 `business-api`。
7. UI 以 v10 冻结标准为唯一基线。
8. 文档冲突时停止编码，先更新规格再继续。
9. 不做无关重构，不扩大变更范围。
10. 每个阶段结束后记录测试结果与遗留项。

## 3. 阶段总览

```mermaid
flowchart LR
    M0["M0 环境与仓库准备"] --> M1["M1 契约与双服务骨架"]
    M1 --> M2["M2 认证与数据基座"]
    M2 --> M3["M3 Auth / Space / Plan 业务闭环"]
    M2 --> M4["M4 AI 与推理基座"]
    M3 --> M5["M5 Photo / Recite 主链路"]
    M4 --> M6["M6 Assistant Harness"]
    M5 --> M7["M7 前端 P0 接入"]
    M6 --> M7
    M7 --> M8["M8 联调、回归与交付"]
```

# M0：环境与仓库准备

## M0-01 安装基础工具链

| 项 | 要求 | 验收 |
|---|---|---|
| Go | 最新稳定版，进入 PATH | `go version` |
| uv | Python 包管理工具 | `uv --version` |
| buf | protobuf 工具链 | `buf --version` |
| protoc | buf 生成所需基础工具或等价插件 | `protoc --version` |
| Docker | Docker Desktop / WSL2 或等价环境 | `docker info` |
| MySQL | 两个独立实例，可由 Compose 管理 | `business_db` 与 `ai_db` 均可连接 |

建议安装方式：

```powershell
winget install GoLang.Go
winget install astral-sh.uv
winget install BufBuild.Buf
```

Docker 与 MySQL 通过 Docker Desktop / WSL2 配置。若环境限制安装，需要先记录替代方案。

## M0-02 处理版本管理边界

当前分支是 `fix/frontend-p0-hotfixes`，不适合混入后端重构骨架。

建议：

1. 保留当前文档与设计变更。
2. 新建独立分支：`codex/rebuild-p1-scaffold`。
3. 后续后端骨架、proto 与 Compose 都在该分支执行。
4. 不自动提交或推送，除非用户明确要求。

## M0-03 环境自检脚本

新增 `scripts/check-env.ps1`，检查 Go、uv、buf、protoc、docker、MySQL 连接、Android SDK、Gradle、配置文件。输出 `OK / MISSING / WARN`，不自动安装任何软件。

# M1：契约与双服务骨架

## M1-01 建立根目录 proto

创建 `api/proto/`、`buf.yaml`、`buf.gen.yaml`。首批只包含 `AssistantHarnessService`、`InferenceService`、`BusinessToolService`、`HealthCheck` 的最小骨架。命名必须与 `04-api-data-contracts.md` 一致。

验收：`buf lint api/proto`。

## M1-02 创建 business-api 骨架

目录：

```text
business-api/
├─ cmd/business-api/
├─ internal/config/
├─ internal/health/
├─ internal/transport/grpc/
├─ internal/transport/http/
├─ internal/util/
└─ go.mod
```

要求：从 `config/app.yaml` 读取配置；启动 HTTP 健康检查和内部 gRPC；不实现业务功能；不连接 LLM；不持有 AI Provider 密钥。

验收：`go test ./...`、`go vet ./...`、`go run ./cmd/business-api`。

## M1-03 创建 ai-service 骨架

目录：

```text
ai-service/
├─ app/
│  ├─ main.py
│  ├─ config/
│  ├─ health/
│  ├─ transport/grpc/
│  └─ util/
├─ tests/
├─ pyproject.toml
└─ uv.lock
```

要求：从 `config/app.yaml` 读取配置；启动 gRPC 健康检查；不访问 `business_db`；不实现业务 LangGraph；不加载真实模型。

验收：`uv sync`、`uv run pytest`、`uv run ruff check .`、`uv run python -m app.main`。

## M1-04 建立配置加载层

两个服务都只从根配置读取；环境变量只承载密钥与 DSN；禁止硬编码端口和 URL；配置缺失时启动失败并有明确错误；日志不泄露密钥。

## M1-05 建立 Docker Compose

Compose 服务：`business-api`、`ai-service`、`business-mysql`、`ai-mysql`、`ai-redis`。

要求：两库使用不同容器、账号、密码、卷；`ai-service` 不连接 `business_db`；内部 gRPC 不暴露公网端口；健康检查完整；密钥只从环境注入。

验收：`docker compose up --build`、`docker compose ps`。

## M1-06 最小 gRPC 打通

范围：`business-api → ai-service` 与 `ai-service → business-api` 各调用一次 health 或 ping。mTLS 可先留接口，但配置结构必须存在；开发环境允许内部 JWT 或明文测试模式，生产配置必须启用 mTLS。

验收：双向调用成功；任一服务停止时另一端返回可预期错误。

# M2：认证与数据基座

## M2-01 双库迁移框架

创建 `business-api/migrations/` 与 `ai-service/migrations/`。两套迁移互不引用、可重复执行；失败可回滚或明确前向修复。验收：空库初始化、重复执行、两库账号无法互相登录。

## M2-02 用户与 JWT

范围：注册、登录、access token、refresh token、refresh 轮换、注销当前设备、注销全部设备。要求：access 15 分钟；refresh 30 天并轮换；重放检测；密码安全哈希；不保存明文；token 不进入 URL；对外使用 `publicId`。

验收：登录、刷新、重放、过期、跨用户访问测试通过。

## M2-03 学习空间与权限模型

范围：创建、激活、切换、空间归属校验、空间隔离。一个用户可有多个空间；资源访问必须绑定 `userId + spaceId`；请求中的 `userId` 不能作为授权依据；无激活空间返回 `4091`。

## M2-04 WebSocket ticket

要求：TTL 60 秒、单次使用、绑定用户/空间/用途、不进入 URL、失败返回 `4012`。

## M2-05 requestId、日志与审计

要求：HTTP requestId 与 gRPC metadata 透传；结构化日志；写操作审计；限流配置来自 YAML；一条请求可跨服务追踪；日志无密钥和原始 SQL 错误。

# M3：Auth / Space / Plan 业务闭环

## M3-01 Auth API

范围：注册、登录、refresh、logout、设备管理。Handler 只做协议转换；Service 负责业务规则；Repository 只做数据访问。

## M3-02 Space API

范围：创建、列表、激活、设置、删除。删除为破坏性操作，必须有确认与审计，并清理空间内资源。空间模板只决定初始配置，不产生硬编码业务分支。

## M3-03 Plan API

范围：创建、查询、更新、删除、今日任务、周视图。计划属于空间；状态为待开始、进行中、已完成、已逾期；写操作使用幂等键；分页使用 `Page<T>`；AI 调整计划只能通过工具进入。

# M4：AI 与推理基座

## M4-01 LLM Provider Adapter

支持 DeepSeek、OpenAI-compatible、Anthropic Messages API。配置读取协议、base URL、model、API key；key 只注入 `ai-service`；不写日志；模型调用可替换 fake；LLM 超时独立于普通请求超时。

## M4-02 LangGraph 最小图

范围：输入、上下文装配、模型调用、输出 schema 校验、流式事件。图节点小而纯；IO 依赖注入；支持 fake model。

## M4-03 OCR / ASR 推理接口

`business-api` 负责上传校验、任务状态和结果持久化；`ai-service` 只负责 RapidOCR 与 SenseVoice/Paraformer 推理。图片压缩、尺寸与格式校验在 `business-api`；音频采样率、声道和分片协议按契约执行；单测使用 fake 推理。

## M4-04 Redis 临时状态

范围：Run 快照、临时参考解、流缓冲、并发锁、工具缓存。Redis 不是权威数据源；所有 key 有 TTL；不可用时安全降级；不伪造完成状态；权威结果仍在 `ai_db`。

# M5：Photo / Recite 主链路

## M5-01 Photo 拍照解题

流程：拍题目 → OCR → 确认 → AI 解题 → 可选拍解答 → AI 判题 → 错题保存。只拍题进入 `SOLVE`；拍题目 + 解答进入 `JUDGE`；两次请求独立 SSE；同一 `problemRecordId` 关联；临时参考解 TTL 30 分钟；Redis miss 返回 `4094`；OCR 失败不调用 LLM；取消不产生半成品。

## M5-02 Recite 背诵检查

流程：文章管理 → WebSocket 音频上传 → ASR → 比对 → 评分 → 确认。`business-api` 负责规范化、对齐、基础评分和 90% 阈值；接近阈值才调用 AI 复核；保留原始准确率；端侧纠错优先，服务端 Harness 快速路径兜底；高置信度阈值 0.90。

# M6：Assistant Harness

## M6-01 Run 状态机

状态：`RUNNING`、`WAITING_INPUT`、`WAITING_APPROVAL`、`INTERRUPTED`、`RECOVERING`、`COMPLETED`、`CANCELLED`、`FAILED`、`EXPIRED`。无 `QUEUED/CLAIMED`；终止态不可逆；状态更新必须匹配 `stateVersion` 和 `leaseGeneration`；checkpoint 可恢复。

## M6-02 工具注册与权限

工具必须显式注册，包含 Pydantic schema、权限声明、风险等级和幂等策略。高风险工具进入审批；模型不能自行确认危险动作；工具执行前必须再次校验权限；审批动作不能通过普通聊天文本触发。

## M6-03 SSE 流式协议

事件顺序：`delta → validate → persist → final → done`。每条流只有一个终态；保存失败不能发送 `done`；取消释放连接；心跳不进入 AI 上下文；SSE 15 秒 heartbeat；客户端只访问 `business-api`。

## M6-04 周报解读

统计周报在 `business-api`；AI 解读走 Harness；解读失败不阻塞统计周报；标记结果来源；独立 SSE 接口。

# M7：前端 P0 接入

## M7-01 MVI 骨架

实现 `Screen → UiIntent → ViewModel → UseCase → Repository`，`UiState` 不可变，`UiEffect` 承载一次性事件；Koin 注入依赖；Navigation 2 管理路由；Composable 不直接调用 API。

## M7-02 UiTokens 与 Scaffold

以 `v10-tokens.css` 为唯一映射来源，实现 `UiTokens`、`FullScreenScaffold`、AppBar、Content、Footer、TabBar。不硬编码颜色、圆角、间距。顶部栏 58dp；底部操作区贴安全区；主 Tab 为今天、计划、阅读、我的；空间入口在左上角折叠栏。

验收：360dp / 390dp / 412dp 截图检查。

## M7-03 网络层

实现 HTTP、SSE、WebSocket、ticket、心跳、错误映射和取消。只连接 `business-api`；JWT 使用 Bearer；token 不进入 URL；refresh 单飞；SSE/WS 共享同一网络层。

## M7-04 P0 页面

顺序：登录/注册、空间创建与切换、今日、计划、拍照解题、背诵检查、AI 助学团、阅读器快捷 AI。每页按 v10 原型实现，必须有 Loading / Empty / Error / Offline 状态；流式页面必须有取消与终态。

# M8：联调、回归与交付

## M8-01 全链路联调

登录、空间、计划、拍照、背诵、错题、推荐、助学团、周报至少各跑通一次真实前后端联动，并记录 requestId、耗时和失败场景。

## M8-02 CI 与契约检查

范围：Go test、Go vet、Ruff、Pytest、buf lint、buf breaking、Gradle test、golden frames。CI 全绿，golden frames 稳定。

## M8-03 数据与部署验收

双库初始化、迁移、备份、恢复、Compose 一键启动；新环境可从零启动；迁移幂等；备份恢复演练通过。

## M8-04 旧后线下线

前置：新客户端全量回归通过；回滚策略明确；新数据保留或丢弃策略明确。完成后归档 `backen-ktor/` 与 `inference/`，更新文档。

## 4. 推荐执行顺序

第一批：M0-01、M0-02、M0-03、M1-01 至 M1-06。
第二批：M2-01 至 M2-05。
第三批：M3-01 至 M3-03。
第四批：M4-01 至 M4-04。
之后：M5 → M6 → M7 → M8。

## 5. 执行状态表

| 任务 | 状态 | 交付物 | 验收 |
|---|---|---|---|
| M0-01 工具链 | PARTIAL | D 盘 Go/uv/buf/protoc/Python/Docker Desktop 4.99.0 已安装；等待重启启用 WSL2 | 版本检查通过；Docker 引擎待重启验证 |
| M0-02 分支边界 | DONE | `codex/rebuild-p1-scaffold` | 分支已切出 |
| M0-03 环境自检 | DONE | `scripts/check-env.ps1`、`scripts/activate-dev-toolchain.ps1` | 实际运行通过，Docker 正确报 MISSING |
| M1-01 proto | DONE | `api/proto/`、Go/Python 生成物 | `buf lint`、`buf generate` 通过 |
| M1-02 Go 骨架 | DONE | `business-api/` | `go test`、`go vet`、`go build`、HTTP health 通过 |
| M1-03 Python 骨架 | DONE | `ai-service/` | `uv sync`、20 passed + 1 skipped、Ruff 通过 |
| M1-04 配置层 | DONE | Go/Python YAML 配置加载 | 配置校验与坏配置测试通过 |
| M1-05 Compose | STATIC_READY | `docker-compose.yml`、Dockerfile、mTLS 脚本 | YAML/引用静态通过；Docker daemon 未验证 |
| M1-06 gRPC | DONE | 双向 Ping stub/client/server | 本地 Go→Python、Python→Go 实时调用通过 |
| M2 数据与认证 | CODE_COMPLETE | 双库迁移、JWT、refresh、WS ticket、审计/限流、MySQL Repository、Auth/Space API | 单元与 sqlmock 全通过；真实 MySQL 待集成 |
| M3 业务闭环 | DONE | Auth / Space / Plan 及 HTTP | 单测、vet、build 全通过 |
| M4 AI 基座 | PARTIAL | Provider / LangGraph / OCR / ASR / Redis / Inference gRPC | 单测通过；配置注入、真实模型和推理取消仍待收口 |
| M5 主链路 | PARTIAL | Photo / Recite / HTTP / gRPC / audio WebSocket / persistent check state / native FeatureEvent SSE / streaming ASR partial | 背诵会话、transcript、未确认结果和确认事务已持久化；Photo/Recite SSE 已转原生 progress/delta；服务端 ASR 已转发累计 partial 与 final |
| M6 Assistant | PARTIAL | Chat / ResumeRun / token streaming / waiting / approval / tools / durable checkpoint / tool idempotency and audit / run turns | 工具幂等键、参数哈希、响应重放、工具审计和 Run turn 写入已接通；真实并发与外部模型验收待补 |
| M7 前端 | CODE_COMPLETE | Auth、主页、空间、计划、拍照、背诵、错题、推荐、Assistant、阅读器、Profile 的 ViewModel + StateFlow + Intent/Effect；Koin DI；Navigation 2 | 全量单元测试、Android Debug 构建和 iOS Main metadata 通过；真机 UI/系统返回键仍待设备验收 |
| M8 交付 | IN_PROGRESS | CI、Compose 静态检查、全量测试、模型拉取脚本 | 三端静态/单测通过；真实 MySQL/Redis/模型/发布签名待验收 |

## 6. 任务完成定义

```text
任务编号：
关联工作包：
涉及服务：
修改文件：
接口变更：
数据变更：
测试命令：
测试结果：
手工验收：
遗留问题：
回滚方式：
```

## 7. 首个执行批次建议

只做 M0-01 至 M1-06。原因：目标目录尚未创建；环境缺失导致无法真实验收；先打通最小两服务闭环可以尽早暴露配置、端口、网络和认证设计问题；骨架未稳定前不应直接写 Auth、Plan 或 Assistant 业务。


## 8. 执行记录

### 2026-11-21 首批 M0/M1

执行分支：`codex/rebuild-p1-scaffold`

D 盘工具链：

```text
D:\tools\zhijian-dev\
├─ go\           go1.27.4
├─ gopath\bin\   buf 1.75.0
├─ uv\           uv 0.13.9
├─ protoc\       libprotoc 36.2
├─ cache\
└─ downloads\
D:\Python312\    Python 3.12.10
D:\Docker\DockerDesktop\  Docker Desktop 4.99.0
D:\Docker\data\           WSL Docker data root
```

已完成：

- 创建根目录 `api/proto/`、Buf v2 配置和 Go/Python 生成物。
- 创建 `business-api` Go 骨架、配置加载、HTTP/gRPC health、requestId 和优雅关闭。
- 创建 `ai-service` Python 骨架、配置加载、HTTP/gRPC health 和优雅关闭。
- 建立 `BusinessToolService`、`AssistantHarnessService`、`InferenceService` 最小 Ping 双向联通。
- 创建 Compose、双 MySQL、Redis、mTLS 开发证书脚本和环境自检脚本。
- 生成并锁定 Python 依赖 `ai-service/uv.lock`。

实际通过：

```text
buf lint
buf generate
cd api/proto/gen/go && go test ./...
cd business-api && go test ./... && go vet ./... && go build ./cmd/business-api
cd ai-service && uv sync --dev
cd ai-service && uv run pytest
cd ai-service && uv run ruff check .
cd ai-service && uv run ruff format --check .
Go -> Python live Ping
Python -> Go live Ping
business-api /readyz -> ready
ai-service /health/ready -> ok
```

结果：

- Go 测试：通过
- Python：`20 passed, 1 skipped`，Ruff 通过
- Buf：lint 与 generate 通过
- 双向 gRPC：通过
- Dockerfile/Compose 引用：静态检查通过
- PowerShell 脚本：语法检查通过

未完成：

- Docker Desktop 4.99.0 已安装到 `D:\Docker\DockerDesktop`，WSL 数据目录为 `D:\Docker\data`，安装包 SHA-256 校验通过。
- `docker compose config --quiet` 已通过。Windows 返回 `3010`，需重启启用 WSL2；`docker compose up --build` 和容器健康检查待重启后执行。
- 当前 gRPC 为明文开发模式；mTLS、委托 JWT、Run Lease 仍是下一批安全实现任务。
- LangGraph、数据库迁移、OCR/ASR、真实 LLM、业务 API 尚未实现。


### 2026-11-21 M2 数据与认证基座

已完成：

- business_db 迁移：users、refresh_tokens、learning_spaces、assistant_personas、space_workspace_configs、space_feature_data、space_curated_content、ws_tickets。
- ai_db 迁移：assistant_conversations、assistant_messages、assistant_runs、assistant_run_turns、assistant_run_transitions、assistant_tool_invocations、assistant_memory。
- Go/MySQL 迁移 runner：embed、版本表、checksum、advisory lock、幂等执行。
- Python/MySQL 迁移 runner：checksum、排序、GET_LOCK、DSN 脱敏。
- bcrypt、JWT access token、refresh token hash、25/30 天配置读取。
- JWT/refresh 安全测试，Public ID 与 family ID 宽度已对齐 `CHAR(26)`。
- auth.Repository、space.Repository 的 MySQL 实现及 sqlmock 测试。
- `/api/auth/*`、`/api/spaces/*` 路由、统一响应信封和错误码映射。
- Bearer 中间件只从 token 取 `userPublicId`，不信任请求中的 userId。
- 启动流程：配置 → JWT secret → MySQL → migrations → repositories/services → API → listeners。

实际通过：

```text
gofmt
go test ./...
go vet ./...
go build ./cmd/business-api
uv sync --dev
uv run pytest                 27 passed, 1 skipped
uv run ruff check .           PASS
uv run ruff format --check .  PASS
buf lint / buf generate       PASS
docker compose config --quiet PASS
```

未完成：

- 真实 MySQL 8 DDL、事务、行锁、唯一约束和 GET_LOCK 行为需在 Docker/WSL2 重启后验证。
- WS ticket 签发/消费尚未实现。
- 审计日志、限流尚未接入。
- Plan 业务尚未实现。


### 2026-11-21 M3 认证、空间、计划闭环

- 新增学习计划迁移与 `study_plans` / `plan_tasks`。
- 新增 Plan 周视图、创建、部分更新、软删除、MySQL Repository、sqlmock 测试。
- 新增一次性 WebSocket ticket：60 秒 TTL、只存哈希、绑定用户/空间/用途/资源、原子消费。
- 新增 per-principal 限流、结构化审计、统一 4290。
- HTTP 路由增加 `/api/plans/*` 与 `/api/auth/ws-ticket`。
- 启动流程注入 Plans、Tickets、SecurityMiddleware。

验证：

```text
go test ./...                 PASS
go vet ./...                  PASS
go build ./cmd/business-api   PASS
Python 27 passed, 1 skipped
Ruff check / format           PASS
Buf lint / generate           PASS
docker compose config         PASS
```


### 2026-11-22 M4-M6 增量

已完成：

- LangChain Provider：DeepSeek/OpenAI-compatible、Anthropic，配置化 base_url/model/key，惰性构造。
- LangGraph 最小 workflow、上下文装配、输出 schema 校验、start/stage/delta/final/done/error/cancelled 事件。
- OCR/ASR 推理抽象、RapidOCR、FunASR 适配器、fake 引擎、超时/取消/错误映射。
- Redis TTL 状态：Run snapshot、lock、stream buffer、photo judge reference、quick reader、tool cache。
- InferenceService gRPC：Ping、OCR、ASR、PhotoSolve、PhotoJudge、ReciteReview。
- AssistantHarnessService gRPC：Ping、ResolveTurn。
- Assistant Core：Run 状态机、checkpoint、ToolRegistry、审批冻结、ResumeApproval/Recovery/Complete/Fail/Cancel。
- Photo/Recite domain + MySQL schema + HTTP 路由 + Go AI gRPC adapter。
- Wrongbook、Recommendation、Report domain 与迁移 0012。
- 前端网络层、SSE、WS ticket、认证刷新。
- 前端 v10 UiTokens、FullScreenScaffold、基础组件。

当前全量验证：

```text
Go test/vet/build          PASS
Python 81 passed, 1 skipped PASS
Ruff                       PASS
Front Gradle tests         PASS
Buf lint/generate          PASS
```

待完成：

- Assistant Chat/ResumeRun streaming gRPC 与 business-api SSE。
- Wrongbook/Recommendation/Report HTTP 路由。
- Assistant 业务持久化 Repository（当前 runtime 使用内存 Repository）。
- 前端 v10 P0 页面接入。
- 真实 MySQL/Redis/Docker 集成验证。


### 2026-11-22 P0 硬化与跨服务回归

已完成：

- Assistant `Chat` / `ResumeRun` / `InterpretReport` / `GenerateRecommendations` / `QuickReaderChat` gRPC 与 business-api SSE 接通。
- `request_input` 支持 `WAITING_INPUT`，暂停提示写入会话历史；恢复时重新装配最近会话历史，避免用户回答后丢失原问题。
- Assistant 审批恢复、拒绝路径、断连异常收敛、工具结果字符预算和工具白名单校验。
- 内部 JWT 与 Run Lease 的 user/space/conversation/run/lease/generation 绑定；Go business tool 边界校验 lease 过期、工具 allowlist 和审批工具映射。
- 危险工具新增 business_db 一次性审批 grant；用户批准后由 business-api 创建，执行时按 run/sequence/工具/参数哈希原子消费。
- Assistant 增加 `client_message_id` 唯一约束：运行中重复提交返回冲突，等待态返回原提示，完成后重放原回答而不再次调用模型。
- 拍照 Solve/Judge 传递同一 `judgeSessionId` 与 RunLease；前端支持只拍题目直接解题，并在有答案时继续判题。
- 错题和推荐生成 26 位 `public_id`；错题 upsert 与知识点统计改为同一事务，支持软删除后重新加入。
- 推荐生成增加幂等 claim、请求哈希冲突检测、响应快照和“最终保留 50 条”清理。
- 背诵检查增加 on-device transcript handoff，前端按 start → transcript → result SSE → confirm 持久化记录。
- 阅读器增加 QuickReader AI 浮层，临时上下文走 ai-redis TTL，不创建正式 Assistant 会话。
- Android release 默认禁止明文流量；debug 单独允许模拟器/LAN HTTP；release 必须注入 HTTPS 后端地址。
- 旧登录密码字段移除，历史本地会话加载后立即重写为仅用户名。

验证：

```text
Go test ./...                    PASS
Go vet ./...                     PASS
Go build ./cmd/business-api      PASS
Python pytest                    PASS (90 passed, 1 skipped)
Ruff check / format              PASS
Gradle testDebugUnitTest         PASS
Gradle assembleDebug             PASS
Buf lint / generate              PASS
docker compose config --quiet    PASS
Go -> Python mTLS/JWT live Ping  PASS
```

剩余高优先级：

- 真实 MySQL/Redis 容器集成、真实 LLM/OCR/ASR 模型回归未执行。
- release APK 签名、真实 HTTPS 后端和真机 UI 验收未执行。


### 2026-11-22 WebSocket、真流式与 iOS 原生能力

已完成：

- 新增 `WS /api/analyze/recite/stream`：一次性 ticket、资源绑定、RunLease、25 MB 音频上限、ASR 与 transcript handoff 全链路。
- 背诵 WebSocket 覆盖缺失 ticket、无效 ticket、成功转写、transcript 被拒绝四个场景。
- Assistant Harness 改为消费 LangChain `astream` 原始 chunk；工具调用 chunk 聚合与最终回答 token 流均通过测试。
- Run Lease 的 `expires_at_unix` 从 gRPC 请求贯穿 `ExecutionContext`、工具循环和 business-api 校验。
- `checkpoint_json` 随 Run CAS 写入 MySQL；Redis checkpoint 写失败只告警，Waiting Input 在 Redis 全挂时仍可从 MySQL 恢复。
- Run 更新、状态迁移记录和终止态 active-run 清理改为同一 MySQL 事务。
- iOS token/device ID 改用 Keychain；新增相机、相册、PNG 裁剪、Vision OCR、Apple Speech 背诵识别与权限声明。
- iOS 后端 URL 改用 BuildKonfig 注入；客户端不再编译百度 API/Secret。
- Python 新增 `inference` 可选依赖；Docker 镜像安装 RapidOCR/FunASR 运行时，ASR 模型通过只读 `./models` 卷提供。
- 新增 `scripts/fetch-ai-models.ps1`，将 SenseVoiceSmall 下载到 D 盘仓库 `models/`，模型目录已加入 `.gitignore`。

验证：

```text
Go test ./...                                      PASS
Python pytest                                     PASS (93 passed, 1 skipped)
Ruff check / format                               PASS
Gradle testDebugUnitTest / assembleDebug          PASS
Gradle assembleRelease (HTTPS placeholder)         PASS
Gradle compileIosMainKotlinMetadata               PASS
Buf/Compose static validation                     PASS
```

仍待外部环境验收：

- Windows 无法运行 iOS 模拟器/真机，需在 macOS 验证相机、相册、Vision OCR、Speech 权限和 Keychain 实际读写。
- Docker daemon 未启动；真实 MySQL/Redis 事务、迁移、健康检查和两服务容器联通未执行。
- SenseVoiceSmall 尚未实际下载；真实 OCR/ASR 精度、延迟和 25 MB 音频上限压测未执行。
- 真实 DeepSeek/OpenAI/Anthropic 密钥下的 token 流、取消、限流和成本统计未执行。
- release 构建已通过（当前产物为 unsigned APK）；正式签名、真实 HTTPS 后端与 IPA 真机验收未执行。


### 2026-11-22 P0 契约收口与通用幂等

已完成：

- 新增 `CorrectText` gRPC 与 `POST /api/wrongbook/cleanup`；business-api 负责确定性格式规范化与安全判定，`confidence >= 0.90` 且公式 token 签名不变时才自动保存，否则返回 `needsConfirmation=true`。
- 新增快捷阅读临时会话显式保存为正式 Assistant 会话；`source_quick_session_id` 持久化映射，重复保存返回同一会话。
- 新增 `DELETE /api/spaces/{id}/countdown`。
- 推荐生成在 AI 不可用时降级为规则模板，来源标记为 `RULE`，不把失败伪装成 AI 结果。
- 新增通用 `Idempotency-Key` 中间件：按用户、方法、路径和请求体哈希隔离；同键不同请求返回 `4092`，执行中返回 `4093`，成功响应保存并在 24 小时内重放。
- 已覆盖认证资料、空间、计划、错题/推荐删除、快捷阅读保存、背诵文章/检查和 Assistant 会话等非 SSE 写接口；SSE、WebSocket 和已有业务级幂等链路不重复包装。
- 前端 HTTP 客户端为 POST/PUT/PATCH/DELETE 自动生成单请求生命周期内的 `Idempotency-Key`；显式传入时不覆盖。
- 清理前端构建警告：SSE 行读取改用 `readLine()`，未使用结果改为显式消费。

本轮静态与单元回归：

```text
business-api: gofmt / go test ./... / go vet ./... / go build ./cmd/business-api  PASS
ai-service: uv lock --check / pytest / ruff check / ruff format --check          PASS
Python pytest                                                                    95 passed, 1 skipped
Gradle :composeApp:testDebugUnitTest :composeApp:assembleDebug                    PASS
Gradle :composeApp:compileIosMainKotlinMetadata                                   PASS
Buf lint / Buf generate                                                           PASS
docker compose config --quiet                                                     PASS
```

仍未执行的外部验收：

- Docker daemon 按要求未启动，因此真实 MySQL/Redis 容器、迁移、事务、健康检查和两服务联通仍未执行。
- 真实 OCR/ASR 模型精度与延迟、真实 LLM 的流式/取消/成本、macOS iOS 真机能力、release 签名和真实 HTTPS 仍未执行。


### 2026-11-22 审查后 P0/P1 收口

已完成：

- 首页恢复拍照解题、背诵检查、错题推荐、学习计划四个快捷入口；部分接口失败不再伪装成 0 或空数据，改为显示不可用、未知值和重试。
- Assistant 会话缓存按 `userId + spaceId` 隔离；切换空间不再复用旧空间 conversationId。
- Assistant 审批/补充信息可连续进入下一等待态；流式页面增加停止入口，取消后收敛发送、审批、判题、背诵和阅读浮窗的 Job 与 loading 状态。
- 普通写接口缺少 `Idempotency-Key` 改为 fail-closed；Assistant 消息流校验 `clientMessageId`，审批流要求幂等键。
- 统一映射 gRPC `NOT_FOUND`、`PERMISSION_DENIED`、`RESOURCE_EXHAUSTED`、`ABORTED`、`FAILED_PRECONDITION`、`UNAVAILABLE`、`DEADLINE_EXCEEDED` 等状态到业务错误码。
- Assistant SSE 补齐 `stateVersion`、等待提示 `expiresAt`、审批 `actions`；会话 DTO 输出短状态名，`activeRunId` 为空时输出 `null`。
- AI 审批决定现在在同一事务中重写 checkpoint 的 stateVersion/generation，修复恢复时必然 `CheckpointStateMismatch`。
- AI Chat/Resume 先完成消息、Run 状态和审计持久化，再发送 `final/done`；持久化失败不会向客户端报告成功。
- 服务启动时扫描遗留 `RUNNING/RECOVERING` Run；有 checkpoint 的 RUNNING 转 `INTERRUPTED`，无 checkpoint 或半完成恢复转 `FAILED`。
- BusinessTool 增加基于 asyncio 的 `execute_async`，取消可传播到进行中的 gRPC 调用；兼容测试 fake 的同步路径。
- Photo 普通/Stream 上传同时支持冻结的 multipart `file`/`image` 与兼容 JSON base64；校验 25 MB 上限、PNG/JPEG/WebP magic bytes 和声明 MIME。
- QuickReader 事件携带 `resourceId`，final 返回 `quickSessionId`；会话写入 Redis 失败时不再发送成功终态。
- 内部 token 改为 deny-by-default scope；补齐 Ping、QuickReader save、CorrectText 等 scope，并校验审批 decision 与请求 space。
- 新增 `run_leases` 表与 business-api 权威租约服务；Assistant 在 Chat/Resume/审批前按实际 `runId + leaseId + generation` 注册，流结束或失败时按 generation 撤销，BusinessTool 执行前校验租约 ACTIVE、未过期且身份/空间/会话一致。
- iOS Keychain 写入/删除失败不再静默吞掉；refresh 失效通过事件回到登录页并清理用户业务状态。
- 前端移除百度 API/Secret 构建字段和私有 LAN 默认地址，仅保留可覆盖的后端 URL。
- SSE 增加最后活动 45 秒超时、`resourceId`、`input_required` 与 `cancelled` 终态解析。

最终回归：

```text
business-api: gofmt / go test ./... / go vet ./... / go build ./cmd/business-api  PASS
ai-service: pytest / ruff check / ruff format --check                            PASS
Python pytest                                                                    98 passed, 1 skipped
Gradle :composeApp:testDebugUnitTest :composeApp:assembleDebug                    PASS
Gradle :composeApp:compileIosMainKotlinMetadata                                   PASS
Buf lint / Buf generate                                                           PASS
docker compose config --quiet                                                     PASS
```

仍为 PARTIAL、未完成：

- `run_leases` 已落地代码与迁移，但真实 MySQL 并发/过期清理尚未做容器集成测试。
- 背诵检查会话与 transcript 仍部分依赖进程内存；服务端 WebSocket 尚未转发 partial ASR，也不返回持久化 `reciteSessionId`。
- Photo/Recite SSE 仍偏“完成后分块”，尚未消费 FeatureEvent 的真实 progress/delta 和统一 heartbeat；multipart 契约本身已补齐。
- 阅读器仍基于精选资料，不是完整 `reading_materials/reading_sections` 正文、进度与批注链路。
- 工具调用幂等键尚未进入 BusinessTool proto，`assistant_tool_invocations`/`assistant_run_turns` 审计写入仍不完整。
- 前端 MVI/Koin/Navigation 2、Assistant 会话列表/重命名/删除/分页、等待态冷启动恢复仍未完成。
- Docker daemon 按用户要求未启动；真实 MySQL/Redis、真实 LLM/OCR/ASR、macOS 真机和正式发布签名仍未验收。

### 2026-11-22 持久化会话、原生流式与工具审计

已完成：

- 背诵检查改为 `business_db` 持久化状态机：`recite_check_sessions`、`recite_check_transcripts`、`recite_check_results` 三表；`ACTIVE → FINISHING → FINISHED → CONFIRMED`，并支持取消、过期和 finish lease 超时重领。
- `StartCheck/SubmitTranscript/BeginFinish/CompleteCheck/ConfirmCheck/CancelCheck` 全部按用户、空间、会话和状态做事务/条件更新；确认结果与 `recite_records` 在同一事务写入。
- 服务重建后可从数据库继续未完成检查；并发确认同一 key 只产生一条记录；成功后同 key 重放原记录，不同 key 返回幂等冲突。
- Photo 与 Recite SSE 在调用 AI 前建立，转发 ai-service 原生 `progress/delta`；增加配置化 heartbeat、客户端断连传播上游取消、唯一 `final` 或 `error` 终态。
- BusinessTool proto 增加 `idempotency_key` 和 `arguments_hash`；Python 侧生成短稳定键并传递，Go 侧重算规范化参数哈希、校验 lease/空间、用通用幂等服务重放一次性响应。
- `ai-service` 调用业务工具前写 `assistant_tool_invocations` 的 `RUNNING` 审计；调用后写 `SUCCEEDED/FAILED`、结果摘要和 `duration_ms`。审计写入失败时不执行工具。
- 新消息、补充信息、审批和恢复都会写 `assistant_run_turns`；Run 完成、失败、取消、中断或过期时更新最近一个 `RUNNING` turn 的终态与 `state_version_after`。
- 阅读器新增 `reading_materials`、`reading_sections`、`reading_progress`；官方精选内容幂等物化为章节。`GET /api/reading/materials`、正文读取和进度写入已接通。
- QuickReader 不再信任客户端提交的邻接上下文：`business-api` 按 material + anchor 校验选中文本并装配前后各一段。
- 前端阅读器改为读取正式资料/章节接口，快捷 AI 携带真实 anchor；打开阅读页写入最小进度。
- 根应用接入 Koin 模块，统一提供 token storage、device ID、认证客户端、业务 API 和根状态持有者。
- Assistant 增加会话列表、切换、新建、重命名和删除；会话切换加载最近 50 条消息。
- 拍照解题在 OCR 后增加文字确认页，题目和手写答案均可修改；SOLVE 结果不再伪造 `100` 分或“正确”判定。

验证：

```text
business-api: gofmt / go test ./... / go vet ./... / go build ./cmd/business-api  PASS
ai-service: pytest / ruff check / ruff format --check / uv lock --check           PASS
Python pytest                                                                    99 passed, 1 skipped
Gradle :composeApp:testDebugUnitTest :composeApp:assembleDebug                    PASS
Gradle :composeApp:compileIosMainKotlinMetadata                                   PASS
Buf lint / Buf generate                                                           PASS
```

仍为未完成：

- 服务端 WebSocket ASR partial 已接通：`business-api` 优先打开 ai-service 双向 ASR 流并转发累计 partial，`finish` 后返回 final；当前 partial 复用 unary ASR 引擎，约每 1.2 秒且累计音频达到 32 KiB 才产生一次，不等同于 provider-native 字幕流。
- 服务端 ASR 流失败时回退到原有 WebSocket 音频缓冲 + unary ASR 路径；`ready/finished` 继续返回持久化 `reciteSessionId`。
- 前端尚未把所有页面状态持有者统一迁移为 `ViewModel + UiIntent + UiEffect`，根路由仍使用自定义页面状态机，Navigation 2 尚未全量接管。
- Docker daemon 未启动，真实 MySQL/Redis 迁移、并发事务和容器联通未验收。
- 真实 LLM/OCR/ASR、macOS iOS 真机、正式 HTTPS 和 release 签名仍未验收。

### 2026-11-22 流式 ASR 与全量前端 MVI 收口

已完成：

- 服务端 ASR 增加 `TranscribeAsrStream` 双向 gRPC：`start` 携带完整 RunLease，
  `audio_chunk` 增量发送，`finish` 返回 final；`AsrChunk.text` 表示截至当前分片的
  累计全文，客户端整体替换文本，不把 partial 当 delta 拼接。
- `business-api` WebSocket 优先转发服务端 partial/final；流打开或发送失败时保留完整
  音频缓冲并回退到 unary ASR，所有路径仍返回持久化 `reciteSessionId`。
- 背诵、拍照、Assistant、Auth、主页、空间、计划、学习空间/阅读器、错题本、Profile
  全部迁移为标准 MVI：不可变 UiState、只读 StateFlow、UiIntent 和一次性 UiEffect；
  业务协程由 ViewModel 的 `viewModelScope` 管理。
- 根路由改用 Navigation 2 `NavHost` 管理登录、四个根 Tab、受保护子页和返回栈；
  未登录拦截、pending action 恢复、sessionExpired 和 Tab save/restore 已接通。
- Repository/UseCase/ViewModel 统一由 AppModule 注册；带用户态的页面使用
  `koinViewModel + parametersOf(userId)`。平台相机、OCR、Vosk 和头像桥接仍保留为
  commonMain 可注入适配器。
- 错题本“拍题”入口重新派发根路由导航，不再使用 no-op 回调。
- 拍照页面保留“服务端 AI → 可选端侧模型 → 确定性规则”的降级接口：
  `PhotoEdgeModelSolver` 可注入端侧模型实现，当前未打包模型时只对单步四则运算执行
  规则求解/判题并标记 `resultSource=RULE`；不支持的问题返回明确失败，不伪造结果。
- 阅读器快捷 AI 保持 material + anchor + selectedText + resourceId 语义，
  `contextBefore/contextAfter` 不由客户端伪造；流任务在取消、关闭和 `onCleared`
  时终止。

验证：

```text
Go test ./...                                                              PASS
Go vet ./...                                                               PASS
Go build ./cmd/business-api                                                PASS
Python pytest                                                              100 passed, 1 skipped
Ruff check / format                                                        PASS
uv lock --check                                                            PASS
Buf lint / generate                                                        PASS
KMP testDebugUnitTest                                                      130 passed
Android assembleDebug                                                      PASS
Android assembleRelease（HTTPS 占位参数）                                  PASS
iOS compileIosMainKotlinMetadata                                           PASS
docker compose config --quiet                                              PASS
git diff --check                                                           PASS
```

仍需外部环境验收：

- Docker daemon 按要求未启动，真实 MySQL/Redis 迁移、事务、并发 fencing、容器健康
  检查和两服务联通未执行。
- 真实 DeepSeek/OpenAI/Anthropic、RapidOCR、SenseVoice/Paraformer、端侧
  MiniCPM-V 的精度、延迟、OOM 与降级实测未执行。
- Windows 无法运行 iOS 模拟器/真机；相机、相册、Vision、Speech、Keychain 和系统
  返回手势仍需 macOS/真机验收。
- release 签名、正式 HTTPS 证书和真实设备安装回归仍未执行。
