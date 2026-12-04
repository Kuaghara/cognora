# 知间（Cognora）产品与功能规格说明书

> 关联文档：[文档导航](README.md) ｜ [架构与 AI 工作流](02-architecture-and-ai-workflows.md) ｜ [接口与数据契约](03-api-and-data-contracts.md)  
> 状态：**已定稿**

---

## 1. 产品定位与范围

**知间（Cognora）** 是面向个人学习者的 AI 教育辅助应用。用户以 **学习空间（Learning Space）** 为数据作用域，通过可配置教育模板覆盖考试备考、课程学习、语言学习、职业认证、技能训练与兴趣学习，形成 **“目标 → 计划 → 练习/背诵 → 错题沉淀 → 推荐补强 → AI 助学与周报复盘”** 闭环。

### 1.1 系统角色

| 角色 | 能力边界 |
|---|---|
| 游客 | 浏览非受限入口；触发受保护功能时保存待恢复路由并进入登录页 |
| 已登录学习者 | 管理学习空间、计划、拍照解题/判题、背诵、错题、推荐、AI 助学团、周报与最小阅读 |
| AI 服务（`ai-service`） | 无状态提供 OCR/ASR 推理、LangGraph 问答与快速工作流（不直接读写数据库与 Redis） |
| 运维/开发人员 | 管理配置 `config/app.yaml`、环境变量密钥、单库 MySQL、Redis 与容器部署 |

### 1.2 明确非目标（本轮不做）

- 不做支付交易、教师后台、组织/班级经营、直播教学、管理员后台。
- 不做 Web/桌面客户端、完整离线模式。
- 不做 RAG / 向量数据库 / 资料语义检索、资料朗读（TTS）、多智能体（Solver/Reviewer/Coach 协作）。
- 资料导入解析、书签高亮批注、全文搜索与“从资料选段创建背诵文章”保留方向但为 **`DEFERRED`**（仅最小只读正文与无状态快捷 AI 浮窗在范围内）。

---

## 2. 通用业务约束

1. 用户身份**严格来自 Bearer JWT**，服务端不信任客户端传入的 `userId` / `spaceId`；对外用户标识使用不可变 `publicId`。
2. 个人数据以 `(user_id, space_id)` 为默认隔离作用域；计划、拍照、背诵、错题新增、推荐与周报均依赖当前激活空间（无激活空间返回 `4091`）。
3. 删除策略：学习空间、学习计划与背诵文章优先软删除或业务态清理；错题、推荐支持明确删除；图片原始字节 **绝不落盘、不入库、不存 Redis**。
4. AI 是增强能力，不是核心学习闭环的阻塞单点；服务端 AI 不可用时，按“服务端 AI → 端侧多模态（可选）→ 规则引擎”三级降级并明确标记 `resultSource`。
5. 日期字段使用 `yyyy-MM-dd`（业务按 `Asia/Shanghai` 自然日/周口径对齐），时间戳对外统一使用 UTC ISO-8601（`Z` 结尾）。

---

## 3. 功能规格（F01–F11）

### F01 认证与会话（P0）

- **核心动作**：注册、登录、刷新令牌、注销当前设备、注销全部设备、修改资料与密码。
- **令牌生命周期**：
  - `accessToken`：无状态 JWT，有效期 **15 分钟**，仅通过 `Authorization: Bearer <JWT>` 发送。
  - `refreshToken`：有效期 **30 天**，按 `(user_id, device_id, family_id)` 轮换；服务端仅存储哈希，不存明文。
- **安全与轮换规则**：
  - 同一设备刷新串行化；并发刷新仅首次成功，已轮换旧 token 再次出现视为重放攻击，立即撤销整个 `family_id` 并返回 `4011`。
  - 注销当前设备仅撤销对应 `family_id`；修改密码必须校验旧密码，成功后撤销该用户全部 `refreshToken`；注销全部设备撤销全部 `family_id`。
  - 客户端不在本地持久化明文密码；`accessToken` 过期后采用单飞（single-flight）刷新，仅重试原请求一次。

### F02 学习空间与教育模板（P0 / P1）

- **核心动作**：空间列表、当前激活空间、模板目录（公开）、创建并激活、更新、软删除、激活、清空考试倒计时。
- **业务规则**：
  - 同一用户同一时刻最多一个 `is_active = true` 的空间；创建默认激活，激活新空间事务内自动取消原激活空间。
  - 模板名称和配置值使用中文（首批内置 `考研`、`四六级`、`自定义`，并支持通过服务端配置扩展公务员、教资、法考、医学、专升本、语言、技能等），无法识别时按名称推断，否则回退 `自定义`。
  - 空间名称为空时使用模板默认名称；移除倒计时等同清空 `target_date`；删除空间为软删除，不物理抹除历史学习记录。

### F03 空间配置、小功能与精选资料（P1 / P2）

- **工作区副功能**：主功能由模板决定；副功能受白名单约束，最多 **24 项**；保存前执行 `trim`、历史别名兼容映射、白名单过滤与去重；未配置时返回模板默认集合。
- **助教人设**：每个 `(user_id, space_id)` 维护助教名称、头像与人设简介，动态注入助学团 Prompt。
- **小功能插槽（P2 临时保留）**：沿用 `(user_id, space_id, feature_code)` 隔离的 `featureCode + JSON payload` 通用读写删接口，仅强制服务端 JWT 与空间归属校验，不扩展通用低代码平台。
- **精选资料**：优先返回当前空间启用内容；若为空且非 `自定义` 模板，可回退到同用户同模板有内容的其他空间；按 `sort_order` 与更新时间稳定排序。

### F04 学习计划与任务（P0 / P1）

- **核心动作**：按周查询（`GET /api/plans/week?weekStart=`）、创建、增量更新（`PATCH`）、删除、单个任务状态/删除更新。
- **业务规则**：
  - 周查询返回 `{weekStart, weekEnd, tasks}` 对象，未传 `weekStart` 默认以当天起算 7 天；时间口径统一按配置时区（`Asia/Shanghai`）。
  - 创建计划必须绑定当前激活空间；校验 `startDate <= endDate`，支持 `isLongTerm`、来源（`MANUAL` / `AI`）、任务时段与状态（`PENDING` / `IN_PROGRESS` / `COMPLETED` / `OVERDUE`）。
  - `PATCH` 仅更新显式传入字段；AI 生成计划草稿日期范围最多 **30 天**，必须经过用户显式审批后才由 Go 单事务落库。

### F05 拍照解题与可选判题（P0 / P1）

- **输入与隐私限制**：上传图片体积上限 **5 MB**、分辨率最长边超过 **2048px** 自动等比缩放；**原始图片字节仅在内存中完成推理，绝不保存至磁盘、MySQL 或 Redis**。
- **单步解题 + 可选第二步判题**：
  1. **拍题目（`SOLVE`）**：支持同步（`POST /api/analyze/photo/question`）与 SSE 流式（`.../stream`）。Go 校验图片后调 `ai-service.PhotoSolve`（内部串联 OCR → LLM 求解，不向 Go 回传中间 OCR 文本）。成功后持久化 `problem_records`（`mode=SOLVE`, `is_correct=null`, `answer_text=""`）与 `photo_judge_sessions`（`status=SOLVED`），并将临时参考解写入 Go 端 Redis `cognora:photo_ref:{judgeSessionId}`（**TTL = 30 分钟**）。
  2. **可选追加手写解答（`JUDGE`）**：用户在 30 分钟有效期内上传解答图（`POST /api/analyze/photo/answer` 或 `.../stream`）。Go 从 Redis 取出参考解传给 `ai-service.PhotoJudge`（内部串联 OCR → 与参考解对比），复用同一 `problemRecordId` 在事务内更新为 `mode=JUDGE`（含对错、分数、错因、解析与知识点标签），并立即删除 Redis 临时参考解。
- **过期与降级**：
  - `judgeSessionId` 过期或 Redis 临时参考解缺失时返回 `4094`（提示重新拍题），已完成的 `SOLVE` 记录保留不受影响；并发判题返回 `4093`。
  - 服务端失败时，支持的设备走端侧多模态，否则走规则引擎兜底。
  - **错题收藏**：用户点击“加入错题本”（`POST /api/wrongbook/photo/add`）直接提交题目/解析字段落库 `wrong_book`，**不受 30 分钟 Redis TTL 限制**。

### F06 背诵检查（P0 / P1）

- **文章管理**：支持背诵文章的列表、新建、更新与软删除，归属当前用户与激活空间。
- **实时采集与比对流程**：
  1. 客户端向 `POST /api/auth/ws-ticket` 申请 **60 秒单次有效** WebSocket 票据（Go 存 Redis，校验时 `GETDEL` 原子消费）。
  2. 通过 `WS /api/analyze/recite/stream` 上传音频分片（服务端校验上限 **10 MB / 120 秒**，超限拒绝），`ai-service` 流式返回累计部分识别文本；音频结束后返回 `reciteSessionId`。
  3. 亦支持通过持久化背诵检查会话（`/api/recite/articles/{id}/checks` 与 `/checks/{sessionId}/transcript|finish|confirm|cancel`）提交端侧 ASR 文本完成比对。
  4. **比对与复核归属**：`business-api` 负责标点/空白/语气词规范化、**拼音/音素感知加权序列对齐**（LCS 仅作辅助信号）与基础准确率计算；仅当 `85 <= accuracy < 95` 时调用 `ai-service.ReciteReview` 做语义复核，**AI 不得覆盖确定性分数**。`suggestionSource` 固定为 `RULE` / `SERVER_AI` / `HYBRID`。
  5. 通过 `POST /api/analyze/recite/{reciteSessionId}/result/stream` SSE 返回最终结果与 `suggestion`。
- **90% 阈值与用户确认**：统一以 `accuracy < 90` 标记 `lowAccuracy=true`，并仅生成“加入错题本 / 生成推荐”建议；**必须由用户显式确认**（`POST /api/wrongbook/recite/add` 或 `/confirm`）才写入错题本或背诵记录，绝不静默自动写错题。

### F07 错题本与 OCR 题干纠错（P0 / P1）

- **核心动作**：列表、手工新增、从拍照/背诵确认加入、更新（仅修改 `knowledgeTag` 与 `priority`）、删除、OCR 题干纠错。
- **业务规则**：
  - `priority` 限制 `1..5`（默认 `3`）；`knowledgeTag` 为空默认 `"未分类"`。
  - 对外标识 `wrongBookPublicId` 固定由内部 `user_id` 与 `wrong_book.id` 十进制左补零至 4 位拼接（如 `0012_0013`），任一分段超出 `0..9999` 返回 `4098`；数据库另以 `(user_id, item_id)` 唯一约束合并同源重复错题并累加 `error_count`。
  - **OCR 题干纠错（`POST /api/wrongbook/cleanup`）**：仅处理 OCR 来源题干；端侧模型优先，超时走 `ai-service.CorrectText`。仅允许 `TYPO` / `PUNCTUATION` / `FORMAT` 三类修正（禁止自由改写数字、运算符与公式结构）；`confidence >= 0.90` 且低风险时由 `business-api` 置 `autoApplied=true` 并保存 `rawText` 与 `correctedText`，否则返回 `needsConfirmation=true`。

### F08 知识点与推荐练习（P0 / P1）

- 知识点表维护用户错题标签及掌握度统计。
- **推荐生成（`POST /api/recommendations/generate` 与 Assistant 工具 `recommendation_generate` 共用同一服务）**：
  - 单次最多生成 **5 条**，每个空间最多保留 **50 条**；超出时同一事务内按 `priority ASC, created_at ASC, id ASC` 清理低优先级记录。
  - 每道题必须在同一次生成中同时输出非空、去重的 `knowledgeTags`（1–8 个）、`answerText`、`reason` 与 `priority`；AI 不可用时无缝回退规则模板。

### F09 AI 助学团（P0 / P1）

- **会话管理**：创建、列表（按 `lastMessageAt` 倒序）、详情（含派生状态与待审批/待输入提示）、游标分页历史消息、重命名、硬删除（同事务级联清理消息、Run、状态迁移、待审批动作、工具审计与关联 `assistant_memory`）。
- **流式执行与恢复**：
  - 发送消息（`POST /api/assistant/conversations/{id}/messages/stream`）必传 `clientMessageId`（会话内唯一幂等）。
  - 客户端断连或切后台**不会终止后台 Run**；Go 独立协程继续跑完并在内存 `RunStream` 保留缓冲 60 秒。客户端可通过 `GET /api/assistant/runs/{runId}/stream?after_seq=N` 续连，或显式调用 `POST /api/assistant/runs/{runId}/cancel` 停止生成。
  - Run 状态机覆盖 `RUNNING`、`WAITING_INPUT`（`request_input` 补充信息，下条普通消息复用 `runId` 带工具继续）、`WAITING_APPROVAL`（`plan_generate` / `plan_delete_preview` 冻结待审批动作，只接受 `POST .../approval` 的结构化 `APPROVE`/`REJECT`，审批成功后由 Go 单事务落库再调 Python 输出自然语言总结并置为 `COMPLETED`）、`INTERRUPTED`（停服扫描标记，支持首条新消息恢复）、`COMPLETED`、`CANCELLED`、`FAILED`、`EXPIRED`。
  - 首轮对话结束后自动生成标题；失败时回退首条用户消息前 20 个字符。

### F10 周报与 AI 解读（P1）

- `GET /api/reports/weekly` 在 `business-api` 通过单库 SQL 聚合近 7 天当前激活空间内的做题数、正确数、背诵数、平均准确率与每日分布；无记录返回 `0` 值对象，不返回 `404`。
- `POST /api/reports/weekly/interpret/stream` 先由 `business-api` 计算聚合结果，再调用无工具快速流 `InterpretReport` 生成解读；AI 失败不阻塞统计周报。

### F11 资料阅读与无状态快捷 AI（部分 TARGET / 部分 DEFERRED）

- **本轮 `TARGET`**：
  - 官方/预设精选内容物化为只读 `reading_materials` 与 `reading_sections`，支持空间内列表、元数据、分页/分章节正文读取与阅读进度保存。
  - **无状态快捷 AI 浮窗（`POST /api/reading/materials/{id}/quick-ai/stream`）**：选中文本后弹出轻量操作条与可最小化浮窗（不跳转页面）；支持 `EXPLAIN` / `SUMMARY` / `TRANSLATE` / `EXTRACT_POINTS` / `CREATE_RECITATION` / `CUSTOM`。`business-api` 校验当前选中文本必须位于指定 `anchor` 章节内并提取前后各 1 段邻接文本，不读取全文或其他资料；若在浮窗内继续追问，客户端随请求体传入当前浮窗里的短历史 `messages` 列表，**后端不存 Redis、不提供“保存为对话”功能**。
- **本轮 `DEFERRED`**：用户文件导入与解析、书签与高亮批注CRUD、全文检索、文档内正式会话（`/chat/stream`）、从资料选段创建背诵文章。

---

## 4. 三级 AI 降级与端侧模型策略

| 层级 | 执行方 | 适用条件 | 标记来源 |
|---|---|---|---|
| 1. 服务端 AI | `business-api` → `ai-service` | 默认首选；配置有效 Provider 密钥与本地推理模型 | `SERVER_AI` |
| 2. 端侧多模态 | `front/` 本地模型管理器 | 仅 **T2/T3** 设备且通过实测基准后由用户主动启用；服务端超时/无密钥/离线时触发（拍照与 OCR 纠错支持） | `EDGE_MODEL` |
| 3. 规则引擎 | `business-api` / 客户端本地 | T0/T1 设备、端侧加载失败/OOM/超时或低置信度时兜底；背诵对齐与模板推荐原生可用 | `RULE` |

端侧模型主候选为 **`MiniCPM-V-4.7-1B`（INT4 量化）**，按需下载 + SHA-256 校验，不打进安装包；设备静态与实测分级如下：

| 等级 | 判定条件 | 策略 |
|---|---|---|
| **T0 不支持** | 32 位、Android `< 10`、总内存 `< 6 GB` 或可用存储 `< 2 GB` | 禁用端侧模型，仅用服务端或规则 |
| **T1 低端** | 6–8 GB 内存、核心数少、无 Vulkan，或实测首 token `> 5s` | 不默认下载，使用服务端或规则 |
| **T2 中端** | 8–12 GB 内存、`>= 6` 核、支持 Vulkan、可用存储 `>= 3 GB`、实测 `5–15 tok/s` | 可选启用 `MiniCPM-V-4.7-1B` INT4 |
| **T3 高端** | `>= 12 GB` 内存、`>= 8` 核、支持 Vulkan、可用存储 `>= 6 GB`、实测 `> 15 tok/s` | 首选可启用 `MiniCPM-V-4.7-1B` INT4 |
