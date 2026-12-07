# 知间（Cognora）

面向个人学习者的 AI 教育辅助应用。以学习空间为数据作用域，覆盖学习计划、拍照解题/判题、背诵检查、错题本、知识点与推荐、AI 助学团、周报与无状态快捷阅读 AI。

---

## 系统架构

```text
KMP Compose Client (front/)
  ├─ HTTP/JSON · SSE (id: <seq>) · WebSocket
  └─ 端侧模型管理器（MiniCPM-V，T2/T3 设备可选）
          │
          ▼
business-api (Go)
  ├─ chi/v5 · sqlx · slog · JWT / mTLS
  ├─ 对外 REST / SSE (RunStream 断线续传) / WebSocket
  ├─ 单库 MySQL 8.4（cognora：业务表 + 助手表 + 统一待审批表）
  ├─ 持久化 Redis 7.4（AOF 混合；6 类 TTL 跨请求场景，前缀 cognora:）
  └─ 正反向 gRPC
          ▲▼
ai-service (Python 3.12 · 彻底无状态)
  ├─ 原生 grpc.aio · LangGraph ExecuteTurn · 有界 EventBus(256)
  ├─ DeepSeek V4.1-Flash (deepseek-flash · reasoning_effort · 显式 thinking)
  └─ 隔离推理池（RapidOCR / MathOCR / FunASR SenseVoiceSmall）
```

### 核心边界

- **客户端只访问 `business-api`**，绝不直连 `ai-service` 或持有云端模型密钥。
- **单库单主，Python 彻底无状态**：仅运行单个 MySQL 8.4 实例（单库 `cognora`）和一套持久化 Redis，全部由 **`business-api`** 统一连接与事务控制；**`ai-service` 不连 MySQL、不连 Redis**。
- **审批强一致**：计划创建/删除等审批动作在 Go 端单个本地 MySQL 事务内原子执行；模型只负责预览触发与事后自然语言总结。
- **流式解耦**：后台协程执行与 HTTP SSE 订阅解耦，支持 `after_seq` 断点续传与显式 `/cancel`。
- **统一配置**：端口、上游地址、TTL、心跳、并发与模型参数统一配置在 [config/app.yaml](config/app.yaml)，密钥通过环境变量注入。

---

## 文档导航

所有架构、需求、接口、规范与重写路线已收敛至 [docs/](docs/README.md)：

- [文档导航总览](docs/README.md)
- [01 · 产品与功能规格](docs/01-product-and-functional-spec.md)
- [02 · 架构与 AI 工作流设计](docs/02-architecture-and-ai-workflows.md)
- [03 · 对外与内部接口及数据契约](docs/03-api-and-data-contracts.md)
- [04 · Go 后端编码规范（business-api）](docs/04-go-coding-standard.md)
- [05 · Python AI 服务编码规范（ai-service）](docs/05-python-coding-standard.md)
- [06 · UI 设计标准（v10 已冻结）](docs/06-ui-design-standard.md)
- [07 · 干净重写与三层联调执行计划](docs/07-refactor-execution-plan.md)

---

## 开发与校验命令

```powershell
# 1. Proto 契约检查与生成
cd api/proto; buf lint; buf generate

# 2. Go 后端（business-api）
cd business-api
go test -race ./...; go vet ./...; golangci-lint run; go run ./cmd/archcheck
$env:APP_PROFILE="local"; go run ./cmd/business-api

# 3. Python 无状态 AI 服务（ai-service）
cd ai-service
uv sync --dev --extra inference
uv run ruff check .; uv run ruff format --check .; uv run pyright
uv run python scripts/archcheck.py; uv run pytest
$env:APP_PROFILE="local"; uv run python -m app.main

# 4. KMP 客户端（front）
cd front
.\gradlew.bat :composeApp:testDebugUnitTest :composeApp:compileIosMainKotlinMetadata
.\gradlew.bat :composeApp:installDebug
```

本地容器编排：`docker compose up --build`（包含 `mysql`、`redis`、`business-api`、`business-api-healthcheck`、`ai-service`）。Android 模拟器访问宿主机使用 `http://10.0.2.2:18080`。
