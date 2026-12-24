<h1 align="center">
  <img src="docs/images/hero-r7.png" alt="SmartDock: bring your AI assistant into the business systems you already run. Open-source agent workbench with real data queries, real workflows, and approval before writes" width="100%">
</h1>

<p align="center">
  <b><a href="#quick-start">Three-step quick start →</a></b> ｜
  <a href="#script-sandbox-off-by-default">Script sandbox (off by default)</a> ｜
  <a href="docs/project-summary.html">Current version overview</a> ｜
  <a href="README.md">中文（权威完整版）</a>
</p>

**SmartDock is an open-source agent workbench** for real data and real workflows: Markdown skills launch with one click, tool calls stay visible, and write operations wait for confirmation before execution. A reusable user-profile and behavior-analytics engine ships in the same process. Apache-2.0.

**Who it is for**: business teams turning SOPs into skills ｜ operations asking who is active and where users drop off ｜ admins managing permissions, cost and audit ｜ developers integrating their own business systems.

**How to try**: both options first build locally (JDK 21 / Maven 3.8+ / Node.js ≥ 20.19) and need PostgreSQL 17 + Redis 7 (started by containers in the Docker option); log in with your own model key → [Quick start](#quick-start).

> This is an English summary. The **Chinese [README.md](README.md) is authoritative** for commands, safety details, and documentation.

## What it does

> Fresh installs start with core capabilities only: the five business modules (profile / billing / risk / mission / file security), the script sandbox and document conversion are off by default. Turn them on in Platform Settings when needed.

| Capability | What you get | Docs |
|---|---|---|
| File handling | Pick a project folder, ask the assistant to summarise, edit or generate results, and the outputs come back to the session folder for preview or download | [usage.md](docs/usage.md) |
| Agent chat | ReAct tool loop, AGUI/SSE streaming, visible tool steps and token/credit usage. Requires the Mission module for the todo example | [agent-engine.md](docs/agent-engine.md) |
| One-click skills | `SKILL.md` skills with progressive disclosure; clicking a card fills the prompt without sending | [agent-engine.md](docs/agent-engine.md) |
| Approval before writes | Default “Ask” mode stops writes at an approval card; cancel leaves no change, confirm executes with audit | [agent-engine.md](docs/agent-engine.md) |
| Automation | One sentence + one schedule; read-only run on time, results in notifications and the session | [usage.md](docs/usage.md) |
| Script sandbox (off by default) | Confirm the script first, then it runs in a one-off container; new files come back to the session folder and uploaded originals are left untouched | [sandbox.md](docs/sandbox.md) |
| Analytics & profiles | Session reconstruction, funnels, retention, segments, scoring snapshots and review. Requires the Profile module | [profile-engine.md](docs/profile-engine.md) |

<p align="center">
  <img src="docs/images/screenshots/01-workspace-files.gif" width="760" alt="Real workbench file handling: pick a local project folder and upload copies to create a project, ask the assistant to work on the files, and the results come back to the session folder for preview or download in the right panel">
  <br><sub>Real recording: pick a project → ask the assistant to work on the files → results return to the session folder → preview or download in the right file panel; the original folder stays untouched.</sub>
</p>

### Script sandbox (off by default)

Put files in the session folder and ask the assistant to run a script: in the default “Ask” mode a confirmation card shows the script, working directory and files to read or write. Only after you confirm does the script run in a one-off container; newly written files return to the session folder, uploaded originals stay untouched, and anything not returned disappears with the container.

<p align="center">
  <a href="docs/images/sandbox-scenario.png"><img src="docs/images/sandbox-scenario.png" width="100%" alt="SmartDock script sandbox scenario: session folder → confirmation card → one-off container → results written back; local Docker route has network none, read-only root, non-root, capabilities dropped and no privilege escalation; OpenSandbox route is non-root with capabilities reset and resource limits but has no network isolation or read-only root"></a>
  <br><sub>Script sandbox scenario (click for full size): files in → confirmation card → one-off container → results back; the two deployment routes have different isolation walls, and the feature is off by default.</sub>
</p>

The two routes have different isolation:

| Route | Isolation and limits |
|---|---|
| Local Docker route | No network, read-only root, non-root, capabilities dropped, no privilege escalation; 1 CPU / 512 MiB / 128 processes. The backend can control the host Docker daemon, which is equivalent to highest privileges on the host. |
| OpenSandbox service route (recommended) | Non-root (pinned tool image), capabilities reset, 1 CPU / 512 MiB / 4096 processes; **no network isolation and no read-only root**. The backend only sends HTTP and never touches `docker.sock`. |

<p align="center">
  <a href="https://github.com/opensandbox-group/OpenSandbox" target="_blank" rel="noopener"><img src="docs/images/opensandbox-logo.svg" width="22" height="22" alt="OpenSandbox logo"></a>
  <sub>The OpenSandbox service route uses the open-source <a href="https://github.com/opensandbox-group/OpenSandbox">OpenSandbox</a> project (Apache-2.0).</sub>
</p>

> Off by default; only a super administrator can turn it on after a three-step check passes (see [sandbox.md](docs/sandbox.md)). Neither route is a strong isolation boundary for fully untrusted code — review high-risk scripts manually.

## Quick start

There are three things to get running, in order:

1. **Database**: PostgreSQL 17 (stores data) and Redis 7 (cache / sessions) — both are required.
2. **Backend**: connects to the database and listens on 8090.
3. **Frontend**: open the page in a browser (port 80 for Docker, 5188 for native), complete first-run setup and add a model key.

Pick one of two ways depending on your machine:

- **You have Docker** (Linux / macOS, or Windows 10/11 + WSL2 + Docker Desktop) → use **Option 1**: PostgreSQL, Redis, MinIO, backend and frontend all run in containers; you do not install PostgreSQL / Redis yourself.
- **No Docker** (Windows 10/11, or Linux / macOS / WSL2) → use **Option 2**: install PostgreSQL 17, Redis 7, JDK / Maven / Node yourself first.

What differs between the two options:

- Both support: chat, experts, skills, write-action confirmation, automations, MCP, session folder, document toolbox, user profile & analytics, enterprise admin.
- The five business modules, script sandbox and document conversion (PPT-to-PDF etc.) are off by default and can be enabled in Platform Settings; right-panel previews for PDF / Word / Excel work directly.
- The Docker option includes a MinIO container (attachments / avatars need first-run configuration per the [deploy guide](docs/deploy.md)). The native option has no sandbox or document conversion by default; install Docker separately and configure it if needed (Windows native backend + Docker Desktop is supported — see [sandbox.md](docs/sandbox.md)). Object storage is optional — core features work without it.

> Model provider keys are not stored in the repo: after startup and login, enter them at Enterprise Admin → Platform Operations → Platform Settings → AI Models & Keys.

### Option 1: Docker Compose (recommended when you have Docker)

Check before you start:

- Docker Desktop (with the WSL2 backend on Windows) or Docker Engine 24+ is running, and `docker compose version` prints a version;
- JDK 21, Maven 3.8+ and Node.js ≥ 20.19 are installed (step 1 builds on the host; the Docker images package the built jar and dist directly);
- Port 80 is free; if it is occupied, change `HTTP_PORT` in `deploy/.env` before starting.

Run the commands below in a **bash terminal**: on Windows use WSL2 or Git Bash, not PowerShell directly.

**Step 1 — build backend and frontend** (from the repository root):

```bash
(cd backend && mvn clean package -DskipTests)
(cd frontend && npm install && npm run build:prod)
```

This produces `backend/ruoyi-admin/target/ruoyi-admin.jar` and `frontend/dist/`.

**Step 2 — prepare config and start the 5 containers**:

```bash
cd deploy
cp .env.example .env
```

Edit the generated `deploy/.env` and set at least:

- `POSTGRES_PASSWORD`, `REDIS_PASSWORD`, `MINIO_PASSWORD`: passwords for PostgreSQL, Redis and MinIO;
- `SMARTDOCK_AI_CONFIG_KEY`, `SMARTDOCK_MCP_HEADERS_KEY`: two encryption keys, required and must differ (16/24/32 visible ASCII characters each, no spaces) — run `openssl rand -base64 24` once for each;
- `SMARTDOCK_KB_CREDENTIAL_KEY`: optional third encryption key for external knowledge-base API keys (must differ from the other two); required before configuring an external knowledge base. If an enabled knowledge-base connection already exists, a missing key refuses startup; with no enabled connection the service can start but saving a knowledge-base connection is rejected;
- `SMARTDOCK_BOOTSTRAP_TOKEN`: first-boot token for a fresh database — run `openssl rand -hex 16`; leave empty for an existing database;
- `SMARTDOCK_CONVERTER_TOKEN`: required even when document conversion is off (Compose validates this variable) — run `openssl rand -base64 24`.

> `POSTGRES_DB` / `POSTGRES_USER` are currently hard-coded in Compose — keep the template defaults. If the build machine cannot reach the Docker package mirror, or you use the OpenSandbox service route, set `INSTALL_DOCKER_CLI=false` in `.env` before starting.

Then start from the `deploy/` directory:

```bash
docker compose up -d --build
```

When `docker compose ps` shows postgres / redis / minio / backend / frontend as running or healthy, you are almost up; `backend` has no healthcheck, so also check the log for `Started DromaraApplication`:

```bash
docker compose logs backend | grep "Started DromaraApplication"
```

On first start PostgreSQL runs the initialization SQL automatically (`deploy/sql/initdb/`, skipping the 05 demo data by default) — no manual table creation. If initialization fails, check `docker compose logs postgres` and the [initdb notes](deploy/sql/initdb/README.md).

**Step 3 — open the page**: visit `http://localhost` (use your `HTTP_PORT` if you changed it).

- A fresh database goes to `/bootstrap`: enter `SMARTDOCK_BOOTSTRAP_TOKEN` to create the first owner and change the password. Existing databases log in directly.
- The MinIO console is on local `127.0.0.1:9001` (API 9000); for attachments / avatars, configure `sys_oss_config` and the bucket policy after first start per the [deploy guide](docs/deploy.md).
- Full environment variables, data directories, upgrades and backups: [deploy guide](docs/deploy.md).

### Option 2: native install (no Docker)

Confirm these 4 things first:

1. **PostgreSQL 17 is running**, `psql --version` prints a version, and you know a superuser password (the template uses `postgres`; Homebrew / Linux installs often default to your own system user — if there is no `postgres` role, replace `-U postgres` below with your superuser). Step 1 uses it to create the database and the `pg_trgm` extension.
2. **Redis 7 is reachable** (local port 6379 or remote); the defaults below assume local `127.0.0.1:6379` with no password. Windows has no official native Redis 7 build: connect to a remote Redis or install a compatible service.
3. **JDK 21, Maven 3.8+ and Node.js ≥ 20.19** are installed and on PATH (`java -version`, `mvn -v`, `node -v` all print output).
4. Run from the **repository root**. On Windows use PowerShell and add PostgreSQL's bin directory to PATH (e.g. `C:\Program Files\PostgreSQL\17\bin`); on Linux / macOS / WSL2 use bash.

On Windows use the PowerShell blocks; on Linux / macOS / WSL2 use the bash blocks. The steps match one-to-one. If Windows blocks `.ps1` scripts on first run, execute `Set-ExecutionPolicy -Scope Process Bypass` first.

**Step 1 — initialize the database** (once, for a fresh database only):

This creates an empty `smartdock` database, then runs the schema, seed data and merged migrations under `deploy/sql/initdb/` in order. Windows sets UTF-8 encoding first to avoid garbled Chinese text.

Windows (PowerShell):

```powershell
$env:PGCLIENTENCODING = "UTF8"
createdb -U postgres -E UTF8 smartdock
if ($LASTEXITCODE -ne 0) { throw "createdb failed: check the PostgreSQL service, role password or PGPASSWORD" }
$sqlFiles = @(
  'deploy/sql/initdb/00_extensions.sql',
  'deploy/sql/initdb/01_schema.sql',
  'deploy/sql/initdb/02_reference.sql',
  'deploy/sql/initdb/03_identity.sql',
  'deploy/sql/initdb/04_role_menu.sql',
  'deploy/sql/initdb/06_profile_protocol.sql',
  'deploy/sql/initdb/07_analytics.sql',
  'deploy/sql/initdb/08_migrations.sql'
)
foreach ($f in $sqlFiles) {
  Write-Host "→ $f"
  psql -v ON_ERROR_STOP=1 -U postgres -d smartdock -f $f
  if ($LASTEXITCODE -ne 0) { throw "SQL failed: $f" }
}
```

Linux / macOS / WSL2 (bash):

```bash
export PGCLIENTENCODING=UTF8
if ! createdb -U postgres -E UTF8 smartdock; then
  echo "createdb failed: check the PostgreSQL service, role password or PGPASSWORD"
else
  for f in deploy/sql/initdb/00_extensions.sql deploy/sql/initdb/01_schema.sql deploy/sql/initdb/02_reference.sql \
           deploy/sql/initdb/03_identity.sql deploy/sql/initdb/04_role_menu.sql deploy/sql/initdb/06_profile_protocol.sql \
           deploy/sql/initdb/07_analytics.sql deploy/sql/initdb/08_migrations.sql; do
    echo "→ $f"
    psql -v ON_ERROR_STOP=1 -U postgres -d smartdock -f "$f" || { echo "SQL failed: $f"; break; }
  done
fi
```

How to tell it worked: the commands above finish without errors, and this check prints **0 rows** (all tables on the checklist exist):

```bash
psql -U postgres -d smartdock -f deploy/sql/verify-schema.sql
```

Notes:

- If `psql` prompts for a password, type it at the prompt or set the `PGPASSWORD` environment variable in the current terminal (PowerShell / bash both work); never commit passwords.
- Do not re-create an existing database; for migrations on an existing database see the [database baseline notes](backend/script/sql/baseline/README.md).
- Run `05_demo_data.optional.sql` under `deploy/sql/initdb/` only if you want demo data: 4 demo accounts (`admin` / `user001`~`user003`, password `admin123`) plus one demo task; fresh installs skip it and use the first-boot token to create the first owner.

**Step 2 — generate backend config** (enter the `backend` directory):

For a fresh database, run the script below. It creates `backend/config/smartdock.yml` (gitignored) with three random encryption keys and a first-boot token, and prints the token — save it for step 4. If the file already exists, the script does not overwrite it or reset the keys.

Windows (PowerShell):

```powershell
cd backend
./script/bin/init-backend-config.ps1
```

Linux / macOS / WSL2 (bash):

```bash
cd backend
./script/bin/init-backend-config.sh
```

Do not run this script on an existing database (regenerating the keys makes old ciphertext unreadable); put the original encryption keys (AI, MCP, and the knowledge-base key if configured) into `backend/config/smartdock.yml` using `backend/config.example.yml` as the template.

**Step 3 — build and start the backend** (still in `backend`):

Windows (PowerShell):

```powershell
mvn clean package -DskipTests
./script/bin/start-backend.ps1
```

Linux / macOS / WSL2 (bash):

```bash
mvn clean package -DskipTests
./script/bin/start-backend.sh
```

- By default the backend connects to local `127.0.0.1:5432/smartdock` (user `postgres`, password `postgres`) and `127.0.0.1:6379/0` (no password). If your database or Redis connection differs, append Spring override arguments after the start command:

Linux / macOS / WSL2 (bash):

```bash
./script/bin/start-backend.sh \
  --spring.datasource.dynamic.datasource.master.password='your-db-password' \
  --spring.data.redis.password='your-redis-password'
```

Windows (PowerShell, single line):

```powershell
./script/bin/start-backend.ps1 `
  --spring.datasource.dynamic.datasource.master.password='your-db-password' `
  --spring.data.redis.password='your-redis-password'
```

For a remote Redis, also add host, port and database index (e.g. db 0):

```bash
./script/bin/start-backend.sh \
  --spring.data.redis.host=192.0.2.10 \
  --spring.data.redis.port=6379 \
  --spring.data.redis.database=0 \
  --spring.data.redis.password='your-redis-password'
```

For a remote database, append these two arguments as needed:

```bash
--spring.datasource.dynamic.datasource.master.url=jdbc:postgresql://192.0.2.10:5432/smartdock
--spring.datasource.dynamic.datasource.master.username=postgres
```

- When the log shows `Started DromaraApplication`, the backend is up — keep this terminal running.

**Step 4 — open another terminal and start the frontend**: go to the repository root (if you are still in `backend`, run `cd ..` first), then:

```bash
cd frontend
npm install
npm run dev
```

Open `http://localhost:5188`: a fresh database goes to `/bootstrap`, where the token printed in step 2 creates the first owner and changes the password.

### After first login (same for both options)

1. **Enable the business modules you need**: the five business modules (profile / billing / risk / mission / file security) are off by default; enable them at Enterprise Admin → Platform Operations → Platform Settings → Business Modules. The todo example needs **Mission**; analytics needs **Profile**.
2. **Add a model key**: Enterprise Admin → Platform Operations → Platform Settings → AI Models & Keys; then return to the Agent Workspace.
3. **Configure MinIO if needed** (Docker option): for attachments / avatars, update `sys_oss_config` and the bucket policy per the “one-time post-install configuration” section in the [deploy guide](docs/deploy.md).
4. **Optional demo data**: if you ran `05_demo_data.optional.sql` during database setup, log in as `admin` / `user001`~`user003` (password `admin123`) to see the demo task; otherwise create your own owner via `/bootstrap`.

### Required settings

- `smartdock.encrypt.ai-config-key` / `SMARTDOCK_AI_CONFIG_KEY` and `smartdock.encrypt.mcp-headers-key` / `SMARTDOCK_MCP_HEADERS_KEY`: two encryption keys (16/24/32 visible ASCII characters each, no spaces/Chinese/full-width characters, must differ) used to encrypt model provider API keys and MCP request-header tokens stored in the database. Option 1 sets them manually in `deploy/.env`; Option 2 generates them with `init-backend-config`. `smartdock.encrypt.kb-credential-key` / `SMARTDOCK_KB_CREDENTIAL_KEY` is the third key for external knowledge-base API keys (must differ from the other two): a missing key refuses startup when an enabled knowledge-base connection exists, and otherwise allows startup but rejects saving a knowledge-base connection.
- `smartdock.bootstrap.token` / `SMARTDOCK_BOOTSTRAP_TOKEN`: first-boot token (≥16 characters) for `/bootstrap` on a fresh database; not needed for an existing database.
- In Option 1, `SMARTDOCK_CONVERTER_TOKEN` is the internal token between the document-conversion worker and the backend; set it even if conversion is off, or Compose fails to parse the file.
- Real secrets stay only in gitignored local / trusted-server `.env` or `backend/config/smartdock.yml` — never commit them or paste them into chat or public docs. Existing databases must keep their original encryption keys; do not regenerate them (rotation: see [deploy guide](docs/deploy.md)).

## Architecture

This section shows four overview diagrams (system architecture, capability map, request flow, repository map; click for full size). The zoomable [diagram gallery](docs/diagrams.html) has more specialized diagrams.

<p align="center">
  <a href="docs/images/architecture-system.png"><img src="docs/images/architecture-system.png" width="100%" alt="SmartDock system architecture: browsers reach the ruoyi-admin composition root through the web frontend node; the AI assistant engine, profile engine, built-in demo and platform baseline run in one process; data and external services include PostgreSQL, Redis, MinIO, model providers, third-party MCP and optional Docker components; bottom panels list ports, link types and components"></a>
  <br><sub>System architecture (click for full size): browser → web frontend → backend composition root (AI assistant engine / profile engine / built-in demo / platform baseline) → data and external services; with ports, link types and component notes.</sub>
</p>

Two independent engines run in one process: business systems feed events to the profile engine, and business capabilities plug into the assistant through a tool SPI. The platform baseline adds multi-tenancy, permissions, billing, audit, file security, and scheduling.

- **One request**: ingress → model decorator chain → ReAct tool loop → tool execution / confirmation card → AGUI/SSE stream; decorators and permission gates apply to the same request.
- **Writes**: read-only tools run directly; in default “Ask” mode write tools stop at a confirmation card; cancelling keeps the draft and every step is audited.
- **Sandbox (off by default)**: scripts run in one-off containers; only a super administrator can enable it after a three-step check. The local Docker route has no network, read-only root, non-root, dropped capabilities and no privilege escalation; the OpenSandbox service route is non-root with capabilities reset and resource limits but has no network isolation or read-only root — see [sandbox.md](docs/sandbox.md).
- **Stack**: Spring Boot 3.5 / Java 21 / PostgreSQL 17 / Redis 7; Vue 3.5 / Vite / Element Plus / TypeScript; AgentScope 2.1.0-beta2 and Spring AI 1.1.5.

<p align="center">
  <a href="docs/images/capability-map.png"><img src="docs/images/capability-map.png" width="100%" alt="SmartDock capability map and ecosystem: left rail shows interaction channels, protocols and deployment modes; the centre shows the two engines — assistant interaction, six-layer model chain, skills, memory, files and tool ecosystem, plus profile events, identity, scoring, segments, review and analytics — over the platform baseline and built-in demo; right rail shows model providers, tool extensions and optional Docker capabilities; bottom shows data storage, security governance and integration paths"></a>
  <br><sub>Capability map and ecosystem (click for full size): layered capabilities of both engines, platform baseline, data and security boundaries, and replaceable model / tool / extension-market ecosystem.</sub>
</p>

<p align="center">
  <a href="docs/images/request-flow.png"><img src="docs/images/request-flow.png" width="100%" alt="SmartDock agent request flow: frontend input goes through the request layer and aguiClient to POST /agui/run/{agentId}; backend handles authentication, AGUI protocol orchestration and AssistantAgentFactory assembly; the ReAct loop applies six model decorators from outer to inner — Billing, PII, Memory, Date, Skill, Thinking; read-only tools run directly while write tools stop at a confirmation card after three-layer gates; results stream back over AGUI events and SSE and persist session state, audit, billing ledger and workspace files"></a>
  <br><sub>Agent request flow (click for full size): input → auth and agent assembly → six model decorators → ReAct tool loop and write confirmation card → AGUI/SSE response, persistence and billing.</sub>
</p>

<p align="center">
  <a href="docs/images/project-tree.png"><img src="docs/images/project-tree.png" width="100%" alt="SmartDock repository map: backend contains the ruoyi-admin composition root, ruoyi-modules business modules (mission, profile-engine, assistant, assistant-spi, ai-billing, file-security, system and others), ruoyi-common and extensions; frontend is a Vue 3 SPA; deploy, docs, tools, scripts and .workshop directories are shown"></a>
  <br><sub>Repository map (click for full size): backend Maven multi-module layout, frontend Vue 3 SPA, deployment and docs; module dependencies are one-way and cross-module collaboration goes through port interfaces at the admin composition root.</sub>
</p>

See [architecture.md](docs/architecture.md), [diagrams.html](docs/diagrams.html), and [project-summary.html](docs/project-summary.html) (all in Chinese).

## Integrating your own business

- **Agent tools**: implement `BizToolProvider` (`namespace()` / `tools()` / `execute()`) and register it as a Spring bean; read/write flags, permission gates, audit, billing and confirmation cards are handled by the engine.
- **Profile events**: publish events through `ProfileEventPublisher` (event ID, tenant context and numeric types are the three red lines), then configure dimensions and recompute in Profile Studio.
- **Platform shape**: one installation packages five business modules (profile / billing / risk / mission / file security), all off on a fresh install; Solo / Shared / Org deployment modes only change visible entry points, not code or data.

## Tech stack & modules

| Layer | Components |
|---|---|
| Backend | Java 21, Spring Boot 3.5.14, Spring AI 1.1.5, AgentScope 2.1.0-beta2 (official BOM) |
| Framework | Sa-Token, MyBatis-Plus, Redisson, Hutool, SnailJob |
| Frontend | Vue 3.5, TypeScript, Element Plus, Vite, Pinia, ECharts |
| Data | PostgreSQL 17, Redis 7, MinIO (optional) |
| Base | RuoYi-Vue-Plus 5.6.1 (MIT) |

Core modules: `ruoyi-admin` (composition root), `ruoyi-assistant` (agent runtime), `ruoyi-assistant-spi` (tool SPI contract), `ruoyi-ai-billing`, `ruoyi-profile-engine`, `ruoyi-mission` (built-in demo), `ruoyi-system` / `ruoyi-file-security` / `ruoyi-risk` / `ruoyi-job` (platform base).

## Boundaries and honest notes

- This is a runnable open-source reference implementation, not a turnkey SaaS product. Bring your own model keys, replace default passwords, and complete your organization’s security review; the repository does not constitute any compliance certification or legal advice.
- **Sandbox is off by default.** Only a super administrator can enable it after a three-step check passes. The local Docker route has no network, read-only root, non-root, dropped capabilities and no privilege escalation; the OpenSandbox service route is non-root with capabilities reset and 1 CPU / 512 MiB / 4096 processes but has no network isolation or read-only root. Neither is a strong isolation boundary. See [sandbox.md](docs/sandbox.md).
- **No accounts are preloaded by the production baseline.** Demo accounts exist only after manually loading `05_demo_data.optional.sql`; demo data is synthetic, not business results.
- Writes are guarded by HITL confirmation in the default mode; other run modes relax it by design. Model output is not guaranteed correct — keep evidence and audit trails for important decisions.
- Keep real encryption keys out of git: use environment variables or a gitignored external YAML such as `backend/config/smartdock.yml`; rotate them in the provider console as well after changing them.
- **What this project does not do**: multi-agent autonomous negotiation; moving your business into the platform; fabricated user counts, performance numbers or rankings.

## Documentation & license

- Chinese [README.md](README.md) (source of truth) ｜ [Current version overview](docs/project-summary.html)
- [Architecture](docs/architecture.md) ｜ [Agent engine](docs/agent-engine.md) ｜ [Profile engine](docs/profile-engine.md) ｜ [Deployment](docs/deploy.md) ｜ [Sandbox](docs/sandbox.md) ｜ [Design decisions](docs/design-decisions.md) ｜ [Roadmap](docs/roadmap.md)

Apache License 2.0 — see [LICENSE](LICENSE). Built on RuoYi-Vue-Plus 5.6.1 (MIT), AgentScope (Java) 2.1.0-beta2 (official BOM), and Spring AI 1.1.5.
