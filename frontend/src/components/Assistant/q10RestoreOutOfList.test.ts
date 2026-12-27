import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const read = (name: string) => fs.readFileSync(path.resolve(HERE, name), 'utf8').replace(/\r\n/g, '\n');
const ws = read('AssistantWorkspace.vue');
const use = read('useAssistant.ts');
const api = read('../../api/smartdock/assistant/index.ts');

function fnBody(src: string, name: string): string {
  const syncAt = src.indexOf(`function ${name}(`);
  const asyncAt = src.indexOf(`async function ${name}(`);
  const start = asyncAt >= 0 ? asyncAt : syncAt;
  expect(start, `${name} 还在`).toBeGreaterThan(-1);
  const end = src.indexOf('\n}', start);
  return src.slice(start, end);
}

/** Q10-06：刷新恢复的 threadId 不在首屏 50 条里——按 threadId 拉回历史，找不到则清成真正的新草稿 */
describe('Q10-06 刷新恢复 50 条外会话守卫', () => {
  it('useAssistant 暴露「初始 threadId 来自持久化」标记', () => {
    expect(use).toContain('restoredFromStorage');
    expect(use).toMatch(/const restoredFromStorage\s*=\s*Boolean\(savedThread/);
    expect(use).toMatch(/restoredFromStorage[,}\n]/);
  });

  it('API 有静默按 threadId 拉会话的封装（找不到不弹全局错误）', () => {
    expect(api).toContain("url: '/assistant/conversation/by-thread'");
    expect(api).toContain('custom: { silent: true }');
    expect(api).toMatch(/function\s+\w*ByThread\w*\(/);
  });

  it('Workspace doLoadConversations 首屏找不到恢复中的会话时调用恢复入口', () => {
    const body = fnBody(ws, 'doLoadConversations');
    expect(body).toContain('restoredFromStorage');
    expect(body).toContain('restorePendingRestoredThread');
    expect(body).toContain("c.threadId === state.threadId");
  });

  it('恢复入口：成功则拉回并打开；失败明确清成新草稿（换新 threadId、清 selected），不留草稿壳 + 旧 threadId', () => {
    const body = fnBody(ws, 'restorePendingRestoredThread');
    expect(body).toContain('getConversationByThreadSilent');
    expect(body).toContain('openConversation(');
    expect(body).toContain('newSession()');
    expect(body).toContain('selected.value = null');
    expect(body).toContain('selectedId.value = \'\'');
    expect(ws).toContain('pendingRestoreThread');
  });
});
