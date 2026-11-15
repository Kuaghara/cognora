# CODEBUDDY.md

本文件为仓库协作代理提供入口。完整规则见根目录 `AGENTS.md`，目标设计见 `docs/spec/`。

## 目标架构

| 模块 | 角色 | 技术 |
|---|---|---|
| `business-api/` | 业务 API/BFF、OCR/ASR 编排、`business_db` | Go |
| `ai-service/` | Harness、LangGraph、OCR/ASR 模型推理、`ai_db` | Python + LangChain/LangGraph |
| `front/` | Android/iOS 客户端 | KMP + Compose + MVI |
| `api/proto/` | 内部 gRPC 契约 | protobuf |

客户端只访问 `business-api`；`business-api` 与 `ai-service` 使用 gRPC；`ai-service` 通过 BusinessTool gRPC 回调业务能力；两库使用独立 MySQL 实例。

## 当前基线

- `backen-ktor/`：旧 Kotlin/Ktor 后端，只作迁移参考。
- `inference/`：OCR/ASR POC，最终迁入 `ai-service/app/inference/`。
- `front/`：现有 KMP 代码，需迁移到 MVI + Koin + Navigation 2。

## 常用检查

```powershell
cd business-api
go test ./...
go vet ./...

cd ..\ai-service
uv run pytest
uv run ruff check .

cd ..\front
.\gradlew.bat :composeApp:testDebugUnitTest
```

## 编码前

- 阅读 `docs/spec/08-open-decisions.md` 和工作包相关文档。
- 确认 `FR/NFR/WP` 编号与验收条件。
- 涉及接口、protobuf、数据表或流事件时，先更新契约。
- 不把未实现的目标目录或能力描述成已完成。