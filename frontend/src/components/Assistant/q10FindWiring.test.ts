/**
 * Q10-26 会话内 Ctrl/Cmd+F 查找条接线守卫（读源码）：
 * - 快捷键 Ctrl/Cmd+F 打开查找条并阻止浏览器默认查找；
 * - 居中顶部查找条：输入框、计数、上一个/下一个、范围「当前会话 / 全部会话」、X 关闭；
 * - 当前会话匹配走 conversationFind（jumpToTurn 跳转）；全部会话走现有 listConversations({ keyword }) 标题检索；
 * - Esc 先关查找条（输入框自身 preventDefault + 页面 Esc 分层兜底），不落到停止生成。
 */
import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';

const dir = path.resolve(__dirname);
const read = (name: string) => fs.readFileSync(path.join(dir, name), 'utf8').replace(/\r\n/g, '\n');
const ws = read('AssistantWorkspace.vue');
const esc = read('assistantEsc.ts');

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

describe('Q10-26 Ctrl/Cmd+F 查找条接线', () => {
  it('纯函数模块被引入，当前会话匹配用它算、跳转用 jumpToTurn', () => {
    expect(ws).toContain(
      "import { advanceFindIndex, cycleFindIndex, findCountText, findTurnMatches, nextTaskSearchState, type FindScope } from './conversationFind';"
    );
    expect(ws).toContain('findTurnMatches(state.turns, findQuery.value)');
    expect(ws).toContain('cycleFindIndex(');
    expect(ws).toContain('findCountText(');
    const apply = fnBody(ws, 'function applyFindCurrent()', 'function stepFind(');
    expect(apply).toContain('jumpToTurn(');
    expect(apply).toContain('openConversation(');
  });

  it('快捷键：document keydown 监听 Ctrl/Cmd+F，阻止默认并打开查找条/聚焦输入框', () => {
    expect(ws).toContain('function onFindShortcut(');
    const fn = fnBody(ws, 'function onFindShortcut(', 'function openFindBar(');
    expect(fn).toContain('e.ctrlKey || e.metaKey');
    expect(fn).toContain("e.key.toLowerCase() === 'f'");
    expect(fn).toContain('e.preventDefault()');
    expect(fn).toContain('openFindBar()');
    // DSFlash D-15：子页不接管 Ctrl/Cmd+F（guard 必须在 preventDefault 之前）
    expect(fn).toContain('if (subView.value) return;');
    expect(fn.indexOf('if (subView.value) return;')).toBeLessThan(fn.indexOf('e.preventDefault()'));
    const open = fnBody(ws, 'function openFindBar()', 'function closeFindBar(');
    expect(open).toContain('if (subView.value) return;');
    expect(open).toContain('findOpen.value = true');
    expect(open).toContain('findInputEl.value?.focus()');
    expect(ws).toContain("document.addEventListener('keydown', onFindShortcut)");
    expect(ws).toContain("document.removeEventListener('keydown', onFindShortcut)");
  });

  it('查找条模板：居中顶部、输入框、计数、上一个/下一个、范围 当前会话/全部会话、X 关闭', () => {
    expect(ws).toContain('role="search"');
    expect(ws).toContain('aria-label="会话内查找"');
    expect(ws).toContain('placeholder="在当前会话中查找"');
    expect(ws).toContain('placeholder="在全部会话标题中查找"');
    expect(ws).toContain('{{ findCountText(findIndex, findTotal) }}');
    expect(ws).toContain('aria-label="上一个匹配"');
    expect(ws).toContain('aria-label="下一个匹配"');
    expect(ws).toContain('@click="stepFind(-1)"');
    expect(ws).toContain('@click="stepFind(1)"');
    expect(ws).toContain('当前会话');
    expect(ws).toContain('全部会话');
    expect(ws).toContain('aria-label="关闭查找"');
    expect(ws).toContain('@click="closeFindBar"');
    // 输入框 Enter 下一个 / Shift+Enter 上一个；Esc 自己吃掉（preventDefault）+ 关条
    expect(ws).toContain('@keydown.enter.prevent="stepFind($event.shiftKey ? -1 : 1)"');
    expect(ws).toContain('@keydown.esc.stop.prevent="closeFindBar"');
    const css = ws.slice(ws.indexOf('<style lang="scss" scoped>'));
    expect(css).toMatch(/\.ws-find\s*\{[^}]*position:\s*fixed/);
    expect(css).toMatch(/\.ws-find\s*\{[^}]*left:\s*50%/);
    expect(css).toMatch(/\.ws-find\s*\{[^}]*transform:\s*translateX\(-50%\)/);
    // DSFlash D-15：top 避开顶部全局提示条（--notice-h 由工作台外框注入，非工作台回退 0px）
    expect(css).toMatch(/\.ws-find\s*\{[^}]*top:\s*calc\(var\(--notice-h, 0px\) \+ 12px\)/);
  });

  it('全部会话范围：走现有 listConversations({ keyword }) 标题检索并防旧回包覆盖', () => {
    const search = fnBody(ws, 'function runFindAllSearch()', 'function applyFindCurrent()');
    expect(search).toContain('listConversations({');
    expect(search).toContain('keyword: q');
    expect(search).toContain('findSeq');
    expect(ws).toContain('findScope === \'all\'');
  });

  it('DSFlash D-15：进入子页时自动收起查找条', () => {
    expect(ws).toMatch(/watch\(subView, \(v\) => \{\s*if \(v\) closeFindBar\(\);\s*\}\);/);
  });

  it('Esc 分层：查找条打开时优先关查找条，不落到 stop；输入框自身处理也走 preventDefault', () => {
    expect(esc).toContain('findOpen?: boolean');
    expect(esc).toContain("'find'");
    expect(esc).toContain("if (ctx.findOpen) return 'find';");
    expect(ws).toContain('findOpen: findOpen.value,');
    expect(ws).toMatch(/case 'find':\s*\n\s*closeFindBar\(\);/);
  });
});
