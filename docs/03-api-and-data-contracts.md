# 知间（Cognora）对外与内部接口及数据契约

> 关联文档：[文档导航](README.md) ｜ [产品与功能规格](01-product-and-functional-spec.md) ｜ [架构与 AI 工作流](02-architecture-and-ai-workflows.md)  
> 状态：**已定稿**

---

## 1. REST 通用规则

- **Base URL**：`/api`，UTF-8 JSON；受保护接口携带 `Authorization: Bearer <access-token>`。
- **身份与幂等**：
  - 用户身份只从 Bearer JWT 解析，忽略请求体自报的 `userId` / `spaceId`；对外只暴露 `publicId`。
  - **普通非幂等写接口**：请求头携带 `Idempotency-Key`；Go 端通过 Redis `SET cognora:dedup:{userId}:{key} <token> NX EX 60` 防重，重复并发提交返回 **`4092`**，业务失败后以 Lua 比对 token 释放。
  - **Assistant 写操作**：发送消息使用 `clientMessageId`（会话内唯一，落库 `assistant_runs` 唯一索引）；审批使用 `(run_id, sequence_no)`。
- **统一响应信封**（非流式 REST）：

```json
{
  "code": 0,
  "message": "OK",
  "data": {},
  "requestId": "req-...",
  "timestamp": "2026-12-04T12:00:00Z"
}
```

- **统一分页**：
  - 页码分页 `Page<T>`：`{ "items": [], "page": 1, "size": 20, "total": 0, "hasNext": false }`（默认 `page=1, size=20, maxSize=100`）。
  - 游标分页 `CursorPage<T>`：`{ "items": [], "hasNext": false, "nextCursor": null }`（会话按 `(lastMessageAt, id)`、消息按 `(createdAt, id)` 稳定排序，游标不透明）。

---

## 2. 统一错误码

| HTTP | `code` | 含义 |
|---|---:|---|
| 400 | 4000 | 参数或业务规则不合法 |
| 401 | 4010 | 未认证、令牌无效或凭据错误 |
| 401 | 4011 | refresh token 重放或设备家族已撤销 |
| 401 | 4012 | WebSocket ticket 无效、已消费或过期 |
| 403 | 4030 | 已认证但无权访问 |
| 404 | 4040 | 资源不存在（含 Run 归属不匹配统一遮蔽） |
| 409 | 4091 | 无激活学习空间 |
| 409 | 4092 | 重复提交 / 防重键命中（请勿重复提交） |
| 409 | 4093 | 当前会话已有运行中 Run 或并发执行冲突 |
| 409 | 4094 | 判题会话或 Redis 临时参考解已过期/已完成，需重新拍题 |
| 409 | 4095 | Run 状态不允许当前操作，或审批已处理/已过期 |
| 409 | 4098 | 错题 `wrongBookPublicId` 4 位分段已耗尽 |
| 422 | 4220 | AI 输出无法通过 schema 校验 |
| 429 | 4290 | 请求超过限流阈值 |
| 500 | 5000 | 未预期系统异常（对外不泄露 SQL/堆栈） |
| 502 | 5020 | AI 或外部服务调用失败 |
| 504 | 5021 | 外部服务或推理超时 |
| 503 | 5023 | 外部网络或服务不可用 |

---

## 3. 对外 REST / SSE / WebSocket 端点清单

### 3.1 认证与票据

| 方法 | 路径 | 用途 | 认证 |
|---|---|---|---|
| POST | `/api/auth/register` | 注册并返回 access / refresh token | 否 |
| POST | `/api/auth/login` | 登录并返回 access / refresh token | 否 |
| POST | `/api/auth/refresh` | 轮换 refresh token（并发仅首请求成功，重放撤销 family） | 否 |
| POST | `/api/auth/logout` | 注销当前设备 family | 是 |
| POST | `/api/auth/logout-all` | 注销全部设备 | 是 |
| GET | `/api/auth/profile` | 读取当前用户资料 | 是 |
| PATCH | `/api/auth/profile` | 更新资料或修改密码（改密撤销全部 refresh） | 是 |
| POST | `/api/auth/ws-ticket` | 签发 60s 单次 WS 票据（存 Redis，`GETDEL` 消费） | 是 |

### 3.2 学习空间、配置与计划

| 方法 | 路径 | 用途 | 认证 |
|---|---|---|---|
| GET | `/api/spaces/templates` | 服务端教育模板目录（中文名称与默认功能） | 否 |
| GET / POST | `/api/spaces` | 空间列表 / 创建并激活空间 | 是 |
| GET | `/api/spaces/current` | 当前激活空间 | 是 |
| PUT / DELETE | `/api/spaces/{id}` | 更新 / 软删除空间 | 是 |
| POST | `/api/spaces/{id}/activate` | 激活空间（需 `Idempotency-Key`） | 是 |
| DELETE | `/api/spaces/{id}/countdown` | 清空考试倒计时 | 是 |
| GET / PUT | `/api/spaces/{id}/assistant-persona` | 读取 / 更新助教人设（更新清空间热缓存） | 是 |
| GET / PUT | `/api/spaces/{id}/workspace-config` | 读取 / 更新工作区副功能（白名单 `<= 24`） | 是 |
| GET / PUT / DELETE | `/api/spaces/{id}/feature-data/{featureCode}` | 小功能 JSON 数据读写删（P2 透传） | 是 |
| GET | `/api/spaces/{id}/curated-content` | 精选资料（非 `自定义` 支持同模板回退） | 是 |
| GET | `/api/plans/week?weekStart=yyyy-MM-dd` | 周计划 `{weekStart, weekEnd, tasks}` | 是 |
| POST | `/api/plans` | 创建计划 | 是 |
| PATCH / DELETE | `/api/plans/{planPublicId}` | 增量更新 / 软删除计划 | 是 |
| PATCH | `/api/plans/tasks/{taskPublicId}` | 更新单任务状态 | 是 |
| DELETE | `/api/plans/{planPublicId}/tasks/{taskPublicId}` | 删除单任务 | 是 |

### 3.3 拍照、背诵、错题、推荐、周报与阅读

| 方法 | 路径 | 用途 | 认证 |
|---|---|---|---|
| POST | `/api/analyze/photo/ocr` | 拍照纯文本/公式 OCR 识别（`<= 5MB` 图，直返识别文本，供端侧裁剪识别与 iOS 兜底） | 是 |
| POST | `/api/analyze/photo/question` | 拍照解题（`<= 5MB` 图，返回 `SOLVE` 与 30m `judgeSessionId`） | 是 |
| POST | `/api/analyze/photo/question/stream` | 拍照解题 SSE 流 | 是 |
| POST | `/api/analyze/photo/answer` | 可选第二步：传解答图与 Redis 参考解比对更新为 `JUDGE` | 是 |
| POST | `/api/analyze/photo/answer/stream` | 可选判题 SSE 流 | 是 |
| GET | `/api/photo/records` | 当前空间拍照解题/判题记录分页列表 | 是 |
| GET | `/api/photo/records/{id}` | 读取单条拍照解题/判题记录详情 | 是 |
| WS | `/api/analyze/recite/stream` | 实时录音（`<= 10MB / 120s`）与部分 ASR，结束返 `reciteSessionId` | 是(Ticket) |
| POST | `/api/analyze/recite/{reciteSessionId}/result/stream` | 背诵最终音素对齐与建议 SSE | 是 |
| GET / POST | `/api/recite/articles` | 背诵文章列表 / 新建 | 是 |
| PUT / DELETE | `/api/recite/articles/{id}` | 更新 / 软删除背诵文章 | 是 |
| POST | `/api/recite/articles/{id}/checks` | 创建持久背诵检查会话（端侧 ASR 路径） | 是 |
| POST | `/api/recite/checks/{sessionId}/transcript\|finish\|confirm\|cancel` | 提交文本 / 完成比对 / 确认入库 / 取消 | 是 |
| GET / POST | `/api/wrongbook` | 错题分页列表 / 手工新增 | 是 |
| POST | `/api/wrongbook/photo/add` | 从拍照结果加入错题（直接传字段落库，不依赖 Redis TTL） | 是 |
| POST | `/api/wrongbook/recite/add` | 用户确认后加入背诵错题 | 是 |
| POST | `/api/wrongbook/cleanup` | OCR 题干纠错（端侧优先，兜底 `CorrectText`） | 是 |
| POST | `/api/wrongbook/cleanup/confirm` | 确认并保存 OCR 纠错后的题干文本 | 是 |
| PATCH / DELETE | `/api/wrongbook/{wrongBookPublicId}` | 更新标签与优先级 / 删除错题 | 是 |
| GET | `/api/recommendations` | 推荐题列表 | 是 |
| POST | `/api/recommendations/generate` | 生成推荐（最多 5 条，空间保留上限 50 条） | 是 |
| DELETE | `/api/recommendations/{id}` | 删除推荐 | 是 |
| GET | `/api/knowledge-tags` | 用户知识点与掌握度列表 | 是 |
| GET | `/api/reports/weekly` | 近 7 天周报 SQL 实时聚合 | 是 |
| POST | `/api/reports/weekly/interpret/stream` | 周报 AI 解读 SSE | 是 |
| POST | `/api/ai/feature-text/stream` | 学习总结/评语一次性文本 SSE | 是 |
| GET | `/api/reading/materials?page=1&size=20` | 空间资料列表（`DEFERRED` 项外仅保留只读资料） | 是 |
| GET | `/api/reading/materials/{id}` | 资料元数据 | 是 |
| GET | `/api/reading/materials/{id}/content` | 分页/分章节只读正文 | 是 |
| GET | `/api/reading/materials/{id}/progress` | 读取当前资料阅读进度 | 是 |
| PUT | `/api/reading/materials/{id}/progress` | 保存阅读进度 | 是 |
| POST | `/api/reading/materials/{id}/quick-ai/stream` | **无状态**快捷 AI 浮窗 SSE（追问携带前端 `messages` 列表，**已下线 `save-to-assistant`**） | 是 |

### 3.4 AI 助学团（含连接解耦与续传）

| 方法 | 路径 | 用途 | 认证 |
|---|---|---|---|
| GET / POST | `/api/assistant/conversations` | 会话游标列表 / 创建会话 | 是 |
| GET | `/api/assistant/conversations/{id}` | 读取会话详情、`state`、`activeRunId` 与待处理提示 | 是 |
| GET | `/api/assistant/conversations/{id}/messages?before=&limit=20` | 消息历史游标分页（倒序） | 是 |
| PATCH / DELETE | `/api/assistant/conversations/{id}` | 重命名 / 硬删除会话（同事务级联清理） | 是 |
| POST | `/api/assistant/conversations/{id}/messages/stream` | 发送消息或回答 `WAITING_INPUT`（后台异步跑 Run 并订阅 SSE） | 是 |
| GET | `/api/assistant/runs/{runId}/stream?after_seq=0` | **断线/切回前台只读重连 SSE**（兼容 `Last-Event-ID`） | 是 |
| POST | `/api/assistant/runs/{runId}/resume/stream` | 回答 `WAITING_INPUT` 追问并恢复后台 Run SSE 流 | 是 |
| POST | `/api/assistant/runs/{runId}/cancel` | **显式停止后台 Run**（未调用前断网不中止后台生成） | 是 |
| POST | `/api/assistant/conversations/{id}/runs/{runId}/approval` | 对 `WAITING_APPROVAL` 提交 `APPROVE` / `REJECT` + `sequenceNo` 并订阅 SSE | 是 |
| POST | `/api/assistant/runs/{runId}/approvals/{sequenceNo}/stream` | 按路径 `sequenceNo` 提交审批决策（`APPROVE` / `REJECT`）并订阅 SSE | 是 |
| GET / PUT | `/api/assistant/memory` | 读取 / 保存当前空间长期学习记忆 | 是 |

#### 无状态阅读器快捷 AI 请求体示例

```json
{
  "selectedText": "被选中的原文",
  "anchor": "sec_03:p12:120-180",
  "action": "EXPLAIN",
  "question": "这段是什么意思？",
  "messages": [
    { "role": "user", "content": "先帮我概括这段话" },
    { "role": "assistant", "content": "这段核心意思是……" }
  ]
}
```

---

## 4. SSE 与 WebSocket 流式契约

### 4.1 SSE 标准帧格式

```text
id: 12
event: delta
data: {"event":"delta","requestId":"req-1","seq":12,"timestamp":"2026-12-04T12:00:00Z","field":"reply","delta":"文本"}

```

- 每帧包含 `id: <seq>`、单行 `event:` 与单行 JSON `data:`（换行压平为空格），空行结束；Go 侧通过 `http.NewResponseController(w).Flush()` 刷新。
- 心跳：SSE 每 **15s** 发 `heartbeat`（45s 无事件客户端重连）；WS 每 **25s** Ping、**45s** 无 Pong 关闭。心跳不进 AI 上下文。
- **唯一终态规则**：
  - Photo / Recite / Report / QuickReader：`meta/start → progress/stage* → delta* → final → done`（或 `error` / `cancelled`）。`final` 仅载结构化结果，**不是终态**。
  - Assistant：`start → stage* → (tool_call → tool_result)* → delta* → (final → done | input_required | error | cancelled)`。`input_required` 终止当前 HTTP 流但 Run 保持 `WAITING_INPUT` 或 `WAITING_APPROVAL`。
  - 当 `after_seq < minSeq`（超过 256 KB 缓冲已被淘汰）重连时，保持 SSE 打开并发送 `stage(stage="resyncing")`，待后台写库完成后直接推完整 `final` + `done`。

---

## 5. 单库 MySQL `cognora` 数据模型（唯一数据库）

仅运行**一个 MySQL 8.4 实例**，数据库名为 `cognora`，全部表迁移脚本由 `business-api/migrations/` 维护，严格按单库本地事务保证强一致。

### 5.1 业务域核心表

| 表名 | 核心字段与作用 | 关键唯一约束与索引 |
|---|---|---|
| `users` | `id`, `public_id`, `username`, `password_hash`, `display_name`, `avatar_key`, `grade`, `is_deleted` | `uk_users_username`, `uk_users_public_id` |
| `refresh_tokens` | `id`, `user_id`, `device_id`, `family_id`, `token_hash`, `rotated_from`, `rotated_to`, `expires_at`, `revoked_at` | `uk_refresh_token_hash`, `idx_refresh_user_device`, `idx_refresh_family` |
| `learning_spaces` | `id`, `public_id`, `user_id`, `name`, `template_type`, `goal`, `target_date`, `is_active`, `is_deleted`, `active_user_id` (生成列) | `uk_spaces_public_id`, `uk_spaces_one_active_per_user(active_user_id)`, `idx_spaces_user_active` |
| `assistant_personas` | `user_id`, `space_id`, `assistant_name`, `avatar_key`, `bio` | `uk_persona_user_space(user_id, space_id)` |
| `space_workspace_configs` | `user_id`, `space_id`, `secondary_features_json` | `uk_workspace_user_space(user_id, space_id)` |
| `space_feature_data` | `user_id`, `space_id`, `feature_code`, `payload_json` | `uk_feature_user_space_code` |
| `space_curated_content` | `space_id`, `template_type`, `category`, `title`, `tags_json`, `sort_order`, `is_enabled` | `idx_curated_space_enabled` |
| `study_plans` | `id`, `public_id`, `user_id`, `space_id`, `title`, `start_date`, `end_date`, `status`, `source`, `is_long_term`, `is_deleted` | `uk_plan_public_id`, `idx_plan_user_space_range`, `idx_plan_user_space_status` |
| `plan_tasks` | `id`, `public_id`, `plan_id`, `user_id`, `space_id`, `title`, `task_date`, `start_time`, `end_time`, `duration_minutes`, `status`, `is_deleted` | `uk_task_public_id`, `idx_task_plan_date` |
| `problem_records` | `id`, `public_id`, `user_id`, `space_id`, `mode`, `judge_session_id`, `raw_question_text`, `question_text`, `answer_text`(SOLVE留空), `is_correct`, `score`, `knowledge_tags_json`, `result_source` | `uk_problem_public_id`, `uk_problem_judge_session`, `idx_problem_user_space_time` |
| `photo_judge_sessions` | `id`, `public_id`, `user_id`, `space_id`, `problem_record_id`, `question_text`, `status`, `expires_at` | `uk_judge_public_id`, `uk_judge_problem_record`, `idx_judge_user_status_expiry` |
| `recite_articles` | `id`, `public_id`, `user_id`, `space_id`, `title`, `content`, `is_builtin`, `is_deleted` | `uk_recite_article_public_id`, `idx_recite_article_user_space` |
| `recite_records` | `id`, `user_id`, `space_id`, `article_id`, `accuracy`, `missing_words_json`, `wrong_words_json`, `suggestion_source` | `idx_recite_record_user_space_time` |
| `recite_check_sessions` / `..._transcripts` / `..._results` | 持久化背诵检查会话、端侧提交文本与比对结果 | `uk_recite_check_public_id`, `idx_recite_check_user_space` |
| `wrong_book` | `id`, `public_id` (`0012_0013`), `user_id`, `space_id`, `item_id`, `knowledge_tag`, `source_type`, `source_record_id`, `question_text`, `wrong_answer`, `correct_answer`, `priority`, `error_count` | `uk_wrong_public_id`, `uk_wrong_user_item(user_id, item_id)`, `idx_wrong_user_space_priority` |
| `knowledge_tags` | `user_id`, `knowledge_tag`, `mastery_level`, `wrong_count` | `uk_tag_user_name(user_id, knowledge_tag)` |
| `recommendations` | `id`, `public_id`, `user_id`, `space_id`, `knowledge_tag`, `knowledge_tags_json`, `question`, `answer_text`, `reason`, `priority` | `idx_recommend_user_space_priority(user_id, space_id, priority, created_at)` |
| `reading_materials` / `reading_sections` / `reading_progress` | 只读物化资料、分段锚点与用户阅读进度 | `uk_reading_material_source`, `uk_reading_section_anchor`, `uk_reading_progress_user_material` |

### 5.2 助手域核心表（合入同一 `cognora` 库，与业务表共享事务）

| 表名 | 核心字段与作用 | 关键唯一约束与索引 |
|---|---|---|
| `assistant_conversations` | `id`, `user_id`, `space_id`, `title`, `lifecycle_status` (`ACTIVE`/`DELETED`), `active_run_id`, `last_run_id`, `last_message_at`, `summary_text`, `summary_version` | `uk_conversation_active_run(active_run_id)`, `idx_conversation_user_lifecycle(user_id, lifecycle_status, last_message_at, id)` |
| `assistant_runs` | `id`, `conversation_id`, `user_id`, `origin_request_id`, `client_message_id`, `status`, `state_version`, `waiting_kind`, `waiting_deadline`, `model`, `input_tokens`, `output_tokens`, `cache_hit_tokens`, `first_token_ms`, `total_ms`, `error_code` | `uk_run_origin_request(origin_request_id)`, `uk_run_conv_client_msg(conversation_id, client_message_id)`, `idx_run_user_status` |
| `assistant_messages` | `id`, `conversation_id`, `user_id`, `role`, `content`, `content_json`, `run_id`, `created_at` | `idx_message_conversation_time(conversation_id, created_at, id)` |
| `assistant_run_turns` | `id`, `run_id`, `request_id`, `client_message_id`, `input_kind`, `state_version_before`, `state_version_after`, `status` | `uk_run_turn_request`, `idx_run_turn_run_time` |
| `assistant_run_transitions` | `id`, `run_id`, `from_status`, `to_status`, `event_type`, `actor_type`, `reason_code`, `created_at` | `idx_run_transition_time` |
| `assistant_tool_invocations` | `id`, `run_id`, `tool_name`, `status`, `arguments_json`, `args_hash`, `result_json`, `duration_ms` | `idx_tool_run_time` |
| `assistant_pending_actions` | **唯一整合审批表**：`run_id`, `sequence_no`, `user_id`, `space_id`, `tool_name`, `arguments_json`, `payload_hash`, `preview_json`, `status` (`PENDING`/`EXECUTING`/`CONSUMED`/`REJECTED`/`EXPIRED`/`FAILED`), `expires_at`, `decided_at` | `PRIMARY KEY (run_id, sequence_no)`, `idx_pending_status_expiry` |
| `assistant_memory` | `id`, `user_id`, `space_id`, `source_conversation_id`, `memory_type`, `content_json` | `idx_memory_user_space_type` |

> **已淘汰移除表**：`approval_grants`、`run_leases`、`ws_tickets`、`idempotency_keys`、`photo_reference_migration_exports`。

---

## 6. 内部 gRPC 契约（`api/proto/cognora/v1/`）

- Proto package 统一为 **`cognora.v1`**，Go module 为 **`github.com/Kuaghara/cognora/api/proto/gen/go/cognora/v1`**，Python 本地包为 **`cognora-proto`**。
- 全链路通过 **mTLS + metadata `authorization: Bearer <delegated-jwt>`** 鉴权，不再使用 `RunLease` 消息。

### 6.1 `AssistantHarnessService`（Go → Python，彻底无状态）

| RPC | 模式 | 关键入参 / 出参说明 |
|---|---|---|
| `PingAssistantHarness` | Unary | 健康探活 |
| `ExecuteTurn` | Server-Streaming (`stream HarnessEvent`) | 入参包含 `request_id`, `run_id`, `turn_mode` (`NEW_MESSAGE`/`RESUME_INPUT`/`APPROVAL_SUMMARY`), `space_context`, `summary`, `recent_messages`, `user_input`, `approval_outcome`（仅总结模式携带）；事件：`start/stage/tool_call/tool_result/delta/input_required/final/done/error/cancelled` |
| `InterpretReport` | Server-Streaming (`stream HarnessEvent`) | 入参：`request_id`, `report_json` |
| `GenerateRecommendations` | Unary | 入参：`request_id`, `knowledge_tags`, `count`, `source`；出参：`items`（含 `knowledge_tags`） |
| `QuickReaderChat` | Server-Streaming (`stream HarnessEvent`) | 无状态入参：`material_title`, `selected_text`, `context_before`, `context_after`, `action`, `question`, `history_messages[]` |
| `CorrectText` | Unary | 入参：`raw_text`, `text_kind`；出参：`corrected_text`, `corrections`, `confidence` |

### 6.2 `InferenceService`（Go → Python）

| RPC | 模式 | 关键修订与说明 |
|---|---|---|
| `PingInference` | Unary | 健康探活 |
| `RecognizeOcr` | Unary | 图片 OCR（5 MB / 2048px 保护） |
| `TranscribeAsr` / `TranscribeAsrStream` | Unary / Bi-Stream | 音频 ASR（10 MB / 120s 保护） |
| `PhotoSolve` | Server-Streaming (`stream FeatureEvent`) | 内部串联 OCR → LLM，返回最终 `question_text` 与解答（Go 写 Redis `30m`） |
| `PhotoJudge` | Server-Streaming (`stream FeatureEvent`) | **新增必传参考解字段**：`question_text`, `reference_answer`, `reference_analysis`（由 Go 从 Redis 读出传入，Python 不连 Redis） |
| `ReciteReview` | Server-Streaming (`stream FeatureEvent`) | `85 <= accuracy < 95` 语义复核，返回 `suggestion` 与 `suggestion_source` |

### 6.3 `BusinessToolService`（Python → Go，反向工具）

- `PingBusinessTool` 与 `ExecuteBusinessTool`：仅允许 **3 个只读查询**（`plan_query`, `wrongbook_query`, `report_query`）+ **4 个低风险可逆 `AUTO` 写工具**（`plan_update`, `target_date_update`, `recite_article_create`, `recommendation_generate`）。
- 底层鉴权或系统异常返回标准 gRPC `status.Error`；业务校验拒绝在响应体填入 `is_error=true` 与 `error_code` 并返回 `nil` error。
