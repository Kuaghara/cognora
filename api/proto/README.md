# 知间（Cognora）protobuf 契约说明

> 关联文档：[对外与内部接口及数据契约](../../docs/03-api-and-data-contracts.md) ｜ [干净重写执行计划](../../docs/07-refactor-execution-plan.md)

## 包与生成产物

- 唯一契约源目录：`cognora/v1/`（proto package：`cognora.v1`）。
- Go 生成模块：`github.com/Kuaghara/cognora/api/proto/gen/go`（包路径 `github.com/Kuaghara/cognora/api/proto/gen/go/cognora/v1;cognorav1`）。
- Python 本地包：`cognora-proto`（含 `*_pb2.py`、`*_pb2.pyi`、`*_pb2_grpc.py` 与 `cognora/py.typed`，由 `ai-service/pyproject.toml` 以 editable 方式引入）。

## 契约核心约束

1. **四组服务**：`HealthService`、`AssistantHarnessService`、`InferenceService`、`BusinessToolService`。
2. **内部鉴权**：使用 **mTLS + metadata 短期委托 JWT**，全面移除 `RunLease` 消息与租约字段。
3. **无状态 Assistant**：`AssistantHarnessService` 只保留无状态执行入口 `ExecuteTurn`（取代 `Chat`、`ResumeRun`、`ResolveTurn` 及会话 CRUD RPC）、`InterpretReport`、`GenerateRecommendations`、无状态 `QuickReaderChat`（移除 `SaveQuickReaderConversation`）与 `CorrectText`。
4. **无状态推理**：`InferenceService.PhotoJudgeRequest` 直接接收 Go 端从 Redis 读出的 `question_text`、`reference_answer`、`reference_analysis`，移除 `GetPhotoReference` 与 `RestorePhotoReference`。
5. **反向业务工具**：`BusinessToolService` 仅承接 3 个只读查询与 4 个低风险 `AUTO` 写工具（`plan_create`/`plan_delete_confirm` 收归 Go 本地单事务）。

## 校验与生成命令

```powershell
cd api/proto
buf lint
buf generate
cd gen/go
go mod tidy
go build ./...
```
