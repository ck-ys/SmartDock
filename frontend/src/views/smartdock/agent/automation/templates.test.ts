/**
 * 自动化模板 + 内置卡文案 + 接线守卫（Q5 · 2026-12-27 智能体工作台对齐 ZCode）。
 *
 * 口径：
 * - 内置卡与 4 个模板换成平台通用（每日工作摘要 / 写周报 / 文档同步 / 每周回顾），不依赖任务 demo，
 *   标题 / 说明 / 提示词不得出现任务 demo 词；
 * - 副标题只渲染一处（header 下），tabs 下的重复提示行撤掉；
 * - 后端 GET /assistant/automations/templates（AutomationTemplateCatalog）已同步为平台通用四项，
 *   与静态目录逐字一致；本批页面直接使用静态通用目录。
 */
import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { AUTOMATION_TEMPLATES, templateByKey } from './templates';
import { BUILTIN_DESC, BUILTIN_TITLE, automationDesc, automationTitle } from './automationCopy';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const read = (rel: string) => fs.readFileSync(path.join(HERE, rel), 'utf8');

/** 任务 demo 词：模板与内置卡文案里一个都不能出现 */
const DEMO_WORDS = /未交任务|任务发布人|查逾期|逾期|任务/;

describe('自动化模板（Q5）：平台通用四项、不依赖任务 demo', () => {
  it('四个模板为 写周报 / 每日工作摘要 / 文档同步 / 每周回顾', () => {
    expect(AUTOMATION_TEMPLATES.map((t) => t.key)).toEqual(['weekly', 'digest', 'docsync', 'review']);
    expect(AUTOMATION_TEMPLATES.map((t) => t.title)).toEqual(['写周报', '每日工作摘要', '文档同步', '每周回顾']);
  });

  it('标题 / 说明 / 提示词都不含任务 demo 词', () => {
    for (const t of AUTOMATION_TEMPLATES) {
      expect(`${t.title}\n${t.desc}\n${t.prompt}`, `模板 ${t.key} 仍有任务 demo 词`).not.toMatch(DEMO_WORDS);
    }
  });

  it('排程口径：写周报周五 17:00 / 每日工作摘要每天 08:00 / 文档同步周一 09:00 / 每周回顾周五 18:00', () => {
    expect(templateByKey('weekly')).toMatchObject({ scheduleType: 'WEEKLY', scheduleTime: '17:00', weekdays: [5] });
    expect(templateByKey('digest')).toMatchObject({ scheduleType: 'DAILY', scheduleTime: '08:00', weekdays: [] });
    expect(templateByKey('docsync')).toMatchObject({ scheduleType: 'WEEKLY', scheduleTime: '09:00', weekdays: [1] });
    expect(templateByKey('review')).toMatchObject({ scheduleType: 'WEEKLY', scheduleTime: '18:00', weekdays: [5] });
    expect(templateByKey('overdue')).toBeNull();
    expect(templateByKey('nope')).toBeNull();
    expect(templateByKey('weekly', AUTOMATION_TEMPLATES)?.title).toBe('写周报');
  });
});

describe('内置卡文案（Q5）：每日工作摘要、平台通用', () => {
  it('内置标题与说明不含任务 demo 词，且保留「只能开关，不能改提示词」说明', () => {
    expect(BUILTIN_TITLE).toBe('每日工作摘要');
    expect(BUILTIN_TITLE).not.toMatch(DEMO_WORDS);
    expect(BUILTIN_DESC).not.toMatch(DEMO_WORDS);
    expect(BUILTIN_DESC).toContain('只能开关，不能改提示词');
    expect(BUILTIN_DESC).toContain('每天 08:00');
  });

  it('内置行按真实开关权限说明由谁操作', () => {
    const builtin = { builtin: '1', prompt: '旧版提示词' };
    expect(automationDesc({ ...builtin, canToggle: true })).toBe(BUILTIN_DESC);
    const member = automationDesc({ ...builtin, canToggle: false });
    expect(member).toContain('由管理员开关');
    expect(member).not.toContain('只能开关');
    expect(automationDesc({ ...builtin, builtin: '0', canToggle: false })).toBe(builtin.prompt);
  });

  it('内置行用通用文案；自建行照旧用接口返回的标题与提示词', () => {
    expect(automationTitle({ builtin: '1', title: '旧版摘要' })).toBe(BUILTIN_TITLE);
    expect(automationDesc({ builtin: '1', prompt: '旧版提示词' })).toBe(BUILTIN_DESC);
    expect(automationTitle({ builtin: '0', title: '自建巡检' })).toBe('自建巡检');
    expect(automationDesc({ builtin: '0', prompt: '汇总本周进展' })).toBe('汇总本周进展');
  });
});

describe('页面接线守卫（Q5）', () => {
  const page = read('./index.vue');
  const edit = read('./edit.vue');
  const templateSource = read('./templates.ts');

  it('计划开关与上次结果分开，编辑页只承诺只读操作', () => {
    for (const label of ['全部', '待运行或运行中', '上次成功', '已暂停', '上次失败']) {
      expect(page).toContain(`label: '${label}'`);
    }
    expect(page).toContain('已开启');
    expect(edit).toMatch(/class="model-line"[^<]*不执行写操作/);
    expect(edit).not.toContain('写操作需确认');
  });

  it('列表页副标题只渲染一处（header），tabs 下的重复提示行已移除', () => {
    const subtitle = '按计划跑一段只读查询，结果进通知和会话';
    expect(page.split(subtitle).length - 1).toBe(1);
    expect(page).not.toContain('到点跑一轮，结果进通知和会话');
    expect(page).not.toContain('class="tip-line"');
  });

  it('列表页内置卡标题与说明走 automationCopy，不写死旧 demo 文案', () => {
    expect(page).toContain("import { automationDesc, automationTitle } from './automationCopy'");
    expect(page).toContain('titleOf(row)');
    expect(page).toContain('automationDesc(');
    expect(page).not.toContain('每日未交摘要');
    expect(page).not.toContain('未交任务');
    expect(page).not.toContain('任务发布人');
  });

  it('列表页模板区直接用平台通用静态目录（不再被旧 /templates 的任务 demo 模板覆盖）', () => {
    expect(page).toContain("import { AUTOMATION_TEMPLATES");
    expect(page).not.toContain('listAutomationTemplates');
    expect(page).not.toContain('normalizeAutomationTemplates');
    expect(page).toContain('v-for="t in templates"');
    expect(page).toContain("weekly: 'file'");
    expect(page).toContain("digest: 'clipboard'");
    expect(page).toContain("docsync: 'repeat'");
    expect(page).toContain("review: 'history'");
  });

  it('新建页模板预填也走静态通用目录，且不再请求旧模板接口', () => {
    expect(edit).toContain('templateByKey(key, AUTOMATION_TEMPLATES)');
    expect(edit).not.toContain('listAutomationTemplates');
    expect(edit).not.toContain('normalizeAutomationTemplates');
  });

  it('模板定义与页面源码里不落旧 demo 句（防回潮）', () => {
    for (const old of ['把还没交任务的人汇总', '推给任务发布人', '查逾期', '汇总本周任务完成与延期', '列出过了截止时间还没完成的任务']) {
      expect(templateSource).not.toContain(old);
      expect(page).not.toContain(old);
      expect(edit).not.toContain(old);
    }
  });
});
