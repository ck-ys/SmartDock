<p align="center">
  <img src="docs/images/hero-r7.png" alt="SmartDock: bring your AI assistant into the business systems you already run. Open-source agent workbench with real data queries, real workflows, and approval before writes" width="100%">
</p>

<p align="center">
  <b><a href="#quick-start">10-minute quick start →</a></b> ｜
  <a href="docs/project-summary.html">Current version overview</a> ｜
  <a href="README.md">中文（权威完整版）</a>
</p>

**SmartDock is an open-source agent workbench** for real data and real workflows: Markdown skills launch with one click, tool calls stay visible, and write operations wait for confirmation before execution. A reusable user-profile and behavior-analytics engine ships in the same process. Apache-2.0.

> This is an English summary. The **Chinese [README.md](README.md) is authoritative** for commands, safety details, and documentation.

## What it does

| Capability | What you get | Docs |
|---|---|---|
| Agent chat | ReAct tool loop, AGUI/SSE streaming, visible tool steps and token/credit usage | [agent-engine.md](docs/agent-engine.md) |
| One-click skills | `SKILL.md` skills with progressive disclosure; clicking a card fills the prompt without sending | [agent-engine.md](docs/agent-engine.md) |
| Approval before writes | Default “Ask” mode stops writes at an approval card; cancel leaves no change, confirm executes with audit | [agent-engine.md](docs/agent-engine.md) |
| Automation | One sentence + one schedule; read-only run on time, results in notifications and the session | [usage.md](docs/usage.md) |
| Folder tasks | Pick a local folder, upload copies only, flat per-task files in the right panel for preview and reference | [usage.md](docs/usage.md) |
| Analytics & profiles | Session reconstruction, funnels, retention, segments, scoring snapshots and review | [profile-engine.md](docs/profile-engine.md) |
| Optional sandbox (off by default) | One-shot non-root container with time/memory limits; route isolation differences documented | [sandbox.md](docs/sandbox.md) |

<p align="center">
  <img src="docs/images/screenshots/01-workspace-ask.gif" width="760" alt="Real workbench session: asking what todos the user has, the assistant calls a read-only tool and answers with visible tool steps">
  <br><sub>Real recording: ask → read-only tool call → answer → expand tool steps (demo data).</sub>
</p>

## Architecture

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/panorama-dark.svg">
    <img src="docs/images/panorama.svg" alt="SmartDock product panorama: Agent Workspace, Enterprise Admin and business systems; the assistant and profile engines share one process and do not depend on each other; tool SPI and business events are the two integration lines" width="100%">
  </picture>
</p>

Two independent engines run in one process: business systems feed events to the profile engine, and business capabilities plug into the assistant through a tool SPI. The platform baseline adds multi-tenancy, permissions, billing, audit, file security, scheduling, and monitoring.

- **One request**: ingress → ReAct tool loop → tool execution / approval card → AGUI/SSE stream; model decorators and permission gates apply to the same request.
- **Writes**: read-only tools run directly; in default “Ask” mode write tools stop at a confirmation card before touching real data.
- **Stack**: Spring Boot 3.5 / Java 21 / PostgreSQL 17 / Redis 7; Vue 3.5 / Vite / Element Plus / TypeScript; AgentScope 2.1.0-beta2 and Spring AI 1.1.5.

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/architecture-overview-dark.svg">
    <img src="docs/images/architecture-overview.svg" alt="SmartDock technical architecture: clients reach the workspace and admin console; the two engines and built-in demo share one process; the platform baseline provides multi-tenancy, permissions, billing, audit, file security and scheduling; data and external services include PostgreSQL, Redis, MinIO, model providers, MCP and optional sandbox" width="760">
  </picture>
  <br><sub>Technical architecture: clients → two engines and built-in demo → platform baseline → data and external services.</sub>
</p>

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/ai-flow-dark.svg">
    <img src="docs/images/ai-flow.svg" alt="Agent request flow: input passes authentication and the AGUI endpoint into the model call; model decorators, permission gates and platform or business tools collaborate; writes stop at a confirmation card; results stream back over AGUI events and SSE, then persist with audit records" width="760">
  </picture>
  <br><sub>One request: ingress → ReAct tool loop → permission and confirmation gates → AGUI/SSE stream → persistence and audit.</sub>
</p>

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/deploy-topology-dark.svg">
    <img src="docs/images/deploy-topology.svg" alt="SmartDock deployment topology: browsers connect only to the frontend; the frontend calls the backend over REST and SSE; the backend connects to PostgreSQL, Redis, MinIO and model providers; the sandbox container is optional and off by default" width="100%">
  </picture>
  <br><sub>Deployment topology: browsers → frontend → backend → PostgreSQL / Redis / MinIO and model providers; the sandbox container is off by default and enabled when needed.</sub>
</p>

See [architecture.md](docs/architecture.md), [diagrams.html](docs/diagrams.html), and [project-summary.html](docs/project-summary.html) (all in Chinese).

## Quick start

Pick a route for your environment first. All routes run the same backend and frontend; only how PostgreSQL / Redis are provided and whether Docker-backed optional features are available differs.

| Your environment | Recommended route | Setup | Available features |
|---|---|---|---|
| Linux / macOS, or Windows 10/11 + WSL2 + Docker Desktop | **Route A: Docker Compose** | Build jar/dist, then `docker compose up -d --build` | All core features; sandbox and document conversion are optional (off by default, see deploy guide) |
| Windows only, no WSL2 / Docker Desktop | **Route B: native Windows (PowerShell)** | Native JDK/Maven/Node + local or remote PostgreSQL 17 and Redis 7 | All core features; no Docker sandbox, no PPT-to-PDF / PPT preview |
| WSL2 without Docker Desktop | **Route C (Linux native inside WSL2)**, or Route B | Install native dependencies and run shell scripts | Same as Route B; no Docker sandbox or document conversion |
| Linux / macOS bare metal without Docker | **Route C: native Linux / macOS** | Native PostgreSQL 17 / Redis 7 + shell scripts | Same as Route B; no Docker sandbox or document conversion |

**Capability boundaries** (so you do not hit a dead end halfway):

| Capability | Route A (Docker Compose) | Routes B / C (native, no Docker) |
|---|---|---|
| Chat, skills, write-action confirmation, automations, external MCP tools | Yes | Yes |
| Session folder (upload copies; text / Word / Excel / PDF preview) | Yes | Yes |
| Document toolbox `doc_toolbox` (read/edit Excel, Word, PPT, PDF; save-as and save as Word) | Yes | Yes (runs inside the backend JVM, no Docker) |
| User profile, analytics, enterprise admin | Yes | Yes |
| Assistant script execution (sandbox) | Optional, off by default; configure OpenSandbox or the Docker channel per [sandbox guide](docs/sandbox.md) | No (needs Docker; on Windows this requires Docker Desktop + WSL2) |
| PPT / PPTX to PDF, PPT inline preview | Optional, off by default; enable conversion workers per [deploy guide](docs/deploy.md) | No (requires Docker conversion workers; legacy `.ppt` must first be saved as `.pptx`) |
| Session attachments / avatars (object storage) | Yes (MinIO is part of Compose) | Optional: install or connect MinIO / S3-compatible storage; core chat and session files work without it |

> All routes need PostgreSQL 17 and Redis 7. Model provider keys are never in the repo: enter them after startup at Enterprise Admin → Platform Settings → AI Models & Keys. MinIO, sandbox and document conversion are optional.

**Required settings** (Routes B/C write `backend/config/smartdock.yml`; Route A sets the matching variables in `deploy/.env`)

| YAML key / environment variable | Purpose | Requirement |
|---|---|---|
| `smartdock.encrypt.ai-config-key` / `SMARTDOCK_AI_CONFIG_KEY` | Encrypts provider API keys stored in the database | 16/24/32 visible ASCII chars; the two keys must differ |
| `smartdock.encrypt.mcp-headers-key` / `SMARTDOCK_MCP_HEADERS_KEY` | Encrypts MCP request-header tokens stored in the database | Same; the two keys must differ |
| `smartdock.bootstrap.token` / `SMARTDOCK_BOOTSTRAP_TOKEN` | First-owner token for `/bootstrap` on a fresh database | ≥16 chars; not needed for existing data |

- Why external config: provider API keys and MCP header tokens are encrypted before storage in PostgreSQL; real secrets stay only in gitignored local/trusted-server config or environment variables — never committed and never packaged into the jar.
- Existing databases must keep their original two encryption keys; regenerating them makes old ciphertext unreadable (rotation: see [deploy guide](docs/deploy.md)).
- `.env` in Route A and the YAML keys in Routes B/C are two ways to set the same settings; containers/CI can keep using the three environment variables.

### Route A: Docker Compose (Linux / macOS / Windows + WSL2 + Docker Desktop)

Prerequisites: Docker Engine 24+ and Docker Compose v2; the build machine also needs JDK 21, Maven 3.8+ and Node.js ≥ 20.19.

Run from the repository root:

```bash
# 1) Build artifacts (backend/ruoyi-admin/target/ruoyi-admin.jar and frontend/dist/)
(cd backend && mvn clean package -DskipTests)
(cd frontend && npm install && npm run build:prod)

# 2) Prepare config and start the stack
cd deploy
cp .env.example .env
# Edit .env: at least set
#   POSTGRES_PASSWORD / REDIS_PASSWORD / MINIO_PASSWORD
#   SMARTDOCK_AI_CONFIG_KEY and SMARTDOCK_MCP_HEADERS_KEY (run `openssl rand -base64 24` twice; they must differ)
#   for a fresh database also set SMARTDOCK_BOOTSTRAP_TOKEN (`openssl rand -hex 16`)
docker compose up -d --build
```

- Check `docker compose ps`: the five core services should be running/healthy. Open `http://localhost` (`HTTP_PORT` defaults to 80): a fresh database goes to `/bootstrap`, where `SMARTDOCK_BOOTSTRAP_TOKEN` creates the first owner and forces a password change; existing databases log in directly.
- On Windows this route needs **Docker Desktop with the WSL2 backend (Linux containers)**; run the commands in a WSL2 Linux shell. Compose starts only the five core services (postgres, redis, minio, backend, frontend); enable sandbox or document conversion separately per the deploy guide.
- Full environment variables, data directories, upgrades and backups: [deploy guide](docs/deploy.md).

### Route B: native Windows (no WSL2 / Docker Desktop)

Prerequisites: Windows 10/11, JDK 21, Maven 3.8+, Node.js ≥ 20.19, PostgreSQL 17 and a reachable Redis 7.

- Install PostgreSQL 17 with the official Windows installer and add `C:/Program Files/PostgreSQL/17/bin` to PATH (or use full paths to psql).
- There is no official native Redis 7 build for Windows: connect to a remote Linux Redis 7, or install a Redis 7-compatible service on Windows. The examples assume `127.0.0.1:6379`.
- Object storage (attachments/avatars) is optional: skip MinIO for core use, or start MinIO on Windows / connect to a remote one and update the `endpoint` in `sys_oss_config`.

Run in PowerShell from the repository root:

```powershell
# 1) Create the database and apply baseline SQL (optional 05 demo data is skipped by default)
$env:PGCLIENTENCODING = "UTF8"
createdb -U postgres -E UTF8 smartdock
$sqlFiles = @(
  'backend/script/sql/baseline/01_schema.sql',
  'backend/script/sql/baseline/02_reference.sql',
  'backend/script/sql/baseline/03_identity.sql',
  'backend/script/sql/baseline/04_role_menu.sql',
  'backend/script/sql/baseline/06_profile_protocol.sql',
  'backend/script/sql/baseline/07_analytics.sql'
)
$sqlFiles += (Get-ChildItem 'backend/script/sql/migration/*.sql' | Sort-Object Name | ForEach-Object { $_.FullName })
foreach ($f in $sqlFiles) {
  psql -v ON_ERROR_STOP=1 -U postgres -d smartdock -f $f
  if ($LASTEXITCODE -ne 0) { throw "SQL failed: $f" }
}

# 2) Generate config, build and start the backend (8090)
cd backend
./script/bin/init-backend-config.ps1
mvn clean package -DskipTests
./script/bin/start-backend.ps1
```

- `init-backend-config.ps1` writes gitignored `backend/config/smartdock.yml` and prints the first-boot token. Existing databases should skip it and fill their original two keys (plus optional token) into that file; template: `backend/config.example.yml`.
- The backend defaults to local `127.0.0.1:5432/smartdock` and `127.0.0.1:6379/0`. Override user, password, host or port by appending Spring arguments:

```powershell
./script/bin/start-backend.ps1 --spring.datasource.dynamic.datasource.master.password='your-db-password' --spring.data.redis.password='your-redis-password'
```
- Keep the backend terminal running until `Started DromaraApplication` appears; open another PowerShell for the frontend:

```powershell
cd frontend
npm install
npm run dev
```

Open `http://localhost:5188`; a fresh database goes to `/bootstrap` with the token printed above to create the first owner and change the password. Then enter a model provider key at Enterprise Admin → Platform Settings → AI Models & Keys and return to the Agent Workspace to chat, use skill cards and see confirmation cards. Core features need no Docker; sandbox and document conversion are unavailable on this route (the UI reports that explicitly).

### Route C: native Linux / macOS (no Docker; also WSL2 without Docker Desktop)

Prerequisites: JDK 21, Maven 3.8+, Node.js ≥ 20.19, PostgreSQL 17 and Redis 7. Install and start PostgreSQL and Redis with your package manager. For WSL2 without Docker Desktop, install these inside WSL2 and run all commands in the WSL2 terminal.

```bash
# 1) Create the database and apply baseline SQL (optional 05 demo data is skipped by default)
export PGCLIENTENCODING=UTF8
createdb -U postgres -E UTF8 smartdock
for f in backend/script/sql/baseline/01_schema.sql backend/script/sql/baseline/02_reference.sql \
         backend/script/sql/baseline/03_identity.sql backend/script/sql/baseline/04_role_menu.sql \
         backend/script/sql/baseline/06_profile_protocol.sql backend/script/sql/baseline/07_analytics.sql; do
  psql -v ON_ERROR_STOP=1 -U postgres -d smartdock -f "$f" || break
done
for f in backend/script/sql/migration/*.sql; do
  psql -v ON_ERROR_STOP=1 -U postgres -d smartdock -f "$f" || break
done

# 2) Generate config, build and start the backend (8090)
cd backend
./script/bin/init-backend-config.sh
mvn clean package -DskipTests
./script/bin/start-backend.sh
```

Keep the backend terminal running until `Started DromaraApplication` appears; open another terminal for the frontend:

```bash
cd frontend
npm install
npm run dev
```

Open `http://localhost:5188`; a fresh database goes to `/bootstrap` with the token to create the first owner and change the password, then enter a model key in Enterprise Admin. If your connection is not the local default, append Spring override arguments after `start-backend.sh`:

```bash
./script/bin/start-backend.sh --spring.data.redis.password='your-redis-password'
```

Without Docker, sandbox script execution and document conversion are unavailable; use Route A or install Docker and follow the [deploy guide](docs/deploy.md) to enable them.

## Boundaries and honest notes

- This is a runnable open-source reference implementation, not a turnkey SaaS product. Bring your own model keys, replace default passwords, and complete your organization’s security review.
- **Sandbox is off by default.** Local Docker isolation has `--network none`, read-only root, and pids 128; OpenSandbox has no network isolation or read-only root and limits 1 CPU / 512 MiB / pids 4096. See [sandbox.md](docs/sandbox.md).
- **No accounts are preloaded by the production baseline.** Demo accounts exist only after manually loading `05_demo_data.optional.sql`; demo data is synthetic, not business results.
- Writes are guarded by HITL confirmation in the default mode; other run modes relax it by design. Model output is not guaranteed correct — keep evidence and audit trails for important decisions.
- Keep real encryption keys out of git: use environment variables or a gitignored external YAML such as `backend/config/smartdock.yml`; rotate them in the provider console as well after changing them.

## Documentation & license

- Chinese [README.md](README.md) (source of truth) ｜ [Current version overview](docs/project-summary.html)
- [Architecture](docs/architecture.md) ｜ [Agent engine](docs/agent-engine.md) ｜ [Profile engine](docs/profile-engine.md) ｜ [Deployment](docs/deploy.md) ｜ [Sandbox](docs/sandbox.md) ｜ [Design decisions](docs/design-decisions.md) ｜ [Roadmap](docs/roadmap.md)

Apache License 2.0 — see [LICENSE](LICENSE). Built on RuoYi-Vue-Plus 5.6.1 (MIT), AgentScope (Java) 2.1.0-beta2 (official BOM), and Spring AI 1.1.5.
