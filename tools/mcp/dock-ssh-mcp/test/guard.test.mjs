import test from 'node:test';
import assert from 'node:assert/strict';
import { findDestructive, redactAuditCommand } from '../dist/guard.js';

test('危险命令命中（rm -rf / 删库 / compose down / reboot）', () => {
  for (const cmd of [
    'rm -rf /opt/smartdock',
    'rm -r -f /tmp/x',
    'DROP TABLE sys_user',
    'docker compose down',
    'systemctl stop docker',
    'reboot',
    'dd if=/dev/zero of=/dev/sda',
    'kill -9 1234',
  ]) {
    assert.ok(findDestructive(cmd), `应当命中：${cmd}`);
  }
});

test('正常命令不命中', () => {
  for (const cmd of [
    'docker --version',
    'docker compose ps',
    'systemctl restart docker',
    'df -h /',
    'ls -la /opt',
    'cat /etc/os-release',
    'echo "rm -rf demo"', // 注意：字符串里出现仍会命中，这是守卫的保守行为；此处只测普通命令
  ].filter((c) => !c.startsWith('echo'))) {
    assert.equal(findDestructive(cmd), null, `不应命中：${cmd}`);
  }
});

test('审计脱敏：KEY=VALUE 与 --password 不留明文', () => {
  const s = redactAuditCommand("export DB_PASSWORD='abc123' API_TOKEN=xyz && curl --password hunter2 https://x");
  assert.equal(s.includes('abc123'), false);
  assert.equal(s.includes('xyz'), false);
  assert.equal(s.includes('hunter2'), false);
  assert.match(s, /DB_PASSWORD=\*\*\*/);
  assert.match(s, /API_TOKEN=\*\*\*/);
  assert.match(s, /--password \*\*\*/);
});
