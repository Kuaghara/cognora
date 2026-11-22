# ai-service

`ai-service` 是知间的 Python 3.12 AI 服务，负责 LangChain/LangGraph Harness、工具循环、OCR/ASR 推理和 `ai_db`/TTL Redis 状态：

- 读取仓库根目录 `config/app.yaml` 中的 `ai_service` 和 `shared`。
- 通过 `APP_PROFILE` 选择 `local` 或 `docker` profile。
- 启动标准 gRPC Health Service、AssistantHarnessService Ping 和 InferenceService Ping。
- 通过惰性 gRPC client 调用 business-api 的 BusinessToolService Ping。
- 通过 `zhijian-proto` 本地包引用 `api/proto/gen/python` 生成物。
- 启动轻量 HTTP 健康端点。
- 支持 SIGINT/SIGTERM 触发的优雅关闭。
- 不访问 `business_db`，不拥有业务数据。

## 配置

默认配置路径由代码根据仓库结构解析到根目录 `config/app.yaml`。例如：

```powershell
$env:APP_PROFILE = "local"
uv run python -m app.main
```

配置缺失、profile 不存在、监听地址非法、预算不一致或密钥未使用 `${ENV_VAR}` 引用时，进程会以非零状态退出并输出明确错误。Provider API Key、DSN、mTLS 证书路径和私钥路径不会在启动日志中打印；具体组件需要时才通过 `app.util.env.require_environment_variable` 解析。

## 健康检查

- gRPC：配置项 `ai_service.grpc_addr`，服务名为空字符串的标准 `grpc.health.v1.Health`。
- HTTP：配置项 `ai_service.health_addr`。
  - `/health/live`：进程存活；进入 shutdown 后返回 `503`。
  - `/health/ready`：依赖初始化完成且未进入 shutdown 时返回 `200`。
  - `/health`：与 readiness 相同。

容器健康检查执行：

```powershell
python -m app.health.check
```

## 本地验收

```powershell
cd ai-service
uv sync --extra inference
uv run python -m app.main
```

运行单元测试可只安装开发依赖：

```powershell
uv sync --dev
uv run pytest
uv run ruff check .
uv run ruff format --check .
```

`uv sync` 会安装 `../api/proto/gen/python` 的 editable 本地包，并维护 `uv.lock`。生成物升级后必须同步更新该锁文件。

## OCR / ASR 模型

RapidOCR 的 ONNX 模型随 `rapidocr-onnxruntime` 包提供。SenseVoiceSmall 必须在本地显式准备，运行时不会自动下载：

```powershell
cd D:\code\complection
.\scripts\fetch-ai-models.ps1
```

脚本把模型下载到 D 盘仓库的 `models/SenseVoiceSmall`。本地 profile 通过
`SENSEVOICE_MODEL_PATH` 指向该目录；Docker profile 使用 `/models/SenseVoiceSmall`
和只读 `./models` 卷。

## Docker

Docker build 需要仓库根目录作为构建上下文，以便带入 `api/proto/gen/python`：

```powershell
cd D:\code\complection
docker build -f ai-service/Dockerfile -t zhijian-ai-service .
docker run --rm `
  -v "${PWD}\config\app.yaml:/config/app.yaml:ro" `
  -e APP_PROFILE=docker `
  -p 9090:9090 -p 9091:9091 `
  zhijian-ai-service
```

容器不访问 `business_db`，也不包含任何模型权重或 Provider 凭据。模型通过只读卷挂载。
