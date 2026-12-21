import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { describe, expect, it } from 'vitest';

/**
 * 设置页记忆节 P1 接线守卫：
 * 用量行第三段「今日自动调用 X/60」（两个都是数字才显示）、管理员可见的「回合结束后自动记」行
 * （写 memoryOptions JSON、失败回滚、长期记忆关闭时禁用）。
 */
const HERE = path.dirname(fileURLToPath(import.meta.url));
const FRONTEND = path.resolve(HERE, '../../../..');
const settings = fs.readFileSync(path.join(FRONTEND, 'src/views/smartdock/agent/settings.vue'), 'utf8');

function fnBody(source: string, start: string, end: string): string {
  const from = source.indexOf(start);
  const to = source.indexOf(end, from + start.length);
  expect(from).toBeGreaterThanOrEqual(0);
  expect(to).toBeGreaterThan(from);
  return source.slice(from, to);
}

describe('设置页 P1：用量行加「今日自动调用 X/60」', () => {
  it('第三段接在 P0 两段后面，同款 set-nowrap，v-if 控制只在两个都是数字时出现', () => {
    const usageRow = fnBody(settings, 'data-set-row="memory-usage"', '</section>');
    expect(usageRow).toContain('<span class="set-nowrap">已记 {{ memCount }} / {{ memMax }} 条 ·</span>');
    expect(usageRow).toContain('<span class="set-nowrap">清单 {{ memCatalogCount }} 条 · 约 {{ memCatalogChars }} 字</span>');
    expect(usageRow).toContain('<span v-if="memAutoQuota" class="set-nowrap">· {{ memAutoQuota }}</span>');
    // 「·」不夹在两个不折行段之间
    expect(usageRow).not.toMatch(/<\/span>\s*·\s*<span class="set-nowrap">/);
  });

  it('memAutoQuota 走 autoQuotaText；loadMemoryPanel 读同一个 overview 的 autoCallsToday / autoCallLimit', () => {
    expect(settings).toContain('autoQuotaText(');
    const load = fnBody(settings, 'async function loadMemoryPanel(', 'async function onToggleMemPref(');
    expect(load).toContain('autoCallsToday');
    expect(load).toContain('autoCallLimit');
    expect(settings).toMatch(/const memAutoQuota = computed\(\(\) => autoQuotaText\(memAutoCalls\.value, memAutoLimit\.value\)\);/);
  });
});

describe('设置页 P1：租户级「回合结束后自动记」开关', () => {
  it('行在 memory-enabled 下面、memory-usage 上面；只有 config 权限才渲染（不是禁用）', () => {
    const enabledAt = settings.indexOf('data-set-row="memory-enabled"');
    const autoAt = settings.indexOf('data-set-row="memory-auto"');
    const usageAt = settings.indexOf('data-set-row="memory-usage"');
    expect(enabledAt).toBeGreaterThanOrEqual(0);
    expect(autoAt).toBeGreaterThan(enabledAt);
    expect(usageAt).toBeGreaterThan(autoAt);
    const autoRow = fnBody(
      settings,
      'v-if="canManageConfig" class="set-line" data-set-row="memory-auto"',
      'data-set-row="memory-usage"'
    );
    expect(autoRow).toContain('v-if="canManageConfig"');
    expect(autoRow).toContain('回合结束后自动记');
    expect(autoRow).toContain('v-model="memAutoOn"');
    expect(autoRow).toContain('@change="onToggleMemAuto"');
    expect(autoRow).toContain(':disabled="memAutoSaving || memLoading || !memTenantEnabled"');
    expect(autoRow).toContain('长期记忆未开启时不起作用');
    expect(settings).toContain(
      "const canManageConfig = computed(() => perms.value.includes('*:*:*') || perms.value.includes('smartdock:assistant:config'));"
    );
  });

  it('读：loadMemoryPanel 调 getAssistantConfig 并用 memoryAutoOptionEnabled 解析 memoryOptions；读 tenantEnabled', () => {
    const load = fnBody(settings, 'async function loadMemoryPanel(', 'async function onToggleMemPref(');
    expect(load).toContain('getAssistantConfig()');
    expect(load).toContain('memoryOptions');
    expect(load).toContain('memoryAutoOptionEnabled(');
    expect(load).toContain('tenantEnabled');
    expect(settings).toContain("import { autoQuotaText, memoryAutoOptionEnabled, memoryErrorText } from '@/views/smartdock/assistant/memory/memoryView';");
  });

  it('写：只传 {"auto": "1"/"0"} 的 JSON 字符串；失败回滚开关状态 + ElMessage.error', () => {
    const toggle = fnBody(settings, 'async function onToggleMemAuto(', '/* ---------- 外观');
    expect(toggle).toContain('updateAssistantConfig({ memoryOptions: JSON.stringify({ auto: on ? \'1\' : \'0\' }) })');
    expect(toggle).toContain('memAutoOn.value = !on;');
    expect(toggle).toContain('memoryErrorText(');
    expect(toggle).toContain('ElMessage.error(');
  });
});
