import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const read = (name: string) => fs.readFileSync(path.resolve(HERE, name), 'utf8').replace(/\r\n/g, '\n');
const composer = read('Composer.vue');
const ws = read('AssistantWorkspace.vue');

function fnBody(src: string, name: string): string {
  const asyncAt = src.indexOf(`async function ${name}(`);
  const syncAt = src.indexOf(`function ${name}(`);
  const start = asyncAt >= 0 ? asyncAt : syncAt;
  expect(start, `${name} 还在`).toBeGreaterThan(-1);
  const end = src.indexOf('\n}', start);
  return src.slice(start, end);
}

/** Q10-03：切会话（含点左栏别的会话）关闭全部输入区弹层 */
describe('Q10-03 切会话关闭输入区弹层守卫', () => {
  it('Composer 提供 closeAllPops 并关全 + 添加 / @ / 自主权 / 上下文环 / 风险确认等弹层', () => {
    expect(composer).toContain('function closeAllPops');
    const body = fnBody(composer, 'closeAllPops');
    for (const token of [
      'folderPickerOpen',
      'cmd',
      'addOpen',
      'autoPopOpen',
      'comboPopOpen',
      'providerMenuOpen',
      'fullRiskOpen',
      'ringCardOpen',
      'ctxDetailOpen'
    ]) {
      expect(body, token).toContain(token);
    }
    expect(composer).toContain('closeAllPops,');
  });

  it('Composer 在草稿作用域 / threadId 切换时调用 closeAllPops', () => {
    const at = composer.indexOf('() => [props.draftScope, props.state.threadId]');
    expect(at).toBeGreaterThan(-1);
    const watcher = composer.slice(at, composer.indexOf('\n  }\n);', at) + 6);
    expect(watcher).toContain('closeAllPops()');
  });

  it('Workspace 在点左栏会话 / 打开会话切换前就关弹层（不等历史加载完）', () => {
    expect(ws).toContain('composerRef.value?.closeAllPops?.()');
    const fromList = fnBody(ws, 'openFromList');
    expect(fromList).toContain('closeAllPops');
    const open = fnBody(ws, 'openConversation');
    expect(open).toContain('closeAllPops');
  });
});
