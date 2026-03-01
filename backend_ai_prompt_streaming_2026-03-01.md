# 后端AI提示词（流式输出改造）

你正在维护一个 Spring Boot Kotlin 项目（`backen`）。请实现“AI 输出流式化”，目标是让前端实时接收增量文本。

## 目标

实现两个新的 SSE 接口：

1. `POST /api/assistant/chat/stream`
2. `POST /api/analyze/photo/stream`

要求：
- 请求参数与原同步接口保持一致：
  - 助教：与 `POST /api/assistant/chat` 相同（`AssistantChatRequest`）
  - 拍题：与 `POST /api/analyze/photo` 相同（`PhotoAnalyzeRequest`）
- 继续复用现有鉴权：`X-Session-Token` + `RequestAccessValidator`。
- 返回 `Content-Type: text/event-stream`，UTF-8。
- 前端依赖 SSE 事件名：`delta` / `done` / `error`。

## SSE 协议（必须遵守）

### 1) 助教流式接口 `/api/assistant/chat/stream`

- 增量事件：
  - `event: delta`
  - `data: {"delta":"..."}`
- 完成事件：
  - `event: done`
  - `data: {"reply":"完整回复","fromFallback":false}`
- 错误事件：
  - `event: error`
  - `data: {"message":"错误信息"}`

### 2) 拍题流式接口 `/api/analyze/photo/stream`

- 增量事件：
  - `event: delta`
  - `data: {"delta":"..."}`
- 完成事件（建议直接返回最终判题结构）：
  - `event: done`
  - `data: {"isCorrect":true,"score":95,"errorType":"...","explanation":"...","knowledgeTags":["..."]}`
- 错误事件：
  - `event: error`
  - `data: {"message":"错误信息"}`

注意：每个事件后都要以空行结尾，并及时 flush。

## 实现建议

### 控制器层
- 在 `AssistantController` 增加 `chatStream()`。
- 在 `AnalyzeController` 增加 `analyzePhotoStream()`。
- 返回类型可选：
  - `SseEmitter`（推荐，简单稳定）
  - 或 `Flux<ServerSentEvent<String>>`

### 服务层
- 新增流式服务方法：
  - `AssistantService.chatStream(...)`
  - `AnalyzeService.analyzePhotoStream(...)`
- 最终 `done` 事件必须与原同步接口语义一致。

### DeepSeek 集成
- 当前 `DeepSeekClient` 只做非流式（`stream=false`）。
- 请新增流式调用方法，例如：
  - `fun chatTextStream(messages, onDelta: (String) -> Unit): DeepSeekCallResult`
- 将 DeepSeek 增量内容转发为 `delta` 事件。
- 若上游流失败，允许回退到现有同步 `chatTextWithMeta`，但仍要输出 `done`（`fromFallback=true`）或 `error`。

## 稳定性要求

1. 超时与取消
- 客户端断开时要停止上游流，释放资源。
- 复用现有 timeout/retry 策略，不要无限重试。

2. 鉴权一致性
- 与同步接口一致，所有 stream 接口必须先 `validateUserAccess`。

3. 可观测性
- 打印结构化日志：requestId、userId、eventCount、durationMs、fallback 标记、异常类型。

4. 兼容现有接口
- 原有同步接口保留，不破坏现有调用方。

## 测试要求

至少补充：
1. `AssistantController` 流式接口集成测试：
- 能收到 delta + done
- 鉴权失败时返回错误

2. `AnalyzeController` 流式接口集成测试：
- 能收到 delta + done 且 done 可反序列化为 `PhotoAnalyzeResponse`

3. DeepSeek stream 失败回退测试：
- 出错时能走 fallback，并最终输出 done 或 error

## 代码风格要求

- 代码与注释中文化，保持项目现有包结构。
- 不要引入破坏性重构，先最小可用落地。
- 先保证助教与拍题两个链路可跑，再考虑扩展到背诵流式。

## 交付物

请直接给出：
1. 修改文件清单
2. 关键代码片段
3. 本地测试命令与结果
4. 未完成项和风险
