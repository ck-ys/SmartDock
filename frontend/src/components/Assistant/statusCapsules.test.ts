// @vitest-environment jsdom
import { describe, expect, it } from 'vitest';
import { createApp, h, nextTick } from 'vue';
import StatusCapsuleRow from './StatusCapsuleRow.vue';
import { buildStatusCapsules } from './statusCapsules';
import type { AssistantTodoItem } from '@/api/smartdock/assistant';
import type { AssistantTurn } from './useAssistant';

function turn(over: Partial<AssistantTurn> = {}): AssistantTurn {
  return {
    id: 't1',
    question: '查一下本周未提交名单',
    phase: 'done',
    thinkText: '',
    thinkDone: true,
    thinkActive: false,
    thinkDurMs: 0,
    thinkSegs: [],
    steps: [],
    bufText: '',
    shownLen: 0,
    streamDone: true,
    answerHtml: '',
    errorMsg: '',
    errorCode: '',
    costYuan: null,
    tokens: null,
    memInjected: null,
    memUpdated: [],
    stamp: '',
    startedAt: 0,
    durMs: 0,
    toolCalls: 0,
    hitl: null,
    plan: { steps: [] },
    ...over
  } as AssistantTurn;
}

const todo = (content: string, status: AssistantTodoItem['status']): AssistantTodoItem => ({
  content,
  status,
  priority: 'medium'
});

describe('状态胶囊行：数据派生', () => {
  it('全空时整行不出现（不画 0、不制造假目标）', () => {
    expect(buildStatusCapsules({ turns: [], todoItems: [], sending: false })).toEqual([]);
  });

  it('有真实数据时按固定顺序出现：待办 → 待你确认 → 活跃（不生成目标胶囊）', () => {
    const items = buildStatusCapsules({
      turns: [
        turn({
          phase: 'acting',
          hitl: { interruptId: 'i1', pendingIds: ['i1'], toolName: 'act_remind', reason: '要给 3 人发催办', cardState: 'pending' }
        } as never)
      ],
      todoItems: [todo('查名单', 'completed'), todo('发催办', 'in_progress'), todo('汇总', 'pending')],
      sending: true
    });
    expect(items.map((i) => i.id)).toEqual(['todo', 'hitl', 'activity']);
    expect(items[0]).toMatchObject({ label: '待办', summary: '1/3' });
    expect(items[0].hint).toContain('发催办');
    expect(items[1]).toMatchObject({ label: '待你确认', summary: '1 项', tone: 'warn' });
    expect(items[1].details[0]).toMatchObject({ label: 'act_remind', text: '要给 3 人发催办' });
    expect(items[2]).toMatchObject({ label: '活跃', summary: '1 项' });
  });

  it('真实写文件时插入「文件变更」胶囊（按路径去重，不编造增删数字）', () => {
    const fileStep = (path: string, version: number) => ({
      id: `s-${path}-${version}`,
      name: 'write_file',
      verb: '写文件',
      argsText: '',
      brief: '',
      resultFull: JSON.stringify({ ok: true, path, version, bytes: 10, lines: 2 }),
      status: 'ok',
      startedAt: 0,
      durMs: 0
    });
    const items = buildStatusCapsules({
      turns: [
        turn({
          steps: [
            fileStep('docs/a.md', 1),
            fileStep('docs/a.md', 2),
            fileStep('docs/b.ts', 2)
          ] as never
        })
      ],
      todoItems: [],
      sending: false
    });
    const files = items.find((i) => i.id === 'files')!;
    expect(files).toMatchObject({ label: '文件变更', summary: '2 个' });
    expect(files.details.map((d) => d.text)).toEqual(['docs/a.md', 'docs/b.ts']);
    expect(files.details[0]).toMatchObject({ label: '新建 · 第 2 版', path: 'docs/a.md', version: 2 });
    expect(files.details[1]).toMatchObject({ label: '修改 · 第 2 版', path: 'docs/b.ts', version: 2 });
    expect(JSON.stringify(files)).not.toMatch(/\+\d+|−\d+/);
  });

  it('待办全部完成时用成功色；仍保留待办胶囊到清单被替换', () => {
    const items = buildStatusCapsules({
      turns: [turn()],
      todoItems: [todo('查名单', 'completed'), todo('汇总', 'completed')],
      sending: false
    });
    const td = items.find((i) => i.id === 'todo')!;
    expect(td).toMatchObject({ summary: '2/2', tone: 'ok' });
    expect(td.hint).toBe('清单已全部完成');
    expect(items.map((i) => i.id)).toEqual(['todo']);
  });

  it('反问卡与 HITL 合并计入待你确认', () => {
    const items = buildStatusCapsules({
      turns: [
        turn({
          hitl: { interruptId: 'i1', pendingIds: ['i1'], toolName: 'act_audit', cardState: 'pending' }
        } as never)
      ],
      todoItems: [],
      sending: false,
      askPending: true
    });
    const hitl = items.find((i) => i.id === 'hitl')!;
    expect(hitl.summary).toBe('2 项');
    expect(hitl.details.map((d) => d.label)).toEqual(['act_audit', '追问']);
  });

  it('活跃胶囊带出正在运行的工具名', () => {
    const items = buildStatusCapsules({
      turns: [
        turn({
          phase: 'acting',
          steps: [
            { id: 's1', name: 'query', verb: '查询', argsText: '', brief: '查询本周提交', resultFull: '', status: 'run', startedAt: 0, durMs: 0 }
          ]
        } as never)
      ],
      todoItems: [],
      sending: true
    });
    const act = items.find((i) => i.id === 'activity')!;
    expect(act.summary).toBe('1 项');
    expect(act.details[0].text).toContain('正在调用工具');
    expect(act.details[0].text).toContain('查询本周提交');
  });

  it('空闲且无待办/待确认时不显示任何胶囊', () => {
    const items = buildStatusCapsules({ turns: [turn()], todoItems: [], sending: false });
    expect(items).toEqual([]);
  });

  it('当前没有目标模式：即使有提问与运行中轮次，也不生成目标胶囊', () => {
    const items = buildStatusCapsules({
      turns: [turn({ question: '查一下本周未提交名单', phase: 'acting' })],
      todoItems: [],
      sending: true
    });
    expect(items.map((i) => i.id)).toEqual(['activity']);
  });
});

async function flush() {
  await nextTick();
  await Promise.resolve();
  await nextTick();
}

async function mount(items: ReturnType<typeof buildStatusCapsules>) {
  const host = document.createElement('div');
  document.body.appendChild(host);
  const app = createApp({ render: () => h(StatusCapsuleRow, { items }) });
  app.mount(host);
  await flush();
  return { host, app };
}

describe('状态胶囊行：交互', () => {
  it('点击胶囊向上展开详情；同一时间只开一个；Escape 关闭', async () => {
    const items = buildStatusCapsules({
      turns: [
        turn({
          phase: 'acting',
          hitl: { interruptId: 'i1', pendingIds: ['i1'], toolName: 'act_remind', reason: '请确认', cardState: 'pending' }
        } as never)
      ],
      todoItems: [todo('查名单', 'in_progress')],
      sending: true
    });
    const { host, app } = await mount(items);
    try {
      const caps = host.querySelectorAll<HTMLButtonElement>('.cap');
      expect(caps.length).toBe(3);
      expect(host.querySelector('.cap-pop')).toBeNull();

      caps[0].click();
      await flush();
      expect(caps[0].getAttribute('aria-expanded')).toBe('true');
      expect(host.querySelector('.cap-pop')?.textContent).toContain('查名单');
      expect(host.querySelectorAll('.cap-pop').length).toBe(1);

      caps[1].click();
      await flush();
      expect(caps[0].getAttribute('aria-expanded')).toBe('false');
      expect(caps[1].getAttribute('aria-expanded')).toBe('true');
      expect(host.querySelectorAll('.cap-pop').length).toBe(1);
      expect(host.querySelector('.cap-pop')?.textContent).toContain('act_remind');

      document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }));
      await flush();
      expect(host.querySelector('.cap-pop')).toBeNull();
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('点外部关闭浮层', async () => {
    const items = buildStatusCapsules({
      turns: [turn()],
      todoItems: [todo('查名单', 'in_progress')],
      sending: false
    });
    const { host, app } = await mount(items);
    try {
      host.querySelector<HTMLButtonElement>('.cap')!.click();
      await flush();
      expect(host.querySelector('.cap-pop')).not.toBeNull();
      document.body.dispatchEvent(new Event('pointerdown', { bubbles: true }));
      await flush();
      expect(host.querySelector('.cap-pop')).toBeNull();
    } finally {
      app.unmount();
      host.remove();
    }
  });
});
