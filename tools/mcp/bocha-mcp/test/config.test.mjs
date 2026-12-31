import test from 'node:test';
import assert from 'node:assert/strict';
import { loadConfig, describeConfig, DEFAULT_BASE_URL, DEFAULT_TIMEOUT_MS } from '../dist/config.js';

test('未配置 BOCHA_API_KEY 时给出可操作提示（指向 .zcode/config.json）', () => {
  const r = loadConfig({});
  assert.equal(r.ok, false);
  assert.match(r.error, /BOCHA_API_KEY/);
  assert.match(r.error, /\.zcode\/config\.json/);
});

test('默认值：baseUrl 与 timeout', () => {
  const r = loadConfig({ BOCHA_API_KEY: 'test-key' });
  assert.equal(r.ok, true);
  assert.equal(r.config.baseUrl, DEFAULT_BASE_URL);
  assert.equal(r.config.timeoutMs, DEFAULT_TIMEOUT_MS);
});

test('自定义 baseUrl 去尾部斜杠、自定义 timeout 生效', () => {
  const r = loadConfig({
    BOCHA_API_KEY: 'test-key',
    BOCHA_BASE_URL: 'http://127.0.0.1:18099/',
    BOCHA_TIMEOUT_MS: '5000',
  });
  assert.equal(r.ok, true);
  assert.equal(r.config.baseUrl, 'http://127.0.0.1:18099');
  assert.equal(r.config.timeoutMs, 5000);
});

test('非法 baseUrl / timeout / 带空格的 key 被拒绝', () => {
  assert.equal(loadConfig({ BOCHA_API_KEY: 'k', BOCHA_BASE_URL: 'ftp://x' }).ok, false);
  assert.equal(loadConfig({ BOCHA_API_KEY: 'k', BOCHA_BASE_URL: 'not a url' }).ok, false);
  assert.equal(loadConfig({ BOCHA_API_KEY: 'k', BOCHA_TIMEOUT_MS: '10' }).ok, false);
  assert.equal(loadConfig({ BOCHA_API_KEY: 'k', BOCHA_TIMEOUT_MS: 'abc' }).ok, false);
  assert.equal(loadConfig({ BOCHA_API_KEY: 'has space' }).ok, false);
});

test('配置摘要永不含 API KEY 明文', () => {
  const r = loadConfig({ BOCHA_API_KEY: 'super-secret-key' });
  assert.equal(r.ok, true);
  const summary = JSON.stringify(describeConfig(r.config));
  assert.equal(summary.includes('super-secret-key'), false);
  assert.equal(summary.includes('"apiKey"'), false);
  assert.equal(summary.includes('apiKeyConfigured'), true);
});
