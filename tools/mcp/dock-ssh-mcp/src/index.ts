#!/usr/bin/env node
/**
 * dock-ssh MCP —— SmartDock 云服务器专用 SSH 通道（stdio）
 *
 * 凭据只来自 ZCode 注入的环境变量（对应 gitignored 的 .zcode/config.json -> cloud-ssh.env）。
 * 本文件不硬编码任何主机、账号或口令；未配置时工具直接返回带提示的错误。
 *
 * 工具：
 *   cloud_info     只读：连通性 + 主机名 / 系统 / Docker / 内存磁盘 / 时区 / 主机指纹
 *   cloud_run      执行 shell 命令（危险命令需 confirm:true；超时/输出上限保护）
 *   cloud_upload   SFTP 上传本地文件到云服务器（部署交付包用）
 *   cloud_download SFTP 从云服务器下载文件到本地（拉日志/备份用）
 *
 * 审计：追加到包根目录 audit.log（或 CLOUD_SSH_AUDIT_LOG 指定路径），不记密码。
 */
import { McpServer } from '@modelcontextprotocol/sdk/server/mcp.js';
import { StdioServerTransport } from '@modelcontextprotocol/sdk/server/stdio.js';
import { z } from 'zod';
import * as fs from 'node:fs';
import * as path from 'node:path';
import { loadConfig, describeConfig } from './config.js';
import { findDestructive, redactAuditCommand } from './guard.js';
import { runOn, uploadFile, downloadFile, type RunResult } from './ssh.js';

type ToolResult = {
  content: { type: 'text'; text: string }[];
  structuredContent?: Record<string, unknown>;
  isError?: boolean;
};

const AUDIT_PATH = process.env.CLOUD_SSH_AUDIT_LOG
  ? path.resolve(process.env.CLOUD_SSH_AUDIT_LOG)
  : path.join(import.meta.dirname ?? '.', '..', 'audit.log');

function audit(tool: string, host: string, detail: string) {
  try {
    fs.mkdirSync(path.dirname(AUDIT_PATH), { recursive: true });
    fs.appendFileSync(
      AUDIT_PATH,
      `${new Date().toISOString()} | ${tool} | ${host} | ${detail.replace(/\s+/g, ' ').slice(0, 500)}\n`,
      'utf8',
    );
  } catch {
    /* 审计失败不影响执行 */
  }
}

function errorResult(text: string, structured?: Record<string, unknown>): ToolResult {
  return {
    isError: true,
    content: [{ type: 'text', text }],
    ...(structured ? { structuredContent: structured } : {}),
  };
}

function renderRun(r: RunResult): string {
  if (!r.ok) {
    return `✗ ${r.error ?? '未知错误'}`;
  }
  const parts: string[] = [];
  if (r.stdout.trim()) parts.push(r.stdout.trimEnd());
  if (r.stderr.trim()) parts.push(`[stderr] ${r.stderr.trimEnd()}`);
  parts.push(`[exit=${r.exitCode ?? 'null'}]`);
  if (r.stdoutTruncated || r.stderrTruncated) parts.push('[提示：输出过长，已截断]');
  return parts.join('\n');
}

function validateRemotePath(remotePath: string): string | null {
  if (!remotePath || !remotePath.startsWith('/')) {
    return 'remotePath 必须是绝对路径（以 / 开头），例如 /opt/smartdock/xxx.tar.gz';
  }
  if (remotePath.includes('\0')) return 'remotePath 含非法字符。';
  return null;
}

const PROBE_COMMAND = [
  'echo "== hostname =="; hostname',
  'echo "== os =="; (. /etc/os-release 2>/dev/null && echo "$PRETTY_NAME") || uname -s',
  'echo "== kernel =="; uname -r; uname -m',
  'echo "== docker =="; docker --version 2>&1 || true',
  'echo "== compose =="; docker compose version 2>&1 || true',
  'echo "== memory =="; free -m 2>/dev/null | head -2 || true',
  'echo "== disk =="; df -h / 2>/dev/null | tail -2 || true',
  'echo "== timezone =="; (timedatectl 2>/dev/null | grep -m1 "Time zone") || date +%Z',
  'echo "== firewall =="; (systemctl is-active firewalld 2>/dev/null || systemctl is-active ufw 2>/dev/null || echo unknown)',
  'echo "== docker.service =="; systemctl is-active docker 2>/dev/null || echo unknown',
].join('; ');

const server = new McpServer({ name: 'cloud-ssh', version: '1.0.0' });

server.tool(
  'cloud_info',
  '只读：检查已配置云服务器的 SSH 连通性，并回显 hostname / 系统 / Docker / 内存磁盘 / 时区 / 主机指纹。'
  + '\n不修改服务器；新会话第一次接入云服务器先调这个对表。'
  + '\n若返回了 SHA256 主机指纹，可写入 .zcode/config.json 的 CLOUD_SSH_HOST_FINGERPRINT 钉住，防连错机器。',
  {},
  {
    readOnlyHint: true,
    destructiveHint: false,
    idempotentHint: true,
    openWorldHint: true,
  },
  async () => {
    const loaded = loadConfig();
    if (!loaded.ok) return errorResult(loaded.error);
    const cfg = loaded.config;
    const res = await runOn(cfg, PROBE_COMMAND, 30);
    audit('cloud_info', cfg.host, res.ok ? `probe exit=${res.exitCode}` : `probe ERR ${res.error ?? ''}`);
    const lines = [
      '云服务器 SSH 配置（口令已隐藏）：',
      JSON.stringify(describeConfig(cfg)),
      res.hostFingerprint ? `本次连接主机指纹：${res.hostFingerprint}` : '本次连接主机指纹：未取得',
      '',
      renderRun(res),
    ];
    return {
      isError: !res.ok,
      content: [{ type: 'text', text: lines.join('\n') }],
      structuredContent: {
        config: describeConfig(cfg),
        ok: res.ok,
        exitCode: res.exitCode,
        stdout: res.stdout,
        stderr: res.stderr,
        hostFingerprint: res.hostFingerprint,
        durationMs: res.durationMs,
        ...(res.error ? { error: res.error } : {}),
      },
    };
  },
);

server.tool(
  'cloud_run',
  '在已配置的云服务器上执行一条 shell 命令并回显 stdout/stderr/exit。'
  + '\n超时默认 120 秒（可调，5–600），stdout 展示上限 30KB。'
  + '\n危险命令（rm -rf / mkfs / reboot / 删库 / 清空 Redis / docker compose down / 停止服务 / kill -9 等）需显式传 confirm: true，否则拒绝。'
  + '\n不要在命令里写明文口令/令牌（会进 shell 历史/审计）；口令统一走 .zcode/config.json 注入。',
  {
    command: z.string().min(1).describe('要执行的 shell 命令（在云服务器默认登录 shell 中执行）'),
    timeoutSec: z.number().int().min(5).max(600).optional().default(120).describe('命令超时秒数，默认 120，范围 5–600'),
    confirm: z.boolean().optional().describe('危险命令必须显式传 true 才会执行'),
  },
  {
    readOnlyHint: false,
    destructiveHint: true,
    idempotentHint: false,
    openWorldHint: true,
  },
  async (args) => {
    const loaded = loadConfig();
    if (!loaded.ok) return errorResult(loaded.error);
    const cfg = loaded.config;
    const hit = findDestructive(args.command);
    if (hit && args.confirm !== true) {
      audit('cloud_run', cfg.host, `DENIED ${redactAuditCommand(args.command)} | ${hit.why}`);
      return errorResult(
        `已拒绝：检测到${hit.why}。${hit.hint}\n命令：${redactAuditCommand(args.command)}`,
        { ok: false, denied: true, reason: hit.why },
      );
    }
    const res = await runOn(cfg, args.command, args.timeoutSec);
    audit(
      'cloud_run',
      cfg.host,
      `${redactAuditCommand(args.command)} | ${res.ok ? `exit=${res.exitCode}` : `ERR ${res.error ?? ''}`}`,
    );
    return {
      isError: !res.ok,
      content: [{ type: 'text', text: renderRun(res) }],
      structuredContent: {
        ok: res.ok,
        exitCode: res.exitCode,
        stdout: res.stdout,
        stderr: res.stderr,
        stdoutTruncated: res.stdoutTruncated ?? false,
        stderrTruncated: res.stderrTruncated ?? false,
        hostFingerprint: res.hostFingerprint,
        durationMs: res.durationMs,
        ...(res.error ? { error: res.error } : {}),
      },
    };
  },
);

server.tool(
  'cloud_upload',
  '用 SFTP 把本地文件上传到云服务器（覆盖同名文件；部署时传交付包用）。'
  + '\nremotePath 必须是绝对路径，且远端父目录已存在；大文件走流式传输，上限 10 分钟。',
  {
    localPath: z.string().min(1).describe('本地文件路径（绝对路径或相对当前工作目录）'),
    remotePath: z.string().min(1).describe('云服务器上的绝对路径，例如 /opt/smartdock/smartdock.tar.gz'),
  },
  {
    readOnlyHint: false,
    destructiveHint: true,
    idempotentHint: false,
    openWorldHint: true,
  },
  async (args) => {
    const loaded = loadConfig();
    if (!loaded.ok) return errorResult(loaded.error);
    const bad = validateRemotePath(args.remotePath);
    if (bad) return errorResult(bad);
    const cfg = loaded.config;
    const localAbs = path.resolve(args.localPath);
    const res = await uploadFile(cfg, localAbs, args.remotePath);
    audit(
      'cloud_upload',
      cfg.host,
      `${localAbs} -> ${args.remotePath} | ${res.ok ? `ok ${res.bytes ?? 0}B` : `ERR ${res.error ?? ''}`}`,
    );
    const text = res.ok
      ? `已上传：${localAbs} -> ${cfg.host}:${args.remotePath}（${res.bytes ?? 0} 字节，${res.durationMs}ms）`
      : `✗ 上传失败：${res.error}`;
    return {
      isError: !res.ok,
      content: [{ type: 'text', text }],
      structuredContent: {
        ok: res.ok,
        bytes: res.bytes ?? 0,
        localPath: localAbs,
        remotePath: args.remotePath,
        hostFingerprint: res.hostFingerprint,
        durationMs: res.durationMs,
        ...(res.error ? { error: res.error } : {}),
      },
    };
  },
);

server.tool(
  'cloud_download',
  '用 SFTP 把云服务器上的文件下载到本地（部署备份/拉日志用；本地同名文件会被覆盖）。'
  + '\nremotePath 必须是绝对路径；本地父目录必须已存在。',
  {
    remotePath: z.string().min(1).describe('云服务器上的绝对路径，例如 /opt/smartdock/logs/backend.log'),
    localPath: z.string().min(1).describe('本地保存路径（绝对路径或相对当前工作目录）'),
  },
  {
    readOnlyHint: false,
    destructiveHint: false,
    idempotentHint: false,
    openWorldHint: true,
  },
  async (args) => {
    const loaded = loadConfig();
    if (!loaded.ok) return errorResult(loaded.error);
    const bad = validateRemotePath(args.remotePath);
    if (bad) return errorResult(bad);
    const cfg = loaded.config;
    const localAbs = path.resolve(args.localPath);
    const res = await downloadFile(cfg, args.remotePath, localAbs);
    audit(
      'cloud_download',
      cfg.host,
      `${args.remotePath} -> ${localAbs} | ${res.ok ? `ok ${res.bytes ?? 0}B` : `ERR ${res.error ?? ''}`}`,
    );
    const text = res.ok
      ? `已下载：${cfg.host}:${args.remotePath} -> ${localAbs}（${res.bytes ?? 0} 字节，${res.durationMs}ms）`
      : `✗ 下载失败：${res.error}`;
    return {
      isError: !res.ok,
      content: [{ type: 'text', text }],
      structuredContent: {
        ok: res.ok,
        bytes: res.bytes ?? 0,
        remotePath: args.remotePath,
        localPath: localAbs,
        hostFingerprint: res.hostFingerprint,
        durationMs: res.durationMs,
        ...(res.error ? { error: res.error } : {}),
      },
    };
  },
);

async function main() {
  const transport = new StdioServerTransport();
  await server.connect(transport);
}

main().catch((err) => {
  console.error('[dock-ssh-mcp] fatal:', err);
  process.exit(1);
});
