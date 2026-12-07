# OCR / ASR 本地推理隔离边界

> 关联文档：[架构与 AI 工作流](../../../docs/02-architecture-and-ai-workflows.md) ｜ [Python 编码规范](../../../docs/05-python-coding-standard.md)

本包位于 `ai-service` 同进程内，负责 RapidOCR、MathOCR 与 FunASR（SenseVoiceSmall）的模型推理封装，不直接读配置、不直连数据库或 Redis、不下载模型权重。

## 隔离与保护硬规则

1. **协程入口限流（`executor.py`）**：OCR 与 ASR 分别配置独立 `asyncio.Semaphore`（并发 `1–2`）、最大排队数（`4`，超限直接返回 `RESOURCE_EXHAUSTED`）与排队等待超时（`5s`）。
2. **专用推理线程池与算子限额**：推理投递至专用 `ThreadPoolExecutor(max_workers=2, thread_name_prefix="inference")`，不共用默认线程池；显式限制 ONNX Runtime `intra_op_num_threads` 与 `torch.set_num_threads` 为 `min(cpu_count // 2, 4)`。
3. **持锁前二次校验**：工作线程获取适配器 `self._lock` 后，调用底层推理前必须再次核对截止时间与取消标记。
4. **输入保护**：图片体积 `<= 5 MB` 且最长边等比缩放 `<= 2048px`；音频体积 `<= 10 MB` 且时长 `<= 120s`，超限直接返回 `INVALID_ARGUMENT`。

## 错误码到 gRPC 状态映射

- `INVALID_ARGUMENT` → `INVALID_ARGUMENT`
- `UNAVAILABLE` → `UNAVAILABLE`
- `DEADLINE_EXCEEDED` → `DEADLINE_EXCEEDED`
- `CANCELLED` → `CANCELLED`
- `RESOURCE_EXHAUSTED` → `RESOURCE_EXHAUSTED`
- `INTERNAL` → `INTERNAL`
