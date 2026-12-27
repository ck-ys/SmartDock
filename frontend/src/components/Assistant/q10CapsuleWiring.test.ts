/**
 * Q10-15 / Q9-12 / Q9-26 状态胶囊接线守卫（读源码）：
 * - 文件变更明细点击上浮 open-file-diff，Workspace 落到右栏审查页签（diff 直达）；
 * - 文件统计走真实数据（依赖 turnFiles.lineDiff / collectTurnFiles），不编造窗口外的数字；
 * - 待你确认标题走中文动词表（toolVerb），提示语不再声称「输入框下方」；
 * - ask_user 待答由 askPending 传进胶囊派生，挂起轮不计活跃。
 */
import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';

const dir = path.resolve(__dirname);
const read = (name: string) => fs.readFileSync(path.join(dir, name), 'utf8').replace(/\r\n/g, '\n');
const ws = read('AssistantWorkspace.vue');
const row = read('StatusCapsuleRow.vue');
const caps = read('statusCapsules.ts');

function fnBody(src: string, start: string, endMarker?: string): string {
  const at = src.indexOf(start);
  expect(at, `missing: ${start}`).toBeGreaterThanOrEqual(0);
  const rest = src.slice(at);
  if (endMarker) {
    const end = rest.indexOf(endMarker);
    return end > 0 ? rest.slice(0, end) : rest;
  }
  const m = rest.match(/\n}/);
  return m && m.index !== undefined ? rest.slice(0, m.index + 2) : rest;
}

describe('Q10-15 文件变更胶囊与 diff 直达接线', () => {
  it('statusCapsules 用 turnFiles.lineDiff 与 collectTurnFiles 算真实增删行', () => {
    expect(caps).toContain("import { collectTurnFiles, lineDiff } from './turnFiles';");
    expect(caps).toContain('added?: number;');
    expect(caps).toContain('removed?: number;');
    // 算不出（覆盖写 / 大文件 / 参数不可解析）保持未知，不填 0
    const statFn = fnBody(caps, 'function collectFileStats', 'export function buildStatusCapsules');
    expect(statFn).toContain('lineDiff(');
    expect(statFn).toContain("step.name === 'edit_file'");
    expect(statFn).toContain("step.name === 'write_file'");
    // 汇总只有在所有文件都算得出时才报 +N −M
    expect(caps).toContain('unknown === 0 ? `${fileMap.size} 个 · +${addedTotal} −${removedTotal}`');
  });

  it('StatusCapsuleRow 文件明细改为可点按钮，发 open-file-diff 并显示 +N −M', () => {
    expect(row).toContain("'open-file-diff': [path: string];");
    const tpl = row.slice(0, row.indexOf('<script setup'));
    expect(tpl).toContain('v-else-if="d.path"');
    expect(tpl).toContain('@click="openFileDiff(d)"');
    expect(tpl).toContain('class="cap-diff"');
    expect(tpl).toContain('+{{ d.added }}');
    expect(tpl).toContain('−{{ d.removed }}');
    const fn = fnBody(row, 'function openFileDiff');
    expect(fn).toContain("emit('open-file-diff'");
    expect(fn).toContain('d.path');
  });

  it('Workspace 接住 @open-file-diff：打开右栏并落到审查页签', () => {
    expect(ws).toContain('@open-file-diff="onOpenFileDiff"');
    const fn = fnBody(ws, 'function onOpenFileDiff', '/** Q10-10：');
    expect(fn).toContain('ensureSidePaneOpen()');
    expect(fn).toContain("siderTabs.show('review')");
    expect(fn).toContain('filePanel.openReview()');
  });
});

describe('Q9-12 / Q9-26 待确认与反问胶囊接线', () => {
  it('Q9-12：ask_user 挂起的回合不进入活跃列表，也不在待答时出「正在处理」占位', () => {
    const fn = fnBody(caps, 'function hasPendingAsk', 'export function buildStatusCapsules');
    expect(fn).toContain('askUsers');
    expect(caps).toContain('!hasPendingAsk(t)');
    expect(caps).toContain('input.sending && !input.askPending');
    expect(ws).toContain('askPending: !!askCard.value,');
  });

  it('Q9-26：HITL 标题用 toolVerb 中文动词，不直出英文工具名；提示语与输入框收起一致', () => {
    expect(caps).toContain("import { toolVerb } from './toolVerbs';");
    const labelFn = fnBody(caps, 'function hitlDetailLabel', 'interface FileDiffStat');
    expect(labelFn).toContain('toolVerb(raw)');
    expect(caps).toContain('label: hitlDetailLabel(turn.hitl?.toolName)');
    expect(caps).not.toContain("label: turn.hitl?.toolName || '待确认'");
    expect(caps).toContain("hint: '请在下方卡片里处理'");
    expect(caps).not.toContain('请在输入框下方的卡片里处理');
  });
});
