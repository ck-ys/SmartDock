import test from 'node:test';
import assert from 'node:assert/strict';
import { loadConfig, describeConfig, normalizeFingerprint } from '../dist/config.js';

test('未配置 CLOUD_SSH_HOST 时给出可操作提示', () => {
  const r = loadConfig({});
  assert.equal(r.ok, false);
  assert.match(r.error, /CLOUD_SSH_HOST/);
  assert.match(r.error, /\.zcode\/config\.json/);
});

test('密码模式：默认端口 22、用户 root，摘要不含口令', () => {
  const r = loadConfig({ CLOUD_SSH_HOST: '203.0.113.10', CLOUD_SSH_PASSWORD: 'super-secret' });
  assert.equal(r.ok, true);
  assert.equal(r.config.port, 22);
  assert.equal(r.config.user, 'root');
  assert.equal(r.config.authMode, 'password');
  const summary = JSON.stringify(describeConfig(r.config));
  assert.equal(summary.includes('super-secret'), false);
  assert.equal(summary.includes('"password":'), false);
  assert.equal(summary.includes('fingerprintPinned'), true);
});

test('私钥优先于密码，并支持自定义端口/用户', () => {
  const r = loadConfig({
    CLOUD_SSH_HOST: 'cloud.example.com',
    CLOUD_SSH_PORT: '2222',
    CLOUD_SSH_USER: 'ubuntu',
    CLOUD_SSH_PASSWORD: 'ignored-password',
    CLOUD_SSH_KEY_PATH: '/tmp/id_ed25519',
    CLOUD_SSH_KEY_PASSPHRASE: 'key-pass',
  });
  assert.equal(r.ok, true);
  assert.equal(r.config.authMode, 'key');
  assert.equal(r.config.port, 2222);
  assert.equal(r.config.user, 'ubuntu');
  assert.equal(r.config.password, undefined);
  assert.equal(r.config.passphrase, 'key-pass');
});

test('非法端口 / 缺失凭据被拒绝', () => {
  const badPort = loadConfig({ CLOUD_SSH_HOST: '203.0.113.10', CLOUD_SSH_PORT: '70000', CLOUD_SSH_PASSWORD: 'x' });
  assert.equal(badPort.ok, false);
  assert.match(badPort.error, /CLOUD_SSH_PORT/);
  const noCred = loadConfig({ CLOUD_SSH_HOST: '203.0.113.10' });
  assert.equal(noCred.ok, false);
  assert.match(noCred.error, /CLOUD_SSH_PASSWORD/);
});

test('主机指纹归一化（SHA256: 前缀与尾部 =）', () => {
  assert.equal(normalizeFingerprint('SHA256:abc123='), 'abc123');
  assert.equal(normalizeFingerprint('  sha256:abc123  '), 'abc123');
});
