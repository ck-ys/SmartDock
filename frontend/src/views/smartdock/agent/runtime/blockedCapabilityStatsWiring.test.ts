import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

/**
 * 被挡记录管理台统计卡接线守卫（2026-12-18，OCR P1 回修）：
 * 后端 /assistant/admin/blocked-capability/stats 已有但前端没有入口；这里钉住 API 与两个管理员入口。
 */
const HERE = path.dirname(fileURLToPath(import.meta.url));
const FRONTEND = path.resolve(HERE, '../../../../..');

function read(...parts: string[]): string {
  return fs.readFileSync(path.join(FRONTEND, ...parts), 'utf8');
}

describe('被挡记录管理台统计卡', () => {
  it('API 走统一 request、打 stats 端点、带 days 与静默', () => {
    const api = read('src/api/smartdock/assistant/blockedCapability.ts');
    expect(api).toContain("url: '/assistant/admin/blocked-capability/stats'");
    expect(api).toContain('export function getBlockedCapabilityStats');
    expect(api).toContain('params: { days }');
    expect(api).toContain('silent: true');
  });

  it('统计卡只展示计数与按天/按租户聚合，不展示需求原文，也不把读失败伪装成 0', () => {
    const card = read('src/views/smartdock/agent/runtime/BlockedCapabilityStats.vue');
    expect(card).toContain('getBlockedCapabilityStats');
    expect(card).toContain('normalizeBlockedCapabilityStats');
    expect(card).toContain('今日');
    expect(card).toContain('本租户今日');
    expect(card).toContain('按天');
    expect(card).toContain('按租户');
    expect(card).toContain('被挡记录没读出来');
    expect(card).not.toContain('needText');
    expect(card).not.toContain('need_text');
    // WS-07：嵌入设置页时隐藏卡片内刷新按钮（企业后台默认仍显示）；对外暴露 refresh
    expect(card).toContain('hideRefresh');
    expect(card).toContain('v-if="!hideRefresh"');
    expect(card).toContain('defineExpose({ refresh: load })');
  });

  it('设置页「沙箱环境」只给管理员分支接入，成员只读分支不渲染统计', () => {
    const sandbox = read('src/views/smartdock/agent/runtime/SettingsSandboxPanel.vue');
    expect(sandbox).toContain("import BlockedCapabilityStats from './BlockedCapabilityStats.vue'");
    const adminAt = sandbox.indexOf("v-if=\"viewer === 'admin'\"");
    const memberAt = sandbox.indexOf('v-else class="ssp-card"');
    expect(adminAt).toBeGreaterThan(-1);
    expect(memberAt).toBeGreaterThan(adminAt);
    expect(sandbox.slice(adminAt, memberAt)).toContain('<BlockedCapabilityStats');
    const templateEnd = sandbox.indexOf('</template>', memberAt);
    expect(templateEnd).toBeGreaterThan(memberAt);
    expect(sandbox.slice(memberAt, templateEnd)).not.toContain('BlockedCapabilityStats');
  });

  it('企业后台「运行环境」页给管理员接一张只读统计卡', () => {
    const admin = read('src/views/smartdock/assistant/admin/index.vue');
    expect(admin).toContain("import BlockedCapabilityStats from '@/views/smartdock/agent/runtime/BlockedCapabilityStats.vue'");
    expect(admin).toContain('title="被挡记录"');
    expect(admin).toContain('<BlockedCapabilityStats');
  });
});
