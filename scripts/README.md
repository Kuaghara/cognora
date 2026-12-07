# Infrastructure scripts

These scripts support M0-03 and the local M1-05 deployment baseline. They do not install software, start services automatically, or modify service source code.

## 1. Prepare environment variables

```powershell
Copy-Item .env.example .env
```

Edit `.env` and replace every development placeholder. The Compose stack deliberately fails when required database, JWT, internal-auth, or DeepSeek values are empty.

`business-api` receives `BUSINESS_DB_DSN` and the application JWT/internal-auth secrets. `ai-service` receives `AI_DB_DSN` and LLM provider keys. Those groups must not be mixed.

Keep `BUSINESS_API_HTTP_PORT=18080` on the host. Internal service ports and readiness URLs are overridable through the `*_INTERNAL_*` and `*_READY_URL` variables in `.env.example`; their defaults must stay aligned with `config/app.yaml`.

## 2. Check the workstation

```powershell
.\scripts\check-env.ps1
```

The script reports `OK`, `MISSING`, or `WARN` for Go, uv, buf, protoc, Docker, Python, adb, Java, Git, `config/app.yaml`, the Android SDK, OpenSSL, and expected service Dockerfiles. It exits with code `1` while any required tool is `MISSING`.

## 3. Generate development mTLS certificates

OpenSSL is required. The script checks PATH and the standard Git for Windows installation directory; it never installs software.

```powershell
.\scripts\generate-dev-certs.ps1
```

Generated files under `config/certs/`:

```text
dev-ca.crt
dev-ca.key
business-api.crt
business-api.key
ai-service.crt
ai-service.key
dev-ca.srl
```

Both service certificates contain the `serverAuth` and `clientAuth` extended key usages. SANs cover the Compose service name, `localhost`, and `127.0.0.1`. The certificates are development-only and must not be committed or reused in production.

Use `-Force` only when intentionally rotating the local development CA and service certificates.

## 4. Compose boundary

`docker-compose.yml` defines:

- `business-api` and `ai-service`
- `business-api-healthcheck`, a small sidecar that checks the distroless `business-api` readiness endpoint
- one physically separate MySQL service, account, password, volume, and network per service
- an internal-only `ai-redis`
- no host port for either gRPC endpoint or the AI health endpoint
- only `business-api` HTTP published to the host, default `18080` to avoid Windows port conflicts
- service-to-service mTLS with per-service certificate/key and CA-only mounts; the CA private key never enters a service container
- explicit mTLS identities from `config/app.yaml`: `business-api` trusts only `ai-service`, and `ai-service` trusts only `business-api`
- environment-injected secrets
- health checks and startup dependencies for applications, MySQL, and Redis; the business API readiness check is delegated to an Alpine sidecar because its distroless image has no shell or wget

The shared service network is intentionally not marked `internal` because `ai-service` must be able to reach the configured external LLM provider. Database and Redis networks are internal.

## 5. Current verification limit

`docker-compose.yml` references `business-api/Dockerfile` and `ai-service/Dockerfile`. Those Dockerfiles are owned by M1-02/M1-03 and must expose the configured HTTP health endpoints (`business-api` uses `/readyz`; `ai-service` uses `/health/ready`). If either Dockerfile or endpoint is absent, M1-05 remains structurally complete but cannot pass `docker compose up --build`.

After the service skeletons are present:

```powershell
docker compose config
docker compose up --build
docker compose ps
```

## 6. D-drive development toolchain

Portable tools are installed under:

```text
D:\tools\zhijian-dev\
├─ go\
├─ gopath\bin\buf.exe
├─ uv\
├─ protoc\
├─ cache\
└─ downloads\

D:\Docker\DockerDesktop\        Docker Desktop 4.99.0
D:\Docker\data\                 WSL Docker data root
D:\Python312\                    Python 3.12.10
```

Use this in a new PowerShell session when the tool PATH is not inherited:

```powershell
. .\scripts\activate-dev-toolchain.ps1
```

The script only modifies the current process environment. The machine's user PATH has also been configured to prioritize these directories, the Docker CLI, and `D:\Python312`.
