import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const read = (name: string) => fs.readFileSync(path.resolve(HERE, name), 'utf8');
const API_ROOT = path.resolve(HERE, '../../api/smartdock/assistant');

/**
 * 被挡说明卡接线守卫（node 环境无 DOM，读源码钉住接线）：
 * TurnBlock 必须在工具步骤时间线里识别 report_blocked_capability 并渲染
 * BlockedCapabilityCard，不再把它当普通工具行；API 封装必须走 request 封装打到契约端点。
 */
describe('被挡说明卡接线守卫', () => {
  it('TurnBlock 引入并渲染 BlockedCapabilityCard，传 block / threadId / need', () => {
    const src = read('TurnBlock.vue');
    expect(src).toMatch(/import\s+BlockedCapabilityCard\s+from\s+['"]\.\/BlockedCapabilityCard\.vue['"]/);
    expect(src).toMatch(/import\s*\{[^}]*blockedCardOfStep[^}]*\}\s*from\s*['"]\.\/blockedCapability['"]/);
    expect(src).toContain('<blocked-capability-card');
    // 2026-12-20 过程行时间线（Q1/Q7）：单步行块用 <template v-else-if="it.kind === 'single'"> 包了一层，
    // 卡片链在 template 内部重新起链——首分支必须是 v-if（写成 v-else-if 会报 no adjacent v-if，整页编译失败）
    expect(src).toContain('<template v-else-if="it.kind === \'single\' && !folded">');
    expect(src).toContain('v-if="blockedCardOf(it.step)"');
    expect(src).toContain(':block="blockedCardOf(it.step)"');
    expect(src).toContain(':thread-id="props.threadId ?? \'\'"');
    expect(src).toContain(':need="blockedNeedOf(it.step)"');
    // 被挡卡步骤不并进普通工具组（否则会被组开关隐藏/包住）
    const special = src.slice(src.indexOf('function isSpecialTrace'), src.indexOf('\n}', src.indexOf('function isSpecialTrace')));
    expect(special).toContain('blockedCardOf(s)');
  });

  it('BlockedCapabilityCard 复用 CardShell、调 API 封装、用纯函数状态机', () => {
    const src = read('BlockedCapabilityCard.vue');
    expect(src).toContain("import CardShell from './CardShell.vue'");
    expect(src).toContain("from '@/api/smartdock/assistant/blockedCapability'");
    expect(src).toContain('reportBlockedCapabilityNeed');
    expect(src).toContain('@click="onNeed"');
    expect(src).toContain('nextNeedState');
    expect(src).toContain('canSubmitNeed');
    expect(src).toContain('needButtonText');
  });

  it('API 封装走 request 封装并打契约端点（POST /assistant/blocked-capability/need）', () => {
    const src = fs.readFileSync(path.resolve(API_ROOT, 'blockedCapability.ts'), 'utf8');
    expect(src).toContain("import request from '@/utils/request'");
    expect(src).toContain("'/assistant/blocked-capability/need'");
    expect(src).toContain("method: 'post'");
    expect(src).toContain('data: { threadId, need }');
    expect(src).toContain('threadHeaders(threadId)');
  });

  it('纯函数模块认准工具名 report_blocked_capability', () => {
    const src = read('blockedCapability.ts');
    expect(src).toContain("export const BLOCKED_CAPABILITY_TOOL = 'report_blocked_capability'");
  });
});
