// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp, nextTick } from 'vue';
import { createMemoryHistory, createRouter, RouterView } from 'vue-router';
import ElementPlus, { ElMessage, ElMessageBox } from 'element-plus';
import * as api from '@/api/smartdock/assistant/automation';
import Editor from './edit.vue';

vi.mock('@/store/modules/user', () => ({ useUserStore: () => ({ permissions: ['*:*:*'], roles: [] }) }));
vi.mock('@/api/smartdock/assistant', () => ({
  getAssistantModelChoice: async () => ({ data: {} }),
  listAssistantMcpMembers: async () => ({ data: [] })
}));
vi.mock('@/api/smartdock/assistant/automation', () => ({
  getAutomation: vi.fn(),
  updateAutomation: vi.fn(),
  createAutomation: vi.fn(),
  deleteAutomation: vi.fn(),
  listAutomationRuns: vi.fn(),
  listAutomations: async () => ({ data: [] }),
  listAutomationApprovers: async () => ({ data: [] }),
  previewSchedule: vi.fn(),
  previewAutomationBudget: vi.fn(),
  runAutomation: vi.fn(),
  exportAutomationRuns: vi.fn()
}));

// Element Plus 将输入框与确认框的返回值声明成交叉类型，普通确认框实际只返回动作名。
const confirmed = 'confirm' as Awaited<ReturnType<typeof ElMessageBox.confirm>>;
const path = (id: string) => `/agent/automation/${id}`;
const task = (id: string) => ({
  id,
  title: `任务 ${id}`,
  prompt: `指令 ${id}`,
  scheduleType: 'DAILY',
  scheduleTime: id === '1' ? '09:00' : '14:00',
  builtin: '0',
  canEdit: true,
  canToggle: true
});
const response = (data: unknown) => ({ data }) as Awaited<ReturnType<typeof api.getAutomation>>;
function deferred() {
  let resolve!: (value: ReturnType<typeof response>) => void;
  const promise = new Promise<ReturnType<typeof response>>((done) => (resolve = done));
  return { promise, resolve };
}
const input = () => document.querySelector<HTMLInputElement>('#auto-title')!;
const button = (label: string) => Array.from(document.querySelectorAll('button')).find((el) => el.textContent?.trim() === label)!;
const settle = async () => {
  await new Promise((resolve) => setTimeout(resolve, 0));
  await nextTick();
};
const edit = async (title: string) => {
  input().value = title;
  input().dispatchEvent(new Event('input', { bubbles: true }));
  await nextTick();
};

let unmount: () => void;
async function open(id = '1') {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: path(':id'), component: Editor },
      { path: '/agent/automation', component: { render: () => null } }
    ]
  });
  await router.push(path(id));
  const app = createApp(RouterView).use(router).use(ElementPlus);
  app.mount(document.body.appendChild(document.createElement('div')));
  unmount = () => app.unmount();
  await settle();
  return router;
}

beforeEach(() => {
  vi.stubGlobal(
    'ResizeObserver',
    class {
      observe() {}
      unobserve() {}
      disconnect() {}
    }
  );
  vi.spyOn(ElMessage, 'success').mockReturnValue({ close: vi.fn() });
  vi.mocked(api.getAutomation).mockImplementation(async (id) => response(task(String(id))));
  vi.mocked(api.updateAutomation).mockImplementation(async (id, data) => response({ ...task(String(id)), ...data }));
  vi.mocked(api.listAutomationRuns).mockImplementation(async (id) => response([{ id, scheduledFor: `记录 ${id}`, status: 'SUCCESS' }]));
  vi.mocked(api.previewSchedule).mockResolvedValue(response([]));
});
afterEach(() => {
  unmount?.();
  document.body.replaceChildren();
  vi.restoreAllMocks();
  vi.resetAllMocks();
  vi.unstubAllGlobals();
});

describe('自动化编辑 · 路由和当前表单', () => {
  it.each([
    ['1', '2'],
    ['2', '1']
  ])('从 %s 到 %s 只提交目标任务的内容', async (from, to) => {
    const router = await open(from);
    expect(input().value).toBe(task(from).title);
    await router.push(path(to));
    await settle();
    button('保存修改').click();
    const { title, prompt, scheduleTime } = task(to);
    expect(api.updateAutomation).toHaveBeenCalledWith(to, expect.objectContaining({ title, prompt, scheduleTime }));
    button('历史').click();
    await nextTick();
    expect(document.querySelector('.hf-when')?.textContent).toContain(`记录 ${to}`);
  });

  it('后退时重新获取上一条，加载期间不能操作旧任务', async () => {
    const router = await open();
    await router.push(path('2'));
    await settle();
    const slow = deferred();
    vi.mocked(api.getAutomation).mockReturnValueOnce(slow.promise);
    router.back();
    await settle();
    expect(router.currentRoute.value.path).toBe(path('1'));
    expect(document.querySelector('.edit-actions')).toBeNull();
    slow.resolve(response(task('1')));
    await settle();
    expect(input().value).toBe(task('1').title);
  });

  it('取消保留草稿，确认后才读取目标，离开页面也受保护', async () => {
    const router = await open();
    const ask = vi.spyOn(ElMessageBox, 'confirm').mockRejectedValue('cancel');
    await edit('留住我的修改');
    await router.push(path('2'));
    await router.push('/agent/automation');
    expect(ask).toHaveBeenCalledTimes(2);
    expect(ask.mock.calls[0][2]).toMatchObject({ autofocus: false, cancelButtonText: '留在这里', confirmButtonText: '放弃修改并切换' });
    expect(input().value).toBe('留住我的修改');
    expect(api.getAutomation).toHaveBeenCalledTimes(1);
    ask.mockResolvedValueOnce(confirmed);
    await router.push(path('2'));
    await settle();
    expect(input().value).toBe(task('2').title);
  });

  it('A → B → A 时忽略首次 A 的迟到响应，失败目标不展示旧操作', async () => {
    const slow = deferred();
    vi.mocked(api.getAutomation).mockReturnValueOnce(slow.promise);
    const router = await open();
    await router.push(path('2'));
    await settle();
    await router.push(path('1'));
    await settle();
    slow.resolve(response({ ...task('1'), title: '第一轮的旧数据' }));
    await settle();
    expect(input().value).toBe(task('1').title);
    vi.mocked(api.getAutomation).mockRejectedValueOnce(new Error('offline'));
    await router.push(path('3'));
    await settle();
    expect(document.body.textContent).toContain('这条自动化没读出来');
    expect(document.querySelector('.edit-actions')).toBeNull();
  });

  it('切模板不串值，创建后只读新任务且不再询问', async () => {
    const router = await open('new?tpl=weekly');
    const ask = vi.spyOn(ElMessageBox, 'confirm').mockRejectedValue('cancel');
    expect(input().value).toBe('写周报');
    await router.push(path('new?tpl=digest'));
    await settle();
    expect(input().value).toBe('每日工作摘要');
    await edit('早会');
    vi.mocked(api.createAutomation).mockResolvedValueOnce(response(task('3')));
    button('创建').click();
    await settle();
    expect(router.currentRoute.value.path).toBe(path('3'));
    expect(ask).not.toHaveBeenCalled();
    expect(api.listAutomationRuns).toHaveBeenCalledWith('3', 20);
  });

  it('旧任务的删除确认和运行回执不能操作新任务', async () => {
    const router = await open();
    const run = deferred();
    vi.mocked(api.runAutomation).mockReturnValueOnce(run.promise);
    button('立即运行一次').click();
    let confirm!: () => void;
    vi.spyOn(ElMessageBox, 'confirm').mockReturnValueOnce(new Promise((resolve) => (confirm = () => resolve(confirmed))));
    button('删除').click();
    await router.push(path('2'));
    await settle();
    confirm();
    run.resolve(response(null));
    await settle();
    expect(api.runAutomation).toHaveBeenCalledWith('1');
    expect(api.deleteAutomation).not.toHaveBeenCalled();
    expect(router.currentRoute.value.path).toBe(path('2'));
    expect(input().value).toBe(task('2').title);
  });

  it('详情编号不符时不允许操作', async () => {
    vi.mocked(api.getAutomation).mockResolvedValueOnce(response(task('2')));
    await open();
    expect(document.body.textContent).toContain('这条自动化没读出来');
    expect(document.querySelector('.edit-actions')).toBeNull();
  });

  it('保存请求之后输入的新内容仍是草稿', async () => {
    const router = await open();
    const ask = vi.spyOn(ElMessageBox, 'confirm').mockRejectedValue('cancel');
    const slow = deferred();
    vi.mocked(api.updateAutomation).mockReturnValueOnce(slow.promise);
    await edit('保存的版本');
    button('保存修改').click();
    await edit('还没保存');
    slow.resolve(response({ ...task('1'), title: '保存的版本' }));
    await settle();
    await router.push(path('2'));
    expect(ask).toHaveBeenCalledOnce();
    expect(input().value).toBe('还没保存');
  });
});
