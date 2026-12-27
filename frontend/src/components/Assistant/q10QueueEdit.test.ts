import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { beginQueueEdit, cancelQueueEdit, moveQueueItem, submitQueueEdit } from './queueEdit';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const read = (name: string) => fs.readFileSync(path.resolve(HERE, name), 'utf8');
const USE = read('useAssistant.ts');
const COMPOSER = read('Composer.vue');
const WORKSPACE = read('AssistantWorkspace.vue');
const DRAWER = read('AssistantDrawer.vue');

const queue = () => [
  { text: '第一条', pendingId: 1 },
  { text: '第二条', pendingId: 2 },
  { text: '第三条', pendingId: 3 }
];

describe('Q10-01 队列编辑：编辑态暂存草稿 + 原位替换', () => {
  it('开始编辑：草稿只暂存在编辑态，不入队列、不会被自动发送；目标项留在原位', () => {
    const q = queue();
    const r = beginQueueEdit(q, 1, '我正在打的草稿');
    expect(r.editText).toBe('第二条');
    expect(r.editing).toMatchObject({ index: 1, pendingId: 2, text: '第二条', stashDraft: '我正在打的草稿' });
    expect(r.queue.map((x) => x.text)).toEqual(['第一条', '第二条', '第三条']);
    expect(r.queue).toHaveLength(3);
  });

  it('提交编辑：按 pendingId 原位替换，不落到队尾；返回原草稿恢复', () => {
    const q = queue();
    const b = beginQueueEdit(q, 0, '原草稿');
    const s = submitQueueEdit(b.queue, b.editing, '改好的第一条');
    expect(s.queue.map((x) => x.text)).toEqual(['改好的第一条', '第二条', '第三条']);
    expect(s.restoredDraft).toBe('原草稿');
    expect(s.editing).toBeNull();
    // 下标漂移（前面的项被删）仍能按 pendingId 找回原条目
    const b2 = beginQueueEdit(queue(), 2, '草稿2');
    const s2 = submitQueueEdit(b2.queue.slice(1), b2.editing, '改好的第三条');
    expect(s2.queue.map((x) => x.text)).toEqual(['第二条', '改好的第三条']);
  });

  it('取消编辑：队列不变，恢复进入编辑前暂存的草稿', () => {
    const q = queue();
    const b = beginQueueEdit(q, 2, '原草稿');
    expect(cancelQueueEdit(b.editing)).toEqual({ restoredDraft: '原草稿' });
    expect(b.queue.map((x) => x.text)).toEqual(['第一条', '第二条', '第三条']);
  });

  it('无效下标：不进入编辑态、不动队列', () => {
    const q = queue();
    expect(beginQueueEdit(q, -1, '草稿')).toEqual({ queue: q, editing: null, editText: '' });
    expect(beginQueueEdit(q, 5, '草稿')).toEqual({ queue: q, editing: null, editText: '' });
  });
});

describe('Q10-21 队列调序（上移 / 下移）', () => {
  it('上下交换，其余顺序不变；越界/原位返回原数组', () => {
    const q = queue();
    expect(moveQueueItem(q, 0, 1).map((x) => x.text)).toEqual(['第二条', '第一条', '第三条']);
    expect(moveQueueItem(q, 2, -1).map((x) => x.text)).toEqual(['第一条', '第三条', '第二条']);
    expect(moveQueueItem(q, 0, -1)).toBe(q);
    expect(moveQueueItem(q, 2, 1)).toBe(q);
    expect(moveQueueItem(q, 1, 0)).toBe(q);
  });
});

describe('Q10-01/Q10-21 接线守卫', () => {
  it('useAssistant 队列编辑不再把草稿 push 进队列；使用 queueEdit 纯函数并维护 queueEditing', () => {
    expect(USE).toContain("from './queueEdit'");
    const begin = USE.slice(USE.indexOf('function queueEdit('), USE.indexOf('function queueGo('));
    expect(begin).toContain('beginQueueEdit(');
    expect(begin).not.toMatch(/state\.queue\.(push|unshift)\(/);
    expect(begin).not.toMatch(/state\.queue\.splice\(/);
    expect(USE).toContain('function queueEditSubmit(');
    expect(USE).toContain('function queueEditCancel(');
    expect(USE).toContain('function queueMove(');
    expect(USE).toContain('queueEditing');
    const submit = USE.slice(USE.indexOf('function queueEditSubmit('), USE.indexOf('function queueEditCancel('));
    expect(submit).toContain('submitQueueEdit(');
    const cancel = USE.slice(USE.indexOf('function queueEditCancel('), USE.indexOf('function queueMove('));
    expect(cancel).toContain('cancelQueueEdit(');
    const move = USE.slice(USE.indexOf('function queueMove('), USE.indexOf('function queueDrop('));
    expect(move).toContain('moveQueueItem(');
  });

  it('Composer 渲染队列编辑条（暂存说明 + 取消 / 保存并重发）与调序按钮', () => {
    expect(COMPOSER).toContain('queue-edit-submit');
    expect(COMPOSER).toContain('queue-edit-cancel');
    expect(COMPOSER).toContain('queue-move');
    expect(COMPOSER).toContain('正在编辑排队消息');
    expect(COMPOSER).toContain('原草稿已暂存，取消后恢复');
    expect(COMPOSER).toContain('保存并重发');
    const tpl = COMPOSER.slice(0, COMPOSER.indexOf('<script setup'));
    expect(tpl).toContain("emit('queue-move', i, -1)");
    expect(tpl).toContain("emit('queue-move', i, 1)");
  });

  it('AssistantWorkspace 接上编辑提交 / 取消 / 调序，并回填草稿', () => {
    expect(WORKSPACE).toContain('@queue-edit-submit="onQueueEditSubmit"');
    expect(WORKSPACE).toContain('@queue-edit-cancel="onQueueEditCancel"');
    expect(WORKSPACE).toContain('@queue-move="onQueueMove"');
    expect(WORKSPACE).toContain('function onQueueEditSubmit');
    expect(WORKSPACE).toContain('function onQueueEditCancel');
    expect(WORKSPACE).toContain('function onQueueMove');
    const edit = WORKSPACE.slice(WORKSPACE.indexOf('function onQueueEdit('), WORKSPACE.indexOf('function onQueueGo('));
    expect(edit).toContain('queueEdit(i, composerRef.value?.draftText ?? \'\')');
  });

  it('GLM54 P2-2：队列编辑态下回车 / 发送键 = 保存并重发，不能把编辑正文当新消息 emit send', () => {
    const onSend = COMPOSER.slice(COMPOSER.indexOf('function onSend()'), COMPOSER.indexOf('function clearSentDraft'));
    expect(onSend).toContain('if (props.state.queueEditing)');
    expect(onSend).toContain("emit('queue-edit-submit')");
    // 分流必须在 emit('send') 之前，且直接 return
    expect(onSend.indexOf('props.state.queueEditing')).toBeLessThan(onSend.indexOf("emit('send',"));
    expect(onSend.slice(onSend.indexOf('props.state.queueEditing'), onSend.indexOf("emit('send',"))).toContain('return;');
  });

  it('GLM54 P2-3：保存 / 取消编辑后自动续跑队列（延到微任务，让宿主先回填暂存草稿）', () => {
    expect(USE).toContain('function resumeQueueAfterEdit(');
    const helper = USE.slice(USE.indexOf('function resumeQueueAfterEdit('), USE.indexOf('function queueEditSubmit('));
    expect(helper).toContain('queueMicrotask(');
    expect(helper).toContain('consumeQueue()');
    expect(helper).toMatch(/state\.sending \|\| state\.queuePaused/);
    const submit = USE.slice(USE.indexOf('function queueEditSubmit('), USE.indexOf('function queueEditCancel('));
    expect(submit).toContain('resumeQueueAfterEdit()');
    const cancel = USE.slice(USE.indexOf('function queueEditCancel('), USE.indexOf('function queueMove('));
    expect(cancel).toContain('resumeQueueAfterEdit()');
  });

  it('GLM54 P2-2：抽屉也接上编辑提交 / 取消 / 调序（不能点 ✎ 后卡死在编辑态）', () => {
    expect(DRAWER).toContain('@queue-edit-submit="onQueueEditSubmit"');
    expect(DRAWER).toContain('@queue-edit-cancel="onQueueEditCancel"');
    expect(DRAWER).toContain('@queue-move="onQueueMove"');
    expect(DRAWER).toMatch(/queueEdit,\s*queueEditSubmit,\s*queueEditCancel,\s*queueMove,\s*queueGo/);
    expect(DRAWER).toContain('function onQueueEditSubmit');
    expect(DRAWER).toContain('function onQueueEditCancel');
    expect(DRAWER).toContain('function onQueueMove');
  });
});
