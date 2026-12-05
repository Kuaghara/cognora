# ai-service（Cognora 无状态 AI 运行时）

> 关联文档：[Python 编码规范](../docs/05-python-coding-standard.md) ｜ [架构与 AI 工作流](../docs/02-architecture-and-ai-workflows.md) ｜ [执行计划](../docs/07-refactor-execution-plan.md)

## 服务职责

`ai-service` 是知间（Cognora）的 Python 3.12 **彻底无状态** AI 运行与推理服务：

- **不连接 MySQL，也不连接 Redis**（全部持久化与 TTL 状态由 Go `business-api` 维护）。
- 通过原生 **`grpc.aio.server()`** 暴露无状态 `AssistantHarnessService` 与 `InferenceService`；仅保留 mTLS + 短期委托 JWT 鉴权。
- 内部包含受信号量/有界队列/专用 `ThreadPoolExecutor(max_workers=2)` 隔离保护的本地 RapidOCR、MathOCR 与 FunASR（SenseVoiceSmall）推理适配器。
- LLM 层默认统一对接 DeepSeek V4.1-Flash（`deepseek-flash` + `reasoning_effort` + 按工作流显式 `thinking`），兼容 OpenAI-compatible 与 Anthropic Messages API。
- 需要查询业务上下文或执行 4 个低风险 `AUTO` 写工具时，通过 `BusinessToolService` 反向 gRPC 回调 `business-api`。

## 常用开发与检查命令

> 注：本服务已按 [执行计划](../docs/07-refactor-execution-plan.md) 完成无状态重写，全部静态检查与测试零白名单通过：

```powershell
cd ai-service
$env:APP_PROFILE = "local"
uv sync --dev --extra inference
uv run ruff check .
uv run ruff format --check .
uv run pyright
uv run python scripts/archcheck.py
uv run pytest
uv run python -m app.main
```

## 本地模型准备

本地仅通过只读卷挂载或环境变量引用模型，严禁运行期隐式下载或将权重提交到 Git：

```powershell
.\scripts\fetch-ai-models.ps1
```
