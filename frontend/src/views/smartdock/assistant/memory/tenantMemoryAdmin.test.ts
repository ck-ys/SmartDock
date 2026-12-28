import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { describe, expect, it } from 'vitest';

/**
 * Q5 租户记忆管理页接线守卫（TenantMemoryAdmin.vue）：
 * - 页头「记忆」+「租户长期记忆设置」，只做租户配置，不展示成员记忆原文；
 * - 三行开关/下拉从 admin/index.vue 搬来，说明与保存/回滚逻辑不变；
 * - 无权限或 Solo/Shared 非 owner 时明确提示不可编辑；去工作台设置跳 /agent/settings?s=memory。
 */
const HERE = path.dirname(fileURLToPath(import.meta.url));
const PAGE_PATH = path.resolve(HERE, 'TenantMemoryAdmin.vue');
const ADMIN_PATH = path.resolve(HERE, '../admin/index.vue');
const CAPS_PATH = path.resolve(HERE, '../caps/index.vue');

const readIfExists = (p: string) => (fs.existsSync(p) ? fs.readFileSync(p, 'utf8').replace(/\r\n/g, '\n') : '');

describe('Q5 租户记忆管理页（TenantMemoryAdmin.vue）', () => {
  it('页面存在，统一页头「记忆」/「租户长期记忆设置」，根容器为 dcs-ops-page', () => {
    const src = readIfExists(PAGE_PATH);
    expect(src).not.toBe('');
    expect(src).toContain("import OperationsPageHeader from '@/components/OperationsPageHeader/index.vue';");
    expect(src).toMatch(/<OperationsPageHeader[^>]*title="记忆"[^>]*subtitle="租户长期记忆设置"/);
    expect(src).toMatch(/^\s*<div[^>]*class="[^"]*dcs-ops-page[^"]*"/m);
    expect(src).not.toContain('我的记忆');
    expect(src).not.toContain('导出 JSON');
  });

  it('三行配置与说明从管理页原样搬来（长期记忆 / 回合结束后自动记 / 自动整理）', () => {
    const src = readIfExists(PAGE_PATH);
    for (const text of [
      '<SettingRow title="长期记忆"',
      'title="回合结束后自动记"',
      '每段有内容的对话结束后会调用模型',
      '解析失败最多再试 1 次',
      '默认开启；长期记忆关闭时不起作用',
      'title="自动整理"',
      '记忆多了以后由系统自动合并重复、归档不常用的；默认只出整理方案不改记忆（首周），可改成自动应用；长期记忆关闭时不起作用',
      'v-model="memoryOn"',
      '@change="onMemoryToggle"',
      'v-model="memoryAutoOn"',
      '@change="onMemoryAutoToggle"',
      'v-model="memoryConsolidateMode"',
      '@change="onMemoryConsolidateChange"',
      ':disabled="!canEdit || !memoryOn || saving"',
      '先开长期记忆',
      '只出不改（推荐）',
      'value="preview"',
      '自动应用',
      'value="auto"'
    ]) {
      expect(src, `缺少 ${text}`).toContain(text);
    }
  });

  it('读用 getAssistantConfig、写用 updateAssistantConfig，失败回滚与提示保留', () => {
    const src = readIfExists(PAGE_PATH);
    expect(src).toContain('getAssistantConfig');
    expect(src).toContain('updateAssistantConfig');
    expect(src).toContain("import { memoryAutoOptionEnabled } from '@/views/smartdock/assistant/memory/memoryView';");
    expect(src).toContain("import { memoryConsolidateModeOf } from '@/views/smartdock/assistant/memory/memoryView';");
    expect(src).toContain("updateAssistantConfig({ memoryEnabled: cfg.value.memoryEnabled })");
    expect(src).toContain('ElMessage.success(memoryOn.value ?');
    expect(src).toContain("updateAssistantConfig({ memoryOptions: JSON.stringify({ auto: want ? '1' : '0' }) })");
    expect(src).toContain("updateAssistantConfig({ memoryOptions: JSON.stringify({ consolidate: want }) })");
    expect(src).toContain("ElMessage.error('保存失败，请稍后再试')");
    expect(src).toContain("cfg.value.memoryEnabled = memoryOn.value ? '0' : '1'");
    expect(src).toContain("auto: want ? '0' : '1'");
    expect(src).toContain("consolidate: want === 'auto' ? 'preview' : 'auto'");
    // 只有配置权限才去读租户配置，避免 403 弹错
    expect(src).toMatch(/if\s*\(canConfig\.value\)\s*\{[^}]*loadConfig/s);
  });

  it('权限兜底：checkPermi smartdock:assistant:config + Solo/Shared 非 owner 只读不可编辑，并显示明确原因', () => {
    const src = readIfExists(PAGE_PATH);
    expect(src).toContain("checkPermi(['smartdock:assistant:config'])");
    expect(src).toContain('useDeploymentStore');
    expect(src).toContain('ownerGate');
    expect(src).toContain('canEdit');
    expect(src).toContain('没有权限');
    expect(src).toContain('OwnerOnly');
    expect(src).toContain('仅负责人');
  });

  it('底部说明「成员的个人记忆在工作台『设置 → 记忆』里查看、修改与导出」+ 按钮「去工作台设置 ↗」跳 /agent/settings?s=memory', () => {
    const src = readIfExists(PAGE_PATH);
    expect(src).toContain('成员的个人记忆在工作台『设置 → 记忆』里查看、修改与导出');
    expect(src).toContain('去工作台设置 ↗');
    expect(src).toContain("router.push({ path: '/agent/settings', query: { s: 'memory' } })");
  });

  it('admin/index.vue 已移除三行且不残留仅三行使用的 handlers/imports，并保留 Q8 文案替换', () => {
    const admin = fs.readFileSync(ADMIN_PATH, 'utf8').replace(/\r\n/g, '\n');
    expect(admin).not.toContain('title="回合结束后自动记"');
    expect(admin).not.toContain('title="自动整理"');
    expect(admin).not.toContain('title="长期记忆"');
    for (const gone of [
      'memoryOn',
      'onMemoryToggle',
      'memoryAutoOn',
      'onMemoryAutoToggle',
      'memoryConsolidateMode',
      'onMemoryConsolidateChange',
      'memoryConsolidateModeOf',
      'memoryAutoOptionEnabled',
      'healthSince'
    ]) {
      expect(admin, `admin 仍残留 ${gone}`).not.toContain(gone);
    }
    expect(admin).not.toContain('试点期');
    expect(admin).not.toContain('自本次启动累计');
    expect(admin).not.toContain('数字是背景');
    expect(admin).toContain('本次服务启动以来（重启后重新计数）');
    expect(admin).toContain('先看要处理的事，再看数量');
    expect(admin).toContain('已开通');
    expect(admin).toContain('未开通');
  });

  it('能力中心记忆节「打开记忆页」改为跳 /agent/settings?s=memory（个人记忆上下文）', () => {
    const caps = fs.readFileSync(CAPS_PATH, 'utf8').replace(/\r\n/g, '\n');
    expect(caps).not.toContain("router.push('/ai/memory')");
    expect(caps).toContain("router.push({ path: '/agent/settings', query: { s: 'memory' } })");
    expect(caps).toContain('打开记忆页');
  });
});
