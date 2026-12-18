/**
 * 平台转向 Q6（默认装「所见即能用」）· 自动化模板纯函数 + 接线守卫。
 *
 * 模板由后端 GET /assistant/automations/templates 下发，带 available/disabledReason/requiredModules；
 * 页面不再拿静态目录当唯一权威，读取失败或旧后端时回退静态目录并标为可用（不把整页留空）。
 */
import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { DEFAULT_UNAVAILABLE_REASON } from '../availability';
import { AUTOMATION_TEMPLATES, normalizeAutomationTemplates, templateByKey } from './templates';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const read = (rel: string) => fs.readFileSync(path.join(HERE, rel), 'utf8');

describe('自动化模板归一化与旧接口兜底', () => {
  it('后端模板保留 available / disabledReason / requiredModules / weekdays', () => {
    const rows = normalizeAutomationTemplates([
      {
        key: 'weekly',
        title: '写周报',
        desc: 'd',
        prompt: 'p',
        scheduleType: 'WEEKLY',
        scheduleTime: '17:00',
        weekdays: [5],
        requiredModules: ['mission'],
        available: false,
        disabledReason: '需开启任务模块（含画像）'
      }
    ]);
    expect(rows).toHaveLength(1);
    expect(rows[0]).toMatchObject({
      key: 'weekly',
      scheduleType: 'WEEKLY',
      weekdays: [5],
      requiredModules: ['mission'],
      available: false,
      disabledReason: '需开启任务模块（含画像）'
    });
  });

  it('旧后端缺 available 按可用处理；标灰但缺原因给默认原因', () => {
    const oldRows = normalizeAutomationTemplates([
      {
        key: 'overdue',
        title: '查逾期',
        desc: 'd',
        prompt: 'p',
        scheduleType: 'DAILY',
        scheduleTime: '09:00',
        weekdays: []
      }
    ] as unknown);
    expect(oldRows[0]).toMatchObject({ available: true, disabledReason: '', requiredModules: [] });

    const noReason = normalizeAutomationTemplates([
      {
        key: 'digest',
        title: '每日摘要',
        desc: 'd',
        prompt: 'p',
        scheduleType: 'DAILY',
        scheduleTime: '08:00',
        weekdays: [],
        available: false
      }
    ] as unknown);
    expect(noReason[0].disabledReason).toBe(DEFAULT_UNAVAILABLE_REASON);
  });

  it('接口非数组 / 空列表 / 全坏行时回退静态 AUTOMATION_TEMPLATES，且全部标为可用', () => {
    for (const raw of [null, undefined, {}, [], [{ nope: 1 }]]) {
      const rows = normalizeAutomationTemplates(raw);
      expect(rows.map((r) => r.key)).toEqual(AUTOMATION_TEMPLATES.map((r) => r.key));
      expect(rows.every((r) => r.available === true && r.disabledReason === '')).toBe(true);
    }
    expect(templateByKey('weekly')).toMatchObject({ key: 'weekly', available: true });
    expect(templateByKey('nope')).toBeNull();
    expect(templateByKey('weekly', normalizeAutomationTemplates([])).available).toBe(true);
  });
});

describe('自动化模板接线：新接口为权威、失败回退静态、不可用不跳编辑', () => {
  const api = fs.readFileSync(path.resolve(HERE, '../../../../api/smartdock/assistant/automation.ts'), 'utf8');
  const page = read('./index.vue');
  const edit = read('./edit.vue');

  it('API 新增 GET /assistant/automations/templates 与 camelCase 字段', () => {
    expect(api).toContain('listAutomationTemplates');
    expect(api).toContain('`${BASE}/templates`');
    expect(api).toMatch(/available\?: boolean/);
    expect(api).toMatch(/disabledReason\?: string/);
    expect(api).toMatch(/requiredModules\?: string\[\]/);
    expect(api).toMatch(/scheduleType: 'DAILY' \| 'WEEKLY'/);
    expect(api).toMatch(/scheduleTime: string/);
    expect(api).toContain('weekdays: number[]');
  });

  it('列表页从新接口拉模板，失败或旧后端回退静态并标可用', () => {
    expect(page).toContain('listAutomationTemplates()');
    expect(page).toContain('normalizeAutomationTemplates(');
    expect(page).toContain('AUTOMATION_TEMPLATES');
    expect(page).toContain('templatesFromFallback');
    expect(page).not.toContain('const templates = AUTOMATION_TEMPLATES;');
  });

  it('不可用模板仍显示标灰与原因，点击不跳编辑页', () => {
    expect(page).toContain("'is-unavailable': !t.available");
    expect(page).toContain('t.disabledReason');
    expect(page).toContain('if (!t.available)');
    expect(page).toContain('ElMessage.warning(');
    expect(page).toContain('@click="goTemplate(t)"');
    expect(page).not.toContain('@click="goTemplate(t.key)"');
  });

  it('模板区顶部挂开启引导，开启后重读模板；模块变化时也重读', () => {
    expect(page).toContain('<ModuleEnableGuide');
    expect(page).toContain(':count="unavailableTemplateCount"');
    expect(page).toContain('@enabled="onTemplatesEnabled"');
    expect(page).toMatch(/async function onTemplatesEnabled\(\)\s*\{[\s\S]{0,80}await loadTemplates\(\)/);
    expect(page).toMatch(/useOnModuleChange\(\(\) => \{[\s\S]{0,200}loadTemplates\(\)/);
  });

  it('新建页预填也读后端模板（旧后端回退静态），不可用模板不预填并回列表', () => {
    expect(edit).toContain('listAutomationTemplates()');
    expect(edit).toContain('normalizeAutomationTemplates(');
    expect(edit).toContain('if (!tpl.available)');
    expect(edit).toContain('goList()');
  });
});
