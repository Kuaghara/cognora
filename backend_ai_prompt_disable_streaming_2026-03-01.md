# 后端AI提示词（回退流式，恢复稳定同步）

你正在维护 Spring Boot Kotlin 后端（`backen`）。
当前目标是：**优先稳定，先取消流式主链路**，确保前端同步接口成功率最高。

## 背景

前端已回退为同步调用：
- 助教：`POST /api/assistant/chat`
- 拍题判题：`POST /api/analyze/photo`

前端不再依赖 stream 接口。

## 任务目标

1. 保证以下同步接口稳定可用：
   - `/api/assistant/chat`
   - `/api/analyze/photo`
2. 降低超时和失败率（优先级高于新特性）。
3. 若你之前实现了 stream 接口：
   - 可以保留代码，但不要影响同步接口。
   - 不要在同步链路里依赖 stream 才能工作。

## 必做优化（按优先级）

### 1) DeepSeek 调用稳定性
- 适度放宽超时（建议）：
  - connect timeout: 10s
  - read timeout: 20~30s
  - request timeout: 20~30s
- 重试策略：仅对超时/5xx/429重试，最多 1~2 次。
- 避免阻塞线程池被耗尽（检查是否有不必要 `block()` 链式阻塞）。

### 2) 错误降级
- `AssistantService.chat` 失败时，返回可用 fallback 文案（当前项目已有）并保证 HTTP 200 + 业务 code 成功/可识别失败信息。
- `AnalyzeService.analyzePhoto` 失败时，返回明确错误信息，避免前端一直等待。

### 3) 鉴权一致性
- 保持与现有 `RequestAccessValidator` 一致，确保 session token 校验不会误拦截正常请求。

### 4) 观测性
- 打印结构化日志：requestId、userId、模型名、耗时、重试次数、错误类型。
- 区分：网络错误 / 模型超时 / 鉴权错误 / 参数错误。

## 验收标准

1. 助教同步接口连续 50 次调用无大规模超时（错误率 < 5%）。
2. 拍题同步接口可稳定返回判题结果。
3. 前端不依赖 stream 接口也可完整走通。

## 输出要求

请给出：
1. 修改文件列表
2. 关键参数变更（超时、重试）
3. 本地测试命令与结果
4. 仍存在的风险点
