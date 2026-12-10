# SmartDock

[中文](README.md) | **English (summary)**

<p align="center">
  <img alt="License" src="https://img.shields.io/badge/License-Apache_2.0-blue?style=flat-square">
  <img alt="Java" src="https://img.shields.io/badge/Java-21-orange?style=flat-square&logo=openjdk&logoColor=white">
  <img alt="Spring Boot" src="https://img.shields.io/badge/Spring_Boot-3.5.14-6DB33F?style=flat-square&logo=springboot&logoColor=white">
  <img alt="AgentScope" src="https://img.shields.io/badge/AgentScope-2.1.0--ckys3-0F766E?style=flat-square">
  <img alt="Vue" src="https://img.shields.io/badge/Vue-3.5-42B883?style=flat-square&logo=vuedotjs&logoColor=white">
  <img alt="PostgreSQL" src="https://img.shields.io/static/v1?label=PostgreSQL&message=17&color=4169E1&style=flat-square&logo=postgresql&logoColor=white">
</p>

**An open-source agent workbench that queries real data and runs real workflows.**

SmartDock is not an SDK with a chat box bolted on. It is a runnable workbench: conversations on the left, a workspace on the right, one-click skills, visible tool calls, and human approval before any write.

Under the hood, agents are registered by `agentId` and run a ReAct tool loop. Business capabilities plug in through a tool SPI without touching the engine core. The same platform also ships a **user-profile engine** (events → metrics → snapshots), so the assistant can answer “how is this customer doing?”, not just “what tasks are open?”. The two engines are independent: profiles do not depend on the assistant, and the assistant does not depend on profiles.

> This is a summary. The full documentation, screenshots, and operational details are in Chinese: **[README.md](README.md)**.

## What you get

**Agent workbench**

- **Sessions**: ReAct tool loop, AGUI/SSE (28 event types), multi-session history; `@` files and `/` skills
- **Skills**: Markdown `SKILL.md`, three-tier loading, role + tenant gates; edits take effect next turn
- **Tool SPI**: one `BizToolProvider` bean exposes a business tool set; writes enter HITL approval
- **Automation**: one sentence + one schedule; a read-only run on time, result in notifications and the session
- **Sandbox**: optional one-shot sandbox for scripts, off by default; Windows and Linux guides

**Engine and platform**

- **User profiles**: events → dimensions → scoring → segments → review; replayable snapshots
- **Analytics**: session reconstruction, funnels, retention, CSV backfill
- **Platform baseline**: multi-tenancy, permissions, billing, audit, file security, scheduling, monitoring

## Quick start

Prerequisites: JDK 21, Maven 3.8+, Node.js ≥ 20.19, PostgreSQL 17, Redis 7. MinIO is optional.

### Linux

```bash
# 1) Create the database and run backend/script/sql/baseline/01..07
# 2) Set the two encryption keys (the backend refuses to start without them; see README.md)
cd backend && mvn clean package -DskipTests && cd ..
java -Duser.timezone=GMT+8 -jar backend/ruoyi-admin/target/ruoyi-admin.jar --server.port=8090
# 3) In another terminal
cd frontend && npm ci && npm run dev   # http://localhost:5188
```

Or build the artifacts and use `deploy/docker-compose.yml`:

```bash
cd backend && mvn clean package -DskipTests && cd ..
cd frontend && npm ci && npm run build:prod && cd ..
cd deploy
# create .env with POSTGRES_PASSWORD / REDIS_PASSWORD / MINIO_PASSWORD
# and SMARTDOCK_AI_CONFIG_KEY / SMARTDOCK_MCP_HEADERS_KEY (two different random keys)
docker compose up -d --build
```

### Windows

WSL2 + Docker Desktop is the recommended path: install WSL2, clone inside WSL2, then follow the Linux steps. A native Windows backend on port 8090 also works; the sandbox needs `eip = "127.0.0.1"` and a firewall rule. Full tested steps: [docs/sandbox.md](docs/sandbox.md) (Chinese).

> The Chinese README is the source of truth for exact commands, default credentials, demo data, and troubleshooting: [detailed quick start](README.md#10-分钟跑起来).

## Sandbox

The “run scripts” capability is off by default. When enabled, the assistant executes commands in a one-shot sandbox: non-root, only the session’s files mounted, time and memory limited, destroyed after the run. Windows 10/11 (Docker Desktop + native backend) and Linux (Docker Compose) guides: [docs/sandbox.md](docs/sandbox.md).

## Tech stack

Java 21 · Spring Boot 3.5.14 · Spring AI 1.1.5 · AgentScope 2.1.0-ckys3 (non-official build) · Vue 3.5 · Element Plus · Vite · PostgreSQL 17 · Redis 7 · MinIO · RuoYi-Vue-Plus 5.6.1

## Project status

- Active development; **no official release yet**. `master` is runnable.
- Published on [Gitee](https://gitee.com/rickie182/smart-dock) and [GitHub](https://github.com/ck-ys/SmartDock).
- Last verified: 2026-12-10.
- Roadmap: [docs/roadmap.md](docs/roadmap.md) (Chinese).

## Documentation

- [Architecture](docs/architecture.md)
- [Agent engine](docs/agent-engine.md)
- [Profile engine](docs/profile-engine.md)
- [Deployment](docs/deploy.md)
- [Sandbox (Windows/Linux)](docs/sandbox.md)
- [Design decisions](docs/design-decisions.md)
- [Roadmap](docs/roadmap.md)

All documents above are in Chinese.

## License

Apache License 2.0. See [LICENSE](LICENSE). Built on RuoYi-Vue-Plus 5.6.1 (MIT), AgentScope (Java) 2.1.0-ckys3 (non-official build), and Spring AI 1.1.5.

---

<p align="center">
  <sub>SmartDock · make “pluggable, safe to use, observable” runnable code</sub>
</p>
