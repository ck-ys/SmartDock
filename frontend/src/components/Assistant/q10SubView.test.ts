import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const src = fs.readFileSync(path.resolve(HERE, 'AssistantWorkspace.vue'), 'utf8').replace(/\r\n/g, '\n');

function fnBody(name: string): string {
  const syncAt = src.indexOf(`function ${name}(`);
  const asyncAt = src.indexOf(`async function ${name}(`);
  const start = asyncAt >= 0 ? asyncAt : syncAt;
  expect(start, `${name} 还在`).toBeGreaterThan(-1);
  const end = src.indexOf('\n}', start);
  return src.slice(start, end);
}

describe('Q10-04 子页保留会话运行态 + 返回当前对话条', () => {
  it('聊天主区改为 v-show 保活（不再被 v-if 整块卸载），子页仍 v-if 渲染', () => {
    expect(src).toMatch(/<section\s+v-if="subView"/);
    expect(src).toMatch(/<section[^>]*v-show="!subView"[^>]*ref="mainRef"/);
    expect(src).not.toMatch(/<section v-else ref="mainRef"/);
  });

  it('有会话 / 运行中时子页展示「返回当前对话」条，点击回 /agent', () => {
    expect(src).toContain('subViewHasChat');
    expect(src).toMatch(/v-if="subViewHasChat"[^>]*class="sub-return-bar"|class="sub-return-bar"[^>]*v-if="subViewHasChat"/);
    expect(src).toContain('返回当前对话');
    expect(src).toMatch(/@click="backToChat"/);
    expect(fnBody('backToChat')).toContain('ensureChatView(true)');
  });

  it('运行态判断覆盖 sending / 队列 / 已有回合 / 非草稿会话', () => {
    const at = src.indexOf('const subViewHasChat');
    expect(at).toBeGreaterThan(-1);
    const end = src.indexOf(');', at);
    const body = src.slice(at, end);
    for (const token of ['state.sending', 'state.queue.length', 'state.turns.length', 'state.draftMode']) {
      expect(body, token).toContain(token);
    }
  });
});
