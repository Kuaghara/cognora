# 知间（ZhiJian）- AI 赋能的学习辅助 App

“知间”是一个面向备考与日常学习场景的学习辅助应用。
项目以“学习空间”为核心，结合拍照判题、背诵评测、错题沉淀、推荐练习和多角色 AI 助教协作，支持从学习执行到复盘优化的闭环。

## 1. 核心能力

- 学习空间管理：支持自定义空间与模板化空间（考研/CET/通用）。
- AI 助教协作：支持多角色协同（Coordinator/Solver/Reviewer/Coach）与失败降级。
- 拍照搜题与判题：支持拍题解析、错因提炼、知识标签沉淀。
- 背诵评测：支持背诵对比、缺漏词与建议反馈。
- 错题本与推荐：支持错题汇总、标签统计、个性化推荐生成。
- 计划管理：支持日/周计划创建、更新、删除与汇总。
- 学习空间小功能持久化：资料清单、写作模板、院校卡片、真题打卡、政治清单等通过统一接口持久化。

## 2. 技术栈

### 前端（`front`）

- Kotlin Multiplatform + Compose Multiplatform
- Ktor Client + Kotlinx Serialization
- Android 端集成 ML Kit（中文 OCR）、Vosk（语音相关）

### 后端（`backen`）

- Kotlin + Spring Boot 3
- Exposed + MySQL 8
- DeepSeek API + Koog（编排能力）
- SSE 流式响应（拍题/背诵/助教）

## 3. 仓库结构

```text
complection/
├─ backen/   # Kotlin + Spring Boot 后端
│  └─ src/main/resources/sql/
│     ├─ edu_app_schema.sql
│     └─ edu_app_seed_data.sql
└─ front/    # Kotlin Multiplatform + Compose 前端
   ├─ composeApp/
   └─ iosApp/
```

## 4. 本地启动

## 4.1 启动后端

1. 进入后端目录：

```powershell
cd backen
```

2. 准备环境变量文件（可选但推荐）：

```powershell
copy .env.example .env
```

3. 初始化数据库（MySQL 8）：

```sql
-- 先执行建表
source src/main/resources/sql/edu_app_schema.sql;
-- 再执行种子数据
source src/main/resources/sql/edu_app_seed_data.sql;
```

4. 启动服务：

```powershell
.\gradlew.bat bootRun
```

默认端口：`http://localhost:8080`

## 4.2 启动前端（Android）

1. 进入前端目录：

```powershell
cd front
```

2. 准备本地配置：

```powershell
copy local.properties.example local.properties
```

关键配置项：

- `sdk.dir`：本机 Android SDK 路径
- `backendBaseUrl`：后端地址
  - Android 模拟器建议：`http://10.0.2.2:8080`
  - 真机局域网：`http://<你的局域网IP>:8080`
- `baiduApiKey` / `baiduSecretKey`：如需相关语音能力可配置

3. 编译安装调试包：

```powershell
.\gradlew.bat :composeApp:installDebug
```

也可直接在 Android Studio 中运行 `composeApp`。

## 5. 演示账号（种子数据）

- 用户名：`demo` / `test` / `root`
- 默认演示密码：`password`

说明：后端登录逻辑对这三个种子账号包含兼容处理（用于演示环境快速登录）。

## 6. 常用后端接口（节选）

- 认证：`/api/auth/*`
- 学习空间：`/api/spaces/*`
- 计划：`/api/plans/*`
- 拍题/背诵分析：`/api/analyze/*`（含 SSE 流式）
- 助教会话：`/api/assistant/*`（含 SSE 流式）
- 错题与推荐：`/api/wrongbook`、`/api/recommendations`

## 7. 测试命令

后端：

```powershell
cd backen
.\gradlew.bat test
```

前端：

```powershell
cd front
.\gradlew.bat test
```

---

