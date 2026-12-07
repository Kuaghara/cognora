# 知间接口与数据契约

> 文档版本：v0.3
> 状态：`DRAFT`
> 最后更新：2026-11-17
> 范围：对外 REST/SSE/WebSocket、内部 gRPC、统一错误、核心数据实体
> 约定：路径和字段在编码前冻结；带“目标”的条目属于本轮重构变更。

## 1. REST 通用规则

- Base URL：`/api`，请求和响应使用 UTF-8 JSON。
- 认证头：`Authorization: Bearer <JWT>`。
- JWT：access token 15 分钟；refresh token 30 天并轮换；支持注销当前设备和全部设备。
- 创建、更新、删除等业务写入接口统一使用 HTTP `Idempotency-Key` 头；同一用户、key 和请求体只产生一次业务结果。相同 key 不同请求体返回 `4092`；首次请求仍在执行时返回 `4093`。契约必须标注该头是否必需；`clientMessageId` 只负责消息去重，不能替代 HTTP 幂等键。
- 现状：多数接口仍接收 `userId` 查询参数或请求体字段。
- 目标：服务端从令牌解析用户身份；请求中的 `userId` 不得作为授权依据。
- 用户对外标识使用不可变 `publicId`，内部数据库 ID 不暴露给客户端。
- 空间模板对外名称和配置值使用中文，例如 `考研`、`四六级`、`自定义`。
- 成功响应统一为：

```json
{
  "code": 0,
  "message": "OK",
  "data": {},
  "requestId": "req-...",
  "timestamp": "2026-11-14T08:00:00Z"
}
```

- 失败响应仍使用同一信封，`data` 为 `null`。
- 业务错误由服务端统一映射，不返回 SQL、堆栈或第三方原始错误。
- 列表接口默认 `page=1`、`size=20`、`maxSize=100`。页码接口返回 `Page<T>`；消息历史和会话列表返回 `CursorPage<T>`。
- `Page<T>` 字段：`items`、`page`、`size`、`total`、`hasNext`。
- `CursorPage<T>` 字段：`items`、`hasNext`、`nextCursor`；游标不透明，客户端不能解析。
- 会话按 `(lastMessageAt, id)`、消息按 `(createdAt, id)` 稳定排序；`nextCursor` 必须包含相同 tie-breaker。
- 明确需要全部相关数据时，客户端仅在 `items` 非空且 `hasNext=true` 时继续拉取，并设置最大页数、超时和取消。

### 1.1 服务边界

- 客户端只访问 Go `business-api`；不直连 Python `ai-service`。
- `business-api → ai-service` 使用 `AssistantHarnessService` 与 `InferenceService` gRPC；模型推理只返回文本、置信度和结构化结果。
- `ai-service → business-api` 使用 `BusinessToolService` gRPC，不能直接访问 `business_db`。
- 对外 Assistant 流使用 SSE，由 `business-api` 把内部 `HarnessEvent` 转换为 SSE。
- `business_db` 与 `ai_db` 分别运行在独立 MySQL 实例，使用独立账号和迁移。
- 两库的逻辑关联只使用 ID，不建立跨库外键、跨库查询或分布式事务。

### 1.2 分页结构

页码分页：

```json
{
  "items": [],
  "page": 1,
  "size": 20,
  "total": 0,
  "hasNext": false
}
```

游标分页：

```json
{
  "items": [],
  "hasNext": false,
  "nextCursor": null
}
```

游标必须绑定 `(排序时间, id)` tie-breaker；空 `nextCursor` 与 `hasNext=false` 同时出现。

## 2. 错误码

| HTTP | `code` | 含义 |
|---|---:|---|
| 400 | 4000 | 参数或业务规则不合法 |
| 401 | 4010 | 未认证、令牌无效或凭据错误 |
| 401 | 4011 | refresh token 重放或家族已撤销 |
| 401 | 4012 | WebSocket ticket 无效、过期或已使用 |
| 403 | 4030 | 已认证但无权访问 |
| 404 | 4040 | 资源不存在 |
| 409 | 4091 | 无激活空间 |
| 409 | 4092 | 幂等键冲突或相同 key 的请求参数不一致 |
| 409 | 4093 | 相同幂等键或当前会话 Run 仍在执行 |
| 409 | 4094 | 判题会话或临时参考解过期、缺失或已完成；客户端应重新拍题 |
| 409 | 4095 | Run 状态不允许当前操作，或审批已处理 |
| 409 | 4096 | Run lease 过期、撤销或 generation 不匹配 |
| 409 | 4097 | 快捷 AI 临时会话不存在或已过期 |
| 409 | 4098 | 错题 ID 的 4 位分段已耗尽，需要迁移扩宽 |
| 422 | 4220 | AI 输出无法通过 schema 校验 |
| 429 | 4290 | 请求超过限流阈值 |
| 500 | 5000 | 未预期系统异常 |
| 502 | 5020 | AI/外部服务失败 |
| 504 | 5021 | 外部服务超时 |
| 503 | 5023 | 外部网络或服务不可用 |

## 3. 端点清单

### 3.1 认证

| 方法 | 路径 | 用途 | 认证 | 备注 |
|---|---|---|---|---|
| POST | `/api/auth/register` | 注册 | 否 | 返回 access/refresh token |
| POST | `/api/auth/login` | 登录 | 否 | 返回 access/refresh token |
| POST | `/api/auth/refresh` | 刷新 access token 并轮换 refresh token | 否 | refresh token 放在请求体，旋转后旧 token 失效 |
| POST | `/api/auth/logout` | 注销当前设备 | 是 | 撤销当前 refresh token |
| POST | `/api/auth/logout-all` | 注销全部设备 | 是 | 撤销该用户全部 refresh token |
| PATCH | `/api/auth/profile` | 更新资料/密码 | 是 | 身份取令牌；改密码后撤销全部 refresh token |
| POST | `/api/auth/ws-ticket` | 申请一次性 WebSocket ticket | 是 | Bearer JWT 换短期 ticket；单次使用 |

登录/注册返回 refresh token；注销当前设备提交该 refresh token，注销全部设备使用 access token。

### 3.2 学习空间

| 方法 | 路径 | 用途 | 认证 |
|---|---|---|---|
| GET | `/api/spaces` | 空间列表 | 是 |
| GET | `/api/spaces/current` | 当前激活空间 | 是 |
| GET | `/api/spaces/templates` | 模板列表 | 否 |
| POST | `/api/spaces` | 创建并激活空间 | 是 |
| PUT | `/api/spaces/{id}` | 更新空间 | 是 |
| DELETE | `/api/spaces/{id}` | 软删除空间 | 是 |
| POST | `/api/spaces/{id}/activate` | 激活空间 | 是 |
| DELETE | `/api/spaces/{id}/countdown` | 清空考试倒计时 | 是 |
| GET | `/api/spaces/{id}/assistant-persona` | 读取助教人设 | 是 |
| PUT | `/api/spaces/{id}/assistant-persona` | 更新助教人设 | 是 |
| GET | `/api/spaces/{id}/workspace-config` | 读取工作区配置 | 是 |
| PUT | `/api/spaces/{id}/workspace-config` | 更新副功能 | 是 |
| GET | `/api/spaces/{id}/feature-data/{featureCode}` | 读取小功能数据 | 是 |
| PUT | `/api/spaces/{id}/feature-data/{featureCode}` | 写入小功能数据 | 是 |
| DELETE | `/api/spaces/{id}/feature-data/{featureCode}` | 删除小功能数据 | 是 |
| GET | `/api/spaces/{id}/curated-content` | 精选资料 | 是 |

### 3.3 学习计划

| 方法 | 路径 | 用途 | 认证 |
|---|---|---|---|
| GET | `/api/plans/week?weekStart=yyyy-MM-dd` | 周计划对象 | 是 |
| POST | `/api/plans` | 创建计划 | 是 |
| PATCH | `/api/plans/{planPublicId}` | 增量更新计划 | 是 |
| DELETE | `/api/plans/{planPublicId}` | 删除计划 | 是 |
| PATCH | `/api/plans/tasks/{taskPublicId}` | 更新单个任务完成状态；`planPublicId` 可省略，省略时服务端在当前激活空间内唯一解析 | 是 |
| DELETE | `/api/plans/{planPublicId}/tasks/{taskPublicId}` | 删除单个任务，不删除所属计划 | 是 |


### 3.4 拍照解题、可选判题与背诵

| 方法 | 路径 | 用途 | 认证 |
|---|---|---|---|
| POST | `/api/analyze/photo/question` | 上传题目图片，OCR 并返回 AI 解题结果与可选判题会话 | 是 |
| POST | `/api/analyze/photo/question/stream` | 题目识别、求解和单步完成流式反馈 | 是 |
| POST | `/api/analyze/photo/answer` | 可选第二步：上传解答图片并与临时参考解比较 | 是 |
| POST | `/api/analyze/photo/answer/stream` | 可选第二步：解答识别/评估流式反馈 | 是 |
| WS | `/api/analyze/recite/stream` | 背诵音频上传与 ASR 部分结果，结束时返回 `reciteSessionId` | 是 |
| POST | `/api/analyze/recite/{reciteSessionId}/result/stream` | SSE 返回最终比对、缺失词和建议 | 是 |

### 3.5 背诵文章与错题本

| 方法 | 路径 | 用途 | 认证 |
|---|---|---|---|
| GET | `/api/recite/articles` | 文章列表 | 是 |
| POST | `/api/recite/articles` | 创建文章或从资料创建 | 是 |
| PUT | `/api/recite/articles/{id}` | 更新文章 | 是 |
| DELETE | `/api/recite/articles/{id}` | 删除文章 | 是 |
| POST | `/api/recite/articles/{id}/checks` | 创建一次持久化背诵检查会话 | 是 |
| POST | `/api/recite/checks/{sessionId}/transcript` | 提交端侧 ASR 最终文本，供服务端确定性比对 | 是 |
| POST | `/api/recite/checks/{sessionId}/finish` | 完成比对并返回未确认结果 | 是 |
| POST | `/api/recite/checks/{sessionId}/confirm` | 幂等确认结果并写入背诵记录 | 是 |
| POST | `/api/recite/checks/{sessionId}/cancel` | 取消未确认检查 | 是 |
| GET | `/api/wrongbook` | 错题列表 | 是 |
| POST | `/api/wrongbook` | 手工新增错题 | 是 |
| POST | `/api/wrongbook/photo/add` | 从拍照结果加入错题 | 是 |
| POST | `/api/wrongbook/recite/add` | 用户确认后加入背诵错题 | 是 |
| POST | `/api/wrongbook/cleanup` | 对 OCR 来源题干执行端侧优先纠错，超时走服务端 Harness | 是 |
| PATCH | `/api/wrongbook/{wrongBookPublicId}` | 更新错题 | 是 |
| DELETE | `/api/wrongbook/{wrongBookPublicId}` | 删除错题 | 是 |

### 3.6 推荐与知识点

| 方法 | 路径 | 用途 | 认证 |
|---|---|---|---|
| GET | `/api/recommendations` | 推荐列表 | 是 |
| POST | `/api/recommendations/generate` | 生成推荐 | 是 |
| DELETE | `/api/recommendations/{id}` | 删除推荐 | 是 |
| GET | `/api/knowledge-tags` | 知识点列表 | 是 |
推荐生成规则：

- `/api/recommendations/generate` 单次最多生成 5 条。
- 每个空间最多保留 50 条，超出时清理低优先级记录。
- `/api/recommendations/generate` 是写操作，必须带 `Idempotency-Key`；相同 key 和相同参数返回同一组，不重复调用 AI。
- 独立 HTTP 入口与 Harness 的 `recommendation_generate` 工具必须复用同一个生成器；工具不能调用 HTTP 入口形成嵌套流程。
- `priority` 取值 1–5，5 为最高。清理顺序固定为 `priority ASC, created_at ASC, id ASC`；清理与新增在同一事务内完成。

### 3.7 AI 助学团与周报

> 助学团对外只走 `business-api` REST/SSE；`business-api` 再通过 gRPC 调用 [`07-langchain-harness-workflow.md`](07-langchain-harness-workflow.md) 中的 `AssistantHarnessService`。`/assistant/history`、`/assistant/chat*` 标记为 legacy，不进入最终契约。

| 方法 | 路径 | 用途 | 认证 |
|---|---|---|---|
| GET | `/api/assistant/conversations` | 会话列表，按 `lastMessageAt` 排序 | 是 |
| POST | `/api/assistant/conversations` | 创建会话 | 是 |
| GET | `/api/assistant/conversations/{id}` | 读取会话状态、`activeRunId` 和最近 Run 摘要 | 是 |
| GET | `/api/assistant/conversations/{id}/messages` | 游标分页读取消息 | 是 |
| PATCH | `/api/assistant/conversations/{id}` | 重命名会话 | 是 |
| DELETE | `/api/assistant/conversations/{id}` | 删除会话 | 是 |
| POST | `/api/assistant/conversations/{id}/messages/stream` | 新问题或回答 `WAITING_INPUT`，通过 SSE 接收事件 | 是 |
| POST | `/api/assistant/conversations/{id}/runs/{runId}/approval` | 对 `WAITING_APPROVAL` Run 明确批准或拒绝，返回 SSE | 是 |
| GET | `/api/reports/weekly` | 近 7 天周报 | 是 |
| POST | `/api/reports/weekly/interpret/stream` | 周报 AI 解读 SSE；由 business-api 调用 Harness | 是 |
| POST | `/api/ai/feature-text/stream` | 学习总结/专属评语等一次性文本生成 SSE；不创建正式 Assistant 会话 | 是 |

消息流幂等：客户端为每次用户消息生成 `clientMessageId`，同一会话内唯一；该字段为必填，只允许 1–128 个字母、数字、点、下划线和中划线。缺失或非法值直接返回 `4000` 请求错误，不会进入 Run。运行中重复提交返回 `RUNNING_CONFLICT`；`WAITING_INPUT/WAITING_APPROVAL` 重复提交返回原等待提示；终态重复提交重放原回答，不再次调用模型。HTTP `Idempotency-Key` 与 `clientMessageId` 相互独立，两者都必须存在。

Assistant 会话时间戳统一为 UTC：`createdAt`、`updatedAt`、`lastMessageAt` 均以 `Z` 结尾的 UTC ISO-8601 字符串返回。

高风险工具审批：用户批准 `plan_generate` 或 `plan_delete_preview` 后，business-api 在 `business_db` 创建一次性 approval grant。ai-service 执行 `plan_create` / `plan_delete_confirm` 时必须携带对应 sequence；business-api 校验工具名、参数哈希、过期时间和消费状态后原子消费 grant。

### 3.8 资料阅读（部分 TARGET，部分 DEFERRED）

| 方法 | 路径 | 用途 | 认证 |
|---|---|---|---|
| GET | `/api/reading/official-materials?spaceId=` | 官方资料列表 | 是 |
| POST | `/api/reading/materials/import` | 导入文字资料并创建解析任务 | 是 |
| GET | `/api/reading/materials?page=1&size=20` | 资料列表与解析状态，返回统一页码分页 | 是 |
| GET | `/api/reading/materials/{id}` | 资料元数据 | 是 |
| GET | `/api/reading/materials/{id}/content` | 分页/分章节读取正文 | 是 |
| DELETE | `/api/reading/materials/{id}` | 硬删除用户导入资料 | 是 |
| PUT | `/api/reading/materials/{id}/progress` | 保存阅读进度 | 是 |
| GET/POST | `/api/reading/materials/{id}/annotations` | 读取/创建书签和高亮 | 是 |
| PATCH/DELETE | `/api/reading/annotations/{annotationId}` | 更新/删除批注 | 是 |
| POST | `/api/reading/materials/{id}/chat/stream` | 基于资料的 AI 流式问答（本轮 DEFERRED） | 是 |
| POST | `/api/reading/materials/{id}/quick-ai/stream` | 阅读器内快捷 AI 流式问答，不要求创建完整会话 | 是 |
| POST | `/api/reading/quick-ai/{quickSessionId}/save-to-assistant` | 将快捷 AI 临时会话显式保存为正式 Assistant 会话 | 是 |

所有路径按 JWT 用户和学习空间隔离。资料列表统一使用 `items/page/size/total/hasNext` 页码分页；最小只读正文、前后各一段邻接文本、阅读进度写入和快捷 AI 已实现；资料导入、解析、删除、批注和全文搜索仍为 `DEFERRED`。官方资料由 `space_curated_content` 幂等物化为 `reading_materials/reading_sections`。AI 问答必须通过 `business-api` 调用 `ai-service` 的 `QuickReaderChat` Harness；选中文本必须能在指定 anchor 的章节正文中精确匹配，前后段落由 `business-api` 装配，不信任客户端提交的邻接上下文；临时上下文按 `quickSessionId` 保存在 `ai-redis`，TTL 15 分钟。

## 4. 关键请求与响应

### 4.1 注册/登录

```json
{ "username": "demo", "password": "demo123", "displayName": "Demo", "grade": "考研", "deviceId": "android-uuid" }
```

响应：

```json
{
  "accessToken": "<JWT>",
  "refreshToken": "<refresh-token>",
  "accessTokenExpiresIn": 900,
  "user": {
    "publicId": "01JY...",
    "username": "demo",
    "displayName": "Demo",
    "avatarKey": "book",
    "grade": "考研"
  }
}
```

登录/注册响应返回 access/refresh token；客户端按 `deviceId` 安全保存 refresh token，并统一注入 `Authorization: Bearer <access-token>`，不保存明文密码。refresh token 轮换后旧 token 必须失效。

刷新请求：`{ "refreshToken": "...", "deviceId": "android-uuid" }`。刷新响应返回新的 access/refresh token 对；旧 refresh token 立即失效。

刷新规则：

- 同一设备刷新串行化；并发刷新只有一次成功，其余返回 `4011`。
- 已轮换 refresh token 再次出现视为重放，撤销整个 `family_id`，该设备后续刷新全部失效。
- 注销当前设备只撤销对应 family；注销全部设备撤销该用户全部 family。
- access token 仍按短 TTL 自然过期，注销不会即时让已签发 access token 失效。

### 4.2 周计划

响应 `data` 必须是对象：

```json
{
  "weekStart": "2026-11-10",
  "weekEnd": "2026-11-16",
  "tasks": []
}
```

### 4.3 拍照解题与可选判题

题目阶段上传图片，使用 `multipart/form-data`；创建记录必须带 `Idempotency-Key`：

```text
POST /api/analyze/photo/question
file=<题目图片>
```

响应 `data` 同时返回单步解题结果和可选判题会话：

```json
{
  "mode": "SOLVE",
  "problemRecordId": "pr_...",
  "judgeSessionId": "pj_...",
  "questionText": "求 1+1",
  "solution": {
    "answer": "2",
    "analysis": "1+1=2",
    "knowledgeTags": ["加法"]
  },
  "expiresAt": "2026-11-15T08:30:00Z",
  "resultSource": "SERVER_AI"
}
```

只拍题目时流程到此完成，`problem_records` 保存一条 `mode=SOLVE`、`isCorrect=null` 的记录。用户可以选择在 `judgeSessionId` 有效期内追加解答图片，追加判题时复用该 `problemRecordId` 并更新为 `mode=JUDGE`，不新增重复记录：

```text
POST /api/analyze/photo/answer
judgeSessionId=pj_...
file=<解答图片>
```

可选判题请求同样必须带 `Idempotency-Key`；响应 `data`：

```json
{
  "mode": "JUDGE",
  "problemRecordId": "pr_...",
  "isCorrect": true,
  "score": 100,
  "errorType": "NONE",
  "explanation": "计算正确",
  "analysis": "计算正确",
  "knowledgeTags": ["加法"],
  "resultSource": "SERVER_AI"
}
```

AI 推导的临时参考解只在判题会话中保留，不写入 `problem_records`，也不返回可长期保存的 `standardAnswer`。单步解题返回的 `solution` 是本次解题结果，不参与后续判题的持久化标准答案。PhotoSolve 的幂等快照只保存关联元数据，不保存 `answer`、`analysis` 或参考答案；重复请求会从 ai-service 的 TTL reference 重新读取，RULE 结果则确定性重算。参考解已过期或缺失时返回 `4094`，客户端需要重新拍题。

两次请求是两条独立 SSE，第二条不是第一条流的延续：

| 请求 | 幂等键 | 结果 |
|---|---|---|
| 题目解题 | `photo-q:{clientRequestId}` | 独立的 `meta → progress → delta* → final → done` 流 |
| 追加判题 | `photo-a:{judgeSessionId}:{clientRequestId}` | 新的独立 SSE 流 |

判题状态：

| 场景 | 行为 |
|---|---|
| 同一判题幂等键重复提交 | 返回第一次判题结果 |
| `judgeSessionId` 不存在、过期或已完成 | 返回 `4094` |
| 同一会话正在判题时并发提交 | 返回 `4093` |
| 已完成判题后换新 key 再提交 | 返回 `4094` |
| 只拍题目，不上传解答 | 题目流结束后直接完成，不等待下一次请求 |

`photo_judge_sessions.status` 固定为 `SOLVING → SOLVED → JUDGING → COMPLETED`；`SOLVING/SOLVED/JUDGING` 可转 `FAILED`，未完成的 `SOLVING/SOLVED/JUDGING` 到期转 `EXPIRED`。只拍题目时 `problem_records` 已完成，但判题会话保持 `SOLVED` 到 TTL 或追加解答，不得提前标记 `COMPLETED`。

`judgeSessionId` 无效时第一条 `SOLVE` 记录仍保留；用户需要重新拍题生成新的临时会话。

### 4.4 背诵检查

```json
{
  "accuracy": 92.5,
  "missingWords": [],
  "wrongWords": ["示例"],
  "lowConfidenceWords": [],
  "suggestion": "注意固定搭配",
  "lowAccuracy": false,
  "comparisonVersion": "phoneme-v1",
  "suggestionSource": "HYBRID",
  "suggestedActions": [
    { "type": "ADD_TO_WRONGBOOK", "label": "加入错题本" },
    { "type": "GENERATE_RECOMMENDATION", "label": "生成推荐" }
  ]
}
```

`lowAccuracy` 与错题建议统一使用 `accuracy < 90`。低准确率不自动写入错题本，必须由用户确认。`85 <= accuracy < 95` 才调用 `ReciteReview`；`suggestionSource` 取 `RULE`、`SERVER_AI` 或 `HYBRID`。

### 4.5 助学团会话与消息

创建会话：

```http
POST /api/assistant/conversations
```

```json
{
  "spaceId": "space_01",
  "title": null
}
```

会话对象 `data`：

```json
{
  "id": "conv_01",
  "spaceId": "space_01",
  "title": "考研复习计划",
  "state": "IDLE",
  "activeRunId": null,
  "lastMessageAt": "2026-11-17T08:00:00Z"
}
```

会话状态是派生值：`IDLE`、`RUNNING`、`WAITING_INPUT`、`WAITING_APPROVAL`、`RECOVERABLE`、`RECOVERING`。权威状态在 Run，会话只保存 `activeRunId` 指针。

发送新消息或回答 `WAITING_INPUT`：

```http
POST /api/assistant/conversations/conv_01/messages/stream
Idempotency-Key: assistant-msg-001
Content-Type: application/json
```

```json
{
  "content": "帮我制定明天的复习计划",
  "clientMessageId": "msg_client_01"
}
```

正常完成时 `final.result`：

```json
{
  "conversationId": "conv_01",
  "runId": "run_01",
  "reply": "计划已创建。",
  "source": "SERVER_AI",
  "toolCalls": []
}
```

需要补充输入时，当前 SSE 以 `input_required` 终止，Run 进入 `WAITING_INPUT`：

```json
{
  "event": "input_required",
  "requestId": "req-1",
  "runId": "run_01",
  "stateVersion": 7,
  "seq": 8,
  "timestamp": "2026-11-17T08:00:10Z",
  "result": {
    "kind": "INPUT",
    "prompt": "你想生成几天的学习计划？",
    "expiresAt": "2026-11-17T08:30:10Z"
  }
}
```

下一次普通用户消息复用同一 `runId`，从检查点继续，不创建新会话 Run。

危险操作进入 `WAITING_APPROVAL`，客户端只允许通过独立审批接口提交结构化决定：

```http
POST /api/assistant/conversations/conv_01/runs/run_01/approval
Idempotency-Key: approval-run-01
Content-Type: application/json
```

```json
{
  "decision": "APPROVE",
  "sequenceNo": 1
}
```

审批接口返回同一 SSE 契约，继续该 Run。拒绝时返回 `REJECT`，服务端不执行冻结的工具调用。
### 4.6 推荐生成

请求：

```json
{
  "knowledgeTags": ["线性代数", "矩阵"],
  "count": 5,
  "source": "AI"
}
```

`Idempotency-Key: recommend-001` 放在请求头。响应 `data.items` 中每道题必须包含由同一次模型调用生成的标签：

```json
{
  "items": [
    {
      "question": "求矩阵 A 的特征值",
      "answerText": "...",
      "knowledgeTags": ["线性代数", "矩阵", "特征值"],
      "reason": "针对近期高频错误知识点",
      "priority": 3
    }
  ],
  "source": "AI",
  "deduplicatedCount": 0
}
```

请求知识点标签 1–10 个；每道生成题目的 `knowledgeTags` 必须非空、去重，限制为 1–8 个。`recommendation_generate` 工具复用同一 DTO 和生成器。用户明确要求生成时，生成成功后由 `business-api` 直接写入推荐列表；重复点击使用同一 `Idempotency-Key`，只有用户主动“再生成一组”才创建新 key。

### 4.7 会话历史分页

```http
GET /api/assistant/conversations/{id}/messages?before=<cursor>&limit=50
Authorization: Bearer <access-token>
```

- `limit` 默认 20、最大 100；`before` 是上一页返回的不透明游标。
- 响应 `data` 为 `CursorPage<Message>`，按 `(createdAt, id)` 倒序稳定排序。
- `items` 为空或 `hasNext=false` 时停止翻页；需要全量历史时设置最大页数、超时和取消。

### 4.8 周报解读流

```http
POST /api/reports/weekly/interpret/stream
Authorization: Bearer <access-token>
Content-Type: application/json
```

```json
{
  "weekStart": "2026-11-10"
}
```

- `business-api` 先计算近 7 天聚合统计，再通过 `AssistantHarnessService.InterpretReport` 调用 Harness。
- 该 Harness 路径不注册工具、不查询数据库，只消费聚合结果，返回结构化解读和建议。
- 对外使用 SSE，事件为 `start → stage* → delta* → final → done/error/cancelled`；`final` 不是终态。

### 4.9 OCR 题干纠错

```http
POST /api/wrongbook/cleanup
Authorization: Bearer <access-token>
Content-Type: application/json
```

```json
{
  "rawText": "已知 x~2+1，求值",
  "sourceRecordId": "pr_...",
  "textKind": "QUESTION"
}
```

```json
{
  "rawText": "已知 x~2+1，求值",
  "correctedText": "已知 x²+1，求值",
  "corrections": [
    { "from": "x~2", "to": "x²", "type": "FORMAT" }
  ],
  "confidence": 0.94,
  "correctionSource": "EDGE_MODEL",
  "autoApplied": true,
  "needsConfirmation": false
}
```

- 只处理 OCR 来源的题目；手工输入文本不进入自动纠错。
- 端侧模型优先；端侧超时或不可用时，`business-api` 调用 `AssistantHarnessService.CorrectText` 的服务端快速路径。
- `ai-service` 只返回纠错候选、置信度和来源，不决定是否自动保存；`business-api` 根据 `confidence >= 0.90`、纠错类型和风险规则计算 `autoApplied`。
- 自动保存要求 `confidence >= 0.90` 且仅涉及错别字、标点或确定性格式规范化；数字、运算符和公式结构不得被模型自由改写，只允许确定性格式规范化，例如 `x~2 → x²`。
- 原始文本、纠错文本、来源和置信度必须保留；低置信度或语义风险较高时返回 `needsConfirmation=true`。
- 客户端在题目区域显示局部“正在纠正识别文本”动画，不使用全屏 Loading；离开页面时取消请求。

### 4.10 阅读器快捷 AI 流

```http
POST /api/reading/materials/{materialId}/quick-ai/stream
Authorization: Bearer <access-token>
Content-Type: application/json
```

```json
{
  "selectedText": "被选中的原文",
  "anchor": "sec_03:p12:120-180",
  "action": "EXPLAIN",
  "question": "这段是什么意思？",
  "clientRequestId": "reader-quick-001",
  "quickSessionId": null
}
```

```json
{
  "quickSessionId": "qr_...",
  "reply": "这段内容的意思是……",
  "citations": [
    {
      "sectionId": "sec_03",
      "pageNo": 12,
      "anchor": "sec_03:p12:120-180"
    }
  ],
  "source": "SERVER_AI",
  "actions": [
    { "type": "SAVE_TO_ASSISTANT", "label": "保存为对话" }
  ]
}
```

- `action` 取值：`EXPLAIN`、`SUMMARY`、`TRANSLATE`、`EXTRACT_POINTS`、`CREATE_RECITATION`、`CUSTOM`。
- 只加载当前资料标题、选中文本、当前页码/章节和前后各一段邻接文本；不加载全文、其他资料或历史 Assistant 会话。
- 不注册业务工具，不创建完整 Assistant 会话；只有用户点击“保存为对话”后才显式创建会话。
- 首次请求 `quickSessionId` 为空；服务端通过 `start.resourceId` 或 `final.result.quickSessionId` 返回临时会话 ID，后续追问必须携带同一 ID；无效或过期返回 `4097`。
- `ai-redis` 保存 `quick_reader:{quickSessionId}` 临时上下文和消息，TTL 15 分钟；不写入正式会话表。关闭浮窗只取消当前请求；TTL 内重新打开可继续追问，TTL 到期后不可继续。
- 对外 SSE 事件沿用 `start → stage* → delta* → final → done/error/cancelled`；关闭浮窗必须取消请求。
- “保存为对话”调用 `POST /api/reading/quick-ai/{quickSessionId}/save-to-assistant`，请求体为 `{"title":null}`，成功返回 `{"conversationId":"conv_..."}`；`source_quick_session_id` 持久化保存映射，重复保存始终返回同一会话。若映射不存在且临时上下文已过期，返回 `4097`。
- 客户端使用选区浮层和可最小化的小浮窗，不跳转路由，不使用全屏 Loading。

### 4.11 WebSocket Ticket

```http
POST /api/auth/ws-ticket
Authorization: Bearer <access-token>
Content-Type: application/json
```

```json
{
  "purpose": "RECITE",
  "resourceId": "recite_01"
}
```

响应：

```json
{
  "ticket": "<opaque-one-time-ticket>",
  "expiresAt": "2026-11-16T10:01:00Z"
}
```

- ticket 默认 TTL 60 秒、单次使用，绑定用户、空间、用途和资源。
- 客户端使用 `Authorization: Bearer <ws-ticket>` 完成 WebSocket 握手；ticket 不允许放入 URL、query 或持久化存储。
- 服务端只保存 ticket 哈希；已使用、过期或用户不匹配返回 `4012`。

### 4.12 Assistant Run 等待与审批

Run 状态机以 `assistant_runs.status` 为唯一权威源：

```text
RUNNING → WAITING_INPUT → RUNNING
RUNNING → WAITING_APPROVAL → RUNNING
RUNNING → INTERRUPTED → RECOVERING → RUNNING / FAILED
RUNNING → COMPLETED / CANCELLED / FAILED
WAITING_INPUT / WAITING_APPROVAL → EXPIRED
```

会话状态由 `activeRunId` 和对应 Run 状态派生，不单独维护第二份状态：

```text
IDLE              没有 active Run
RUNNING           active Run = RUNNING
WAITING_INPUT     active Run = WAITING_INPUT
WAITING_APPROVAL  active Run = WAITING_APPROVAL
RECOVERABLE       active Run = INTERRUPTED
RECOVERING        active Run = RECOVERING
```

普通补充信息使用 `WAITING_INPUT`：

- 当前 SSE 以 `input_required(kind=INPUT)` 终止，不发送 `done`；Run 不是终态。
- 下一次普通用户消息必须先由 `business-api` 调用 `ResolveTurn`，确认当前会话仍处于 `WAITING_INPUT`。
- `ai-service` 复用同一 `runId`、加载 `checkpoint_json`，由 `business-api` 签发新的 Lease generation 后继续执行。
- 不创建 `pending_actions` 记录，也不向用户暴露额外确认凭证。

危险操作使用 `WAITING_APPROVAL`：

- ToolExecutor 冻结已校验的工具名、参数、资源归属、`argsHash` 和幂等键；`business-api` 将冻结动作写入内部 `pending_actions`，以 `(run_id, sequence_no)` 关联，同一 Run 同一时刻最多一个 `PENDING` 记录。
- 当前 SSE 以 `input_required(kind=APPROVAL)` 终止，并携带安全 preview、`expiresAt`、`sequenceNo` 和允许动作 `APPROVE/REJECT`；`sequenceNo` 只是同一 Run 内的审批序号，不是审批凭证。
- 只有审批接口允许改变审批状态：

```http
POST /api/assistant/conversations/{conversationId}/runs/{runId}/approval
Authorization: Bearer <access-token>
Idempotency-Key: <approval-request-key>
Content-Type: application/json
```

```json
{
  "decision": "APPROVE",
  "sequenceNo": 1
}
```

- 审批入口必须先调用 `ResolveTurn(input_kind=APPROVAL, run_id, sequence_no)`，取得当前 `stateVersion` 和 `lease_generation`，再锁定 `pending_actions`。
- `APPROVE`：`business-api` 按 `runId + sequenceNo` 原子锁定当前 `PENDING` 记录，执行冻结动作，成功后调用 `ResumeRun(APPROVED, toolResult)`。
- `REJECT`：`business-api` 按 `runId + sequenceNo` 将内部记录标记为 `REJECTED`，调用 `ResumeRun(REJECTED)`；助手结束当前操作并正常回复。
- 普通聊天文本不能批准 `WAITING_APPROVAL`；模型不能确认、拒绝或消费内部审批记录。
- `runId` 是公开的运行标识，但不是审批凭证；服务端仍需验证 JWT 用户、空间、会话、Run 状态和 Lease generation。
- `pending_actions` 仅内部使用，不提供独立审批 ID 或确认 Token。其状态为 `PENDING → EXECUTING → CONSUMED/FAILED`，或 `PENDING → REJECTED/EXPIRED`。
- 跨库一致性采用可重试设计：先创建内部审批检查点，再转 Run 到 `WAITING_APPROVAL`；若后续 `ResumeRun` 失败，已 `CONSUMED` 的 `result_json` 可重复用于恢复，不得再次执行业务动作。
- 同一 `runId` 的重复批准返回已保存结果，不重新执行；审批已拒绝或过期的重复请求返回 `4095`。

并发与幂等：

- 同一会话只允许一个 `active_run_id`。同一会话消息到达时先通过 `ResolveTurn` 判断状态。
- 若 `active_run_id` 指向终止 Run 或不存在，`ResolveTurn` 必须在会话锁内清空指针并记录修复审计，再按 `IDLE` 处理。
- `COMPLETED`、`CANCELLED`、`FAILED`、`EXPIRED` 都必须在同一事务中清空 `active_run_id`、写入 `last_run_id`，会话回落 `IDLE`。
- `INTERRUPTED` 允许首条消息触发恢复：`ResolveTurn → TURN_RECOVER_INTERRUPTED → ResumeRun(RESUME_RECOVERY)`；只有 `RECOVERING` 正在恢复时才返回并发冲突。
- `RUNNING` 或 `RECOVERING` 时不允许普通并发请求，返回 `4093`。
- `WAITING_APPROVAL` 时普通消息不产生副作用，返回当前 `input_required`。
- `4095` 表示 Run 状态不允许当前操作或审批已经处理；`4096` 表示 Lease、generation 或 fencing 失败。

### 4.13 手工新增错题

```http
POST /api/wrongbook
Authorization: Bearer <access-token>
Idempotency-Key: wrongbook-manual-001
Content-Type: application/json
```

```json
{
  "questionText": "求矩阵 A 的特征值",
  "wrongAnswer": "只计算了特征向量",
  "correctAnswer": "特征值为 1 和 3",
  "knowledgeTag": "线性代数",
  "priority": 4
}
```

响应 `data` 为 `WrongBookEntry`：

```json
{
  "publicId": "0012_0013",
  "itemId": "manual_...",
  "knowledgeTag": "线性代数",
  "source": "MANUAL",
  "sourceRecordId": "manual_...",
  "questionText": "求矩阵 A 的特征值",
  "wrongAnswer": "只计算了特征向量",
  "correctAnswer": "特征值为 1 和 3",
  "note": "",
  "priority": 4,
  "errorCount": 1,
  "createdAt": "2026-11-22T02:00:00Z",
  "updatedAt": "2026-11-22T02:00:00Z"
}
```

- `questionText` 必填，长度为 1–100000 个字符；`wrongAnswer`、`correctAnswer` 可空，最长 100000 个字符。
- `knowledgeTag` 为空时使用“未分类”，最长 128 个字符；`priority` 默认 3、范围 1–5。
- 用户身份取自 Bearer JWT，空间取自该用户当前激活空间；不接受客户端传入 `userId` 或 `spaceId`。
- 写操作必须带 `Idempotency-Key`；同 key 和同参数只返回第一次创建结果。
- `publicId` 固定由内部 `user_id` 和 `wrong_book.id` 按十进制左补零到 4 位后拼接，例如 `user_id=12, wrong_book.id=13 → 0012_0013`。两个分段都必须位于 `0..9999`，任一分段超界时拒绝写入并返回 `4098`；数据库以 `uk_wrong_public_id` 唯一约束和严格格式检查兜底。

## 5. 流式契约：SSE 与 gRPC

### 5.1 帧格式

```text
event: delta
data: {"event":"delta","requestId":"req-1","seq":1,"timestamp":"2026-11-15T08:00:00Z","field":"explanation","delta":"文本"}
```

- 每个事件一行 `event:`，一行单行 JSON `data:`，以空行结束。
- 数据中的换行必须压平为空格。
- 客户端断开后服务端必须停止继续生成和写入。
- SSE 每 15 秒发送 `heartbeat`，45 秒无事件客户端重连；WebSocket 使用标准 Ping/Pong（25 秒 Ping，45 秒无 Pong 关闭），心跳帧不进入 AI 上下文。
- SSE 不使用 REST 信封；每个事件的 `data` 必须包含 `event`、`requestId`、`seq`、`timestamp`。
- 每条流只能有且仅有一个终态。Photo/recite 的终态为 `done`、`error` 或 `cancelled`；Assistant 额外允许 `input_required` 作为当前 HTTP 流终态，但对应 Run 仍在等待，不是 Run 终态。`final` 只承载结构化结果，不是终态。终态后不得再发送事件。

### 5.2 photo SSE、recite WebSocket + SSE

```mermaid
sequenceDiagram
    participant C as Client
    participant S as Server
    C->>S: POST /api/analyze/photo/question/stream
    S-->>C: meta
    S-->>C: progress
    S-->>C: delta* (solution/explanation)
    S-->>C: final(SOLVE result)
    S-->>C: done
    opt 用户追加解答
        C->>S: POST /api/analyze/photo/answer/stream
        S-->>C: meta
        S-->>C: progress
        S-->>C: delta* (judge analysis)
        S-->>C: final(JUDGE result)
        S-->>C: done
    end
```

背诵音频和 ASR 部分结果通过 WebSocket 传输；音频结束后返回 `reciteSessionId`，客户端再通过 SSE `POST /api/analyze/recite/{reciteSessionId}/result/stream` 获取最终比对和建议。

| 事件 | `data` 关键字段 | 说明 |
|---|---|---|
| `meta` | `event`、`requestId`、`seq`、`timestamp`、`module` | 建立流上下文 |
| `progress` | `event`、`requestId`、`seq`、`timestamp`、`stage`、`message`、`percent` | 阶段进度 |
| `delta` | `event`、`requestId`、`seq`、`timestamp`、`field`、`delta`、`stage` | `field=explanation/suggestion` |
| `error` | `event`、`requestId`、`seq`、`timestamp`、`message`、`error.code` | 唯一错误终态 |
| `final` | `event`、`requestId`、`seq`、`timestamp`、`result` | 最终结构化结果，不是终态 |
| `done` | `event`、`requestId`、`seq`、`timestamp` | 正常终态 |
| `heartbeat` | `event`、`requestId`、`seq`、`timestamp` | SSE 连接保活，不是终态 |
| `cancelled` | `event`、`requestId`、`seq`、`timestamp` | 用户取消或连接关闭终态 |

### 5.3 Assistant SSE 与内部 gRPC 流

Assistant 对外 SSE 正常顺序：`start → stage* → (tool_call → tool_result)* → delta* → (final → done | input_required | error | cancelled)`。

- 客户端只连接 `business-api` 的 `/api/assistant/conversations/{id}/messages/stream`。
- `business-api` 先调用 `ResolveTurn` 判断 `NEW_RUN`、`RESUME_INPUT`、`WAITING_APPROVAL` 或冲突，再调用 `Chat`/`ResumeRun` 消费 `HarnessEvent` 并转换为 SSE。
- `HarnessEvent` 每条流只有一个终态 `done/error/cancelled/input_required`；`input_required` 只终止当前 HTTP 流，Run 状态仍为 `WAITING_INPUT` 或 `WAITING_APPROVAL`。
- `stage` 表示上下文加载、工具执行、答案生成等 Harness 阶段。
- 工具调用事件只暴露安全的工具名、状态和摘要，不返回内部参数或 traceback。
- `input_required` 必须携带 `runId`、`stateVersion`、`result.kind`、`result.prompt` 和 `result.expiresAt`。客户端在等待状态断开连接不取消 Run。

| `result.kind` | 必需 `result` 字段 | proto 映射 |
|---|---|---|
| `INPUT` | `prompt`、`expiresAt` | `INPUT_MESSAGE` / `WAITING_KIND_INPUT` |
| `APPROVAL` | `prompt`、`preview`、`sequenceNo`、`actions=[APPROVE,REJECT]`、`expiresAt` | `INPUT_APPROVAL` / `WAITING_KIND_APPROVAL` |

### 5.4 流式变更清单

- [ ] 新增/改名 SSE 事件时同步 `business-api` 事件构造器、AI gRPC 转换器和前端事件映射器。
- [ ] 同步前端解析器与流状态机。
- [ ] 保留 `seq` 和 `requestId`；每条流只有一个终态；Assistant 的 `input_required` 同步映射为“等待继续”，不能当作失败。
- [ ] SSE heartbeat 和 WebSocket Ping/Pong 参数与 `config/app.yaml` 一致。
- [ ] 更新本文档和 `02-functional-design.md`。
- [ ] 增加解析、heartbeat、唯一终态、异常、断流与取消测试。

## 6. 核心数据实体

### 6.1 `business_db`（独立 MySQL 实例）

| 表 | 作用域 | 关键字段 | 删除/约束 |
|---|---|---|---|
| `users` | 用户 | `id`、`public_id`、`username`、`password_hash`、`avatar_key` | 用户名和 `public_id` 唯一；内部 ID 不对外 |
| `refresh_tokens` | 用户+设备 | `id`、`user_id`、`device_id`、`family_id`、`token_hash`、`rotated_from`、`rotated_to`、`last_used_at`、`expires_at`、`revoked_at` | 只存哈希；旧 token 重放撤销整个 family |
| `learning_spaces` | 用户 | `user_id`、`template_type`、`is_active`、`is_deleted` | 模板值使用中文；每用户最多一个激活；软删除 |
| `assistant_personas` | 用户+空间 | `assistant_name`、`avatar_key`、`bio` | 用户空间唯一 |
| `space_workspace_configs` | 用户+空间 | `secondary_features_json` | 用户空间唯一 |
| `space_feature_data` | 用户+空间+功能 | `feature_code`、`payload_json` | 用户空间功能唯一 |
| `space_curated_content` | 空间 | `category`、`title`、`tags_json`、`sort_order` | 可跨同 preset 回退 |
| `reading_materials` | 用户+空间 | `source_type`、`owner_user_id`、`title`、`file_name`、`file_type`、`file_hash`、`storage_key`、`parse_status`、`version` | 官方资料只读；用户导入资料硬删除；仅文字格式 |
| `reading_sections` | 资料 | `material_id`、`section_index`、`page_no`、`text`、`anchor` | 与资料版本绑定 |
| `reading_progress` | 用户+资料 | `material_id`、`anchor`、`percent`、`updated_at` | 每用户资料唯一 |
| `reading_annotations` | 用户+资料 | `type`、`anchor`、`selected_text`、`content` | 仅书签和高亮；随资料硬删除 |
| `study_plans` | 用户+空间 | `plan_type`、`start_date`、`end_date`、`status`、`source` | 按用户空间查询 |
| `problem_records` | 用户+空间 | `mode`、`judge_session_id`、`raw_question_text`、`question_text`、`answer_text`、`correction_source`、`correction_confidence`、`is_correct`、`score`、`knowledge_tags_json` | `SOLVE` 时 `is_correct` 可空；`answer_text` 不保存 AI/RULE 临时参考解，照片场景固定为空；保留纠错审计字段；时间索引 |
| `recite_articles` | 用户+空间 | `title`、`content`、`is_builtin`、`source_material_id`、`source_section_id`、`is_deleted` | 可从资料创建；资料阅读延期 |
| `recite_check_sessions` | 用户+空间 | `public_id`、`article_id`、`status`、标题/正文快照、`started_at`、`expires_at`、`finish_started_at` | 状态 `ACTIVE/FINISHING/FINISHED/CONFIRMED/CANCELLED/EXPIRED` |
| `recite_check_transcripts` | 检查会话 | `asr_text`、`asr_confidence`、`low_confidence_words_json` | 每个会话一条；仅可变状态允许覆盖 |
| `recite_check_results` | 检查会话 | 确定性评分、漏字/错词、建议、来源、完成时间 | 未确认结果持久化；确认时与记录写入同一事务 |
| `recite_records` | 用户+空间 | `accuracy`、`missing_words_json`、`wrong_words_json` | 时间索引 |
| `wrong_book` | 用户+空间 | `public_id`、`item_id`、`knowledge_tag`、`source_type`、`source_record_id`、`priority`、`error_count` | `public_id` 与 `(user_id,item_id)` 唯一；对外 `wrongBookPublicId` |
| `knowledge_tags` | 用户 | `knowledge_tag`、`mastery_level`、`wrong_count` | 用户标签唯一 |
| `recommendations` | 用户+空间 | `knowledge_tag`、`knowledge_tags_json`、`answer_text`、`reason`、`priority` | `knowledge_tag` 为主标签用于索引；JSON 保存完整去重标签；每空间最多 50 条 |
| `study_reports` | 用户 | `week_start`、`week_end`、汇总字段 | 当前可为预留表 |
| `photo_judge_sessions` | 用户+空间 | `id`、`problem_record_id`、`question_text`、`status`、`expires_at` | 短生命周期；临时参考解只存 `ai-redis`，业务库不保存 |
| `idempotency_keys` | 用户 | `key`、`method`、`path`、`request_hash`、`response_snapshot`、`expires_at` | 用户+key 唯一；PhotoSolve 快照必须脱敏，不保存临时参考答案 |
| `ws_tickets` | 用户+空间 | `id`、`user_id`、`space_id`、`purpose`、`resource_id`、`token_hash`、`expires_at`、`used_at` | 单次使用；只存哈希；按用户+空间校验 |
| `pending_actions` | 用户+空间 | `id`、`run_id`、`sequence_no`、`user_id`、`space_id`、`action_type`、`resource_type`、`resource_id`、`status`、`payload_json`、`payload_hash`、`result_json`、`expires_at`、`executed_at`、`finished_at`、`created_at` | 仅内部审批检查点，不对外暴露 ID；`(run_id, sequence_no)` 唯一；冻结动作不可替换 |

### 6.2 `ai_db`（独立 MySQL 实例）

| 表 | 作用域 | 关键字段 | 删除/约束 |
|---|---|---|---|
| `assistant_conversations` | 用户 | `space_id`、`title`、`lifecycle_status`、`active_run_id`、`last_run_id`、`last_message_at`、`last_summarized_message_id`、`summary_version`、`summary_updated_at`、`source_quick_session_id` | `lifecycle_status` 只表示 ACTIVE/DELETED；会话状态由 active Run 派生；同一时刻最多一个 active Run |
| `assistant_messages` | 会话 | `conversation_id`、`user_id`、`role`、`content`、`run_id`、`created_at` | 按会话分页 |
| `assistant_runs` | 会话 | `origin_request_id`、`last_request_id`、`status`、`state_version`、`lease_id`、`lease_generation`、`checkpoint_json`、`waiting_kind`、`waiting_since`、`waiting_deadline`、`resume_count`、`terminal_code`、`model`、`first_token_ms`、`total_ms` | `origin_request_id` 唯一；状态只能条件更新；终止态不可变 |
| `assistant_run_turns` | Run | `run_id`、`request_id`、`client_message_id`、`input_kind`、`lease_generation`、`state_version_before`、`state_version_after`、`status`、`started_at`、`finished_at` | 每次新消息或恢复一条；`request_id` 唯一 |
| `assistant_run_transitions` | Run | `run_id`、`from_status`、`to_status`、`event_type`、`actor_type`、`actor_id`、`lease_generation`、`reason_code`、`created_at` | 追加写审计；每次状态变化一条 |
| `assistant_tool_invocations` | Run | `run_id`、`tool_name`、`status`、`arguments_json`、`args_hash`、`result_json`、`lease_id`、`lease_generation`、`idempotency_key` | 按 Run 审计；记录工具执行时的 lease generation |
| `assistant_memory` | 用户+空间 | `user_id`、`space_id`、`source_conversation_id`、`memory_type`、`content_json`、`updated_at` | 删除会话时按 `source_conversation_id` 精确删除；删账号时清空全部 |

### 6.3 数据设计原则

1. `business_db` 与 `ai_db` 使用完全独立的 MySQL 实例、账号、迁移、备份和监控；禁止共享实例、schema、表、跨库查询或分布式事务。
2. 业务表必须能回答“属于哪个用户”；空间内数据还必须回答“属于哪个空间”。
3. 软删除表的所有默认查询必须过滤 `is_deleted = false`；资料阅读中的用户导入资料是例外，采用硬删除。
4. JSON 字段只用于功能插槽或非核心检索数据。
5. 所有列表查询必须有上限或分页。
6. 表结构变更必须提供幂等 SQL 和回滚说明；种子数据不得覆盖真实用户数据。
7. 非幂等写接口使用 `idempotency_keys` 去重；临时判题参考解不得进入长期记录。
8. `wrongBookPublicId` 是派生业务标识，不能替代数据库内部复合唯一约束。
9. 周报若改为持久化，必须定义重复生成、补算和历史修正规则。
10. 空间和背诵文章默认软删除，历史判题/背诵记录保留。
11. Assistant 会话硬删除时，在 `ai_db` 内级联删除消息、Run、状态迁移日志、工具调用和 `source_conversation_id` 对应的记忆。
12. Assistant 状态更新必须使用 `state_version + lease_generation` 条件更新；终止态不可逆；`active_run_id` 必须与 Run 状态在同一事务内维护。
13. `pending_actions` 仅是业务库内部审批检查点，以 `(run_id, sequence_no)` 唯一关联，不向客户端或模型暴露独立审批 ID。
14. 用户导入阅读资料为硬删除，同一事务清理章节、进度、批注和原文件；该功能当前为 DEFERRED。


### 6.4 索引与唯一约束

索引按真实查询路径设计，不按字段数量堆叠。原则：

- 外键和常用过滤字段必须可索引。
- 复合索引顺序：等值条件 → 范围/排序字段。
- 列表按 `user_id + space_id + status + 时间` 设计；详情按主键或唯一键。
- 所有唯一业务键使用 `uk_` 约束，普通索引使用 `idx_` 前缀。
- 软删除表只在常用查询中把 `is_deleted` 放入索引。
- JSON 字段不建普通 B-Tree 索引；确需检索时单独拆字段或使用全文检索。
- 新增慢查询必须先用 `EXPLAIN`/`EXPLAIN ANALYZE` 验证索引，再决定是否增加。
- 索引必须进入对应服务的迁移脚本，不能只改 ORM/模型定义。

| 表 | 必需索引/唯一约束 |
|---|---|
| `users` | `uk_users_username(username)`、`uk_users_public_id(public_id)` |
| `refresh_tokens` | `uk_refresh_token_hash(token_hash)`、`idx_refresh_user_device(user_id, device_id, revoked_at)`、`idx_refresh_family(family_id, revoked_at)`、`idx_refresh_expiry(expires_at)` |
| `learning_spaces` | `idx_spaces_user_active(user_id, is_deleted, is_active)`、`idx_spaces_user_updated(user_id, is_deleted, updated_at)`、`idx_spaces_user_template(user_id, template_type)` |
| `assistant_personas` | `uk_persona_user_space(user_id, space_id)` |
| `space_workspace_configs` | `uk_workspace_user_space(user_id, space_id)` |
| `space_feature_data` | `uk_feature_user_space_code(user_id, space_id, feature_code)` |
| `space_curated_content` | `idx_curated_space_enabled(space_id, is_enabled, sort_order)`、`idx_curated_category_enabled(category, is_enabled, sort_order)` |
| `reading_materials` | `idx_material_owner_space(owner_user_id, space_id, source_type, created_at)`、`idx_material_space_status(space_id, source_type, parse_status)`、`idx_material_parse_job(parse_status, created_at)`、`uk_material_hash(owner_user_id, file_hash)` |
| `reading_sections` | `uk_section_material_order(material_id, section_index)`、`idx_section_material_page(material_id, page_no)`、`FULLTEXT idx_section_text(text)` |
| `reading_progress` | `uk_progress_user_material(user_id, material_id)`、`idx_progress_user_updated(user_id, updated_at)` |
| `reading_annotations` | `idx_annotation_user_material(user_id, material_id, type, created_at)`、`idx_annotation_anchor(material_id, anchor)` |
| `study_plans` | `idx_plan_user_space_range(user_id, space_id, start_date, end_date)`、`idx_plan_user_space_status(user_id, space_id, status, start_date)`、`idx_plan_user_space_updated(user_id, space_id, updated_at)` |
| `problem_records` | `idx_problem_user_space_time(user_id, space_id, created_at, id)`、`idx_problem_user_space_mode_time(user_id, space_id, mode, created_at, id)`、`idx_problem_user_space_result(user_id, space_id, is_correct, created_at, id)`、`idx_problem_session(judge_session_id)` |
| `recite_articles` | `idx_recite_article_user_space(user_id, space_id, is_deleted, updated_at)`、`idx_recite_article_source(source_material_id, source_section_id)` |
| `recite_records` | `idx_recite_record_user_space_time(user_id, space_id, created_at)` |
| `wrong_book` | `uk_wrong_public_id(public_id)`、`uk_wrong_user_item(user_id, item_id)`、`idx_wrong_user_space_priority(user_id, space_id, priority, updated_at)`、`idx_wrong_user_source(user_id, source_type, error_count)`、`idx_wrong_user_tag(user_id, knowledge_tag)` |
| `knowledge_tags` | `uk_tag_user_name(user_id, knowledge_tag)`、`idx_tag_user_mastery(user_id, mastery_level)` |
| `recommendations` | `idx_recommend_user_space_priority(user_id, space_id, priority, created_at)`、`idx_recommend_user_space_tag(user_id, space_id, knowledge_tag)` |
| `assistant_conversations` | `idx_conversation_user_lifecycle(user_id, lifecycle_status, last_message_at, id)`、`idx_conversation_user_space(user_id, space_id, last_message_at, id)`、`uk_conversation_quick_source(source_quick_session_id)`、`uk_conversation_active_run(active_run_id)` |
| `assistant_messages` | `idx_message_conversation_time(conversation_id, created_at, id)`、`idx_message_user_time(user_id, created_at, id)` |
| `assistant_runs` | `idx_run_conversation_time(conversation_id, created_at)`、`idx_run_user_status(user_id, status, created_at)`、`uk_run_origin_request(origin_request_id)`、`idx_run_waiting_deadline(status, waiting_deadline)` |
| `assistant_run_turns` | `uk_run_turn_request(request_id)`、`idx_run_turn_run_time(run_id, started_at)`、`idx_run_turn_status(status, started_at)` |
| `assistant_run_transitions` | `idx_run_transition_time(run_id, created_at, id)`、`idx_run_transition_status(to_status, created_at)` |
| `assistant_tool_invocations` | `idx_tool_run_time(run_id, created_at)`、`idx_tool_name_status(tool_name, status)` |
| `assistant_memory` | `idx_memory_user_space_type(user_id, space_id, memory_type, updated_at)` |
| `study_reports` | `uk_report_user_week(user_id, week_start)`、`idx_report_user_range(user_id, week_start, week_end)` |
| `photo_judge_sessions` | `idx_judge_user_status_expiry(user_id, status, expires_at)`、`idx_judge_expiry(expires_at)` |
| `idempotency_keys` | `uk_idempotency_user_key(user_id, key)`、`idx_idempotency_expiry(expires_at)` |
| `ws_tickets` | `uk_ws_ticket_hash(token_hash)`、`idx_ws_ticket_user_space_expiry(user_id, space_id, expires_at)`、`idx_ws_ticket_used(used_at)` |
| `pending_actions` | `uk_pending_run_seq(run_id, sequence_no)`、`idx_pending_run_status(run_id, status)`、`idx_pending_user_space_status_expiry(user_id, space_id, status, expires_at)`、`idx_pending_expiry(expires_at)` |

说明：

- `wrongBookPublicId` 存储在 `wrong_book.public_id`，由 `uk_wrong_public_id` 唯一约束保护；所有更新、删除查询还必须同时匹配 JWT 用户和当前空间。
- `reading_sections.text` 的全文索引仅在全文搜索确认上线后启用；除最小只读正文和快捷 AI 外，其余资料阅读能力仍为 `DEFERRED`。
- 索引数量和组合必须在真实查询和 `EXPLAIN` 结果上校准，避免写放大。

## 7. 内部 gRPC 契约

### 7.1 Business API → AI Service

```proto
service AssistantHarnessService {
  rpc CreateConversation(CreateConversationRequest) returns (Conversation);
  rpc ListConversations(ListConversationsRequest) returns (ConversationPage);
  rpc GetConversation(GetConversationRequest) returns (Conversation);
  rpc GetMessages(GetMessagesRequest) returns (MessagePage);
  rpc RenameConversation(RenameConversationRequest) returns (Conversation);
  rpc DeleteConversation(DeleteConversationRequest) returns (DeleteConversationResponse);
  rpc ResolveTurn(ResolveTurnRequest) returns (TurnPlan);
  rpc Chat(ChatRequest) returns (stream HarnessEvent);
  rpc ResumeRun(ResumeRunRequest) returns (stream HarnessEvent);
  rpc QuickReaderChat(QuickReaderChatRequest) returns (stream HarnessEvent);
  rpc SaveQuickReaderConversation(SaveQuickReaderConversationRequest) returns (Conversation);
  rpc InterpretReport(InterpretReportRequest) returns (stream HarnessEvent);
  rpc CorrectText(CorrectTextRequest) returns (CorrectTextResponse);
}

message RunLease {
  string run_id = 1;
  string lease_id = 2;
  int64 lease_generation = 3;
  string user_id = 4;
  string space_id = 5;
  string conversation_id = 6;  // 非会话功能为空
  repeated string allowed_tools = 7;
  int64 expires_at_unix = 8;
}

enum RunStatus {
  RUN_STATUS_UNSPECIFIED = 0;
  RUN_STATUS_RUNNING = 1;
  RUN_STATUS_WAITING_INPUT = 2;
  RUN_STATUS_WAITING_APPROVAL = 3;
  RUN_STATUS_INTERRUPTED = 4;
  RUN_STATUS_RECOVERING = 5;
  RUN_STATUS_COMPLETED = 6;
  RUN_STATUS_CANCELLED = 7;
  RUN_STATUS_FAILED = 8;
  RUN_STATUS_EXPIRED = 9;
}

enum ConversationState {
  CONVERSATION_STATE_UNSPECIFIED = 0;
  CONVERSATION_IDLE = 1;
  CONVERSATION_RUNNING = 2;
  CONVERSATION_WAITING_INPUT = 3;
  CONVERSATION_WAITING_APPROVAL = 4;
  CONVERSATION_RECOVERABLE = 5;
  CONVERSATION_RECOVERING = 6;
}

enum TurnAction {
  TURN_ACTION_UNSPECIFIED = 0;
  TURN_NEW_RUN = 1;
  TURN_RESUME_INPUT = 2;
  TURN_WAITING_APPROVAL = 3;
  TURN_RUNNING_CONFLICT = 4;
  TURN_RECOVER_INTERRUPTED = 5;
}

enum InputKind {
  INPUT_KIND_UNSPECIFIED = 0;
  INPUT_MESSAGE = 1;
  INPUT_APPROVAL = 2;
}

enum WaitingKind {
  WAITING_KIND_UNSPECIFIED = 0;
  WAITING_KIND_INPUT = 1;
  WAITING_KIND_APPROVAL = 2;
}

enum ResumeDecision {
  RESUME_DECISION_UNSPECIFIED = 0;
  RESUME_APPROVAL_APPROVED = 1;
  RESUME_APPROVAL_REJECTED = 2;
  RESUME_RECOVERY = 3;
}

message ResolveTurnRequest {
  string request_id = 1;
  string conversation_id = 2;
  string client_message_id = 3;
  string proposed_run_id = 4;
  InputKind input_kind = 5;
  string run_id = 6;       // APPROVAL 时必填；RECOVERY 由 ai-service 从 active_run_id 派生
  int32 sequence_no = 7;  // APPROVAL 时必填
}

message TurnPlan {
  TurnAction action = 1;
  string run_id = 2;
  int64 state_version = 3;
  int64 lease_generation = 4;
  ConversationState conversation_state = 5;
  RunStatus run_status = 6;
  WaitingKind waiting_kind = 7;
  string prompt = 8;
  string preview_json = 9;
  string expires_at = 10;
}

message HarnessEvent {
  string event = 1;        // start/stage/tool_call/tool_result/delta/final/done/error/cancelled/input_required
  string request_id = 2;
  string run_id = 3;
  string stage = 4;
  string field = 5;
  string delta = 6;
  int64 seq = 7;
  string error_code = 8;
  string error_message = 9;
  string result_json = 10;
  string resource_id = 11;         // QuickReader 的 quickSessionId；其他事件为空
  int64 state_version = 12;         // 事件产生时的 Run state_version
}

enum ReaderQuickAction {
  READER_QUICK_ACTION_UNSPECIFIED = 0;
  EXPLAIN = 1;
  SUMMARY = 2;
  TRANSLATE = 3;
  EXTRACT_POINTS = 4;
  CREATE_RECITATION = 5;
  CUSTOM = 6;
}

message GetConversationRequest {
  string request_id = 1;
  string conversation_id = 2;
}

message Conversation {
  string id = 1;
  string space_id = 2;
  string title = 3;
  ConversationState state = 4;
  string active_run_id = 5;
  string last_message_at = 6;
  string updated_at = 7;
}

message SpaceContext {
  string public_id = 1;
  string template_type = 2;
  string display_name = 3;
  string assistant_name = 4;
  string assistant_bio = 5;
  string target_date = 6;
}

message ChatRequest {
  string request_id = 1;
  string conversation_id = 2;
  string client_message_id = 3;
  string content = 4; // 1..32768 chars
  int64 expected_state_version = 5;
  SpaceContext space_context = 6;
  RunLease lease = 7;
}

message ResumeRunRequest {
  string request_id = 1;
  string conversation_id = 2;
  int64 expected_state_version = 3;
  ResumeDecision decision = 4;
  string result_json = 5;
  RunLease lease = 6;
}

message QuickReaderChatRequest {
  string request_id = 1;
  string quick_session_id = 2; // first request empty
  string material_id = 3;
  string material_title = 4;
  string selected_text = 5;
  string context_before = 6;
  string context_after = 7;
  string question = 8;
  RunLease lease = 9;
  string action = 10; // EXPLAIN/SUMMARY/TRANSLATE/EXTRACT_POINTS/CREATE_RECITATION/CUSTOM
}

message SaveQuickReaderConversationRequest {
  string request_id = 1;
  string quick_session_id = 2;
  string title = 3;
  RunLease lease = 4;
}

message ToolCall {
  string request_id = 1;
  string run_id = 2;
  string tool_name = 3;
  string arguments_json = 4;
  string args_hash = 5;
  string idempotency_key = 6;
  RunLease lease = 7;
}
```

- `business-api` 使用 mTLS 与短期委托 JWT 调用；gRPC metadata 必须包含 `authorization`、`x-request-id`、`x-run-id`、`x-lease-id` 和 `x-lease-generation`。
- Run Lease 绑定用户、空间、会话、允许工具、TTL 和 generation；取消、完成、断线或过期后服务端必须撤销。
- `business-api` 不接受客户端直接连接该服务。
- `ResolveTurn` 在会话锁内判断当前状态：`IDLE → NEW_RUN`、`WAITING_INPUT → RESUME_INPUT`、`WAITING_APPROVAL → 返回审批信息`、`INTERRUPTED → TURN_RECOVER_INTERRUPTED`、`RUNNING/RECOVERING → 返回冲突`。
- `TurnPlan.lease_generation` 是 `business-api` 下一次应签发的 generation：新 Run 为 1；恢复同一 Run 时必须是上一次值 + 1，禁止复用。
- `Chat` 负责新 Run 和 `WAITING_INPUT` 恢复，使用 `expected_state_version` + Lease generation 做条件更新；`ResumeRun` 只处理审批结果或中断恢复。
- `Chat`/`ResumeRun` 使用 server-streaming；取消和 deadline 必须传播到 LangGraph、模型和工具。
- `ai-service` 在会话和 Run 落库前校验用户、空间和 `conversationId` 归属。
- 委托 JWT 固定校验 `iss=business-api`、`aud=ai-service`、用户/空间作用域、`runId`、`leaseId`、`leaseGeneration`、工具 allowlist、`exp` 和 `jti`；`ai-service → business-api` 反向令牌使用 `iss=ai-service`、`aud=business-api` 和限定工具 scope。
- `business-api` 在每个外部 Assistant 请求入口先校验用户和空间有效性，并通过短期委托令牌传递；`ai-service` 再校验 `conversation.user_id/space_id` 与令牌一致。
- 空间有效性由 `business-api` 在签发 Run Lease 前校验；ai-service 只校验 lease 签名、作用域和过期时间，不另设空间查询工具。
- `QuickReaderChat` 的当前资料、选中文本、前后各一段邻接文本由 `business-api` 按用户权限装配后传入；`Chat` 的空间人设、模板和目标日期通过 `SpaceContext` 传入；ai-service 不读取 `business_db`，也不注册空间查询工具。
- `SaveQuickReaderConversation` 必须在当前用户和空间内校验 `quickSessionId`，将临时消息幂等复制为正式 Assistant 会话；重复保存返回同一 `conversationId`。

### 7.2 AI Service → Business API

```proto
service BusinessToolService {
  rpc ExecuteBusinessTool(ExecuteBusinessToolRequest) returns (ExecuteBusinessToolResponse);
}

message ExecuteBusinessToolRequest {
  string request_id = 1;
  string tool_name = 2;
  string arguments_json = 3;
  RunLease lease = 4;
  int32 approval_sequence = 5;
  string idempotency_key = 6;
  string arguments_hash = 7;
}
```

- `ai-service` 在调用前计算规范化 `arguments_hash` 和稳定 `idempotency_key`；`business-api` 重新计算参数哈希并校验，写工具缺少幂等键时 fail-closed。
- `business-api` 在确认响应中返回一次性结果快照；同一用户、Tool、Run 和参数 hash 的重复请求必须重放原响应，执行中的重复请求返回 `TOOL_OPERATION_RUNNING`，复用同键但参数不同返回 `IDEMPOTENCY_CONFLICT`。
- `ai-service` 在同一个 `ai_db` 中为每次工具调用写 `assistant_tool_invocations`：Run、Tool、参数、参数 hash、Lease generation、幂等键、状态、结果摘要和耗时。
- `plan_generate` 在 `ai-service` 生成草稿后，通过工具准备阶段保存内部审批检查点；工具结果只返回“需要审批”和安全 preview，不返回内部记录 ID。
- 模型可见工具只暴露 `plan_query`、`plan_generate`、`plan_update`、`plan_delete_preview`；`plan_create` 和 `plan_delete_confirm` 是 business-api 的内部执行能力，不对模型开放。
- `plan_delete_preview` 生成删除预览，不删除数据；审批由手机 UI 调用 `/api/assistant/conversations/{conversationId}/runs/{runId}/approval` 完成。
- 模型与 Tool schema 均不接收任何内部审批 ID、确认凭证、用户 JWT、Run Lease 或确认状态。
- 内部调用使用限定用户、空间、工具范围和过期时间的委托令牌。
- 查询工具自动执行；可逆写入在用户明确要求时执行；危险写入进入 `WAITING_APPROVAL`，由 `business-api` 在结构化审批后执行冻结动作。
- 所有 Tool 在产生副作用前执行统一 preflight：内部令牌、用户/空间归属、Tool allowlist、资源归属、Run 等待状态、风险等级和幂等键。
- 工具不能构造任意 SQL、HTTP 请求或用户身份。
- 各功能只注入所需工具：助手问答启用；拍照、背诵、周报解读、错题文本纠错、阅读器快捷问答不启用工具。ToolCall 必须携带当前 leaseId、generation 和幂等键；模型不可见这些字段。

### 7.2.1 新增内部消息

```proto
enum PendingActionType {
  PENDING_ACTION_UNSPECIFIED = 0;
  PLAN_CREATE = 1;
  PLAN_DELETE = 2;
}

message CreatePendingActionRequest {
  string request_id = 1;
  PendingActionType action = 2;
  string resource_type = 3;
  string resource_id = 4;
  string payload_json = 5; // 结构化草稿/删除预览，由 business-api 重新校验
  int32 ttl_seconds = 6;   // 60..3600，默认 900
  RunLease lease = 7;
  string run_id = 8;       // 必须与 lease.run_id 一致
}

message PendingActionResponse {
  bool accepted = 1;
  string expires_at = 2;
  int32 sequence_no = 3;
}

enum PlanStatus {
  PLAN_STATUS_UNSPECIFIED = 0;
  PENDING = 1;
  DONE = 2;
  OVERDUE = 3;
}

message PlanQueryRequest {
  string request_id = 1;
  string range = 2;                 // THIS_WEEK/LAST_7_DAYS/ALL
  repeated PlanStatus statuses = 3;
  int32 limit = 4;                  // 1..100，默认 20
  RunLease lease = 5;
}

message PlanSummary {
  string plan_public_id = 1;
  string title = 2;
  string start_date = 3;
  string end_date = 4;
  PlanStatus status = 5;
  string source = 6;
}

message PlanQueryResponse {
  repeated PlanSummary items = 1;
  bool has_more = 2;
}

message WrongBookQueryRequest {
  string request_id = 1;
  string sort = 2;                  // RECENT/PRIORITY
  string knowledge_tag = 3;
  int32 limit = 4;                  // 1..50，默认 5
  RunLease lease = 5;
}

message WrongBookItem {
  string public_id = 1;
  string question_preview = 2;
  string knowledge_tag = 3;
  int32 priority = 4;
  int32 error_count = 5;
}

message WrongBookQueryResponse {
  repeated WrongBookItem items = 1;
  bool has_more = 2;
}

message ReportQueryRequest {
  string request_id = 1;
  string range = 2;                 // LAST_7_DAYS
  string knowledge_tag = 3;
  RunLease lease = 4;
}

message DailyReportStat {
  string date = 1;
  int32 problem_count = 2;
  int32 correct_count = 3;
  int32 recite_count = 4;
  double average_accuracy = 5;
}

message KnowledgeTagStat {
  string knowledge_tag = 1;
  int32 problem_count = 2;
  int32 wrong_count = 3;
}

message ReportQueryResponse {
  int32 problem_count = 1;
  int32 correct_count = 2;
  int32 recite_count = 3;
  double average_accuracy = 4;
  repeated DailyReportStat daily = 5;
  repeated KnowledgeTagStat knowledge_tags = 6;
}

message PlanUpdateRequest {
  string request_id = 1;
  string plan_public_id = 2;
  string title = 3;                 // 空串表示不修改
  string end_date = 4;              // 空串表示不修改
  PlanStatus status = 5;
  RunLease lease = 6;
}

message PlanResponse {
  PlanSummary plan = 1;
}

message TargetDateUpdateRequest {
  string request_id = 1;
  string exam_date = 2;             // RFC3339 日期或空串表示清空
  RunLease lease = 3;
}

message SpaceProfile {
  string public_id = 1;
  string template_type = 2;
  string target_date = 3;
}

message SpaceResponse {
  SpaceProfile space = 1;
}

message ReciteArticleCreateRequest {
  string request_id = 1;
  string title = 2;
  string content = 3;
  RunLease lease = 4;
}

message ReciteArticleResponse {
  string public_id = 1;
  string title = 2;
}

enum RecommendationSource {
  RECOMMENDATION_SOURCE_UNSPECIFIED = 0;
  AI = 1;
  RULE = 2;
}

message RecommendationGenerateRequest {
  string request_id = 1;
  repeated string knowledge_tags = 2; // 1..10，去重
  int32 count = 3;                  // 1..5
  RecommendationSource source = 4;
  RunLease lease = 5;
}

message RecommendationItem {
  string id = 1;
  string question = 2;
  string answer_text = 3;
  repeated string knowledge_tags = 4; // 1..8，去重
  string reason = 5;
  int32 priority = 6;               // 1..5
}

message RecommendationPage {
  string group_id = 1;
  repeated RecommendationItem items = 2;
  RecommendationSource source = 3;
  int32 deduplicated_count = 4;
}

message WeeklyReportStats {
  int32 problem_count = 1;
  int32 correct_count = 2;
  int32 recite_count = 3;
  double average_accuracy = 4;
  repeated DailyReportStat daily = 5;
  repeated KnowledgeTagStat knowledge_tags = 6;
}

message InterpretReportRequest {
  string request_id = 1;
  string week_start = 2;
  WeeklyReportStats stats = 3;
  string locale = 4;
  RunLease lease = 5;
}

enum TextKind {
  TEXT_KIND_UNSPECIFIED = 0;
  QUESTION = 1;
}

message CorrectTextRequest {
  string request_id = 1;
  string raw_text = 2;
  string source_record_id = 3;
  TextKind text_kind = 4;
  RunLease lease = 5;
}

enum CorrectionType {
  CORRECTION_TYPE_UNSPECIFIED = 0;
  TYPO = 1;
  PUNCTUATION = 2;
  FORMAT = 3;
}

enum CorrectionSource {
  CORRECTION_SOURCE_UNSPECIFIED = 0;
  EDGE_MODEL = 1;
  SERVER_HARNESS = 2;
  NONE = 3;
}

message Correction {
  string from = 1;
  string to = 2;
  CorrectionType type = 3;
}

message CorrectTextResponse {
  string raw_text = 1;
  string corrected_text = 2;
  repeated Correction corrections = 3;
  double confidence = 4;
  CorrectionSource source = 5;
  bool needs_confirmation = 6;
}

```

### 7.3 OCR / ASR 推理契约

```proto
service InferenceService {
  rpc RecognizeOcr(RecognizeOcrRequest) returns (RecognizeOcrResponse);
  rpc TranscribeAsr(TranscribeAsrRequest) returns (TranscribeAsrResponse);
  rpc TranscribeAsrStream(stream TranscribeAsrStreamRequest)
      returns (stream TranscribeAsrStreamResponse);
  rpc PhotoSolve(PhotoSolveRequest) returns (stream FeatureEvent);
  rpc PhotoJudge(PhotoJudgeRequest) returns (stream FeatureEvent);
  rpc ReciteReview(ReciteReviewRequest) returns (stream FeatureEvent);
}

message AsrStreamStart {
  string mime_type = 1;
  string language = 2;
  optional int32 sample_rate_hz = 3;
  optional int32 channels = 4;
  RunLease lease = 5;
}

message TranscribeAsrStreamRequest {
  string request_id = 1;
  oneof payload {
    AsrStreamStart start = 2;
    bytes audio_chunk = 3;
    bool finish = 4;
  }
}

message AsrChunk {
  int64 sequence = 1;
  string text = 2;
  optional double confidence = 3;
  int64 start_ms = 4;
  int64 end_ms = 5;
  bool is_final = 6;
}

message TranscribeAsrStreamResponse {
  AsrChunk result = 1;
}

message PhotoSolveRequest {
  string request_id = 1;
  string problem_record_id = 2;
  bytes image_bytes = 3;
  string mime_type = 4;
  string client_ocr_text = 5;       // 可选；服务端 OCR 仍会校验
  RunLease lease = 6;
}

message PhotoJudgeRequest {
  string request_id = 1;
  string problem_record_id = 2;
  string judge_session_id = 3;
  bytes image_bytes = 4;
  string mime_type = 5;
  string client_ocr_text = 6;       // 可选
  RunLease lease = 7;
}

message GetPhotoReferenceRequest {
  string request_id = 1;
  string problem_record_id = 2;
  string judge_session_id = 3;
  RunLease lease = 4;
}

message PhotoReferenceResult {
  string request_id = 1;
  string judge_session_id = 2;
  string question_text = 3;
  string answer = 4;
  string analysis = 5;
  repeated string knowledge_tags = 6;
  string result_source = 7;
}

message PhotoSolveResult {
  string question_text = 1;
  string answer = 2;
  string analysis = 3;
  repeated string knowledge_tags = 4;
  string judge_session_id = 5;
  string expires_at = 6;
  string result_source = 7;         // SERVER_AI/EDGE_MODEL/RULE
}

message PhotoJudgeResult {
  bool is_correct = 1;
  double score = 2;
  string error_type = 3;
  string explanation = 4;
  string analysis = 5;
  repeated string knowledge_tags = 6;
  string result_source = 7;
}

message ReciteReviewRequest {
  string request_id = 1;
  string recite_record_id = 2;
  string target_text = 3;
  string asr_text = 4;
  double asr_confidence = 5;
  double deterministic_score = 6;   // 0..100，business-api 已计算
  string comparison_json = 7;       // 缺失/错误/低置信度词
  RunLease lease = 8;
}

message ReciteReviewResult {
  string suggestion = 1;
  string suggestion_source = 2;    // SERVER_AI/NONE；business-api 可组合为 HYBRID
  repeated string missing_words = 3;
  repeated string wrong_words = 4;
  repeated string low_confidence_words = 5;
}

message FeatureEvent {
  string event = 1;        // meta/progress/delta/heartbeat/final/done/error/cancelled
  string request_id = 2;
  int64 seq = 3;
  string stage = 4;
  string field = 5;
  string delta = 6;
  string result_json = 7;
  string error_code = 8;
  string error_message = 9;
}
```

- `business-api` 负责上传校验、任务状态、判题/背诵业务编排、结果校验和持久化。
- `ai-service` 执行 RapidOCR、SenseVoice/Paraformer 以及照片求解/比较、背诵复核等模型能力，不写 `business_db`。
- `PhotoSolve`/`PhotoJudge` 内部完成 OCR → LLM 求解/比较；business-api 只发送图片或客户端 OCR 文本，通过 `FeatureEvent` 接收阶段事件和最终结果，不接收中间 OCR 文本。
- 最终 `questionText` 仍随 PhotoSolve 结果返回，供 business-api 展示和持久化；中间 OCR 增量事件只用于阶段展示，不作为独立业务响应。
- PhotoSolve 将临时参考解写入 `ai-redis`，TTL 30 分钟；business-api 只保存 `judgeSessionId` 和长期解题记录。临时参考解只通过 PhotoSolve 响应/SSE `final` 返回给客户端，不写入 `problem_records.answer_text`。PhotoSolve 的 `idempotency_keys.response_snapshot` 只保存 `problemRecordId`、`judgeSessionId`、`questionText`、`expiresAt`、`resultSource` 等恢复元数据，不保存 `answer`、`analysis` 或知识标签内容；重复请求调用 `GetPhotoReference` 从 ai-redis 恢复，RULE 结果由确定性规则重算。PhotoJudge 使用 `judgeSessionId` 从 ai-redis 读取临时参考解。
- 业务状态、评分阈值、用户确认和持久化仍由 `business-api` 负责。
- OCR 返回文本、置信度、可选框；ASR 返回部分文本、最终文本、置信度和时间片。
- `TranscribeAsrStream` 必须以一个包含完整 `RunLease` 的 `start` 开始，随后发送一个或多个
  `audio_chunk`，最后发送 `finish=true` 并关闭发送侧。`business-api` 只向客户端转发
  `partial`/`finished` 业务消息，不暴露 gRPC 流本身。
- 当前 MVP 的 `AsrChunk.text` 是“截至该分片累计识别出的全文”，不是增量 delta；
  客户端必须整体替换当前转写文本。服务端约每 1.2 秒且累计音频达到 32 KiB 时产生一次
  partial，最终结果在收到 `finish` 后产生。该实现复用现有 unary ASR 引擎，不等同于
  provider-native 字幕流；后续替换原生流式引擎时保持消息语义不变。
- 端侧多模态模型不经过该 gRPC，由 Compose 客户端本地调用。
- `FeatureEvent.result_json` 必须分别符合 `PhotoSolveResult`、`PhotoJudgeResult` 或 `ReciteReviewResult`，并先通过 schema 校验；`business-api` 只在结果校验和持久化成功后向客户端发送 `final`，失败时发送 `error`。
- 当 PhotoSolve/PhotoJudge 的 ai-service 调用失败或返回不可校验结果时，`business-api` 可在客户端 OCR 文本足以完整解析基础算式时执行确定性 `RULE` 兜底，并返回 `resultSource=RULE`。无法确定解析时必须失败，不得猜测或伪造完成结果。客户端仅在“允许端侧模型回退”开启时尝试端侧模型；端侧模型不可用或已被关闭时必须展示原因，并明确标注随后是否使用了 `RULE`。
- `FeatureEvent` 每条流只有一个终态 `done/error/cancelled`；`final` 只承载结构化结果，heartbeat 不是终态。
- `GetPhotoReference` 是幂等重放专用的 unary RPC；参考解缺失、过期或与 `problemRecordId` 不匹配时返回 gRPC `NOT_FOUND`，business-api 映射为 `4094`，不得用空字段伪造重放成功。

### 7.4 gRPC 状态映射

| gRPC Status | 业务含义 |
|---|---|
| `UNAUTHENTICATED` | 内部令牌缺失、无效或过期 |
| `PERMISSION_DENIED` | 无权访问会话、资料或工具作用域 |
| `INVALID_ARGUMENT` | 参数、状态或幂等键不合法 |
| `NOT_FOUND` | 会话、消息、Run 或业务资源不存在；临时照片参考解缺失/过期时映射 `4094` |
| `DEADLINE_EXCEEDED` | 模型、工具或推理超时 |
| `CANCELLED` | 用户取消或连接关闭 |
| `RESOURCE_EXHAUSTED` | 限流或并发配额耗尽，映射 `4290` |
| `ALREADY_EXISTS` | 幂等或资源冲突，映射 `4092` |
| `ABORTED` | 并发执行冲突、Run lease generation 不匹配或可重试中断，按场景映射 `4093`/`4096` |
| `FAILED_PRECONDITION` | 状态不允许、内部审批检查点冲突、判题会话或快捷会话过期，按场景映射 `4091`/`4094`/`4095`/`4097` |
| `UNAVAILABLE` | AI Service 或模型不可用 |
| `INTERNAL` | 未预期服务异常 |

## 8. 契约评审检查表

- [ ] 请求字段与响应字段均有类型、可空性和默认值。
- [ ] 认证身份来源已明确，不依赖客户端自报 `userId`。
- [ ] 错误码与业务提示已列出。
- [ ] 列表有分页/上限，排序稳定。
- [ ] 流式事件有正常、错误、取消和空结果路径。
- [ ] 两库使用独立 MySQL 实例、账号和迁移，不存在共享 schema、跨库查询或分布式事务。
- [ ] 数据迁移、种子数据与兼容读取方案已确认。
- [ ] 前后端 DTO、测试和文档同步更新。
