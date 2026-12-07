# 知间 protobuf 契约

> 状态：M1-06 最小双向 gRPC scaffold  
> 范围：内部 gRPC Ping、生成代码依赖边界与本地联调入口  
> 上游依据：`docs/spec/04-api-data-contracts.md`、`docs/spec/11-implementation-plan.md`

## 当前内容

本目录只冻结 servicer 名称和最小连通能力，不包含未确认的业务字段：

- `zhijian.v1.HealthCheck`：通用健康检查，提供 `Check`。
- `zhijian.v1.AssistantHarnessService`：仅 `PingAssistantHarness`。
- `zhijian.v1.InferenceService`：仅 `PingInference`。
- `zhijian.v1.BusinessToolService`：仅 `PingBusinessTool`。

Assistant、Inference、Business Tool 的完整请求/响应、流式事件、状态机和工具 schema 尚未在本批实现。当前 Ping 只验证 Go/Python 两端能够使用同一套生成契约，不代表最终业务接口。

## 路径与包

所有 proto 文件位于 `zhijian/v1/`，proto package 统一为 `zhijian.v1`：

```text
api/proto/
├─ buf.yaml
├─ buf.gen.yaml
├─ README.md
├─ zhijian/v1/
└─ gen/
   ├─ go/
   └─ python/
```

## Go 生成模块

Go 生成物是独立 module：

```text
module github.com/Kuaghara/complection/api/proto/gen/go
```

`business-api/go.mod` 通过 `require + replace` 引用本地生成模块。生成后的 Go 包路径为：

```text
github.com/Kuaghara/complection/api/proto/gen/go/zhijian/v1
```

不要把这些 `.pb.go` 文件作为 `business-api` module 的内部代码直接复制使用。

## Python 生成包

Python 生成物位于 `api/proto/gen/python/`，并由同目录的 `pyproject.toml` 声明为本地包 `zhijian-proto`。`ai-service/pyproject.toml` 使用 `tool.uv.sources` 的本地 path dependency 安装它：

```text
zhijian-proto = { path = "../api/proto/gen/python", editable = true }
```

因此 `uv sync` 后，`ai-service` 可直接导入 `zhijian.v1.*`，无需临时修改 `PYTHONPATH`。Pytest 配置仍显式加入生成目录，便于在未安装 editable package 时定位契约。

## 校验与生成

在仓库根目录执行：

```powershell
cd api/proto
buf lint
buf generate
cd ../..
```

生成后分别验证：

```powershell
cd api/proto/gen/go
go test ./...

cd ../../../business-api
go test ./...
go vet ./...
go build ./cmd/business-api

cd ../ai-service
uv sync
uv run pytest
uv run ruff check .
uv run ruff format --check .
```

## M1-06 联调

开发环境使用明文 gRPC；生产接入点保留在 Go `grpc.DialOption` 和 Python channel 注入边界，后续替换为 mTLS、委托 JWT 与 Run Lease。

- `business-api` → `ai-service`：`AssistantHarnessService.PingAssistantHarness`、`InferenceService.PingInference`
- `ai-service` → `business-api`：`BusinessToolService.PingBusinessTool`
- 连接是惰性的。对端未启动时只让具体调用返回可诊断的 `UNAVAILABLE` / `DEADLINE_EXCEEDED`，不阻塞自身启动或 readiness。