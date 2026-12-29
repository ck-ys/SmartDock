import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { describe, expect, it } from 'vitest';

/**
 * P1 接线守卫（Q5 起位于 TenantMemoryAdmin.vue）：「长期记忆」下面放「回合结束后自动记」开关，
 * 读 cfg.memoryOptions.auto（默认开），写只传 auto 键的 JSON 字符串，失败回滚，长期记忆关闭时禁用。
 */
const HERE = path.dirname(fileURLToPath(import.meta.url));
// Q5（2026-12-28）：三行开关从后台管理页搬入独立租户记忆页 TenantMemoryAdmin.vue
const admin = fs.readFileSync(path.resolve(HERE, '../memory/TenantMemoryAdmin.vue'), 'utf8');

function fnBody(source: string, start: string, end: string): string {
  const from = source.indexOf(start);
  const to = source.indexOf(end, from + start.length);
  expect(from).toBeGreaterThanOrEqual(0);
  expect(to).toBeGreaterThan(from);
  return source.slice(from, to);
}

describe('租户记忆页 P1：「回合结束后自动记」开关', () => {
  it('后台 AI 助手管理页已移除该开关，不重复出现', () => {
    const adminPage = fs.readFileSync(path.resolve(HERE, 'index.vue'), 'utf8');
    expect(adminPage).not.toContain('title="回合结束后自动记"');
    expect(adminPage).not.toContain('title="长期记忆"');
  });

  it('SettingRow 紧跟在「长期记忆」下面，desc 写清行为与默认开/跟随长期记忆', () => {
    const memRowAt = admin.indexOf('<SettingRow title="长期记忆"');
    const autoTitleAt = admin.indexOf('title="回合结束后自动记"');
    expect(memRowAt).toBeGreaterThanOrEqual(0);
    expect(autoTitleAt).toBeGreaterThan(memRowAt);
    const rowStart = admin.lastIndexOf('<SettingRow', autoTitleAt);
    const rowEnd = admin.indexOf('</SettingRow>', autoTitleAt);
    expect(rowStart).toBeGreaterThanOrEqual(0);
    expect(rowEnd).toBeGreaterThan(rowStart);
    const row = admin.slice(rowStart, rowEnd);
    expect(row).toContain('每段有内容的对话结束后会调用模型');
    expect(row).toContain('解析失败最多再试 1 次');
    expect(row).toContain('默认开启；长期记忆关闭时不起作用');
    expect(row).toContain('v-model="memoryAutoOn"');
    expect(row).toContain('@change="onMemoryAutoToggle"');
    expect(row).toContain(':disabled="!canEdit || !memoryOn || saving"');
    expect(row).toContain('先开长期记忆');
  });

  it('读：默认对象带 memoryOptions，开关默认开（只有 auto === \'0\' 才算关）', () => {
    const cfgDefault = fnBody(admin, 'const cfg = ref<AssistantEffectiveConfig>({', 'async function loadConfig');
    expect(cfgDefault).toContain('memoryOptions: {}');
    const computedBody = fnBody(admin, 'const memoryAutoOn = computed({', 'async function onMemoryAutoToggle(');
    expect(computedBody).toContain('memoryAutoOptionEnabled(cfg.value.memoryOptions)');
    expect(admin).toContain("import { memoryAutoOptionEnabled } from '@/views/smartdock/assistant/memory/memoryView';");
  });

  it('写：只传 auto 键的 JSON 字符串；成功更新本地 cfg.memoryOptions；失败回滚 + 固定人话提示', () => {
    const toggle = fnBody(admin, 'async function onMemoryAutoToggle(', 'function goWorkspaceMemory');
    expect(toggle).toContain("updateAssistantConfig({ memoryOptions: JSON.stringify({ auto: want ? '1' : '0' }) })");
    expect(toggle).toContain('cfg.value.memoryOptions =');
    expect(toggle).toContain("ElMessage.error('保存失败，请稍后再试')");
    expect(toggle).toContain("auto: want ? '0' : '1'");
  });
});
