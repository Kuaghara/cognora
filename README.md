# 知间

面向个人学习者的 AI 教育辅助应用。以学习空间为数据作用域，覆盖计划、资料阅读、拍照解题/判题、背诵检查、错题、推荐、AI 助学团和周报。

## 目标架构

```text
KMP Compose Client
  ├─ HTTP / SSE / WebSocket
  └─ 端侧模型管理器（MiniCPM-V，可选）
          │
          ▼
business-api (Go)
  ├─ JWT、业务规则、独立 business_db
  ├─ 对外 REST / SSE / WebSocket
  ├─ OCR/ASR 业务编排与结果持久化
  └─ gRPC 双向通道
          ▲▼
ai-service (Python + LangChain/LangGraph)
  ├─ Harness、会话、LangGraph 工作流
  ├─ Tool Registry、上下文、DeepSeek
  ├─ OCR/ASR 模型推理
  ├─ 独立 ai_db
  └─ 独立 ai-redis（TTL 临时上下文）
```

关键边界：

- 客户端只访问 `business-api`，不直连 `ai-service`。
- 两个后端业务服务：`business-api`、`ai-service`；OCR/ASR 业务编排在 `business-api`，模型推理在 `ai-service`。
- 端侧多模态模型在 Compose 客户端运行，不属于 `ai-service`。
- `business-api` 与 `ai-service` 各自使用独立 MySQL 实例：`business_db`、`ai_db` 不共享实例、账号或 schema。
- `ai-service` 使用独立 `ai-redis` 保存带 TTL 的临时上下文、锁、流缓冲和临时参考解；Redis 不是权威数据源。
- `ai-service` 通过 BusinessTool gRPC 查询或修改业务数据。
- LLM 默认使用 DeepSeek，协议层支持 OpenAI-compatible 与 Anthropic Messages API。
- 端侧可选模型为 `MiniCPM-V-4.7-1B` INT4，仅 T2/T3 设备按需启用。
- 后端所有端口、服务 URL、Redis、心跳、模型协议和运行参数统一从 `config/app.yaml` 读取；API Key 使用环境引用。
- 前端使用 Kotlin Multiplatform、Compose、MVI、Koin 和 Navigation 2。
- 后端使用 Docker；前端继续通过 Gradle 构建和安装。

## 当前仓库状态

当前代码仍在迁移前：

- `backen-ktor/`：旧 Kotlin/Ktor 后端，作为迁移基线。
- `front/`：KMP 客户端，正在进行 MVI、导航和网络层重构。
- `inference/`：OCR/ASR POC，后续迁入 `ai-service/app/inference/`。
- `docs/spec/`：目标需求、功能、技术、接口、Harness 与重构路线图。

目标目录 `business-api/`、`ai-service/`、`api/proto/` 会在对应工作包中创建，不要把旧 Ktor 结构当作最终架构。

## 文档

从以下文件开始：

- [规格包总览](docs/spec/README.md)
- [需求规格](docs/spec/01-requirements.md)
- [功能设计](docs/spec/02-functional-design.md)
- [技术设计](docs/spec/03-technical-design.md)
- [接口与数据契约](docs/spec/04-api-data-contracts.md)
- [LangChain Harness](docs/spec/07-langchain-harness-workflow.md)
- [LangGraph 工作流与上下文](docs/spec/09-langgraph-workflows-context.md)
- [开放决策](docs/spec/08-open-decisions.md)
- [UI 设计标准（待完成）](docs/spec/10-ui-design-standard.md)

## 开发命令

目标后端命令（目录创建后执行）：

```powershell
cd business-api
go test ./...
go run ./cmd/business-api

cd ..\ai-service
uv sync
uv run pytest
uv run python -m app.main
```

前端：

```powershell
cd front
.\gradlew.bat :composeApp:testDebugUnitTest
.\gradlew.bat :composeApp:installDebug
```

契约检查与本地编排：

```powershell
buf lint api/proto
docker compose up --build
```

Android 模拟器访问宿主机 `business-api` 使用 `http://10.0.2.2:8080`。

## 配置与安全

- 端口、服务 URL、超时、限流和模型参数统一配置在 `config/app.yaml`，代码不得硬编码。
- DeepSeek、OpenAI、Anthropic 等模型密钥只配置在 `ai-service` 环境中。
- `business-api` 与 `ai-service` 使用独立数据库账号和内部服务凭证。
- 不提交 `.env*`、`local.properties`、JWT 密钥、模型密钥、IDE 状态或构建产物。
- 接口、protobuf、数据表或流式事件变更时，同步更新规格文档和相关实现。