# 知间接口与数据契约

> 文档版本：v0.3  
> 状态：`DRAFT`  
> 最后更新：2026-11-15  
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
| 403 | 4030 | 已认证但无权访问 |
| 404 | 4040 | 资源不存在 |
| 409 | 4091 | 无激活空间 |
| 409 | 4092 | 幂等键冲突或相同 key 的请求参数不一致 |
| 409 | 4093 | 相同幂等键的请求仍在执行 |
| 409 | 4094 | 判题会话过期或已完成 |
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
| PATCH | `/api/plans/{id}` | 增量更新计划 | 是 |
| DELETE | `/api/plans/{id}` | 删除计划 | 是 |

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
| GET | `/api/wrongbook` | 错题列表 | 是 |
| POST | `/api/wrongbook/photo/add` | 从拍照结果加入错题 | 是 |
| POST | `/api/wrongbook/recite/add` | 用户确认后加入背诵错题 | 是 |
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
- 独立 HTTP 入口与 Harness 的 `recommendation_generate` 工具必须复用同一个生成器；工具不能调用 HTTP 入口形成嵌套流程。

### 3.7 AI 助学团与周报

> 助学团对外只走 `business-api` REST/SSE；`business-api` 再通过 gRPC 调用 [`07-langchain-harness-workflow.md`](07-langchain-harness-workflow.md) 中的 `AssistantHarnessService`。`/assistant/history`、`/assistant/chat*` 标记为 legacy，不进入最终契约。

| 方法 | 路径 | 用途 | 认证 |
|---|---|---|---|
| GET | `/api/assistant/conversations` | 会话列表，按 `lastMessageAt` 排序 | 是 |
| POST | `/api/assistant/conversations` | 创建会话 | 是 |
| GET | `/api/assistant/conversations/{id}/messages` | 游标分页读取消息 | 是 |
| PATCH | `/api/assistant/conversations/{id}` | 重命名会话 | 是 |
| DELETE | `/api/assistant/conversations/{id}` | 删除会话 | 是 |
| POST | `/api/assistant/conversations/{id}/messages/stream` | 发送消息并通过 SSE 接收事件 | 是 |
| GET | `/api/reports/weekly` | 近 7 天周报 | 是 |

### 3.8 资料阅读（DEFERRED，本轮不进入契约冻结）

| 方法 | 路径 | 用途 | 认证 |
|---|---|---|---|
| GET | `/api/reading/official-materials?spaceId=` | 官方资料列表 | 是 |
| POST | `/api/reading/materials/import` | 导入文字资料并创建解析任务 | 是 |
| GET | `/api/reading/materials?spaceId=` | 资料列表与解析状态 | 是 |
| GET | `/api/reading/materials/{id}` | 资料元数据 | 是 |
| GET | `/api/reading/materials/{id}/content` | 分页/分章节读取正文 | 是 |
| DELETE | `/api/reading/materials/{id}` | 硬删除用户导入资料 | 是 |
| PUT | `/api/reading/materials/{id}/progress` | 保存阅读进度 | 是 |
| GET/POST | `/api/reading/materials/{id}/annotations` | 读取/创建书签和高亮 | 是 |
| PATCH/DELETE | `/api/reading/annotations/{annotationId}` | 更新/删除批注 | 是 |
| POST | `/api/reading/materials/{id}/chat/stream` | 基于资料的 AI 流式问答 | 是 |
| POST | `/api/reading/materials/{id}/quick-ai/stream` | 阅读器内快捷 AI 流式问答，不要求创建完整会话 | 是 |

所有路径按 JWT 用户和学习空间隔离；AI 问答必须通过 `business-api` 调用 `ai-service` 的 LangGraph Harness，注入当前资料上下文并返回引用位置。具体请求/响应字段在资料阅读原型确认后冻结。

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

AI 推导的临时参考解只在判题会话中保留，不写入 `problem_records`，也不返回可长期保存的 `standardAnswer`。单步解题返回的 `solution` 是本次解题结果，不参与后续判题的持久化标准答案。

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
  "suggestedActions": [
    { "type": "ADD_TO_WRONGBOOK", "label": "加入错题本" },
    { "type": "GENERATE_RECOMMENDATION", "label": "生成推荐" }
  ]
}
```

`lowAccuracy` 与错题建议统一使用 `accuracy < 90`。低准确率不自动写入错题本，必须由用户确认。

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

发送消息并建立 SSE：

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

最终 `final.result`：

```json
{
  "conversationId": "conv_01",
  "runId": "run_01",
  "reply": "已为你创建计划",
  "source": "SERVER_AI",
  "actions": [{ "type": "PLAN_CREATED", "label": "查看计划" }],
  "toolCalls": []
}
```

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

标签必须非空、去重并限制数量；`recommendation_generate` 工具复用同一 DTO 和生成器。

### 4.7 会话历史分页

```http
GET /api/assistant/conversations/{id}/messages?before=<cursor>&limit=50
Authorization: Bearer <access-token>
```

- `limit` 默认 20、最大 100；`before` 是上一页返回的不透明游标。
- 响应 `data` 为 `CursorPage<Message>`，按 `(createdAt, id)` 倒序稳定排序。
- `items` 为空或 `hasNext=false` 时停止翻页；需要全量历史时设置最大页数、超时和取消。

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
- 每条流只能有且仅有一个终态：`done`、`error` 或 `cancelled`；`final` 只承载结构化结果，不是终态。终态后不得再发送事件。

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

Assistant 对外 SSE 事件顺序：`start → stage* → (tool_call → tool_result)* → delta* → final → done/error/cancelled`。

- 客户端只连接 `business-api` 的 `/api/assistant/conversations/{id}/messages/stream`。
- `business-api` 通过内部 gRPC `Chat` 消费 `HarnessEvent`，再转换为 SSE；最终结构放在 `final.result`。
- `HarnessEvent` 每条流只有一个终态 `done/error/cancelled`；`final` 不是终态。
- `stage` 表示上下文加载、工具执行、答案生成等 Harness 阶段。
- 工具调用事件只暴露安全的工具名、状态和摘要，不返回内部参数或 traceback。

### 5.4 流式变更清单

- [ ] 新增/改名 SSE 事件时同步 `business-api` 事件构造器、AI gRPC 转换器和前端事件映射器。
- [ ] 同步前端解析器与流状态机。
- [ ] 保留 `seq` 和 `requestId`；每条流只有一个终态；`final` 不是终态。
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
| `problem_records` | 用户+空间 | `mode`、`judge_session_id`、`question_text`、`answer_text`、`is_correct`、`score`、`knowledge_tags_json` | `SOLVE` 时 `is_correct` 可空；不保存标准答案；时间索引 |
| `recite_articles` | 用户+空间 | `title`、`content`、`is_builtin`、`source_material_id`、`source_section_id`、`is_deleted` | 可从资料创建；资料阅读延期 |
| `recite_records` | 用户+空间 | `accuracy`、`missing_words_json`、`wrong_words_json` | 时间索引 |
| `wrong_book` | 用户+空间 | `item_id`、`knowledge_tag`、`source_type`、`source_record_id`、`priority`、`error_count` | `(user_id,item_id)` 唯一；对外 `wrongBookPublicId` |
| `knowledge_tags` | 用户 | `knowledge_tag`、`mastery_level`、`wrong_count` | 用户标签唯一 |
| `recommendations` | 用户+空间 | `knowledge_tag`、`knowledge_tags_json`、`answer_text`、`reason`、`priority` | `knowledge_tag` 为主标签用于索引；JSON 保存完整去重标签；每空间最多 50 条 |
| `study_reports` | 用户 | `week_start`、`week_end`、汇总字段 | 当前可为预留表 |
| `photo_judge_sessions` | 用户+空间 | `id`、`problem_record_id`、`question_text`、`status`、`expires_at` | 短生命周期；临时参考解只存 `ai-redis`，业务库不保存 |
| `idempotency_keys` | 用户 | `key`、`method`、`path`、`request_hash`、`response_snapshot`、`expires_at` | 用户+key 唯一 |

### 6.2 `ai_db`（独立 MySQL 实例）

| 表 | 作用域 | 关键字段 | 删除/约束 |
|---|---|---|---|
| `assistant_conversations` | 用户 | `space_id`、`title`、`status`、`last_message_at` | 按用户和最近更新时间查询 |
| `assistant_messages` | 会话 | `conversation_id`、`user_id`、`role`、`content`、`run_id`、`created_at` | 按会话分页 |
| `assistant_runs` | 会话 | `request_id`、`status`、`model`、`first_token_ms`、`total_ms` | `request_id` 唯一 |
| `assistant_tool_invocations` | Run | `run_id`、`tool_name`、`status`、`arguments_json`、`result_json`、`idempotency_key` | 按 Run 审计 |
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
11. Assistant 会话硬删除时，在 `ai_db` 内级联删除消息、Run、工具调用和 `source_conversation_id` 对应的记忆。
12. 用户导入阅读资料为硬删除，同一事务清理章节、进度、批注和原文件；该功能当前为 DEFERRED。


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
| `wrong_book` | `uk_wrong_user_item(user_id, item_id)`、`idx_wrong_user_space_priority(user_id, space_id, priority, updated_at)`、`idx_wrong_user_source(user_id, source_type, error_count)`、`idx_wrong_user_tag(user_id, knowledge_tag)` |
| `knowledge_tags` | `uk_tag_user_name(user_id, knowledge_tag)`、`idx_tag_user_mastery(user_id, mastery_level)` |
| `recommendations` | `idx_recommend_user_space_priority(user_id, space_id, priority, created_at)`、`idx_recommend_user_space_tag(user_id, space_id, knowledge_tag)` |
| `assistant_conversations` | `idx_conversation_user_status(user_id, status, last_message_at, id)`、`idx_conversation_user_space(user_id, space_id, last_message_at, id)` |
| `assistant_messages` | `idx_message_conversation_time(conversation_id, created_at, id)`、`idx_message_user_time(user_id, created_at, id)` |
| `assistant_runs` | `idx_run_conversation_time(conversation_id, created_at)`、`idx_run_user_status(user_id, status, created_at)`、`uk_run_request(request_id)` |
| `assistant_tool_invocations` | `idx_tool_run_time(run_id, created_at)`、`idx_tool_name_status(tool_name, status)` |
| `assistant_memory` | `idx_memory_user_space_type(user_id, space_id, memory_type, updated_at)` |
| `study_reports` | `uk_report_user_week(user_id, week_start)`、`idx_report_user_range(user_id, week_start, week_end)` |
| `photo_judge_sessions` | `idx_judge_user_status_expiry(user_id, status, expires_at)`、`idx_judge_expiry(expires_at)` |
| `idempotency_keys` | `uk_idempotency_user_key(user_id, key)`、`idx_idempotency_expiry(expires_at)` |

说明：

- `wrongBookPublicId` 不作为数据库索引列，查询通过 `user_id + item_id` 解析。
- `reading_sections.text` 的全文索引仅在全文搜索确认上线后启用；当前资料阅读为 `DEFERRED`。
- 索引数量和组合必须在真实查询和 `EXPLAIN` 结果上校准，避免写放大。

## 7. 内部 gRPC 契约

### 7.1 Business API → AI Service

```proto
service AssistantHarnessService {
  rpc CreateConversation(CreateConversationRequest) returns (Conversation);
  rpc ListConversations(ListConversationsRequest) returns (ConversationPage);
  rpc GetMessages(GetMessagesRequest) returns (MessagePage);
  rpc RenameConversation(RenameConversationRequest) returns (Conversation);
  rpc DeleteConversation(DeleteConversationRequest) returns (DeleteConversationResponse);
  rpc Chat(ChatRequest) returns (stream HarnessEvent);
}

message HarnessEvent {
  string event = 1;        // start/stage/tool_call/tool_result/delta/final/done/error/cancelled
  string request_id = 2;
  string run_id = 3;
  string stage = 4;
  string field = 5;
  string delta = 6;
  int64 seq = 7;
  string error_code = 8;
  string error_message = 9;
  string result_json = 10;
}
```

- `business-api` 使用内部服务令牌调用，令牌包含调用方、用户、空间、requestId 和有效期。
- `business-api` 不接受客户端直接连接该服务。
- `Chat` 使用 server-streaming；取消和 deadline 必须传播到 LangGraph、模型和工具。
- `ai-service` 在会话和 Run 落库前校验用户、空间和 `conversationId` 归属。
- `business-api` 在每个外部 Assistant 请求入口先校验用户和空间有效性，并通过短期委托令牌传递；`ai-service` 再校验 `conversation.user_id/space_id` 与令牌一致。
- 需要判断空间是否仍有效时由 `business-api` 注入的 SpaceQuery 结果或内部令牌声明完成，ai-service 不直接读 business_db。

### 7.2 AI Service → Business API

```proto
service BusinessToolService {
  rpc SpaceQuery(SpaceQueryRequest) returns (SpaceQueryResponse);
  rpc PlanQuery(PlanQueryRequest) returns (PlanQueryResponse);
  rpc WrongBookQuery(WrongBookQueryRequest) returns (WrongBookQueryResponse);
  rpc ReportQuery(ReportQueryRequest) returns (ReportQueryResponse);
  rpc PlanGenerate(PlanGenerateRequest) returns (PlanDraftResponse);
  rpc PlanCreate(PlanCreateRequest) returns (PlanResponse);
  rpc PlanUpdate(PlanUpdateRequest) returns (PlanResponse);
  rpc PlanDelete(PlanDeleteRequest) returns (DeleteResponse);
  rpc TargetDateUpdate(TargetDateUpdateRequest) returns (SpaceResponse);
  rpc ReciteArticleCreate(ReciteArticleCreateRequest) returns (ReciteArticleResponse);
  rpc RecommendationGenerate(RecommendationGenerateRequest) returns (RecommendationPage);
}
```

- 内部调用使用限定用户、空间、工具范围和过期时间的委托令牌。
- 查询工具自动执行；变更型工具由 `business-api` 再校验确认、幂等和业务规则。
- 所有 Tool 在产生副作用前执行统一 preflight：内部令牌、用户/空间归属、Tool allowlist、资源归属、确认令牌、风险等级和幂等键。
- 工具不能构造任意 SQL、HTTP 请求或用户身份。
- 各功能只注入所需工具：助手问答启用；拍照、背诵、周报解读、阅读器快捷问答不启用工具。

### 7.3 OCR / ASR 推理契约

```proto
service InferenceService {
  rpc Ocr(OcrRequest) returns (OcrResponse);
  rpc StreamAsr(stream AudioChunk) returns (stream AsrEvent);
  rpc PhotoSolve(PhotoSolveRequest) returns (stream FeatureEvent);
  rpc PhotoJudge(PhotoJudgeRequest) returns (stream FeatureEvent);
  rpc ReciteReview(ReciteReviewRequest) returns (stream FeatureEvent);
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
- PhotoSolve 将临时参考解写入 `ai-redis`，TTL 30 分钟；business-api 只保存 `judgeSessionId` 和长期解题记录。PhotoJudge 使用 `judgeSessionId` 从 ai-redis 读取临时参考解。
- 业务状态、评分阈值、用户确认和持久化仍由 `business-api` 负责。
- OCR 返回文本、置信度、可选框；ASR 返回部分文本、最终文本、置信度和时间片。
- 端侧多模态模型不经过该 gRPC，由 Compose 客户端本地调用。
- `FeatureEvent` 每条流只有一个终态 `done/error/cancelled`；`final` 只承载结构化结果，heartbeat 不是终态。

### 7.4 gRPC 状态映射

| gRPC Status | 业务含义 |
|---|---|
| `UNAUTHENTICATED` | 内部令牌缺失、无效或过期 |
| `PERMISSION_DENIED` | 无权访问会话、资料或工具作用域 |
| `INVALID_ARGUMENT` | 参数、状态或幂等键不合法 |
| `NOT_FOUND` | 会话、消息、Run 或业务资源不存在 |
| `DEADLINE_EXCEEDED` | 模型、工具或推理超时 |
| `CANCELLED` | 用户取消或连接关闭 |
| `RESOURCE_EXHAUSTED` | 限流或并发配额耗尽，映射 `4290` |
| `ALREADY_EXISTS` | 幂等或资源冲突，映射 `4092` |
| `ABORTED` | 并发执行冲突或可重试中断，映射 `4093` |
| `FAILED_PRECONDITION` | 状态不允许或判题会话过期，按场景映射 `4091`/`4094` |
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
