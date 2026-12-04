# Cognora Python 编码规范（无状态 `ai-service`）

> 状态：**已定稿（无状态重写版，与 Go 规范对称，零旧文件豁免）**  
> Python 版本：`3.12+` ｜ 包名：`cognora-ai-service` ｜ Proto 依赖：`cognora-proto`

---

## 一、整体分层与依赖方向

Python `ai-service` **彻底无状态**：不连接 MySQL，不连接 Redis，不安装 `pymysql` 或 `redis`。`app/` 只允许单向依赖：

```text
HTTP 健康检查 (app/health) / gRPC 异步接入层 (app/transport/grpc, grpc.aio)
        │
        ▼
业务与编排层 (app/assistant, app/inference) ──▶ 通用模型引擎层 (app/harness)
        │                                               │
        ├──────────────────▶ 大模型适配 (app/providers) ◄┘
        │
        └──────────────────▶ 反向 gRPC 客户端 (app/clients: BusinessToolClient)
```

- **接入层（`app/transport/grpc/`、`app/health/`）**：使用原生 **`grpc.aio`**，只负责 mTLS/内部 JWT 校验、把 protobuf 请求转成强类型 Pydantic 模型、调用业务层并将结果或异常转成协议响应。禁止编排图、拼接对话上下文或直接调模型。
- **业务与编排层（`app/assistant/`、`app/inference/`）**：
  - `app/assistant/`：LangGraph `ExecuteTurn`（支持 `NEW_MESSAGE` / `RESUME_INPUT` / `APPROVAL_SUMMARY`）、意图工具裁剪、局部字典工具去重、`InterpretReport`、`GenerateRecommendations`、无状态 `QuickReaderChat`、`CorrectText`。
  - `app/inference/`：OCR/ASR 协程信号量与有界排队调度器（`executor.py`）、专用 `ThreadPoolExecutor(max_workers=2)`、RapidOCR / MathOCR / FunASR 适配器与输入保护。
  - 禁止导入 `grpc.aio.ServicerContext` 或 `app.transport`，禁止在生产构造函数中兜底 `InMemory...` 假实现。
- **通用模型引擎层（`app/harness/`）**：保持纯粹，**禁止导入** `app.assistant`、`app.inference`、`app.clients`、`app.transport` 或 `grpc`。
- **公共工具层（`app/util/`）**：集中放置统一 JSON 日志（`logging.py`）、UTC 时钟（`clock.py`）、带前缀 ID（`ids.py`）与环境变量安全读取（`env.py`）。
- **启动装配层（`app/runtime.py`）**：统一创建配置、下游 `BusinessToolClient`、推理线程池、适配器、`grpc.aio` 服务与健康服务；通过唯一 `async def _close_resources()` 按逆序释放资源（启动失败回滚与停服共用）。只有显式运行测试/本地 Fake 模式时才由 `runtime.py` 或测试夹具注入 Fake。

---

## 二、异步 gRPC、异常收口与日志规范

1. **统一结构化 JSON 日志（对齐 Go `slog`）**：
   - 只在 `app/util/logging.py` 配置标准库 `logging` 的 JSON Formatter（固定含 `timestamp`、`level`、`logger`、`message`、`request_id`、`run_id`、`conversation_id`）。
   - 严禁 `print()`（由 Ruff `T20` 禁止）；日志字段统一使用 `extra={...}`，禁止手动拼接字符串；不记录 JWT、API Key、完整私有资料或完整 Prompt。
   - 在 `grpc.aio.server()` 挂载统一异步拦截器，记录每次 RPC 方法名、耗时、状态码与未预期异常。
2. **统一错误收口与禁止异常原文外泄**：
   - 接入层统一收口到唯一的 `await _abort_grpc(context, exc, logger)` 函数。
   - **内外分离**：领域异常与 Pydantic `ValidationError` 返回预设安全错误码与面向用户的安全提示；未预期系统异常只在服务端调用 `logger.exception(...)`，对外固定返回 `"internal service error"`。**严禁把原始 `str(exc)` 塞入 `context.abort` 或回传给模型的 `tool_result`**。
   - **禁止静默吞异常**：所有重试或降级分支必须先记 `logger.warning(..., exc_info=True)`。
3. **异步 gRPC 三步固定模板**：
   - 每个 `async def` RPC 方法内部只保留三步：**鉴权与入参转强类型 Pydantic 模型 → `await` 调用业务层 → 转换响应或交由 `_abort_grpc` 退出**。

---

## 三、异步并发、有界队列与强类型契约

1. **协程与线程隔离铁律**：
   - **`async def` 内严禁阻塞操作**：禁止在协程内做同步文件检查、同步 HTTP/SDK 调用或同步 `.close()`。
   - **推理并发与排队保护（`app/inference/executor.py`）**：OCR 与 ASR 分别设独立 `asyncio.Semaphore(1..2)`、最大排队 `4`（超限返 `RESOURCE_EXHAUSTED`）与排队等待超时 `5s`，并投递至专用 `ThreadPoolExecutor(max_workers=2, thread_name_prefix="inference")`。
   - **算子线程与二次取消校验**：ONNX `intra_op_num_threads` 与 `torch.set_num_threads` 限制为 `min(cpu_count // 2, 4)`；适配器持 `self._lock` 后第一时间二次核对 deadline 与取消标记。
   - **输入守卫**：图片 `<= 5 MB` 且最长边缩放 `<= 2048px`；音频 `<= 10 MB` 且时长 `<= 120s`，超限返 `INVALID_ARGUMENT`。
   - **gRPC 消息上限显式对齐 `12 MB`**：`grpc.aio.server()` 与反向 `BusinessToolClient` 通道必须显式配置 `grpc.max_receive_message_length` 与 `grpc.max_send_message_length` 为 `12 * 1024 * 1024`（`12 MB`），匹配 Go 端设置并兜住 5 MB 图片与 10 MB 音频。
2. **有界 `EventBus` 与正确取消语义**：
   - `app/harness/events.py` 使用 `asyncio.Queue(maxsize=256)` 与 `async def emit(...)`（`await self._queue.put(item)`），关闭前先停止生产者再标记关闭。
   - `HarnessRunner` 的 `except asyncio.CancelledError:` 只停止后台生产者并清理队列，**不 `yield` 任何事件并直接 `raise` 传播取消**。
3. **强类型 Pydantic 与 `StrEnum`**：
   - 跨模块边界与 JSON 解析统一使用 `pydantic.BaseModel`（`ConfigDict(extra="forbid")`）或 `@dataclass(slots=True, frozen=True)`；严格限制 `Any`，仅允许在第三方无类型 SDK 边界局部使用并在出口立刻转强类型。
   - 所有状态、角色、事件名、错误码统一使用 `enum.StrEnum` 作为唯一真源。

---

## 四、单文件/函数上限、命名规范与禁止 Fake 兜底

1. **长度上限（与 Go 规范对称）**：
   - 非测试 `app/**/*.py`：**`400–500` 行 warning，超过 `500` 行报错**。
   - 单函数：**`<= 50` 行建议，`> 60` 行报错**；Ruff 卡死语句数 `<= 45`、圈复杂度 `<= 12`、行长 `<= 100`。
2. **标识符词数限制（5 warn / 6 err，局部变量允许简写）**：
   - 豁免 `tests/**/*.py`、`../api/proto/gen/python`、Pydantic `BaseModel` 字段名（需对齐外部契约）及 protobuf 要求的 servicer 方法名（如 `ExecuteTurn`、`PhotoSolve`）。
   - `app/` 下函数名、方法名、模块级变量名、参数名与局部变量名采用与 Go 一致的通用下划线/连续大写块分词：
     - **`<= 4` 词**通过；**`5` 词** warning；**`>= 6` 词**输出 `文件:行号` 并报错退出。
   - **允许局部变量使用惯用简写**（`ctx`、`req`、`resp`、`cfg`、`err`、`id`、`seq`、`msg`、`buf`、`doc`、`res`、`idx` 等）。
3. **生产代码零 Fake 兜底**：
   - `app/assistant/`、`app/providers/`、`app/inference/` 的 `__init__.py` 不得导出 fake 模块；除 `tests/` 与显式测试模式装配外，生产代码禁止导入 fake。

---

## 五、零白名单 `pyproject.toml` 与 `scripts/archcheck.py`

### 5.1 `ai-service/pyproject.toml` 核心检查配置

```toml
[dependency-groups]
dev = [
    "pyright>=1.1.390",
    "pytest>=8.3.0,<9.0.0",
    "ruff>=0.8.0,<1.0.0",
]

[tool.ruff]
line-length = 100
src = ["app", "tests"]
exclude = ["../api/proto/gen/python"]
target-version = "py312"

[tool.ruff.format]
indent-style = "space"
line-ending = "lf"
quote-style = "double"

[tool.ruff.lint]
select = [
    "ASYNC",   # 异步阻塞与常见错误
    "B",       # bugbear 潜在缺陷
    "BLE",     # 限制盲目 except Exception
    "C90",     # 圈复杂度限制
    "E",       # pycodestyle 错误
    "F",       # pyflakes 未使用与未定义
    "I",       # import 排序
    "N",       # PEP 8 命名
    "PLR0915", # 单函数语句数限制
    "RUF",     # Ruff 专项
    "S",       # 安全检查
    "SIM",     # 代码简化
    "T20",     # 禁止 print()
    "TRY",     # 异常规范
    "UP",      # Python 3.12 语法
]
ignore = ["TRY003"]

[tool.ruff.lint.mccabe]
max-complexity = 12

[tool.ruff.lint.pylint]
max-statements = 45

[tool.ruff.lint.per-file-ignores]
# gRPC 服务端方法名必须与 .proto 生成基类一致（PascalCase）
"app/transport/grpc/*.py" = ["N802"]
# 测试允许 assert 与较长测试函数
"tests/**/*.py" = ["S101", "PLR0915"]

[tool.pyright]
pythonVersion = "3.12"
include = ["app", "tests"]
exclude = ["../api/proto/gen/python"]
typeCheckingMode = "standard"
reportUnusedImport = "error"
reportOptionalMemberAccess = "error"
reportMissingTypeStubs = false
```

### 5.2 `python scripts/archcheck.py`（纯标准库 `ast` + `pathlib`）

负责四项硬检查，全部通过才允许提交：
1. **单文件行数**：`app/**/*.py` 400–500 行 warning，`> 500` 行报错退出；单函数 `51–60` 行 warning，`> 60` 行报错退出。
2. **命名词数上限**：`app/` 内 `<= 4` 词通过、`5` 词 warning、`>= 6` 词报错退出（豁免 `tests/`、生成代码与 proto RPC 方法名）。
3. **依赖边界禁令**：
   - 全仓库 `app/` **彻底禁止**导入 `pymysql`、`redis`、`app.database`、`app.redis_state`；
   - `app/harness/` 禁止导入 `app.assistant`、`app.inference`、`app.clients`、`app.transport`、`grpc`；
   - `app/assistant/` 与 `app/inference/` 禁止导入 `app.transport` 或 `grpc`；
   - 除 `tests/` 与显式测试开关入口外，禁止在生产代码导入 `fake` / `fakes`。
4. **运行命令**：`uv run ruff check .`、`uv run ruff format --check .`、`uv run pyright`、`uv run python scripts/archcheck.py`、`uv run pytest`。
