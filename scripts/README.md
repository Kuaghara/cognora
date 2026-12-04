# Infrastructure Scripts（Cognora）

> 关联文档：[执行计划](../docs/07-refactor-execution-plan.md) ｜ [架构与 AI 工作流](../docs/02-architecture-and-ai-workflows.md)

本目录脚本用于本地工具链激活、环境体检、开发期 mTLS 证书生成与本地模型拉取，不自动安装软件或改动业务源码。

## 1. 准备环境变量

```powershell
Copy-Item .env.example .env
```

编辑 `.env` 填写本地开发凭据。按新架构仅存在**单个 MySQL 实例与单库 `cognora`**（`MYSQL_*` / `BUSINESS_DB_DSN`）以及 DeepSeek API Key，不再配置独立的 `AI_DB_*`。

## 2. 工具链自检与激活

D 盘已安装便携工具链（`D:\tools\zhijian-dev\`：Go、`buf`、`golangci-lint`、`uv`、`protoc`、Docker Desktop、Python 3.12）：

```powershell
. .\scripts\activate-dev-toolchain.ps1
.\scripts\check-env.ps1
```

> 必须使用点号（`.`）在当前 PowerShell 会话中加载 `activate-dev-toolchain.ps1`。脚本会自动创建缺失子目录，并将本会话内所有构建/依赖/Lint/模型缓存及临时目录统一路由到 `D:\tools\zhijian-dev\cache\`，避免占用 C 盘：

| 类别 | 环境变量 | D 盘目录（相对 `D:\tools\zhijian-dev\cache\`） |
| --- | --- | --- |
| Go | `GOCACHE` / `GOMODCACHE` / `GOTMPDIR` / `GOLANGCI_LINT_CACHE` / `BUF_CACHE_DIR` | `go-build`、`go\mod`、`go-tmp`、`golangci-lint`、`buf` |
| Python / ML | `UV_CACHE_DIR` / `UV_PYTHON_INSTALL_DIR` / `UV_TOOL_DIR` / `PIP_CACHE_DIR` / `RUFF_CACHE_DIR` | `uv`、`uv-python`、`uv-tools`、`pip`、`ruff` |
| 模型 / 前端工具 | `HF_HOME` / `HUGGINGFACE_HUB_CACHE` / `MODELSCOPE_CACHE` / `TORCH_HOME` / `XDG_CACHE_HOME` / `NPM_CONFIG_CACHE` / `PYRIGHT_PYTHON_CACHE_DIR` | `huggingface`、`huggingface\hub`、`modelscope`、`torch`、`xdg`、`npm`、`pyright-python` |
| Kotlin / Android | `GRADLE_USER_HOME` / `KONAN_DATA_DIR` / `ANDROID_USER_HOME` | `gradle`（若环境已配置非 `C:` 路径如 `D:\GradleCache` 则复用）、`konan`、`android` |
| 会话临时目录 | `TEMP` / `TMP` | `tmp` |

## 3. 生成开发期 mTLS 证书

```powershell
.\scripts\generate-dev-certs.ps1
```

产物位于 `config/certs/`（`dev-ca.*`、`business-api.*`、`ai-service.*`），仅限本地开发与 Compose 容器间双向认证（mTLS），严禁提交至 Git 或用于生产。

## 4. Compose 拓扑边界（重构目标）

`docker-compose.yml` 定义 5 个核心服务：

- `mysql`：唯一 MySQL 8.4 实例（单库 `cognora`），仅挂载给 `business-api`；
- `redis`：Redis 7.4，开启 AOF 混合持久化、`--maxmemory 256mb`、`--maxmemory-policy volatile-lru`，仅 `business-api` 可达；
- `business-api` & `business-api-healthcheck`：唯一对外暴露 HTTP（默认宿主机 `18080`）；
- `ai-service`：完全无状态，只连内网 `service-net`（用于接收 gRPC 与访问 LLM Provider）和只读 `./models` 卷，**不连 MySQL 与 Redis**。
