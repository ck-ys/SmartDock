/** @vitest-environment jsdom */
import { createApp, h, nextTick, ref, type App } from 'vue';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { resetScopeRuntimeForTests, switchScope } from '@/utils/scopeContext';
import AgentCommandPalette from './AgentCommandPalette.vue';

const { list, push } = vi.hoisted(() => ({ list: vi.fn(), push: vi.fn() }));
vi.mock('@/api/smartdock/assistant', () => ({ listConversations: list }));
const currentRoute = ref({ path: '/agent' });
vi.mock('vue-router', () => ({ useRouter: () => ({ push, currentRoute }) }));
vi.mock('@/store/modules/user', () => ({ useUserStore: () => ({ permissions: [], roles: [], demoAccount: true }) }));
vi.mock('@/store/modules/deployment', () => ({ useDeploymentStore: () => ({ mode: 'shared' }) }));

let app: App;
const open = ref(false);
const pick = vi.fn();
const newTask = vi.fn();
const get = (selector: string) => document.querySelector<HTMLElement>(selector)!;
const input = () => get('.acp-input') as HTMLInputElement;
const active = () => get('[role="option"][aria-selected="true"]');

async function key(name: string, init: KeyboardEventInit = {}) {
  const event = new KeyboardEvent('keydown', { key: name, bubbles: true, cancelable: true, ...init });
  document.activeElement!.dispatchEvent(event);
  await nextTick();
  return event;
}

async function search(text: string) {
  input().value = text;
  input().dispatchEvent(new Event('input', { bubbles: true }));
  await nextTick();
}

async function show() {
  get('#trigger').focus();
  await key('k', { ctrlKey: true });
  await nextTick();
  expect(document.activeElement).toBe(input());
}

beforeEach(() => {
  vi.useFakeTimers();
  list.mockReset().mockResolvedValue({ rows: [] });
  push.mockReset().mockResolvedValue(undefined);
  pick.mockClear();
  newTask.mockClear();
  open.value = false;
  document.body.innerHTML = '<button id="trigger">搜索</button><div id="host"></div>';
  app = createApp({
    render: () =>
      h(AgentCommandPalette, {
        modelValue: open.value,
        'onUpdate:modelValue': (value: boolean) => (open.value = value),
        onNewTask: newTask,
        onOpenConversation: pick
      })
  });
  app.mount('#host');
});

afterEach(() => {
  app.unmount();
  currentRoute.value = { path: '/agent' };
  resetScopeRuntimeForTests();
  document.body.replaceChildren();
  vi.useRealTimers();
});

describe('工作台搜索键盘焦点', () => {
  it('仅当前结果进入循环，正反向都能回到输入框，退出回到触发入口', async () => {
    await show();
    expect(document.querySelectorAll('[role="option"]').length).toBeGreaterThan(1);
    expect((await key('Tab')).defaultPrevented).toBe(true);
    expect(document.activeElement).toBe(get('button.acp-esc'));
    await key('Tab');
    expect(document.activeElement).toBe(active());
    await key('Tab');
    expect(document.activeElement).toBe(input());
    await key('Tab', { shiftKey: true });
    expect(document.activeElement).toBe(active());
    await key('Escape');
    await nextTick();
    expect(open.value).toBe(false);
    expect(document.activeElement).toBe(get('#trigger'));
  });

  it('从结果上按方向键同步移动高亮和焦点，鼠标掠过不改变回车目标', async () => {
    await show();
    const items = document.querySelectorAll<HTMLElement>('[role="option"]');
    // jsdom 没有布局引擎，只检查组件要求滚动的是哪一项。
    items[1].scrollIntoView = vi.fn();
    await key('Tab', { shiftKey: true });
    await key('ArrowDown');
    expect(items[1].scrollIntoView).toHaveBeenCalledWith({ block: 'nearest' });
    expect(document.activeElement).toBe(items[1]);
    items[0].dispatchEvent(new MouseEvent('mousemove', { bubbles: true }));
    await nextTick();
    expect(active()).toBe(items[1]);
    const returned = vi.fn();
    get('#trigger').addEventListener('focus', returned);
    await key('Enter');
    await nextTick();
    expect(push).toHaveBeenCalledExactlyOnceWith('/agent/settings');
    expect(returned).not.toHaveBeenCalled();
  });

  it('无结果时反向到关闭，直接回车无动作，中文选字时不执行快捷键', async () => {
    await show();
    for (const name of ['Enter', 'Escape', 'ArrowDown', 'Tab']) {
      expect((await key(name, { isComposing: true })).defaultPrevented).toBe(false);
      expect(document.activeElement).toBe(input());
      expect(open.value).toBe(true);
    }
    expect(active().id).toBe('acp-opt-0');
    await search('没有这种命令');
    await key('Enter');
    expect(open.value).toBe(true);
    await key('Tab', { shiftKey: true });
    expect(document.activeElement).toBe(get('button.acp-esc'));
    await key('Tab');
    expect(document.activeElement).toBe(input());
  });

  it('失败时重试排在最后，按钮消失立即回到输入框，只重读一次', async () => {
    list.mockRejectedValueOnce(new Error('offline'));
    await show();
    await key('Tab', { shiftKey: true });
    expect(document.activeElement).toBe(get('.acp-retry'));
    get('.acp-retry').click();
    await nextTick();
    expect(document.activeElement).toBe(input());
    expect(list).toHaveBeenCalledTimes(2);
    expect(push).not.toHaveBeenCalled();
    expect(pick).not.toHaveBeenCalled();
  });

  it('结果刷新后同一会话换位置仍选原项，回车按标识只打开一次', async () => {
    const a = { id: 'a', title: '周报甲' };
    const b = { id: 'b', title: '周报乙' };
    list.mockResolvedValueOnce({ rows: [a, b] }).mockResolvedValueOnce({ rows: [b, a] });
    await show();
    await search('周报');
    await key('Tab', { shiftKey: true });
    expect(document.activeElement?.textContent).toContain('周报甲');
    await vi.advanceTimersByTimeAsync(200);
    expect(active().textContent).toContain('周报甲');
    expect(document.activeElement).toBe(active());
    await key('Enter');
    expect(pick).toHaveBeenCalledExactlyOnceWith(a);
  });

  it('同名不同会话替换焦点项时回输入框，无自动跳转', async () => {
    list.mockResolvedValueOnce({ rows: [{ id: 'a', title: '周报' }] }).mockResolvedValueOnce({ rows: [{ id: 'b', title: '周报' }] });
    await show();
    await search('周报');
    await key('Tab', { shiftKey: true });
    expect(document.activeElement).toBe(active());
    await vi.advanceTimersByTimeAsync(200);
    expect(document.activeElement).toBe(input());
    expect(active()).toBeNull();
    await key('Enter');
    expect(pick).not.toHaveBeenCalled();
    expect(open.value).toBe(true);
  });

  it('关键词变化后立即使旧响应失效，关窗取消尚未发出的查询', async () => {
    let resolve!: (result: unknown) => void;
    list.mockReturnValueOnce(new Promise((done) => (resolve = done)));
    await show();
    await search('周报');
    resolve({ rows: [{ id: 'old', title: '旧周报' }] });
    await nextTick();
    await nextTick();
    expect(get('.acp-body').textContent).not.toContain('旧周报');
    await key('Escape');
    await vi.advanceTimersByTimeAsync(250);
    expect(list).toHaveBeenCalledTimes(1);
  });

  it('原入口失效后，退出回到当前工作台可用的搜索入口', async () => {
    const workspace = document.createElement('div');
    workspace.className = 'ws-in-agent';
    workspace.innerHTML = '<button class="ag-search">搜索</button>';
    document.body.appendChild(workspace);
    await show();
    get('#trigger').remove();
    await key('Escape');
    await nextTick();
    expect(document.activeElement).toBe(get('.ag-search'));
  });

  it('收起侧栏后跳过不可聚焦的入口和历史按钮，回到主输入框', async () => {
    document.body.insertAdjacentHTML(
      'beforeend',
      '<div class="ws-in-agent"><button disabled class="ag-search"></button><div class="main"><button disabled class="side-toggle"></button><div class="dcs-comp"><textarea></textarea></div></div></div>'
    );
    await show();
    get('#trigger').remove();
    await key('Escape');
    await nextTick();
    expect(document.activeElement).toBe(get('textarea'));
  });

  it.each(['重复', '异常'])('导航%s时返回原入口', async (reason) => {
    if (reason === '重复') push.mockResolvedValueOnce({ type: 16 });
    else push.mockRejectedValueOnce(new Error('加载失败'));
    await show();
    await search('打开设置');
    await key('Enter');
    await vi.advanceTimersByTimeAsync(0);
    expect(push).toHaveBeenCalledExactlyOnceWith('/agent/settings');
    expect(open.value).toBe(false);
    expect(document.activeElement).toBe(get('#trigger'));
  });

  it.each(['点击空白', '按键', '无操作'])('等待导航期间%s，失败后只在没有新操作时返回入口', async (action) => {
    let fail!: (reason: unknown) => void;
    push.mockReturnValueOnce(new Promise((_, reject) => (fail = reject)));
    await show();
    await search('打开设置');
    await key('Enter');
    expect(push).toHaveBeenCalledExactlyOnceWith('/agent/settings');
    expect(document.activeElement).toBe(document.body);
    if (action === '点击空白') document.body.dispatchEvent(new Event('pointerdown', { bubbles: true }));
    if (action === '按键') await key('ArrowDown');
    fail(new Error('加载失败'));
    await vi.advanceTimersByTimeAsync(0);
    expect(document.activeElement).toBe(action === '无操作' ? get('#trigger') : document.body);
  });

  it.each(['新任务', '周报'])('选择%s后由工作台接管，不抢回旧入口', async (text) => {
    list.mockResolvedValueOnce({ rows: [{ id: 'a', title: '周报' }] });
    await show();
    await search(text);
    await key('Enter');
    await nextTick();
    expect(open.value).toBe(false);
    expect(pick).toHaveBeenCalledTimes(text === '周报' ? 1 : 0);
    expect(newTask).toHaveBeenCalledTimes(text === '新任务' ? 1 : 0);
    expect(document.activeElement).not.toBe(get('#trigger'));
  });

  it.each(['menu', 'dialog'])('焦点在工作台的 %s 内时不叠开搜索', async (role) => {
    document.body.insertAdjacentHTML('beforeend', `<div role="${role}"><button id="other">操作</button></div>`);
    get('#other').focus();
    await key('k', { ctrlKey: true });
    expect(open.value).toBe(false);
    expect(list).not.toHaveBeenCalled();
    expect(document.activeElement).toBe(get('#other'));
  });

  it('添加面板打开后焦点仍在原按钮，也不叠开搜索', async () => {
    const trigger = get('#trigger');
    trigger.setAttribute('aria-haspopup', 'dialog');
    trigger.setAttribute('aria-expanded', 'true');
    trigger.focus();
    await key('k', { metaKey: true });
    expect(open.value).toBe(false);
    trigger.setAttribute('aria-expanded', 'false');
    await show();
  });

  it('快捷键长按不反复开关，松开后再按一次才关闭', async () => {
    await show();
    expect((await key('k', { ctrlKey: true, repeat: true })).defaultPrevented).toBe(true);
    expect(open.value).toBe(true);
    expect(document.activeElement).toBe(input());
    await key('k', { ctrlKey: true });
    await nextTick();
    expect(open.value).toBe(false);
    expect(document.activeElement).toBe(get('#trigger'));
    expect(list).toHaveBeenCalledOnce();
  });

  it('搜索打开时，背景查找不能接管 Ctrl+F 或 Cmd+F，选字按键也不向外传', async () => {
    await show();
    const outer = vi.fn();
    document.addEventListener('keydown', outer);
    try {
      await key('f', { ctrlKey: true });
      await key('f', { metaKey: true });
      await key('Escape', { keyCode: 229 });
      await key('k', { ctrlKey: true, isComposing: true });
      expect(outer).not.toHaveBeenCalled();
      expect(document.activeElement).toBe(input());
    } finally {
      document.removeEventListener('keydown', outer);
    }
  });

  it('使用说明占用焦点时快捷键不叠开搜索，手机会话侧栏仍能打开', async () => {
    document.body.insertAdjacentHTML('beforeend', '<div role="dialog" aria-modal="true"><button id="other">关闭</button></div>');
    get('#other').focus();
    await key('k', { ctrlKey: true });
    expect(open.value).toBe(false);
    expect(list).not.toHaveBeenCalled();
    get('[role="dialog"]').className = 'side';
    await key('k', { ctrlKey: true });
    await nextTick();
    expect(document.activeElement).toBe(input());
  });

  it('点击重试未聚焦按钮且再次失败，仍把焦点交给输入框', async () => {
    list.mockRejectedValue(new Error('offline'));
    await show();
    input().blur();
    get('.acp-retry').click();
    await nextTick();
    expect(document.activeElement).toBe(input());
    expect(list).toHaveBeenCalledTimes(2);
    expect(get('.acp-state[role="status"]')).toBeTruthy();
    await nextTick();
    expect(get('.acp-retry')).toBeTruthy();
    expect(document.activeElement).toBe(input());
  });

  it.each(['页面', '账号'])('切换%s时关闭旧搜索，不返回旧入口或发出待查请求', async (kind) => {
    await show();
    await search('周报');
    const returned = vi.fn();
    get('#trigger').addEventListener('focus', returned);
    if (kind === '页面') currentRoute.value = { path: '/agent/automation' };
    else switchScope('personal', { identity: { userId: 'other' } });
    await vi.advanceTimersByTimeAsync(250);
    expect(open.value).toBe(false);
    expect(input()).toBeNull();
    expect(returned).not.toHaveBeenCalled();
    expect(list).toHaveBeenCalledTimes(1);
  });

  it('换账号后旧导航才报错，不把焦点交回旧按钮', async () => {
    let fail!: (reason: unknown) => void;
    push.mockReturnValueOnce(new Promise((_, reject) => (fail = reject)));
    await show();
    await search('打开设置');
    await key('Enter');
    expect(push).toHaveBeenCalledOnce();
    switchScope('personal', { identity: { userId: 'other' } });
    fail(new Error('过期'));
    await vi.advanceTimersByTimeAsync(0);
    expect(document.activeElement).not.toBe(get('#trigger'));
  });

  it('重开后才到的旧失败不清除新结果', async () => {
    let reject!: (reason: unknown) => void;
    list.mockReturnValueOnce(new Promise((_, fail) => (reject = fail))).mockResolvedValueOnce({ rows: [{ id: 'a', title: '周报' }] });
    await show();
    await key('Escape');
    await show();
    reject(new Error('过期'));
    await nextTick();
    await nextTick();
    expect(get('.acp-body').textContent).toContain('周报');
    expect(get('.acp-retry')).toBeNull();
  });
});
