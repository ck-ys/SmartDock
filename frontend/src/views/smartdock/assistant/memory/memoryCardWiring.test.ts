import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { describe, expect, it } from 'vitest';

/**
 * 记忆页 P0 接线守卫：纯逻辑由 memoryView.test.ts 覆盖，这里守「界面骨架真的接上了」。
 * 读源码文本断言：清空要二次确认、导出和清空不在同一容器、编辑表单 6 个输入齐全、整卡可点开详情、
 * 设置页记忆节仍保留开关行 / 用量行 / 内嵌记忆页。
 */
const HERE = path.dirname(fileURLToPath(import.meta.url));
const memory = fs.readFileSync(path.resolve(HERE, 'index.vue'), 'utf8');
const settings = fs.readFileSync(path.resolve(HERE, '../../agent/settings.vue'), 'utf8');

function fnBody(source: string, start: string, end: string): string {
  const from = source.indexOf(start);
  const to = source.indexOf(end, from + start.length);
  expect(from).toBeGreaterThanOrEqual(0);
  expect(to).toBeGreaterThan(from);
  return source.slice(from, to);
}

describe('记忆页 P0：清空全部二次确认', () => {
  it('页脚清空按钮先弹确认框（危险语气、写明不可恢复），确认后才调清空接口', () => {
    const clear = fnBody(memory, 'async function onClearAll(', 'function goAdmin(');
    expect(clear).toContain('ElMessageBox.confirm(');
    expect(clear).toContain('clearAssistantMemory(');
    expect(clear.indexOf('ElMessageBox.confirm(')).toBeLessThan(clear.indexOf('clearAssistantMemory('));
    expect(clear).toContain('不可恢复');
    expect(clear).toContain('清空全部记忆');
  });
});

describe('记忆页 P0：导出在页头，清空在页脚（不同容器）', () => {
  it('导出 JSON 在 .mem-head，清空全部… 在 .mem-foot，互相不在对方容器里', () => {
    const headStart = memory.indexOf('<div class="mem-head">');
    const filterStart = memory.indexOf('<div class="mem-filter"', headStart);
    expect(headStart).toBeGreaterThanOrEqual(0);
    expect(filterStart).toBeGreaterThan(headStart);
    const head = memory.slice(headStart, filterStart);
    expect(head).toContain('data-mem-action="export"');
    expect(head).not.toContain('data-mem-action="clear-all"');

    const footStart = memory.indexOf('<div class="mem-foot">');
    const dialogStart = memory.indexOf('<el-dialog', footStart);
    expect(footStart).toBeGreaterThanOrEqual(0);
    expect(dialogStart).toBeGreaterThan(footStart);
    const foot = memory.slice(footStart, dialogStart);
    expect(foot).toContain('data-mem-action="clear-all"');
    expect(foot).not.toContain('data-mem-action="export"');
  });
});

describe('记忆页 P0：编辑表单 5 个字段 + 正文都可改，关联记忆多选', () => {
  it('正文 + title / summary / why / appliesWhen / relatedIds 都绑在编辑表单上并带长度上限', () => {
    for (const field of ['content', 'title', 'summary', 'why', 'appliesWhen', 'relatedIds']) {
      expect(memory, field).toContain(`v-model="editForm.${field}"`);
    }
    expect(memory).toContain('maxlength="200"');
    expect(memory).toContain('maxlength="40"');
    expect(memory).toContain('maxlength="80"');
    expect(memory).toContain('maxlength="300"');
    expect(memory).toContain(':multiple-limit="20"');
    expect(memory).toContain('multiple');
    expect(memory).toContain('editAssistantMemory(target.id, body)');
  });

  it('startEdit 仍留在 onTogglePref 后面（旧守卫钉住的名字和位置）', () => {
    const from = memory.indexOf('async function onTogglePref(');
    const to = memory.indexOf('function startEdit(', from);
    expect(from).toBeGreaterThanOrEqual(0);
    expect(to).toBeGreaterThan(from);
  });
});

describe('记忆页 P0：整卡可点开详情，编辑 / 删除不触发整卡', () => {
  it('卡片容器绑定 openDetail；编辑 / 删除按钮阻止冒泡；详情弹窗支持点关联项继续打开详情', () => {
    const cardStart = memory.indexOf('class="mem-card"');
    expect(cardStart).toBeGreaterThanOrEqual(0);
    const cardTag = memory.slice(memory.lastIndexOf('<div', cardStart), memory.indexOf('>', cardStart) + 1);
    expect(cardTag).toContain('@click="openDetail(m)"');
    expect(memory).toContain('@click.stop="startEdit(m)"');
    expect(memory).toContain('@click.stop="onRemove(m)"');
    expect(memory).toContain('function openDetail(');
    expect(memory).toContain('@click="openRelated(');
  });
});

describe('记忆页 P0：卡片带状态标签与最近使用；空态有去对话入口', () => {
  it('卡片展示类型 / 来源 / 状态标签、来源会话、最近使用', () => {
    const card = fnBody(memory, 'class="mem-card"', 'class="mem-arch"');
    expect(card).toContain('memoryTypeLabel(m.memoryType)');
    expect(card).toContain('memorySourceLabel(m.source)');
    expect(card).toContain('memoryStatusLabel(m.status)');
    expect(card).toContain('来源会话');
    expect(card).toContain('最近使用');
  });

  it('空态提供「去对话」按钮，跳工作台会话页；「去后台记忆页开启」指向后台记忆页', () => {
    const empty = fnBody(memory, '还没有长期记忆', 'v-else-if="shown.length === 0"');
    expect(empty).toContain('去对话');
    expect(memory).toContain('function goChat(');
    expect(memory).toContain("router.push('/agent')");
    expect(memory).toContain("router.push('/ai/memory')");
    expect(memory).not.toContain('ASSISTANT_ADMIN_PATH');
  });
});

describe('记忆页 P0：空态 / 加载 / 失败 / 无权限 / 满载都有文字标识', () => {
  it('五种状态都在模板里，不靠隐藏按钮代替无权限文案', () => {
    expect(memory).toContain('记忆未开启');
    expect(memory).toContain('去后台记忆页开启');
    expect(memory).toContain('还没有长期记忆');
    expect(memory).toContain('正在加载');
    expect(memory).toContain('记忆加载失败');
    expect(memory).toContain('重试');
    expect(memory).toContain('没有记忆管理权限');
    expect(memory).toContain('smartdock:assistant:memory:manage');
    expect(memory).toContain('已记满');
  });
});

describe('设置页记忆节：既有守卫标记原样保留，概览换成 overview 接口', () => {
  it('memory-enabled / memory-usage / MemoryPage 内嵌方式仍在', () => {
    expect(settings).toContain('data-set-row="memory-enabled"');
    expect(settings).toContain('data-set-row="memory-usage"');
    expect(settings).toContain('<MemoryPage />');
  });

  it('loadMemoryPanel 取概览接口；用量行显示清单条数与估算字数', () => {
    const load = fnBody(settings, 'async function loadMemoryPanel(', 'async function onToggleMemPref(');
    expect(load).toContain('getAssistantMemoryOverview(');
    expect(load).not.toContain('getAssistantMemoryUsage(');
    const usageRow = fnBody(settings, 'data-set-row="memory-usage"', '</section>');
    expect(usageRow).toContain('清单');
    expect(usageRow).toContain('约');
  });

  it('用量两段各自不折行，「·」跟在前一段末尾（窄屏换行时不会单独占一行）', () => {
    const usageRow = fnBody(settings, 'data-set-row="memory-usage"', '</section>');
    expect(usageRow).toContain('<span class="set-nowrap">已记 {{ memCount }} / {{ memMax }} 条 ·</span>');
    expect(usageRow).toContain('<span class="set-nowrap">清单 {{ memCatalogCount }} 条 · 约 {{ memCatalogChars }} 字</span>');
    // 「·」夹在两个不折行段中间 = 窄屏时可能单独占一行（2026-12-20 真机 390 抓到过）
    expect(usageRow).not.toMatch(/<\/span>\s*·\s*<span class="set-nowrap">/);
  });

  it('读取 / 保存开关失败的提示都经过 memoryErrorText（不把 Network Error 这类英文原文直接给用户看）', () => {
    const load = fnBody(settings, 'async function loadMemoryPanel(', 'async function onToggleMemPref(');
    const toggle = fnBody(settings, 'async function onToggleMemPref(', '/* ---------- 外观');
    expect(load).toContain('memoryErrorText(');
    expect(toggle).toContain('memoryErrorText(');
    expect(settings).not.toContain('String(e?.message ||');
  });
});
