# 知间（Cognora）UI 设计标准（v10 精炼版）

> 文档版本：v0.10.1（Cognora 契约对齐与视觉精炼版）  
> 状态：**`CONFIRMED`（与 v10 三件套同步）**  
> 设计真源：[v10-tokens.css](design/v10-tokens.css) ｜ [v10-components.css](design/v10-components.css) ｜ [知间-ui-v10.html](design/知间-ui-v10.html)

---

## 1. 设计定位与去装饰约束

知间（Cognora）是面向考研、课程与职业学习场景的移动端学习工作台。视觉方向延续**纯白页面 × 深墨绿陶瓷墨色**的瑞士极简工作台语言：高对比文字、4/8 几何网格、克制中性表面、低动效与清晰语义状态；参考 Things 3 的列表秩序、Readwise Reader 的长文沉浸感与 Miuix 的移动端触控密度。

- **手机优先**：以 **390 × 844** 为基准画布，最小支持 **360dp** 宽度；界面直入核心任务与内容，不设营销式首屏横幅。
- **单主色与克制表面**：App 页面底色固定纯白 `#FFFFFF`；深墨绿 `#146655` / `#1A332B` 专用于主操作、空间锚卡、进度与选中态；浅石表面 `#F7F9F8` 与 `1px` 细线 `#DCE4E0` 划分层级；**学科色仅限图标与行内点缀，禁止铺满大面积卡片底色**。
- **零装饰杂讯**：禁止标题上方 `eyebrow` / 全大写微标签、禁止在卡片内堆叠不可交互的装饰胶囊或静态标签、禁止装饰性编号前缀与卡中卡多层嵌套边框、禁止渐变/彩色阴影/霓虹色/无限装饰动画与打字机特效。
- **字体**：长文阅读使用衬线字体（`Noto Serif SC`），其余界面使用无衬线字体（`Inter` / `Noto Sans SC` / 系统回退），全项目严格不超过 **2 个字体族**；全部数值、时间、百分比与计数启用 `tabular-nums`（不引入第 3 套等宽字体）。

---

## 2. 设计令牌（唯一取值源）

所有颜色、字体、间距、圆角、阴影与动效令牌在 [v10-tokens.css](design/v10-tokens.css) 中唯一声明，[v10-components.css](design/v10-components.css) 与 Compose `UiTokens` 严格一一映射，组件内禁止硬编码裸色值、重复别名或随意字号间距。全线前景与背景对比度已校验达到 **WCAG AA `>= 4.5:1`**，可交互控件边界达到 **`>= 3.0:1`**。

### 2.1 基础颜色与语义色

| 语义 | CSS 令牌 | 色值 | 对比度与用途 |
|---|---|---|---|
| `primary` | `--color-primary` | `#146655` | 主按钮、主导航激活、进度条（白字 `6.86:1`） |
| `primaryStrong` | `--color-primary-strong` | `#0E4D40` | 按下态、链接、深墨强调字（浅绿底 `8.38:1`） |
| `primarySoft` | `--color-primary-soft` | `#E3F1EC` | 选中表面、轻量按钮、分段激活态 |
| `onPrimary` | `--color-on-primary` | `#FFFFFF` | 主色按钮与主色发送图标前景 |
| `accent` | `--color-accent` | `#D7EF9A` | 仅限深色信息卡 `#1A332B` 进度填充与重点数字（`10.76:1`） |
| `background` | `--color-background` | `#FFFFFF` | App 页面纯白底色 |
| `canvas` | `--color-canvas` | `#F3F5F4` | 原型展示画布底色 |
| `surface` | `--color-surface` | `#F7F9F8` | 表单容器、搜索框、AI 气泡、指标卡 |
| `surfaceMuted` | `--color-surface-muted` | `#EBEEED` | 分段控制轨道、骨架屏条 |
| `darkSurface` | `--color-dark-surface` | `#1A332B` | 空间锚卡、背诵得分卡、Toast 深色胶囊 |
| `text` | `--color-text` | `#15211D` | 标题与主正文（纯白底 `16.57:1`） |
| `textSecondary` | `--color-text-secondary` | `#3E4D47` | 次级说明正文（纯白底 `8.91:1`） |
| `hint` | `--color-hint` | `#55645E` | 时间、占位、辅助提示（纯白 `6.23:1` / muted `5.34:1`） |
| `readerText` | `--color-reader-text` | `#22302B` | 衬线阅读正文（纯白底 `13.76:1`） |
| `border` | `--color-border` | `#DCE4E0` | 1dp 分割线与轻量容器描边 |
| `borderStrong` | `--color-border-strong` | `#7F938B` | 输入框、次要按钮、可交互边框（`3.26:1`） |
| `success` | `--color-success` / `-soft` | `#216642` / `#E3F2EA` | 完成、掌握、自动纠错应用（`5.96:1`） |
| `warning` | `--color-warning` / `-soft` | `#7D4F0F` / `#FAF0D7` | 待复习、审批、待补充、离线提示（`6.18:1`；边框 `#DFC996`） |
| `error` (`danger`) | `--color-error` / `-soft` | `#A93838` / `#FCE8E6` | 删除、失败、不可撤销操作（`5.39:1`） |
| `info` | `--color-info` / `-soft` | `#2D5C78` / `#E5F0F6` | AI 来源说明、断点续传提示（`6.22:1`） |

### 2.2 学科与功能点缀色

| 语义 | 前景 / 浅底 | 浅底对比度 | 约束用途 |
|---|---|---|---|
| `math` / `report` | `#2E5E7A` / `#E6F0F5` | `6.05:1` | 数学、拍照解题、周报图标点缀 |
| `language` | `#7E4868` / `#F5EBF1` | `5.98:1` | 语言学习、英语资料图标点缀 |
| `memorize` | `#7A5214` / `#F8EEDC` | `6.00:1` | 背诵、记忆任务图标点缀 |
| `review` | `#94412A` / `#F9EAE4` | `5.88:1` | 错题、推荐复习图标点缀 |
| `reading` | `#455692` / `#ECEFFA` | `6.10:1` | 阅读器、资料目录图标点缀 |
| `ai` | `#146655` / `#E3F1EC` | `5.90:1` | AI 助学与主选中态 |

- 登录与注册表单容器使用 `authSurface = #F7F9F8`、`authBorder = #CFDAD5`、`24dp` 四角等圆角、`20dp` 内边距。
- 层级 z-index：`scrim = 50`、`drawer = 60`、`modal = 70`、`toast = 90`。

### 2.3 字体三级纪律、间距、圆角、阴影与动效

- **字体族（`<= 2`）**：UI 为 `Inter` / `Noto Sans SC` / `PingFang SC` / `Microsoft YaHei`（字重 `400 / 500 / 600 / 700`）；长文阅读为 `Noto Serif SC`（行高 `1.88`）。
- **正文严格三级字号（全站无 `< 13sp`）**：
  - `Heading`：`18sp`（`1.125rem`，分区 `h2`、AppBar 标题、深色锚卡标题、阅读章标题）
  - `Body`：`15sp`（`0.9375rem`，全部正文段落、列表标题、任务行、聊天消息气泡、按钮、输入框与阅读正文；子标题与按钮通过字重与色阶区分，不新增离散中间字号）
  - `Small`：`13sp`（`0.8125rem`，时间戳、辅助说明、分段选项与底栏 Tab 标签）
  - 独立豁免显示层级：移动端主屏 `h1` 与大数值指标 `28sp`（`--text-display`），背诵得分大数字 `44sp`，桌面展示页 `h1` `32sp`。
  - 标题最多两行，列表标题单行省略，全部数字开启 `tabular-nums`。
- **间距（4/8 网格）**：`4 / 8 / 12 / 16 / 20 / 24 / 32 / 40 dp`；页面左右边距 `16dp`，卡片内边距 `16–20dp`，分组垂直间距 `24dp`。
- **圆角（6 级）**：`10 / 14 / 18 / 22 / 24 / pill`；输入框与按钮 `14dp`，卡片与分组列表 `18dp`，深色锚卡与快捷浮窗 `22dp`，表单卡与底部弹层 `24dp`。
- **阴影（中性无色）**：Level 1 轻浮滑块 `0 1 3`、Level 2 浮层与选区条 `0 8 24`、Level 3 抽屉与模态 `0 18 44`；普通卡片依靠 `1dp` 细边框定位，禁止堆叠阴影或彩色阴影。
- **动效**：控件按压与切换 `150ms`，页面与弹层 `220ms`，缓动曲线 `cubic-bezier(0.22, 1, 0.36, 1)`；CSS 过渡必须显式列出属性（禁止 `transition: all`）；严格遵循 `@media (prefers-reduced-motion: reduce)`；禁止无限循环动画与打字机特效。

---

## 3. 全屏 Scaffold 与导航规则

每个页面从根部使用 `FullScreenScaffold`：

```text
AppBar 58dp（一级 Tab 左侧为空间抽屉图标；二级页左侧为返回图标；右侧最多 2 个图标操作）
Content (flex: 1, 独立纵向滚动；短页面自然居中留白)
Docked Sheet（仅阅读器快捷 AI 展开时弹性停靠在 Footer 上方，禁止遮挡底栏）
Footer / Composer / FormActions（存在时贴底并避让安全区与键盘）
TabBar 66dp（严格仅 4 个一级主页面：今天、计划、阅读、我的）
```

- 空间切换与管理入口放在一级主页面左上角抽屉，不占用主 Tab。
- AI 助学团会话详情、拍照解题、背诵录音等二级功能页**不显示**底部 `TabBar`。

---

## 4. 组件规格与 49 页 TARGET 原型对齐

| 组件 / 模块 | 核心规格与 Cognora 契约对齐 |
|---|---|
| AppBar & TabBar | AppBar `58dp`；TabBar `66dp`（`21dp` 图标 + `13sp` 标签，仅 4 项一级 Tab） |
| 按钮层级 | 主 / 次 / 轻量 / 危险 / 无边框文字按钮 / 主色发送图标按钮（白字墨绿底 `6.86:1`）；触控热区 `>= 48dp`（图标按钮 `44dp`） |
| 输入与选择控件 | 输入框 `>= 48dp` 必带可见 label；模式与筛选优先采用连体分段控件（`.segmented`）或开关，不堆砌分散按钮墙 |
| 任务行与分组列表 | 任务行采用 Things 3 细线分隔（最小 `64dp` 高，零贴边挤压）；元数据与知识点以纯排版行与状态圆点表达，零静态装饰 chip |
| 审批与补充信息卡 | 审批卡采用裁切贴合的 `4dp` 左侧语义条；`WAITING_APPROVAL` 与 `WAITING_INPUT` 状态互斥，单次会话只呈现当前激活态 |
| 拍照解题与判题（F05） | 单步 `PhotoSolve`（原图 `<= 5 MB` 内存推理不落盘）→ `SOLVE` 结果（含 30 分钟补拍判题提示与永久“加入错题本”）→ 可选 `JUDGE`；超时展示 `4094` 过期页并保留原解题记录 |
| 背诵检查（F06） | 实时录音（`60s` 单次 WS 票据、`<= 120s` 上限）→ 低于 **90%** 阈值显式提示并展示 `RULE / SERVER_AI / HYBRID` 来源，需用户显式确认才写入记录或错题本；移除 `DEFERRED` 资料选段导入 |
| 错题与推荐（F07/F08） | 支持 `priority 1..5`、`0012_0013` 错题编号、**OCR 题干纠错对比（`/api/wrongbook/cleanup`，仅 `TYPO / PUNCTUATION / FORMAT`，`< 0.90` 人工确认）**、推荐单次 `<= 5` / 空间 `<= 50` 及 **`4092` 并发防重 Toast** |
| 资料阅读与快捷 AI（F11） | 仅保留只读精选资料、章节目录与进度保存（移除 `DEFERRED` 文件导入、书签、高亮与笔记）；选区浮层严格仅提供 **“侧窗提问 / 复制 / 取消选择”**（**已下线“保存为对话”**）；快捷 AI 浮窗弹性停靠于底栏上方，支持最小化、关闭与携带前端短历史 `messages` 无状态追问 |
| AI 助学团（F09） | 显式 **“停止生成”** 按钮（`/runs/{runId}/cancel`，提示切后台不中断）、切回前台 **`resyncing`（`after_seq` 续传）** 横幅、服务重启 **`INTERRUPTED` 续发提示** |
| 空间与端侧设置（F02/F03） | 空间设置支持 **清空考试倒计时（`DELETE /countdown`）**；端侧模型明确展示 **`MiniCPM-V-4.7-1B`（INT4）** 与 **T0–T3** 设备性能分级；移除登录页与个人中心未实现的虚假入口 |

完整 49 页（6 核心页 + 43 子流程页）高保真原型与交互状态矩阵见 [知间-ui-v10.html](design/知间-ui-v10.html)。

---

## 5. 页面状态、MVI 与无障碍约束

1. **完整页面状态**：每个功能页必须明确处理 `Loading`（首屏骨架）、`Empty`（原因 + CTA）、`Error`（含 `4094` 判题过期、`4092` 重复提交防重 Toast 与无重试权限错误）、`Offline`（只读缓存禁写）、`Streaming`（显式停止生成、唯一终态）、`Resyncing`（`after_seq` 断点续传与缓冲淘汰同步）、`Interrupted`（服务重启可续发恢复）、`Waiting Input / Approval`（状态互斥）、`Disabled`（`4091` 无激活空间引导）、`Success`、`Degraded`（明确区分 `SERVER_AI` / `EDGE_MODEL` / `RULE` 来源）。
2. **MVI 约束**：Composable 仅消费不可变 `UiState` 并发出 `UiIntent`；一次性导航与 Toast（含 `4092`）走 `UiEffect`；Reducer 保持纯函数以便 `commonTest` 测试；页面不得直接调用网络、数据库或平台 API。
3. **无障碍**：所有图标按钮必须提供 `contentDescription` / `accessibilityLabel`；颜色不得作为成功/失败/选中的唯一指示，必须配文字或图标；支持系统字体缩放、焦点可见环与屏幕阅读器语义顺序。
4. **验收状态**：`v10` 精炼版已与 Cognora 重构契约及 `gemini-frontend-design` 工艺标准对齐；后续 Phase 4 先做最小协议对齐，Phase 6 按本标准推进 Compose 全量重整与真机截图基线验收（`360dp / 390dp / 412dp`）。
