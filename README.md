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
- 前端使用 Kotlin Multiplatform、Compose、MVI、Koin 和 Navigation 2，已接入 `business-api` 并移除旧 `backen-ktor` 兼容层。
- 后端使用 Docker；前端继续通过 Gradle 构建和安装。

## 当前仓库状态

目标双服务与客户端重构骨架已落地：

- `business-api/`：Go API/BFF、REST/SSE/WebSocket、认证、空间、计划、拍照、背诵、错题、推荐、周报、Assistant 与内部 gRPC（Docker 宿主机默认映射端口 `18080`）。
- `ai-service/`：Python + LangChain/LangGraph、Assistant Harness、工具循环、审批/补充信息暂停恢复、OCR/ASR 适配器、LLM Provider、`ai_db`/`ai-redis` 接入。
- `api/proto/`：Assistant、Inference、BusinessTool 契约及 Go/Python 生成物。
- `front/`：KMP Compose 客户端（MVI + Koin + Navigation 2），已接入 Bearer JWT、登出缓存清理、认证 API、SSE、WebSocket 背诵、拍照、计划、错题、推荐、周报、Assistant 与阅读器快捷 AI。
- `docs/spec/`：需求、功能、技术、接口、Harness、UI 与实施计划。
- 旧基线目录 `backen-ktor/` 与 `inference/` 已完成迁移退场并从仓库移除。

仍未完成的主要验收：真实 MySQL/Redis/API Key/OCR/ASR 模型集成、macOS 上的 iOS 真机权限与 Keychain 验证、真实模型质量评估、真机截图验收和发布构建签名。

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
- [UI 设计标准（v0.10.0，已冻结）](docs/spec/10-ui-design-standard.md)

## 开发命令

后端命令：

```powershell
$env:APP_PROFILE="local"

cd business-api
go test ./...
go vet ./...
go build ./cmd/business-api
go run ./cmd/business-api

cd ..\ai-service
uv sync --extra inference
uv run pytest
uv run ruff check .
uv run ruff format --check .
uv run python -m app.main
```

运行本地服务前必须先设置 `APP_PROFILE=local`；Docker Compose 会显式设置
`APP_PROFILE=docker`。

前端：

```powershell
cd front
.\gradlew.bat :composeApp:testDebugUnitTest
.\gradlew.bat :composeApp:assembleDebug
.\gradlew.bat :composeApp:installDebug
.\gradlew.bat :composeApp:compileIosMainKotlinMetadata
```

契约检查与本地编排：

```powershell
buf lint api/proto
docker compose up --build
```

Android 模拟器访问 Docker Compose 中的宿主机 `business-api` 使用 `http://10.0.2.2:18080`；USB 真机可使用 `adb reverse tcp:18080 tcp:18080` 配合 `-PbackendBaseUrl=http://127.0.0.1:18080`。

Android debug 允许本地 HTTP；release 必须通过
`-PreleaseBackendBaseUrl=https://...` 注入 HTTPS 地址，否则 release 构建失败。

OCR/ASR 真实推理依赖和 SenseVoiceSmall 模型不进入 Git：

```powershell
.\scripts\fetch-ai-models.ps1
```

## 配置与安全

- 端口、服务 URL、超时、限流和模型参数统一配置在 `config/app.yaml`，代码不得硬编码。
- DeepSeek、OpenAI、Anthropic 等模型密钥只配置在 `ai-service` 环境中。
- `business-api` 与 `ai-service` 使用独立数据库账号和内部服务凭证。
- 不提交 `.env*`、`local.properties`、JWT 密钥、模型密钥、IDE 状态或构建产物。
- 接口、protobuf、数据表或流式事件变更时，同步更新规格文档和相关实现。
