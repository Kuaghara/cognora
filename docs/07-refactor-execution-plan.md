# 知间（Cognora）干净重写与三层联调执行计划

> 关联文档：[文档导航](README.md) ｜ [架构与 AI 工作流](02-architecture-and-ai-workflows.md) ｜ [接口与数据契约](03-api-and-data-contracts.md)  
> 分支策略：当前处于 `refactor/cognora-clean-rewrite`；原分支 `codex/rebuild-p1-scaffold`（`d600c82`）保留在 Git 历史中，**仅作为纯算法（拼音对齐、MathOCR 预处理、端侧模型桥接等）的只读参考字典**。

---

## 1. 策略与范围总览

### 1.1 为什么采用“后端从零干净重写 + 客户端最小协议对齐”

1. **原骨架历史债务过重**：`codex/rebuild-p1-scaffold` 上积累了双 MySQL、22 份补丁 SQL 迁移、Python 持状态/锁泄漏、4 个逾 1,300 行的 Python 超大文件与 HTTP/Redis 重复幂等逻辑。直接在其上修补会留下大量妥协与 `exclusions`。
2. **一步切换新命名与零豁免质量门槛**：从第一行代码起统一命名空间为 **`cognora`**（Go 模块 `github.com/Kuaghara/cognora/...`、Proto `cognora.v1`、单库 `cognora`、Redis 前缀 `cognora:`），全量启用零白名单 Linter + `archcheck`（`400/500` 行上限、`4` 词通过 / `5` 词告警 / `≥6` 词报错）。
3. **本轮代码范围边界**：
   - **保留不动（物理assets/环境）**：`models/` 本地权重、`config/certs/` 开发证书、`.env` 密钥、`docs/design/` v10 三件套。
   - **推倒干净重写**：`api/proto/`、`business-api/`、`ai-service/`、`config/app.yaml`、`docker-compose.yml`、`.github/workflows/ci.yml` 与相关 `scripts/`。
   - **本轮最小配套**：`front/` 仅做 **3 处协议对齐**以跑通后端全链路联调；待 Phase 5 验收通过后，在 **Phase 6** 单开专场按独立客户端规范重写 `front/`。

---

## 2. 已确认决策速查表

| 领域 | 最终定稿结论 |
|---|---|
| 项目名称与标识 | **知间（Cognora）**；`github.com/Kuaghara/cognora/...`、`cognora.v1`、单库 `cognora`、Redis 前缀 `cognora:` |
| 数据库与 Redis | **单 MySQL 8.4 实例** + **Go 专属持久化 Redis 7.4**（AOF 混合 + `256mb` + `volatile-lru`）；Python **彻底无状态**（零 MySQL/Redis） |
| 反向 gRPC 工具 | `BusinessToolService` 保留 3 只读查询 + 4 `AUTO` 低风险写工具；审批类写入（`plan_create`、`plan_delete_confirm`）收归 Go 单事务 |
| 助手恢复模式 | 统一无状态 `ExecuteTurn`：`NEW_MESSAGE` / `RESUME_INPUT`（带工具）/ `APPROVAL_SUMMARY`（纯总结无写工具，完结置 `COMPLETED`） |
| 流式解耦与续传 | `RunStream`（40ms 合并、`id: <seq>`、256 KB 缓冲淘汰后保持 SSE 等 `final + done`、50 并发/50 保留 60s、先落库后发 `done`）+ `/cancel` |
| 推理并发隔离 | `grpc.aio.server()` + OCR/ASR 独立信号量（1–2）与排队上限（4/5s）+ 专用 `ThreadPoolExecutor(2)` + 算子线程限额 + `5MB/2048px` & `10MB/120s` |
| 拍照与错题边界 | 不存原图；Go Redis 存参考解 **`30m`** 并在调用 `PhotoJudge` 时传给 Python；`POST /wrongbook/photo/add` 不受 30m 限制 |
| 写接口防重与阅读 | 普通写接口用 Go Redis `SET token NX EX 60` + Lua 安全释放（命中返 `4092`）；阅读器快捷 AI 彻底无状态，**下线“保存为对话”** |
| DeepSeek V4.1-Flash | 统一 `deepseek-flash`（`model` / `pro_model`）+ `reasoning_effort` + 按工作流显式 `thinking`；`json_object` + `strip()` + 重试 1 次；`reasoning_content` 透传；前缀缓存 + 分级重试 |
| 静态检查门禁 | **零白名单**：文件 `400` 警 / `>500` 错；非测试/生成/RPC 名 `<=4` 词通 / `5` 警 / `>=6` 错（允许局部变量惯用简写） |

---

## 3. 分阶段实施路线（Phase 0–6）

### Phase 0：文档收敛与清理（已完成）

- 切出 `refactor/cognora-clean-rewrite` 分支；清理 `backen-ktor/`、旧草稿、过期 `docs/design/v3~v9` 与 `docs/spec/`。
- 完成 `docs/README.md`、`docs/01`–`07` 与根/模块文档收敛。

---

### Phase 1：工具链、Protobuf 契约、单库 Schema 与容器基建（已完成）

**目标**：建立零债务、零豁免的编译/静态检查底座与单库、无状态拓扑。

1. **安装与补全工具链**：
   - 本机 `D:\tools\zhijian-dev\gopath\bin` 安装 `golangci-lint` v2（验证 `golangci-lint config verify`）。
   - `ai-service` dev 依赖纳入 `pyright>=1.1.390`。
2. **新建 `api/proto/cognora/v1/` 契约并生成桩代码**：
   - 删除旧 `api/proto/zhijian/` 与旧生成物，新建 `cognora/v1/health.proto`、`assistant_harness.proto`、`inference.proto`、`business_tool.proto`。
   - 重点对齐：`ExecuteTurn`（取代 `Chat`、`ResumeRun`、`ResolveTurn` 与会话 CRUD RPC）、`PhotoJudgeRequest` 必传 `question_text`/`reference_answer`/`reference_analysis`、移除 `RunLease`/`GetPhotoReference`/`RestorePhotoReference`/`SaveQuickReaderConversation`。
   - 运行 `buf lint`、`buf generate`，生成 `github.com/Kuaghara/cognora/api/proto/gen/go` 与 `cognora-proto`。
3. **更新配置、容器与 CI**：
   - 更新 [config/app.yaml](../config/app.yaml)：移除 `ai_service` 下的 `database_dsn_env`、`redis_url`、`redis` 与 `RunLease` 配置；`redis` 与相关 TTL 移至 `business_api`；`deepseek` 统一配置 `model: "deepseek-flash"`、`pro_model: "deepseek-flash"` 与 `reasoning_effort: "medium"`；注释标明 `context_window_tokens: 32768` 为成本控制预算。
   - 重写 `docker-compose.yml` 与 `.env.example`：仅保留单个 `mysql`（MySQL 8.4，库名 `cognora`）、`redis`（开启 `--appendonly yes --appendfsync everysec --aof-use-rdb-preamble yes --maxmemory 256mb --maxmemory-policy volatile-lru`，仅 `business-api` 可达）、`business-api`、`business-api-healthcheck` 与无状态的 `ai-service`（不挂 DB/Redis 网络与环境变量）。
   - 更新 `.github/workflows/ci.yml`：移除 `AI_DB_*`，新增 `golangci-lint run`、`go run ./cmd/archcheck`、`uv run pyright`、`uv run python scripts/archcheck.py`。
4. **初始化双服务干净骨架与单库迁移**：
   - 清空旧 `business-api/` 后新建：`go.mod`（`github.com/Kuaghara/cognora/business-api`）、零豁免 `.golangci.yml`（v2）、`cmd/archcheck/`，以及合并后的单库干净 SQL 迁移（`0001_...` 起步，合并业务表与助手表及 `assistant_pending_actions`，不保留 `approval_grants`、`run_leases`、`ws_tickets`、`idempotency_keys`、`photo_reference_migration_exports`）。
   - 清空旧 `ai-service/` 后新建：无 `pymysql`/`redis` 依赖的 `pyproject.toml`（含完整 Ruff 与 Pyright 配置）、`scripts/archcheck.py`。

**Phase 1 门禁**：`buf lint`、`go vet ./cmd/archcheck`、`uv run ruff check .`、`docker compose config --quiet` 通过。

---

### Phase 2：从零重写无状态 `ai-service`（Python 3.12，已完成）

严格按 [05-python-coding-standard.md](05-python-coding-standard.md) 逐层重写（单文件 `<= 500` 行，函数 `<= 60` 行，`<= 4` 词通过 / `5` 警 / `≥6` 错）：

1. **基础与配置层**：`app/config/`（强类型 Pydantic 配置与 `${ENV}` 解析）、`app/util/`（JSON `logging.py`、`clock.py`、`ids.py`、`env.py`）、`app/auth/`（mTLS + 内部委托 JWT 校验）。
2. **大模型适配层（`app/providers/`）**：
   - 支持 OpenAI-compatible（统一 DeepSeek V4.1-Flash `deepseek-flash` + `reasoning_effort` + 按工作流显式 `thinking`）与 Anthropic Messages API；
   - 实现 `: keep-alive` 空行静默忽略、状态码分级重试（仅 `429/500/503/504` 重试 2 次，`400/401/402/413/422` 秒fail）、`reasoning_content` 工具历史透传、脱敏 `user_id` 传递与 `prompt_cache_hit_tokens` 日志统计。
3. **通用引擎层（`app/harness/`）**：
   - 有界 `EventBus(maxsize=256)` + `async def emit(...)` + 先停生产者后关闭；
   - `ContextAssembler`（前缀缓存排序，精确到天 `YYYY-MM-DD`，按 [02-architecture-and-ai-workflows.md](02-architecture-and-ai-workflows.md) 预算裁剪）；
   - JSON 输出双保障（`json_object` + `strip()` + 代码块/最外层对象提取 + 校验失败带报错重试 1 次）；
   - `HarnessRunner`（正确处理 `CancelledError` 清理与 `raise`，`logger.exception` 不泄漏异常原文）。
4. **反向客户端与推理隔离层（`app/clients/`、`app/inference/`）**：
   - `BusinessToolClient`（`grpc.aio` 惰性通道，显式配置 `12 MB` 消息上限，透传 `request_id` 与委托 JWT）；
   - `executor.py`：OCR/ASR 独立 `asyncio.Semaphore(1..2)`、最大排队 4（`RESOURCE_EXHAUSTED`）、5s 排队超时、专用 `ThreadPoolExecutor(max_workers=2)`；
   - RapidOCR / MathOCR / FunASR 适配器：从 `codex/rebuild-p1-scaffold` 参考纯图像缩放与模型加载逻辑，限制 ONNX/PyTorch 线程上限、加入口 `5MB/2048px` 与 `10MB/120s` 守卫、持锁后二次校验 deadline。
5. **业务编排、gRPC 接入与运行时（`app/assistant/`、`app/transport/grpc/`、`app/health/`、`app/runtime.py`）**：
   - LangGraph `ExecuteTurn`（支持 `NEW_MESSAGE`、`RESUME_INPUT`、`APPROVAL_SUMMARY`）、意图工具裁剪、局部字典工具去重、4 轮循环上限；
   - `InterpretReport`、`GenerateRecommendations`、无状态 `QuickReaderChat`、`CorrectText`；
   - 原生 `grpc.aio.server()`（配置 `12 MB` 消息上限）+ 异步日志/异常拦截器 + `_abort_grpc` + 三步方法模板；
   - `runtime.py` 统一逆序 `async def _close_resources()`。

**Phase 2 门禁**：`uv run ruff check .`、`uv run ruff format --check .`、`uv run pyright`、`uv run python scripts/archcheck.py`、`uv run pytest` 全绿（**0 文件豁免**）。

---

### Phase 3：从零重写 `business-api`（Go，已完成）

严格按 [04-go-coding-standard.md](04-go-coding-standard.md) 分 4 个子批次推进（**0 `exclusions.paths`**）：

- **3A 基础底座**：`internal/config`（唯一环境变量出口）、`internal/apperr`（统一契约错误载体）、`internal/cognorautil`（含安全协程组 `TaskGroup`）、`internal/database`（`sqlx` + 嵌入式单库迁移 Runner + `InTx` 单库跨包事务透传器）、`internal/redis`（统一实现 6 类 TTL 场景 + token 比对 Lua 防重释放）、`internal/security`（JWT/BCrypt/mTLS/内部委托 JWT）、`internal/ai`（`< 500` 行/文件、显式 `12 MB` 上限、禁明文回退、`defer cancel()` 流防泄漏）、`internal/transport/http`（`chi/v5`、`Context`、`api.handle`、15 行 `writeErr`、`ReadHeaderTimeout: 5s`、标准 `id: <seq>` + `http.ResponseController` `10s` 写超时 SSE 写入器、WS 升级器）、`internal/transport/grpc`（3 拦截器 + `12 MB` 上限 + 3 步 `BusinessToolService` 入口）。
- **3B 平台核心域**：`internal/auth`、`internal/user`、`internal/space`（模板/人设/工作区/小功能/精选内容 + 空间热缓存失效）、`internal/plan`（周计划、CST 时区/时段、`is_long_term`、单库事务任务操作）。
- **3C 学习与工具域**：
  - `internal/photo`（`5MB` 上限、内存推理不落盘、写入 `30m` Redis 参考解、`PhotoJudge` 读取并传参给 Python 后删键）；
  - `internal/recite`（Redis 60s `GETDEL` WS 票据、WS 音频流、参考旧分支拼音/音素加权对齐纯算法、`85..95` 复核、确认写库）；
  - `internal/wrongbook`（`0012_0013` publicId、同源计数合并、不依赖 Redis TTL 的拍照收藏、OCR 纠错）；
  - `internal/recommendation`（最多 5 条 / 空间上限 50 条）、`internal/report`（7 天 SQL 聚合 + SSE 解读）、`internal/reading`（只读正文 + 无状态 `quick-ai/stream`）、`internal/tool`（3 只读 + 4 `AUTO` 写工具分发与权限预检）。
- **3D 助手与流式引擎（`internal/assistant`）**：
  - 会话 CRUD（硬删除同事务级联清理 7 张助手关联表）、消息游标分页、Cache-Aside Redis 上下文缓存；
  - `RunStream` & `RunManager`：MySQL 行锁/`active_run_id` 并发互斥、独立协程 + 40ms `delta` 合并、256 KB 缓冲（`after_seq < minSeq` 保持 SSE 等 `final + done`）、50 并发 + 50 保留 60s + 10s 写超时 + 60–120s Run 超时、先提交 5s 超时 MySQL 事务再发 `final + done`、`SIGTERM` 统一标记 `INTERRUPTED`；
  - 单事务审批执行器：行锁 `assistant_pending_actions` + 执行 `plan_create` / `plan_delete_confirm` + 更新 `assistant_runs` 与 transitions + 调 `ExecuteTurn(APPROVAL_SUMMARY)`；
  - 路由新增 `GET /api/assistant/runs/{runId}/stream` 与 `POST /api/assistant/runs/{runId}/cancel`。

**Phase 3 门禁**：`gofmt -l .`、`go test -race ./...`、`go vet ./...`、`golangci-lint run`、`go run ./cmd/archcheck` 全绿（**0 `exclusions.paths`**）。

---

### Phase 4：`front/` 客户端最小协议对齐（3 处定点改造，已完成）

暂不推倒客户端内部结构，只做以下 3 处必要对齐以跑通新后端闭环：

1. **Assistant 流式取消与续连**：客户端记录活跃 `runId` 与最后收到的 SSE `id`（`seq`）；点击“停止生成”调用 `POST /api/assistant/runs/{runId}/cancel`；切回前台若会话仍为 `RUNNING`，调用 `GET /api/assistant/runs/{runId}/stream?after_seq=N`，收到 `final` 用完整正文覆写气泡。
2. **阅读器快捷 AI 无状态化**：追问请求携带当前浮窗本地消息历史 `messages`；移除 `saveQuickReaderConversation` API、UI “保存为对话”按钮、ViewModel 处理逻辑与对应单测。
3. **写接口防重 `4092` 提示**：常规写接口命中 `4092` 时展示明确的“请勿重复提交”友好提示，不触发无限重试。

**Phase 4 门禁**：`cd front; .\gradlew.bat :composeApp:testDebugUnitTest :composeApp:compileIosMainKotlinMetadata :composeApp:assembleDebug` 全部通过。

---

### Phase 5：三层真实环境联调验收（控制 API 费用，已完成）

| 层级 | 触发方式与成本 | 必验用例清单 |
|---|---|---|
| **第 1 层：真实 MySQL + 真实 Redis 集成** | Docker Compose 起单库 MySQL 8.4 + AOF Redis，LLM 先用假实现（**0 API 费用，每次必跑**） | 1. 并发审批单事务防重与回滚一致；<br>2. 客户端断连后后台继续完成、`after_seq` 续连不重不漏、超 60s 保留回源 MySQL、`SIGTERM` 标 `INTERRUPTED`；<br>3. Redis 6 类全通：WS 票据 `GETDEL` 二次必败、`SET NX EX 60` 防重返 `409` 且失败释放、拍照 `30m` 参考解存/删与过期 `4094`、重启 Redis AOF 数据保留、切空间/改人设清缓存。 |
| **第 2 层：真实本地 OCR/ASR 压测** | 挂载本地 `models/`，0 LLM 费用（**按需跑**） | 准备普通题图、公式题图、超 5 MB 大图、10 秒中文录音 4 个固定样本，并发压测 8 个大图 OCR + 2 个对话流：验证大图返 `INVALID_ARGUMENT`、超排队返 `RESOURCE_EXHAUSTED`、对话流首字不被阻塞。 |
| **第 3 层：真实 DeepSeek V4.1-Flash 端到端冒烟** | 手动设 `RUN_LIVE_LLM_TESTS=1`（**不进默认 CI**） | 6 条核心用例：<br>1. 2 轮连续对话（流合并 + Redis 上下文缓存 + `prompt_cache_hit_tokens` 日志）；<br>2. 只读工具回调 `BusinessToolService`；<br>3. 计划生成 → 审批单事务写入 `study_plans` → 自然语言总结；<br>4. 周报解读 / 推荐生成 / 错题纠错 3 项 JSON 输出校验；<br>5. 真实题图解题 → 追拍解答判题 → 收藏错题（确认无原图留存）；<br>6. 生成中途调用 `/cancel` 干净退出并落库 `CANCELLED`。 |

---

### Phase 6（后续独立立项）：`front/` 客户端干净重写

Phase 0–5 已完成并验收；后续另起专项完成：
1. 制定 `docs/08-kmp-client-standard.md`（对标 Go/Python 规范：单文件 `<= 500` 行、函数/变量词数限制、禁止在 `commonMain` 混用多套网络层）。
2. 将当前 2,500+ 行的 `EduApiClient.kt` 与 700+ 行的 `LearningSpaceViewModel.kt` 等拆解为严格的按功能分包 KMP MVI + Koin + Navigation 2，保留并完善 UI v10 视觉与端侧 `MiniCPM-V` 管理器，最终完成 Android 真机截图基线验收。
