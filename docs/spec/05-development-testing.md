# 知间开发与测试规范

> 文档版本：v0.3
> 状态：`DRAFT`
> 最后更新：2026-11-17
> 适用范围：`business-api/`、`ai-service/`、`front/`、`api/proto/` 与本文档包

## 1. 开发环境

| 项目 | 要求 |
|---|---|
| Go | 使用 `business-api/go.mod` 固定版本；启用 `gofmt`、`go vet` |
| Python | Python 3.12+；使用 `uv` 管理虚拟环境与依赖 |
| 数据库 | 两个独立 MySQL 8 实例：`business_db`、`ai_db`；不共享实例或账号 |
| Android | SDK 路径写入 `front/local.properties` |
| 协议工具 | `protoc`、`buf`；protobuf 契约统一放在根目录 `api/proto/` |
| 容器 | Docker Desktop/WSL2 或等价 Docker 环境 |
| AI 密钥 | `DEEPSEEK_API_KEY`、`OPENAI_API_KEY`、`ANTHROPIC_API_KEY` 只注入 `ai-service` |

本地服务运行前必须先设置 `$env:APP_PROFILE="local"`。Docker Compose 显式设置
`APP_PROFILE=docker`，不能依赖 YAML 默认值。`business-api` 本地地址为
`http://localhost:8080`；Android 模拟器访问宿主机使用 `http://10.0.2.2:8080`。
`ai-service` 本地 gRPC 为 `localhost:9090`，只在开发网络使用。

## 2. 常用命令

### 2.1 business-api

```powershell
cd business-api
go mod download
go test ./...
go vet ./...
go run ./cmd/business-api
go build ./cmd/business-api
```

单测示例：

```powershell
go test ./internal/plan/... -run TestCreatePlan
go test ./internal/transport/http/... -run TestAuth
```

### 2.2 ai-service

```powershell
cd ai-service
uv sync --dev --extra inference
uv run pytest
uv run ruff check .
uv run ruff format --check .
uv run python -m app.main
```

单测示例：

```powershell
uv run pytest tests/assistant/test_conversation_and_tool_loop.py -q
uv run pytest tests/inference/test_rapidocr_adapter.py -q
```

### 2.3 前端

```powershell
cd front
.\gradlew.bat :composeApp:testDebugUnitTest
.\gradlew.bat :composeApp:installDebug
.\gradlew.bat :composeApp:compileIosMainKotlinMetadata
```

单测示例：

```powershell
.\gradlew.bat :composeApp:testDebugUnitTest --tests "org.example.front.network.SseEventParserTest"
```

iOS 测试目标需要 macOS 与模拟器；日常以 `testDebugUnitTest` 作为 `commonTest` 执行入口。
`compileIosMainKotlinMetadata` 可在非 macOS 主机做 iOS 源码类型检查，但相机、麦克风、Vision、Speech 和 Keychain 仍必须在 macOS 真机验证。

### 2.4 契约与本地编排

```powershell
buf lint api/proto
buf breaking api/proto --against .git#branch=main
buf generate api/proto
docker compose up --build
```

Compose 目标包含 `business-api`、`ai-service`、`business-mysql`、`ai-mysql`、`ai-redis`，不包含前端。当前机器未安装 Docker 时，Dockerfile 与 Compose 只能做静态审查。

真实 OCR/ASR 运行需要先准备依赖和只读模型目录：

```powershell
.\scripts\fetch-ai-models.ps1
```

## 3. 配置规则

- `business-api` 不持有任何 LLM Provider 密钥；`ai-service` 不持有业务数据库凭证。
- 所有监听端口和服务 URL 从根目录 `config/app.yaml` 读取；禁止在 Handler、Client 或容器命令中硬编码。
- 两服务使用独立环境变量、数据库实例与数据库账号，禁止共用实例、schema 或 root 账号；`api_key` 字段通过 `${ENV}` 引用，真实密钥不提交。
- `ai-redis` 只保存带 TTL 的临时上下文、锁、流缓冲和临时参考解；Redis 不可用时安全降级。
- 内部 gRPC 凭证、JWT 签名密钥和模型密钥不得提交或写入日志。
- `front/local.properties` 只放 Android SDK 路径，不提交。
- 后端地址通过 `front/gradle.properties` 或 `-PbackendBaseUrl=...` 覆盖。
- 禁止把 API Key 写入源码、测试、日志、截图或文档。

## 4. 编码规范

### 4.1 Go

- 使用 `gofmt`；包名小写、短单词；导出类型使用 `PascalCase`。
- 文件使用 `snake_case.go`，测试使用 `*_test.go`。
- 保持 `Router → Handler → Service → Repository` 依赖方向。
- Handler 只做协议转换；Service 负责权限、事务和业务规则。
- 依赖通过构造函数注入；禁止全局可变单例。
- 错误使用 `%w` 包装并在边界统一映射，不把 SQL/第三方错误直接返回客户端。

### 4.2 Python

- 遵循 PEP 8、4 空格缩进和类型标注；使用 Ruff 格式化与检查。
- 模块、函数和变量使用 `snake_case`，类使用 `PascalCase`。
- 测试文件使用 `test_*.py`，测试函数使用 `test_*`。
- LangGraph 节点保持小而纯；外部 IO、模型和数据库通过依赖注入。
- Tool 必须有 Pydantic schema、权限声明、风险等级和幂等策略。
- 不在节点内拼接无限上下文；统一通过 `context` 模块装配。

### 4.3 Kotlin / KMP

- 遵循官方 Kotlin 风格，4 空格缩进，UTF-8，LF。
- 前端采用 MVI：`Screen → UiIntent → ViewModel → UseCase → Repository → UiState/UiEffect`。
- `UiState` 不可变，使用 `StateFlow`；Reducer 保持纯函数。
- 使用 Koin 注入依赖、Navigation 2 管理路由。
- 平台能力通过 `expect/actual`，不得在 `commonMain` 直接引用 Android/iOS API。
- 客户端只调用 `business-api`；不添加 gRPC 或 AI Service 地址。

## 5. 变更边界

- 编码任务必须关联 `FR/NFR/WP` 编号。
- 接口字段、事件名、数据表或状态码改动先更新 `04-api-data-contracts.md`。
- 业务规则或用户流程改动先更新 `02-functional-design.md`。
- 跨服务调用改动先更新 protobuf 与 `03-technical-design.md`。
- 发现文档冲突时暂停实现并记录问题，不自行选择未确认方案。
- 不进行与当前工作包无关的大面积格式化或重命名。

## 6. 测试策略

| 层级 | 覆盖对象 | 工具 |
|---|---|---|
| Go 单元/服务测试 | 权限、事务、分页、幂等、错误映射、流代理 | `go test`、手写 fake |
| Python 单元测试 | Graph 分支、上下文、Tool schema、PhotoSolve/PhotoJudge、ReciteReview、Redis TTL、降级 | `pytest`、fake model/tool/Redis |
| 前端测试 | Reducer、ViewModel、SSE 事件映射、会话恢复 | `kotlin.test`、`testDebugUnitTest` |
| 契约测试 | REST/SSE/WS、gRPC protobuf、golden event frames、状态映射 | HTTP/gRPC test server、`buf` |
| 集成测试 | 两个独立 MySQL 实例、Redis、认证、两服务联调 | 容器化测试数据库与 Redis |
| UI/手工测试 | Navigation 2、MVI Intent/Effect、流式交互 | Android 模拟器/真机 |

### 6.1 强制要求

- P0 业务规则必须有单元或服务测试。
- SSE/WS/gRPC 流变化必须覆盖正常、空结果、错误、取消、断流、心跳和唯一终态；`final` 不得作为终态。Assistant 的 `input_required` 是当前 SSE 终态但非 Run 终态，必须单独测试。
- 权限覆盖“无令牌、过期令牌、跨用户、跨空间”四类用例。
- JWT 测试覆盖 refresh 轮换、并发刷新、旧 token 重放撤销 family、注销当前设备不影响其他设备、注销全部设备和改密撤销全部 refresh token；客户端收到 401 后只允许单飞刷新，并对原请求只重试一次。
- 移动端 JWT 只通过 `Authorization: Bearer` 发送；ticket 不写 URL，不持久化 access JWT，refresh token 使用 Keystore/Keychain。
- WebSocket ticket 覆盖单次使用、60 秒过期、用户/空间/purpose 不匹配、重复握手和已使用重放。
- 内部认证覆盖 mTLS 错误证书、过期证书、未知 CA、错误服务身份，以及委托 JWT 的 audience、scope、用户、空间、工具范围和有效期。
- Run Lease 覆盖过期、撤销、generation 不匹配和旧连接迟到消息；business-api 必须拒绝非当前 generation 的工具调用。
- 自动化测试不得访问真实 DeepSeek、OpenAI、Anthropic、生产数据库或其他私有外部服务；使用 fake model、fake tool、本地容器和临时身份。
- 测试不得依赖开发机私有 IP、真实账号或未提交的本地文件。
- 新增查询必须提供索引依据；迁移脚本包含幂等性、失败恢复说明和关键查询的 `EXPLAIN`。
- 配置解析必须覆盖缺失文件、非法端口、非法 URL、profile 不存在、Redis 不可用、provider 缺失和必填 secret 未注入。
- OCR/ASR 业务测试在 `business-api` 使用 fake InferenceService；`ai-service` 测试模型适配、PhotoSolve/PhotoJudge 编排、ReciteReview、输出 schema、超时和取消。
- CorrectText 的 `autoApplied` 由 `business-api` 计算，`ai-service` 只返回候选、置信度和来源；高风险或低置信度改动不得自动保存。
- 分页测试 `Page<T>`/`CursorPage<T>`、排序 tie-breaker、空页/`hasNext=false`、最大页数保护和取消。
- LangGraph 每个分支、工具循环上限、上下文隔离、上下文 ID 脱敏和 `config/app.yaml` token 预算必须测试。
- 工具 Pydantic schema 和 protobuf 字段必须测试必填、枚举、范围、默认值、错误返回和超时/幂等声明。
- PhotoSolve/PhotoJudge 覆盖内部 OCR→LLM、不把中间 OCR 回传 business、同一 `problemRecordId`、30 分钟参考解、Redis miss、OCR 失败不调用 LLM 和取消无半成品。
- 拍照两次请求分别验证独立 SSE、`photo-q:*`/`photo-a:*` 幂等键、会话过期 `4094`、并发判题 `4093` 和只拍题不进入判题。
- Assistant 覆盖 Run 重启恢复、消息/Run 落库原子性、标题回退、游标稳定性，以及工具 preflight 的每项拒绝路径。
- Assistant 覆盖摘要 20 条/60% 触发、最近 10 条保留、摘要锁、摘要失败不阻塞主回答。
- 覆盖流式 `delta → validate → persist → final → done` 顺序；持久化失败必须发送 `error`，不得发送 `done`。
- 背诵覆盖 90% 边界、`85 <= accuracy < 95` 的 AI 复核区间、AI 不可用回退、`suggestionSource`、WS 音频/部分 ASR、最终 SSE 和确认写入幂等。
- 推荐覆盖 `knowledgeTags` 非空/去重/数量、50 条清理、写入幂等和禁止嵌套 Agent Run；同一 `Idempotency-Key` 返回同一组，新 key 才生成新题。
- Assistant Run 覆盖 `RUNNING → WAITING_INPUT → RUNNING`、`RUNNING → WAITING_APPROVAL → RUNNING`、`RUNNING → INTERRUPTED → RECOVERING → RUNNING/FAILED`、等待超时 `EXPIRED` 和终止态不可逆。
- `ResolveTurn` 覆盖 `IDLE/NEW_RUN`、`WAITING_INPUT/RESUME_INPUT`、`WAITING_APPROVAL`、`INTERRUPTED/RECOVER`、`RECOVERING` 冲突；同一会话并发消息只能有一个成功；`lifecycle_status` 只允许 ACTIVE/DELETED，禁止写入 Run 状态。
- `WAITING_INPUT` 复用同一 `runId` 和 checkpoint；恢复时必须递增 lease generation，旧 generation 被拒绝；每次新消息/恢复在 `assistant_run_turns` 写入唯一 `requestId`。
- `WAITING_APPROVAL` 只接受结构化 `APPROVE/REJECT`，普通聊天文本不执行冻结动作；内部 `pending_actions` 以 `(run_id, sequence_no)` 关联且同一 Run 同时只有一个 `PENDING`，审批请求必须匹配当前 `sequenceNo`，且在执行业务动作前通过 `ResolveTurn(APPROVAL)` 取得并校验 `stateVersion` 与下一 lease generation，覆盖 `PENDING → EXECUTING → CONSUMED/FAILED`、`REJECTED`、`EXPIRED`；重复批准返回已保存结果且不再次执行。
- 计划工具边界必须验证 `plan_create`、`plan_delete_confirm` 不在模型 schema，且客户端/模型都看不到内部审批记录 ID。
- Redis 覆盖 TTL、key 过期、实例重启、并发锁和不可用场景：Run 状态从 `ai_db` 恢复；临时参考解 miss 时返回 `4094` 并要求重新拍题；流缓冲可丢弃；不得伪造完成。
- Compose 验证健康检查、启动依赖、持久卷、迁移执行、证书挂载、`ai-redis` 连接、内部端口不公开和 secret 缺失时失败。
- SSE 每 15 秒 heartbeat、WebSocket 25 秒 Ping/45 秒 Pong timeout；心跳不得进入 AI 上下文。
- 普通 REST `request_timeout`、流式 `stream_idle_timeout` 和 LLM timeout 必须分别测试；LLM 60 秒不能被普通 30 秒请求超时错误中断。
- 客户端测试必须断言不直连 `ai-service`，AI 流只经 `business-api`。
- 阅读器快捷 AI 覆盖选区操作条、加入对话、侧窗打开、SSE 流式、引用、取消、关闭释放连接和最小化恢复；同时覆盖 `QuickReaderChat`、`quickSessionId` 追问、15 分钟 Redis TTL、`Connecting/Streaming/Completed/Cancelled/Error` 状态、过期 `4097` 和保存正式会话的幂等性。

### 6.2 最低测试集

```text
business-api：gofmt -l + go vet ./... + go test ./...
ai-service：ruff check + ruff format --check + pytest
contract：buf lint + buf breaking + 根目录 proto 生成 + golden event frames + status mapping
front：testDebugUnitTest
security：Auth + ownership + mTLS + delegated token 测试
stream：Ktor SSE/WS + 事件映射 + gRPC adapter + heartbeat + 唯一终态 + cancel/deadline 测试
infra：Redis TTL/restart + Compose health + secret 缺失失败
regression：同步与流式结果一致
```

### 6.3 Android 真机截图与清理

- 截图先保存到临时目录，再用 `ffmpeg` 缩放到最大 `360x800` 后查看。
- 禁止把原始 `1080x2400` 或更大的 PNG 直接传给 `view_image`；原图只作为本地临时文件。
- 测试结束后删除临时截图，强制停止被测应用，并清理设备 `main`、`crash` 日志缓冲区。

```powershell
$full = Join-Path $env:TEMP "phone-full.png"
$small = Join-Path $env:TEMP "phone-small.png"
adb -s <serial> exec-out screencap -p > $full
ffmpeg -hide_banner -loglevel error -y -i $full -vf "scale=360:-2:flags=lanczos" -frames:v 1 $small
# 只查看 $small
adb -s <serial> logcat -b main -c
adb -s <serial> logcat -b crash -c
```

## 7. 手工回归清单

- 注册、登录、刷新/重启后恢复会话。
- 创建两个空间并切换激活；删除空间后页面状态正确。
- 创建/修改/删除周计划，周查询返回对象。
- 拍照解题与可选判题：内部 OCR→LLM 不回传中间文本；只拍题目完成 `SOLVE`；追加解答复用同一记录完成 `JUDGE`；验证 Redis TTL、无标准答案、会话过期和 AI 可用/不可用。
- 重复激活空间使用相同 `Idempotency-Key` 只生效一次；相同 key 不同请求返回冲突。
- 背诵 WebSocket 音频/部分 ASR → SSE 最终比对和建议；验证标点/同音误识别、低置信度词；低分只生成建议，用户确认后才入错题。
- 错题公开复合 ID、优先级修改、删除、重复来源合并。
- 推荐生成在 AI 开启/关闭下均可用；单次最多 5 条；独立入口和工具结果一致。
- Assistant 会话列表、自动标题、游标历史、重命名、删除、SSE 回答、`input_required`、等待恢复、结构化审批、唯一终态、取消和工具 preflight。
- SSE heartbeat 与 WebSocket Ping/Pong 断线重连；心跳不影响 AI 上下文。
- `business-api` 断开或 `ai-service` 重启时，客户端得到明确错误，不产生半成品消息。
- 周报无数据与有数据两种显示。
- 未登录访问受限页面 → 登录 → 自动回到原页面。

## 8. Git 与评审

- 提交使用 Conventional Commits，可带模块 scope：

```text
feat(business-api): add assistant stream proxy
feat(ai-service): add langgraph plan tool loop
fix(front): inject access token into api client
docs(spec): freeze internal grpc contracts
```

- 每个提交保持单一目的，避免把重构、功能和格式化混在一起。
- PR 描述包含：关联需求/工作包、变更范围、测试命令与结果、接口/数据影响。
- UI 变更附截图或录屏；流式变更附事件序列；数据库变更附迁移与回滚说明。
- 跨服务变更必须同时列出 `business-api`、`ai-service`、protobuf 和前端影响。
- 未说明时不得删除旧端点、修改响应结构或改变用户可见阈值。

## 9. 完成定义（DoD）

- [ ] 关联工作包已为 `CONFIRMED`，涉及的 P0 契约和业务规则已冻结。
- [ ] 代码遵守目标分层和命名规范。
- [ ] REST/SSE/WS、gRPC、数据与文档一致。
- [ ] `business-api` 的 `go vet`、`go test` 通过。
- [ ] `ai-service` 的 Ruff、pytest 通过。
- [ ] 前端相关测试通过；UI 变更提供截图基线和 Loading/Empty/Error/Offline/Streaming 状态证据。
- [ ] UI 任务开始前，`10-ui-design-standard.md` 与 `WP-P0-05` 已确认。
- [ ] 客户端不直连 AI Service；AI Service 不直连业务库。
- [ ] 无敏感信息进入仓库；端口和上游 URL 未硬编码。
- [ ] 错误路径、取消路径和 AI 降级路径已验证。
- [ ] PR 描述记录测试证据、风险与回滚方式。
