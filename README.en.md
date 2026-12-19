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

Two independent engines run in one process: business systems feed events to the profile engine, and business capabilities plug into the assistant through a tool SPI. The platform baseline adds multi-tenancy, permissions, billing, audit, file security, scheduling, and monitoring.

- **One request**: ingress → ReAct tool loop → tool execution / approval card → AGUI/SSE stream; model decorators and permission gates apply to the same request.
- **Writes**: read-only tools run directly; in default “Ask” mode write tools stop at a confirmation card before touching real data.
- **Stack**: Spring Boot 3.5 / Java 21 / PostgreSQL 17 / Redis 7; Vue 3.5 / Vite / Element Plus / TypeScript; AgentScope 2.1.0-beta2 and Spring AI 1.1.5.

See [architecture.md](docs/architecture.md), [diagrams.html](docs/diagrams.html), and [project-summary.html](docs/project-summary.html) (all in Chinese).

## Quick start

Prerequisites: JDK 21, Maven 3.8+, Node.js ≥ 20.19, PostgreSQL 17, Redis 7 (MinIO optional). Commands assume Linux/macOS and local PostgreSQL (`127.0.0.1:5432/smartdock`, `postgres`/`postgres`) and Redis (`127.0.0.1:6379/0`); override connection settings with backend startup flags — see [deploy.md](docs/deploy.md).

### 1. Create the database and apply SQL

```bash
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
```

Skip `05_demo_data.optional.sql` for a clean production baseline; load it manually only if you want the optional demo accounts and seeded demo task.

### 2. Configure keys in YAML and start the backend (8090)

Why: the backend encrypts stored provider API keys and MCP request-header tokens before writing them to PostgreSQL. Put the keys in a gitignored external YAML file `backend/config/smartdock.yml`; it stays on your local machine or trusted server, is never committed, and is not packaged into the jar. (Tracked `application.yml` keeps only empty placeholders; never commit real keys.) `smartdock.encrypt.ai-config-key` protects provider API keys; `smartdock.encrypt.mcp-headers-key` protects MCP header tokens. They must differ and each must be 16/24/32 visible ASCII characters, otherwise the backend refuses to start. On a fresh database set `smartdock.bootstrap.token` (≥16 chars) for step 3; existing installations keep their original two keys. Environment variables (`SMARTDOCK_AI_CONFIG_KEY`, `SMARTDOCK_MCP_HEADERS_KEY`, `SMARTDOCK_BOOTSTRAP_TOKEN`) still work for containers/CI. Port 8090: the 5188 dev server proxies API calls to `http://localhost:8090`.

```bash
# fresh database only; for an existing database, put your original two keys into the file
mkdir -p backend/config
cat > backend/config/smartdock.yml <<EOF
smartdock:
  encrypt:
    ai-config-key: $(openssl rand -base64 24)
    mcp-headers-key: $(openssl rand -base64 24)
  bootstrap:
    token: $(openssl rand -hex 16)
EOF
chmod 600 backend/config/smartdock.yml
cd backend
mvn clean package -DskipTests
./script/bin/start-backend.sh
```

Keep the backend terminal running and confirm `http://127.0.0.1:8090/` returns 200 (`Started DromaraApplication` in the log). Script and template: `backend/config.example.yml`.

### 3. Start the frontend (5188) and finish bootstrap

```bash
cd frontend
npm install
npm run dev
```

Open `http://localhost:5188`. A fresh database goes to `/bootstrap`: use `smartdock.bootstrap.token` (or env `SMARTDOCK_BOOTSTRAP_TOKEN`) to create the first owner and change the password. Then add a model provider key in the admin console → “平台运营 → 平台设置 → AI 模型与钥匙” (the baseline ships no keys), and return to the agent workbench.

Docker Compose deployment, demo seeding (`seed-internal-ops-demo.js --days 30`), and full environment variables: [deploy.md](docs/deploy.md) and [usage.md](docs/usage.md).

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
