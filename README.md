# 知间 (ZhiJian)

AI 赋能的模板化学习空间与自定义助学团协作 App，面向考研、英语四六级等备考场景。

## 核心功能

- **学习空间管理**：支持模板空间（考研/四六级）与自定义空间，按场景组织学习目标与功能
- **居家学习驾驶舱**：本周概览、完成情况、今日任务与弱项提醒，含倒计时组件
- **拍照判题**：SSE 流式判题（真 DeepSeek 流式），四级 AI 级联降级 + 规则引擎兜底，自动沉淀错题
- **背诵检查**：LCS 动态规划精准比对 + AI 实时建议，低分自动入错题本
- **错题本与推荐**：错题归档、标签归类、定向推荐训练
- **学习计划**：日/周/阶段计划创建与追踪，支持滑动操作完成/删除
- **AI 助学团**：4 角色多智能体编排（Solver + Reviewer 并行 → Coach），8 个关键词工具，流式 SSE 实时输出
- **学习空间小功能**：资料清单、写作模板、院校信息卡、真题打卡、政治背诵清单等均持久化

## 技术架构

### 后端 (backen-ktor/)

| 层级 | 技术 |
|---|---|
| 框架 | Kotlin + Ktor 3.1 |
| 数据库 | MySQL 8 + Exposed ORM（自动迁移） |
| DI | Koin |
| 密码 | BCrypt (JBCrypt) |
| AI | DeepSeek API（原生 HTTP，零第三方封装） |
| 流式 | 手写 SSE（`SseSession` + `Channel` 桥接），真 token 级流式 |

详细架构见 [CLAUDE.md](./CLAUDE.md)。

### 前端 (front/)

| 层级 | 技术 |
|---|---|
| 框架 | Kotlin Multiplatform + Compose Multiplatform |
| 网络 | Ktor Client |
| 本地 AI | ML Kit 中文 OCR / Vosk 语音识别 |
| 平台 | Android（iOS 入口预留） |

## 快速开始

### 1. 数据库

```sql
CREATE DATABASE edu_app CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
```

导入建表脚本与种子数据：
```sql
USE edu_app;
SOURCE backen-ktor/src/main/resources/schema.sql;
SOURCE backen-ktor/src/main/resources/seed.sql;
```

> Ktor 后端也会自动建表（Exposed `createMissingTablesAndColumns`），手动执行 SQL 可精确控制初始状态。

### 2. 启动后端

```powershell
cd backen-ktor
$env:DEEPSEEK_API_KEY="sk-xxx"  # 可选，无密钥 AI 会自动降级
.\gradlew.bat run
# → http://localhost:8080
```

数据库默认连接 `localhost:3306/edu_app`，可通过环境变量 `MYSQL_URL`/`MYSQL_USER`/`MYSQL_PASSWORD` 覆盖。

### 3. 启动前端

```powershell
cd front
# 创建 local.properties（参考 local.properties.example）
echo sdk.dir=D\:\\Android\\Sdk > local.properties
echo backendBaseUrl=http://10.0.2.2:8080 >> local.properties
.\gradlew.bat :composeApp:installDebug
```

## 演示账号

| 用户名 | 密码 | 说明 |
|---|---|---|
| `demo` | `demo123` | 考研场景（POSTGRAD 空间，D-146） |
| `cet` | `cet123` | 四六级场景（CET 空间，D-139） |
| `postgrad` | `pg123` | 考研场景（POSTGRAD 空间，D-145） |

种子数据文件：`backen-ktor/src/main/resources/seed.sql`
（含 3 账号、4 空间、15 条计划、11 条错题、6 条背诵记录、6 条推荐、5 条周报、11 个知识标签、AI 对话历史）

## 主要 API

| 模块 | 路由 |
|---|---|
| 认证 | `POST /api/auth/register` `POST /api/auth/login` `PATCH /api/auth/profile` |
| 学习空间 | `GET/POST /api/spaces` `GET /api/spaces/current` `POST /api/spaces/{id}/activate` |
| 学习计划 | `GET /api/plans/week` `POST /api/plans` `PATCH /api/plans/{id}` `DELETE /api/plans/{id}` |
| 拍照判题 | `POST /api/analyze/photo` `POST /api/analyze/photo/stream`（SSE） |
| 背诵检查 | `POST /api/analyze/recite` `POST /api/analyze/recite/stream`（SSE） |
| AI 助学团 | `POST /api/assistant/chat` `POST /api/assistant/chat/stream`（SSE） |
| 错题本 | `GET/POST /api/wrong-book` |
| 推荐 | `GET /api/recommendations` |
| 周报 | `GET /api/reports/weekly` |

## 测试

```powershell
# 后端
cd backen-ktor && .\gradlew.bat test

# 前端
cd front && .\gradlew.bat :composeApp:testDebugUnitTest
```

## 项目结构

```
complection/
├── backen-ktor/                   # Ktor 后端（当前主力）
│   ├── src/main/kotlin/.../
│   │   ├── api/dto/               # API DTO
│   │   ├── domain/                # 领域模型/仓储接口/用例/引擎
│   │   ├── data/                  # Exposed 仓储实现
│   │   ├── integration/ai/        # AI 端口 + DeepSeek 适配器
│   │   ├── plugin/                # Ktor 插件
│   │   ├── routing/               # 路由 + SSE
│   │   └── di/                    # Koin DI
│   └── src/main/resources/
│       ├── application.conf       # HOCON 配置
│       └── seed.sql               # 演示种子数据
├── front/                         # Kotlin Multiplatform 前端
│   └── composeApp/
├── backen-springboot-legacy/      # 旧 Spring Boot 后端（历史参考）
├── docs/                          # 架构图等资料
└── CLAUDE.md                      # 详细架构文档
```

## 环境要求

- JDK 21（`D:\jdk`）
- Android SDK
- MySQL 8
- Gradle 9.6.1（wrapper 内置）
