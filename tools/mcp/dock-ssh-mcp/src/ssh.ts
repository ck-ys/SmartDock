/**
 * SSH 核心（ssh2）：连接、执行命令、SFTP 上传/下载。
 *
 * 安全约定：
 * - 密码与私钥只从配置对象进入，不写日志、不写返回值。
 * - 配置了 CLOUD_SSH_HOST_FINGERPRINT 时强校验主机指纹；未配置时首连回显指纹（TOFU），
 *   确认后应把 cloud_info 回显的 SHA256 指纹写回配置。
 * - 所有错误翻成可操作的中文提示，不把 SSH 原始堆栈和凭据抛给模型。
 */

import { Client, type ConnectConfig } from 'ssh2';
import * as fs from 'node:fs';
import * as path from 'node:path';
import * as crypto from 'node:crypto';
import { normalizeFingerprint, type SshConfig } from './config.js';

const STDOUT_CAP = 30000;
const STDERR_CAP = 4000;
const COLLECT_CAP = 1024 * 1024; // 单流最多收集 1MB，防止超大输出吃内存
const TRANSFER_TIMEOUT_MS = 10 * 60 * 1000;

export interface RunResult {
  ok: boolean;
  exitCode: number | null;
  stdout: string;
  stderr: string;
  stdoutTruncated?: boolean;
  stderrTruncated?: boolean;
  error?: string;
  hostFingerprint?: string;
  durationMs: number;
}

export interface TransferResult {
  ok: boolean;
  bytes?: number;
  error?: string;
  hostFingerprint?: string;
  durationMs: number;
}

interface ConnHandle {
  client: Client;
  hostFingerprint: string;
}

/** OpenSSH 风格的 SHA256 指纹（SHA256:base64，无尾部 =）。 */
export function fingerprintOfKey(key: Buffer): string {
  const digest = crypto.createHash('sha256').update(key).digest('base64').replace(/=+$/, '');
  return `SHA256:${digest}`;
}

function friendlyConnectError(cfg: SshConfig, err: Error, verifyError: string): string {
  if (verifyError) return verifyError;
  const raw = err.message || String(err);
  if (/All configured authentication methods failed|authentication/i.test(raw)) {
    return `SSH 认证失败（${cfg.user}@${cfg.host}:${cfg.port}）：请检查 .zcode/config.json 的 cloud-ssh.env 中密码/私钥是否正确，以及服务器 sshd 是否允许该用户登录。`;
  }
  if (/Timed out while waiting for handshake|ETIMEDOUT|timeout/i.test(raw)) {
    return `SSH 连接超时（${cfg.host}:${cfg.port}）：请检查公网 IP/端口、云安全组是否放行你的来源 IP，以及服务器是否可达。`;
  }
  if (/ECONNREFUSED/i.test(raw)) {
    return `SSH 连接被拒绝（${cfg.host}:${cfg.port}）：目标端口未监听，或云安全组/防火墙拦截。`;
  }
  if (/ENOTFOUND|EAI_AGAIN/i.test(raw)) {
    return `SSH 主机名无法解析（${cfg.host}）：请检查 CLOUD_SSH_HOST 是否写对。`;
  }
  return `SSH 连接失败（${cfg.host}:${cfg.port}）：${raw}`;
}

function connect(cfg: SshConfig, timeoutMs = 15000): Promise<ConnHandle> {
  return new Promise((resolve, reject) => {
    let privateKey: Buffer | undefined;
    if (cfg.authMode === 'key' && cfg.privateKeyPath) {
      try {
        privateKey = fs.readFileSync(cfg.privateKeyPath);
      } catch (e) {
        reject(new Error(`读取 SSH 私钥失败（${cfg.privateKeyPath}）：${(e as Error).message}`));
        return;
      }
    } else if (!cfg.password) {
      reject(new Error('没有可用的 SSH 凭据：请配置 CLOUD_SSH_PASSWORD，或 CLOUD_SSH_KEY_PATH。'));
      return;
    }

    const conn = new Client();
    let settled = false;
    let observedFingerprint = '';
    let verifyError = '';

    const fail = (err: Error) => {
      if (settled) return;
      settled = true;
      try { conn.end(); } catch { /* ignore */ }
      try { conn.destroy(); } catch { /* ignore */ }
      reject(new Error(friendlyConnectError(cfg, err, verifyError)));
    };

    conn.once('ready', () => {
      if (settled) return;
      settled = true;
      resolve({ client: conn, hostFingerprint: observedFingerprint });
    });
    conn.once('error', fail);

    const connectCfg: ConnectConfig = {
      host: cfg.host,
      port: cfg.port,
      username: cfg.user,
      readyTimeout: timeoutMs,
      keepaliveInterval: 0,
      hostVerifier: (key: Buffer) => {
        observedFingerprint = fingerprintOfKey(key);
        if (!cfg.hostFingerprint) return true;
        const matched = normalizeFingerprint(cfg.hostFingerprint) === normalizeFingerprint(observedFingerprint);
        if (!matched) {
          verifyError = `SSH 主机指纹不匹配：期望 SHA256:${normalizeFingerprint(cfg.hostFingerprint)}，实际 ${observedFingerprint}。如果确认是目标服务器且钥匙未更换，可更新 CLOUD_SSH_HOST_FINGERPRINT；否则可能连错机器或存在中间人。`;
        }
        return matched;
      },
    };
    if (cfg.authMode === 'key') {
      connectCfg.privateKey = privateKey;
      if (cfg.passphrase) connectCfg.passphrase = cfg.passphrase;
    } else {
      connectCfg.password = cfg.password;
    }

    try {
      conn.connect(connectCfg);
    } catch (e) {
      fail(e as Error);
    }
  });
}

/** 在云服务器上执行一条 shell 命令。timeoutSec 会被夹到 5–600 秒。 */
export async function runOn(cfg: SshConfig, command: string, timeoutSec = 120): Promise<RunResult> {
  const started = Date.now();
  const clampedSec = Math.min(Math.max(Math.floor(Number(timeoutSec) || 120), 5), 600);
  let handle: ConnHandle;
  try {
    handle = await connect(cfg, Math.min(15000, clampedSec * 1000));
  } catch (e) {
    return {
      ok: false,
      exitCode: null,
      stdout: '',
      stderr: '',
      error: (e as Error).message,
      durationMs: Date.now() - started,
    };
  }

  const conn = handle.client;
  return new Promise((resolve) => {
    let settled = false;
    let outBytes = 0;
    let errBytes = 0;
    let outTruncated = false;
    let errTruncated = false;
    const outChunks: Buffer[] = [];
    const errChunks: Buffer[] = [];

    const finish = (partial: Omit<RunResult, 'durationMs' | 'hostFingerprint'>) => {
      if (settled) return;
      settled = true;
      clearTimeout(timer);
      try { conn.end(); } catch { /* ignore */ }
      resolve({
        ...partial,
        hostFingerprint: handle.hostFingerprint,
        durationMs: Date.now() - started,
      });
    };

    const timer = setTimeout(() => {
      finish({
        ok: false,
        exitCode: null,
        stdout: Buffer.concat(outChunks).toString('utf8').slice(0, STDOUT_CAP),
        stderr: Buffer.concat(errChunks).toString('utf8').slice(0, STDERR_CAP),
        error: `命令超时（>${clampedSec}s）已断开 SSH 连接。可调大 timeoutSec，或拆成更短命令。`,
      });
    }, clampedSec * 1000);

    conn.once('error', (err: Error) => {
      finish({
        ok: false,
        exitCode: null,
        stdout: Buffer.concat(outChunks).toString('utf8').slice(0, STDOUT_CAP),
        stderr: Buffer.concat(errChunks).toString('utf8').slice(0, STDERR_CAP),
        error: `SSH 连接中断：${err.message}`,
      });
    });

    conn.exec(command, (err, stream) => {
      if (err) {
        finish({ ok: false, exitCode: null, stdout: '', stderr: '', error: `exec 失败：${err.message}` });
        return;
      }
      stream.on('data', (d: Buffer) => {
        if (outBytes < COLLECT_CAP) {
          outChunks.push(d);
          outBytes += d.length;
          if (outBytes > COLLECT_CAP) outTruncated = true;
        } else {
          outTruncated = true;
        }
      });
      stream.stderr.on('data', (d: Buffer) => {
        if (errBytes < COLLECT_CAP) {
          errChunks.push(d);
          errBytes += d.length;
          if (errBytes > COLLECT_CAP) errTruncated = true;
        } else {
          errTruncated = true;
        }
      });
      stream.on('close', (code: number | null) => {
        const stdoutAll = Buffer.concat(outChunks).toString('utf8');
        const stderrAll = Buffer.concat(errChunks).toString('utf8');
        finish({
          ok: true,
          exitCode: code,
          stdout: stdoutAll.slice(0, STDOUT_CAP),
          stderr: stderrAll.slice(0, STDERR_CAP),
          stdoutTruncated: outTruncated || stdoutAll.length > STDOUT_CAP,
          stderrTruncated: errTruncated || stderrAll.length > STDERR_CAP,
        });
      });
    });
  });
}

/** SFTP 上传本地文件到云服务器；remotePath 必须是绝对路径。 */
export async function uploadFile(cfg: SshConfig, localPath: string, remotePath: string): Promise<TransferResult> {
  const started = Date.now();
  let stat: fs.Stats;
  try {
    stat = await fs.promises.stat(localPath);
  } catch (e) {
    return { ok: false, error: `本地文件不存在或不可读：${localPath}（${(e as Error).message}）`, durationMs: Date.now() - started };
  }
  if (!stat.isFile()) {
    return { ok: false, error: `本地路径不是文件：${localPath}`, durationMs: Date.now() - started };
  }
  let handle: ConnHandle;
  try {
    handle = await connect(cfg);
  } catch (e) {
    return { ok: false, error: (e as Error).message, durationMs: Date.now() - started };
  }
  const conn = handle.client;
  return new Promise((resolve) => {
    let settled = false;
    const finish = (r: Omit<TransferResult, 'durationMs' | 'hostFingerprint'>) => {
      if (settled) return;
      settled = true;
      clearTimeout(timer);
      try { conn.end(); } catch { /* ignore */ }
      resolve({ ...r, hostFingerprint: handle.hostFingerprint, durationMs: Date.now() - started });
    };
    const timer = setTimeout(() => finish({ ok: false, error: `上传超时（>${TRANSFER_TIMEOUT_MS / 60000} 分钟）` }), TRANSFER_TIMEOUT_MS);
    conn.sftp((err, sftp) => {
      if (err) {
        finish({ ok: false, error: `启动 SFTP 失败：${err.message}` });
        return;
      }
      sftp.fastPut(localPath, remotePath, (putErr) => {
        if (putErr) finish({ ok: false, error: `上传失败：${putErr.message}` });
        else finish({ ok: true, bytes: stat.size });
      });
    });
  });
}

/** SFTP 从云服务器下载文件到本地；remotePath 必须是绝对路径。 */
export async function downloadFile(cfg: SshConfig, remotePath: string, localPath: string): Promise<TransferResult> {
  const started = Date.now();
  const dir = path.dirname(path.resolve(localPath));
  try {
    await fs.promises.access(dir, fs.constants.W_OK);
  } catch {
    return { ok: false, error: `本地目标目录不存在或不可写：${dir}`, durationMs: Date.now() - started };
  }
  let handle: ConnHandle;
  try {
    handle = await connect(cfg);
  } catch (e) {
    return { ok: false, error: (e as Error).message, durationMs: Date.now() - started };
  }
  const conn = handle.client;
  return new Promise((resolve) => {
    let settled = false;
    const finish = (r: Omit<TransferResult, 'durationMs' | 'hostFingerprint'>) => {
      if (settled) return;
      settled = true;
      clearTimeout(timer);
      try { conn.end(); } catch { /* ignore */ }
      resolve({ ...r, hostFingerprint: handle.hostFingerprint, durationMs: Date.now() - started });
    };
    const timer = setTimeout(() => finish({ ok: false, error: `下载超时（>${TRANSFER_TIMEOUT_MS / 60000} 分钟）` }), TRANSFER_TIMEOUT_MS);
    conn.sftp((err, sftp) => {
      if (err) {
        finish({ ok: false, error: `启动 SFTP 失败：${err.message}` });
        return;
      }
      sftp.fastGet(remotePath, localPath, (getErr) => {
        if (getErr) {
          finish({ ok: false, error: `下载失败：${getErr.message}` });
          return;
        }
        fs.promises.stat(localPath)
          .then((s) => finish({ ok: true, bytes: s.size }))
          .catch(() => finish({ ok: true }));
      });
    });
  });
}
