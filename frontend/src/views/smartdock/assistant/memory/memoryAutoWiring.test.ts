import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { describe, expect, it } from 'vitest';

/**
 * 记忆页 P1 接线守卫：纯函数在 memoryView.test.ts 覆盖，这里守「界面真的接上了」：
 * 只看自动记下开关（桌面筛选行 + 390 筛选弹层）、刚刚自动记下条与撤销、体检条今日自动调用、
 * 成本提示一句，以及接口类型 memoryOptions。
 */
const HERE = path.dirname(fileURLToPath(import.meta.url));
const memory = fs.readFileSync(path.resolve(HERE, 'index.vue'), 'utf8');
const api = fs.readFileSync(path.resolve(HERE, '../../../../api/smartdock/assistant/index.ts'), 'utf8');

function fnBody(source: string, start: string, end: string): string {
  const from = source.indexOf(start);
  const to = source.indexOf(end, from + start.length);
  expect(from).toBeGreaterThanOrEqual(0);
  expect(to).toBeGreaterThan(from);
  return source.slice(from, to);
}

describe('记忆页 P1：「只看自动记下」开关', () => {
  it('桌面筛选行有开关，390 筛选弹层里也有同一个开关，来源下拉打开时禁用', () => {
    expect(memory).toContain('v-model="onlyAuto"');
    expect(memory).toContain('只看自动记下');
    expect(memory).toContain('effectiveSource(onlyAuto.value, sourceFilter.value)');
    const filterRow = fnBody(memory, '<div class="mem-filter">', '<el-popover');
    expect(filterRow).toContain('v-model="onlyAuto"');
    expect(filterRow).toContain(':disabled="onlyAuto"');
    const pop = fnBody(memory, '<div class="mem-filter-pop-body">', '</el-popover>');
    expect(pop).toContain('v-model="onlyAuto"');
    expect(pop).toContain('只看自动记下');
    expect(pop).toContain(':disabled="onlyAuto"');
    // 窄屏把桌面开关藏起来，放进弹层
    expect(memory).toMatch(/@media \(max-width: 992px\)[\s\S]*?\.mem-only-auto\s*\{[\s\S]*?display:\s*none;/);
  });
});

describe('记忆页 P1：「刚刚自动记下」条与撤销', () => {
  it('条显示条数 N 与标题摘要，带撤销按钮与 loading；条在体检条下方、空态上方', () => {
    const bar = fnBody(memory, 'class="mem-just-auto"', '<!-- 空态');
    expect(bar).toContain('刚刚自动记下 {{ recentAuto.length }} 条');
    expect(bar).toContain('{{ recentAutoListText }}');
    expect(bar).toContain('@click="onRevokeAuto"');
    expect(bar).toContain(':loading="revoking"');
    expect(bar).toContain('撤销');
    expect(memory.indexOf('class="mem-just-auto"')).toBeGreaterThan(memory.indexOf('class="mem-health"'));
    expect(memory.indexOf('class="mem-just-auto"')).toBeLessThan(memory.indexOf('<!-- 空态'));
  });

  it('看过的编号记在浏览器本地（localStorage + try/catch），加载时过滤未看过的并记看过', () => {
    expect(memory).toContain('unseenRecentAuto(');
    expect(memory).toContain('parseAutoSeen(');
    expect(memory).toContain('mergeAutoSeen(');
    expect(memory).toContain('AUTO_SEEN_KEY');
    expect(memory).toContain('localStorage');
    const read = fnBody(memory, 'function readAutoSeen(', 'function writeAutoSeen(');
    expect(read).toContain('try {');
    expect(read).toContain('catch');
    const write = fnBody(memory, 'function writeAutoSeen(', 'function syncRecentAuto(');
    expect(write).toContain('try {');
    expect(write).toContain('catch');
    const sync = fnBody(memory, 'function syncRecentAuto(', 'let loadSeq');
    expect(sync).toContain('unseenRecentAuto(');
    expect(sync).toContain('mergeAutoSeen(');
    expect(sync).toContain('writeAutoSeen(');
    expect(sync).toContain('recentAuto.value = unseen');
  });

  it('撤销对每项调 revokeAssistantAction(actionId)，成功移除该项并刷新列表和概览，失败提示且条保留', () => {
    const revoke = fnBody(memory, 'async function onRevokeAuto(', 'async function onExport(');
    expect(revoke).toContain('revokeAssistantAction(actionId)');
    expect(revoke).toContain('actionId');
    expect(revoke).toContain('recentAuto.value = recentAuto.value.filter');
    expect(revoke).toContain('loadList()');
    expect(revoke).toContain('refreshOverview()');
    expect(revoke).toContain('ElMessage.success(');
    expect(revoke).toContain('ElMessage.error(');
    expect(revoke).toContain('revoking.value = true');
  });
});

describe('记忆页 P1：体检条今日自动调用 + 成本提示一句', () => {
  it('体检条接 autoQuotaText（两个都是数字才显示），成本提示走 autoCostHint', () => {
    expect(memory).toContain('autoQuotaText(');
    expect(memory).toContain('autoCostHint(');
    const health = fnBody(memory, '<div class="mem-health"', '<!-- 空态');
    expect(health).toContain('{{ autoQuotaTextValue }}');
    expect(health).toContain('v-if="autoQuotaTextValue"');
    expect(health).toContain('{{ autoCostText }}');
    expect(health).toContain('v-if="autoCostText"');
  });

  it('P3 已接入：整理记录与上次整理出现在记忆页（P1 临时禁 P3 的占位断言随 P3 落地移除）', () => {
    expect(memory).toContain('整理记录');
    expect(memory).toContain('上次整理');
  });
});

describe('接口类型 P1：配置读写在 index.ts 里带 memoryOptions', () => {
  it('AssistantEffectiveConfig 有读侧对象字段，AssistantConfigUpdate 有写侧 JSON 字符串字段', () => {
    const effective = fnBody(api, 'export interface AssistantEffectiveConfig {', 'export interface AssistantCompactionPolicyView');
    expect(effective).toContain('memoryOptions?: Record<string, string> | null;');
    const update = fnBody(api, 'export interface AssistantConfigUpdate {', '/** 租户配置写');
    expect(update).toContain('memoryOptions?: string;');
  });
});
