/**
 * 连接配置：全部来自环境变量（由 gitignored 的 .zcode/config.json 注入）。
 * 任何情况下都不把密码/私钥内容写进返回值或日志。
 */

export type AuthMode = 'password' | 'key';

export interface SshConfig {
  host: string;
  port: number;
  user: string;
  password?: string;
  privateKeyPath?: string;
  passphrase?: string;
  /** 归一化后的 SHA256 指纹（不含 SHA256: 前缀与尾部 =） */
  hostFingerprint?: string;
  authMode: AuthMode;
}

export type LoadConfigResult =
  | { ok: true; config: SshConfig }
  | { ok: false; error: string };

/** 把 SHA256:xxxx= 归一化成 xxxx，便于比较。 */
export function normalizeFingerprint(raw: string): string {
  return raw.trim().replace(/^SHA256:/i, '').replace(/=+$/, '');
}

export function loadConfig(env: NodeJS.ProcessEnv = process.env): LoadConfigResult {
  const host = (env.CLOUD_SSH_HOST || '').trim();
  if (!host) {
    return {
      ok: false,
      error: '未配置云服务器地址：请在 .zcode/config.json 的 cloud-ssh.env 填写 CLOUD_SSH_HOST（云服务器公网 IP 或域名），保存后重开会话。',
    };
  }
  if (/\s/.test(host)) {
    return { ok: false, error: `CLOUD_SSH_HOST 不能包含空白字符：${host}` };
  }

  const portRaw = (env.CLOUD_SSH_PORT || '22').trim();
  const port = Number(portRaw);
  if (!/^\d+$/.test(portRaw) || !Number.isInteger(port) || port < 1 || port > 65535) {
    return { ok: false, error: `CLOUD_SSH_PORT 必须是 1–65535 的整数，当前值：${portRaw || '(空)'}` };
  }

  const user = (env.CLOUD_SSH_USER || 'root').trim();
  if (!user) {
    return { ok: false, error: 'CLOUD_SSH_USER 不能为空。' };
  }

  const password = env.CLOUD_SSH_PASSWORD || '';
  const privateKeyPath = (env.CLOUD_SSH_KEY_PATH || '').trim();
  const passphrase = env.CLOUD_SSH_KEY_PASSPHRASE || '';
  const fingerprintRaw = (env.CLOUD_SSH_HOST_FINGERPRINT || '').trim();

  if (!privateKeyPath && !password) {
    return {
      ok: false,
      error: '未配置 SSH 凭据：请在 .zcode/config.json 的 cloud-ssh.env 填写 CLOUD_SSH_PASSWORD，或填写 CLOUD_SSH_KEY_PATH（私钥文件路径，二选一；同时填写时优先用私钥）。',
    };
  }

  const authMode: AuthMode = privateKeyPath ? 'key' : 'password';
  return {
    ok: true,
    config: {
      host,
      port,
      user,
      password: privateKeyPath ? undefined : password,
      privateKeyPath: privateKeyPath || undefined,
      passphrase: passphrase || undefined,
      hostFingerprint: fingerprintRaw ? normalizeFingerprint(fingerprintRaw) : undefined,
      authMode,
    },
  };
}

/** 对外展示的配置摘要（永不含口令/私钥）。 */
export function describeConfig(cfg: SshConfig): Record<string, unknown> {
  return {
    host: cfg.host,
    port: cfg.port,
    user: cfg.user,
    authMode: cfg.authMode,
    fingerprintPinned: Boolean(cfg.hostFingerprint),
    keyPathConfigured: Boolean(cfg.privateKeyPath),
  };
}
