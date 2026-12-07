# CLAUDE.md

本文件为 Claude Code 在此仓库中工作时提供指引。

## 当前任务状态

双后端与 KMP 客户端重构骨架已落地，当前进入历史债务清理与 P0 主链路验收阶段：

- `business-api/`：Go，业务 API/BFF，拥有 `business_db`，负责 OCR/ASR 业务编排（Docker 宿主机端口 `18080`）。
- `ai-service/`：Python + LangChain/LangGraph，拥有 `ai_db` 与 TTL-only `ai-redis`，负责 Harness、工具调用与 OCR/ASR 模型推理。
- `front/`：Kotlin Multiplatform + Compose + MVI + Koin + Navigation 2，仅调用 `business-api`。
- `api/proto/`：内部 gRPC 契约。
- 客户端只访问 `business-api`；`ai-service` 不直接访问业务库。

`backen-ktor/` 与 `inference/` 仅为迁移前历史基线，已冻结，不得继续扩展。

## 先读文档

1. `docs/spec/README.md`
2. `docs/spec/01-requirements.md`
3. `docs/spec/02-functional-design.md`
4. `docs/spec/03-technical-design.md`
5. `docs/spec/04-api-data-contracts.md`
6. 当前任务相关的 `docs/spec/07-langchain-harness-workflow.md` 或 `09-langgraph-workflows-context.md`。
7. 涉及前端 UI 时，先阅读 `docs/spec/10-ui-design-standard.md`。

编码前必须确认 `06-refactor-roadmap.md` 中对应工作包已标记 `CONFIRMED`。

## 开发命令

```powershell
cd business-api
go test ./...
go run ./cmd/business-api

cd ..\ai-service
uv sync
uv run pytest
uv run python -m app.main

cd ..\front
.\gradlew.bat :composeApp:testDebugUnitTest
```

契约检查：`buf lint api/proto`。本地后端编排：`docker compose up --build`。

## 约束

- 不把 DeepSeek 密钥放入 `business-api` 或客户端。
- 不把业务数据库凭证放入 `ai-service`。
- 不新增第三个业务微服务；OCR/ASR 业务编排在 `business-api`，模型推理在 `ai-service`。
- `business_db` 与 `ai_db` 使用独立 MySQL 实例、账号和迁移。
- 文档、protobuf、两个后端服务和前端契约必须同步更新。
- 更完整的仓库规则以根目录 `AGENTS.md` 和 `docs/spec/` 为准。