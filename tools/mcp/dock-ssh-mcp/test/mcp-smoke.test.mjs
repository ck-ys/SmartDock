import test from 'node:test';
import assert from 'node:assert/strict';
import * as fs from 'node:fs';
import * as os from 'node:os';
import * as path from 'node:path';
import { fileURLToPath } from 'node:url';
import { Client } from '@modelcontextprotocol/sdk/client/index.js';
import { StdioClientTransport } from '@modelcontextprotocol/sdk/client/stdio.js';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');

test('MCP 冒烟：能启动并列出 4 个工具，危险命令无 confirm 被拒绝', async () => {
  const auditLog = path.join(os.tmpdir(), `dock-ssh-mcp-test-${Date.now()}.log`);
  const env = Object.fromEntries(
    Object.entries({
      ...process.env,
      CLOUD_SSH_HOST: '127.0.0.1',
      CLOUD_SSH_PORT: '22',
      CLOUD_SSH_USER: 'root',
      CLOUD_SSH_PASSWORD: 'dummy-test-password',
      CLOUD_SSH_AUDIT_LOG: auditLog,
    }).filter(([, v]) => typeof v === 'string'),
  );
  const transport = new StdioClientTransport({
    command: process.execPath,
    args: ['dist/index.js'],
    cwd: ROOT,
    env,
  });
  const client = new Client({ name: 'dock-ssh-mcp-test', version: '1.0.0' });
  await client.connect(transport);
  try {
    const { tools } = await client.listTools();
    const names = tools.map((t) => t.name).sort();
    assert.deepEqual(names, ['cloud_download', 'cloud_info', 'cloud_run', 'cloud_upload']);

    const res = await client.callTool({ name: 'cloud_run', arguments: { command: 'rm -rf /opt/smartdock' } });
    assert.equal(res.isError, true);
    const text = res.content.map((c) => c.text || '').join('\n');
    assert.match(text, /已拒绝/);
    assert.match(text, /confirm/);

    const missingRemote = await client.callTool({
      name: 'cloud_upload',
      arguments: { localPath: 'package.json', remotePath: 'relative/path.tar.gz' },
    });
    assert.equal(missingRemote.isError, true);
    assert.match(missingRemote.content.map((c) => c.text || '').join('\n'), /绝对路径/);
  } finally {
    await client.close();
    try { fs.rmSync(auditLog, { force: true }); } catch { /* ignore */ }
  }
});
