# CLAUDE.md

本文件为 AI 编码助手在 **知间（Cognora）** 仓库中工作时的核心指引。

## 当前重构定位

项目正按 [干净重写执行计划](docs/07-refactor-execution-plan.md) 对后端（`business-api`、`ai-service`、`api/proto`、`docker-compose.yml`）进行从零干净重写，并对 `front/` 做最小协议对齐（随后专场重整前端）：

- **`business-api/`（Go）**：唯一对外入口，使用 `chi/v5` + `sqlx` + `slog`；统一拥有**单库 MySQL 8.4（`cognora`）** 与**持久化 Redis 7.4（`cognora:`）**；承接 `RunStream` 断线续传与本地单事务审批。
- **`ai-service/`（Python 3.12）**：**彻底无状态**（不连 MySQL、不连 Redis），使用原生 `grpc.aio.server()` + LangGraph + 有界 `EventBus(256)` + DeepSeek V4（`deepseek-flash` / `deepseek-v4-pro`）+ 隔离的本地 OCR/ASR 推理池。
- **`front/`（KMP Compose + MVI）**：仅访问 `business-api`，UI 遵循冻结的 v10 设计标准。
- **`api/proto/cognora/v1/`**：唯一内部 gRPC 契约（`cognora.v1`），通过 mTLS + 短期委托 JWT 认证。

历史分支 `codex/rebuild-p1-scaffold` 留在 Git 中仅作纯算法（如拼音对齐、MathOCR 预处理）的只读参考，禁止复制其分层或带入历史债务。

## 必读文档

1. [文档导航](docs/README.md)
2. [01 · 产品与功能规格](docs/01-product-and-functional-spec.md)
3. [02 · 架构与 AI 工作流设计](docs/02-architecture-and-ai-workflows.md)
4. [03 · 对外与内部接口及数据契约](docs/03-api-and-data-contracts.md)
5. [04 · Go 后端编码规范](docs/04-go-coding-standard.md) / [05 · Python AI 服务编码规范](docs/05-python-coding-standard.md)
6. [06 · UI 设计标准（v10）](docs/06-ui-design-standard.md)
7. [07 · 干净重写与三层联调执行计划](docs/07-refactor-execution-plan.md)

## 硬性约束与门禁

- **零白名单**：重写代码从第 1 行起全量通过 `go test -race ./...`、`golangci-lint run`、`go run ./cmd/archcheck`、`ruff`、`pyright`、`python scripts/archcheck.py`。
- **单文件上限**：非测试/非生成文件 `400` 行告警、`> 500` 行报错。
- **命名词数上限**：非测试/非生成/非 proto RPC 名 `<= 4` 词通过、`5` 词告警、`>= 6` 词报错（允许局部变量惯用简写如 `ctx`、`req`、`resp`、`tx`、`db`、`cfg`、`err` 等）。
- **边界隔离**：LLM 密钥不进 `business-api` 或客户端；MySQL/Redis 凭证与依赖不进 `ai-service`；客户端只连 `business-api`。
- 完整仓库准则以根目录 [AGENTS.md](AGENTS.md) 与 `docs/` 为准。
