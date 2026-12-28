import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { describe, expect, it } from 'vitest';

/**
 * P3 接线守卫（Q5 起位于 TenantMemoryAdmin.vue）：「回合结束后自动记」下面放「自动整理」下拉，
 * 默认只出不改（preview），写只提交 consolidate 键，失败回滚，长期记忆关闭时禁用并显示「先开长期记忆」。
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

describe('租户记忆页 P3：「自动整理」下拉', () => {
  it('后台 AI 助手管理页已移除自动整理下拉，不重复出现', () => {
    const adminPage = fs.readFileSync(path.resolve(HERE, 'index.vue'), 'utf8');
    expect(adminPage).not.toContain('title="自动整理"');
  });

  it('SettingRow 紧跟在「回合结束后自动记」下面、每日摘要上面，desc 写清默认与长期记忆前提', () => {
    const autoAt = admin.indexOf('title="回合结束后自动记"');
    const consolAt = admin.indexOf('title="自动整理"');
    const nextSectionAt = admin.indexOf('成员的个人记忆');
    expect(consolAt).toBeGreaterThan(autoAt);
    expect(nextSectionAt).toBeGreaterThan(consolAt);
    const rowStart = admin.lastIndexOf('<SettingRow', consolAt);
    const rowEnd = admin.indexOf('</SettingRow>', consolAt);
    expect(rowStart).toBeGreaterThanOrEqual(0);
    expect(rowEnd).toBeGreaterThan(rowStart);
    const row = admin.slice(rowStart, rowEnd);
    expect(row).toContain(
      '记忆多了以后由系统自动合并重复、归档不常用的；默认只出整理方案不改记忆（首周），可改成自动应用；长期记忆关闭时不起作用'
    );
    expect(row).toContain('v-model="memoryConsolidateMode"');
    expect(row).toContain('@change="onMemoryConsolidateChange"');
    expect(row).toContain(':disabled="!canEdit || !memoryOn || saving"');
    expect(row).toContain('只出不改（推荐）');
    expect(row).toContain('value="preview"');
    expect(row).toContain('自动应用');
    expect(row).toContain('value="auto"');
    expect(row).toContain('先开长期记忆');
    expect(row).toContain('memoryConsolidateMode === \'auto\'');
  });

  it('读：默认 preview，memoryOptions.consolidate === auto 才是 auto（走纯函数 memoryConsolidateModeOf）', () => {
    const computedBody = fnBody(admin, 'const memoryConsolidateMode = computed({', 'async function onMemoryConsolidateChange(');
    expect(computedBody).toContain('memoryConsolidateModeOf(cfg.value.memoryOptions)');
    expect(admin).toContain(
      "import { memoryConsolidateModeOf } from '@/views/smartdock/assistant/memory/memoryView';"
    );
  });

  it('写：只提交 consolidate 键的 JSON 字符串；成功更新本地 cfg.memoryOptions，失败回滚 + 固定人话提示', () => {
    const change = fnBody(admin, 'async function onMemoryConsolidateChange(', 'function goWorkspaceMemory');
    expect(change).toContain(
      "updateAssistantConfig({ memoryOptions: JSON.stringify({ consolidate: want }) })"
    );
    expect(change).toContain("const want = memoryConsolidateMode.value === 'auto' ? 'auto' : 'preview';");
    expect(change).toContain('cfg.value.memoryOptions =');
    expect(change).toContain('ElMessage.success(');
    expect(change).toContain("ElMessage.error('保存失败，请稍后再试')");
    expect(change).toContain("consolidate: want === 'auto' ? 'preview' : 'auto'");
    // 本地更新用展开保留 auto / recall 等其余键
    expect(change).toContain('...(cfg.value.memoryOptions ?? {})');
  });
});
