import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

const api = vi.hoisted(() => ({ getAssistantUserPref: vi.fn(), saveAssistantUserPref: vi.fn() }));
vi.mock('@/api/smartdock/assistant', () => api);
const remote = {
  saved: true, sendKey: 'enter', streamOutput: true, toolsOpen: false, autoRetry: true,
  motion: 'system', answerSize: 'standard', askAutoContinue: true, answerPreference: '原偏好'
};
const user = { userId: '7', tenantId: 't1' };
const patch = { writeMode: 'patch', sendKey: 'ctrl-enter' };
const storage = new Map<string, string>();
async function tick(ms = 0) {
  await vi.dynamicImportSettled();
  await vi.advanceTimersByTimeAsync(ms);
  await vi.dynamicImportSettled();
}
async function open() {
  const store = await import('./prefsStore');
  const prefs = store.getAgentPrefs(user, 'personal');
  await tick();
  return { store, prefs };
}

beforeEach(() => {
  vi.resetModules();
  vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] });
  storage.clear();
  vi.stubGlobal('localStorage', {
    getItem: (key: string) => storage.get(key) ?? null,
    setItem: (key: string, value: string) => storage.set(key, value),
    removeItem: (key: string) => storage.delete(key)
  });
  api.getAssistantUserPref.mockReset().mockResolvedValue({ data: remote });
  api.saveAssistantUserPref.mockReset().mockResolvedValue(undefined);
});
afterEach(() => {
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

describe('发送键的本机选择与账号同步', () => {
  it('只传本人改的字段，改字号不会提交旧的发送键', async () => {
    const { prefs } = await open();
    prefs.answerSize = 'large';
    await tick(810);
    expect(api.saveAssistantUserPref.mock.calls).toEqual([[{ writeMode: 'patch', answerSize: 'large' }]]);
  });

  it('改完马上刷新，未落库的按键优先，其他设备的新字号和回答偏好照常读取', async () => {
    const { prefs } = await open();
    prefs.sendKey = 'ctrl-enter';
    vi.clearAllTimers();
    vi.resetModules();
    api.getAssistantUserPref.mockResolvedValue({ data: { ...remote, answerSize: 'large', answerPreference: '另一台设备' } });
    const tab = await open();
    expect(tab.prefs).toMatchObject({ sendKey: 'ctrl-enter', answerSize: 'large', answerPreference: '另一台设备' });
    expect(tab.store.sendKeySync(tab.prefs).pending).toBe(true);
    await tick(810);
    expect(api.saveAssistantUserPref).not.toHaveBeenCalled();
  });

  it('失败后改其他项不夹带发送键，离线重开后重复点击只重试一次，成功才撤提示', async () => {
    const { prefs } = await open();
    api.saveAssistantUserPref.mockRejectedValueOnce(new Error('offline'));
    prefs.sendKey = 'ctrl-enter';
    await tick(810);
    prefs.toolsOpen = true;
    await tick(810);
    expect(api.saveAssistantUserPref.mock.calls).toEqual([[patch], [{ writeMode: 'patch', toolsOpen: true }]]);
    vi.resetModules();
    api.getAssistantUserPref.mockRejectedValue(new Error('offline'));
    const tab = await open();
    const sync = tab.store.sendKeySync(tab.prefs);
    expect(sync.pending).toBe(true);
    api.saveAssistantUserPref.mockRejectedValueOnce(new Error('still offline'));
    sync.retry();
    sync.retry();
    await tick();
    expect(sync.pending).toBe(true);
    sync.retry();
    await tick();
    expect(sync.pending).toBe(false);
    expect(api.saveAssistantUserPref.mock.calls.slice(2)).toEqual([[patch], [patch]]);
  });

  it('在途旧成功不能确认新选择，新选择失败后只重试最新值', async () => {
    let done!: () => void;
    api.saveAssistantUserPref.mockImplementationOnce(() => new Promise<void>(resolve => (done = resolve)))
      .mockRejectedValueOnce(new Error('offline'));
    const { prefs, store } = await open();
    prefs.sendKey = 'ctrl-enter';
    await tick(810);
    prefs.sendKey = 'enter';
    await tick(810);
    expect(api.saveAssistantUserPref).toHaveBeenCalledTimes(1);
    done();
    await tick();
    const sync = store.sendKeySync(prefs);
    expect(sync.pending).toBe(true);
    sync.retry();
    await tick();
    const latest = { ...patch, sendKey: 'enter' };
    expect(api.saveAssistantUserPref.mock.calls).toEqual([[patch], [latest], [latest]]);
    expect(sync.pending).toBe(false);
  });

  it('首读缺行只发一次防冲突初始化，后续修改独立更新', async () => {
    api.getAssistantUserPref.mockResolvedValue({ data: { saved: false } });
    const { prefs } = await open();
    prefs.sendKey = 'ctrl-enter';
    await tick(810);
    expect(api.saveAssistantUserPref.mock.calls).toEqual([[expect.objectContaining({ writeMode: 'initial' })], [patch]]);
  });

  it.each([{ ...user, userId: '8' }, { ...user, tenantId: 't2' }])('变更身份后旧计时器不写入 %o', async other => {
    const { switchScope } = await import('@/utils/scopeContext');
    switchScope('personal', { mode: 'keep', identity: user });
    const { prefs } = await open();
    prefs.sendKey = 'ctrl-enter';
    switchScope('personal', { mode: 'keep', identity: other });
    await tick(810);
    expect(api.saveAssistantUserPref).not.toHaveBeenCalled();
  });

  it('另一标签已经切回 Enter，旧标签的待发修改不能重放', async () => {
    const first = await open();
    first.prefs.sendKey = 'ctrl-enter';
    vi.resetModules();
    const second = await open();
    second.prefs.sendKey = 'enter';
    await tick(810);
    expect(api.saveAssistantUserPref.mock.calls).toEqual([[{ ...patch, sendKey: 'enter' }]]);
  });

  it('首读缺行，加载期间先改发送键也会按本机原值初始化其他偏好', async () => {
    const { scopedPrefsKey } = await import('@/utils/scopeContext');
    storage.set(scopedPrefsKey(user, 'personal'), JSON.stringify({ answerPreference: '按序列出', motion: 'reduced' }));
    api.getAssistantUserPref.mockResolvedValue({ data: { saved: false } });
    const store = await import('./prefsStore');
    store.getAgentPrefs(user).sendKey = 'ctrl-enter';
    await tick(810);
    expect(api.saveAssistantUserPref.mock.calls).toEqual([
      [expect.objectContaining({ writeMode: 'initial', answerPreference: '按序列出', motion: 'reduced' })], [patch]
    ]);
  });

  it('首次缺行且保存前刷新，重试等查询确认后先补齐原有偏好', async () => {
    const { scopedPrefsKey } = await import('@/utils/scopeContext');
    storage.set(scopedPrefsKey(user, 'personal'), JSON.stringify({ motion: 'reduced', answerPreference: '分条写' }));
    api.getAssistantUserPref.mockResolvedValue({ data: { saved: false } });
    (await open()).prefs.sendKey = 'ctrl-enter';
    vi.clearAllTimers();
    vi.resetModules();
    let finish!: (data: unknown) => void;
    api.getAssistantUserPref.mockImplementation(() => new Promise(resolve => (finish = resolve)));
    const { prefs, store } = await open();
    store.sendKeySync(prefs).retry();
    await tick();
    expect(api.saveAssistantUserPref).not.toHaveBeenCalled();
    finish({ data: { saved: false } });
    await tick();
    expect(api.saveAssistantUserPref.mock.calls).toEqual([
      [expect.objectContaining({ writeMode: 'initial', motion: 'reduced', answerPreference: '分条写' })], [patch]
    ]);
    expect(store.sendKeySync(prefs).pending).toBe(false);
  });

  it.each(['字号先改', '按键先改'])('空缓存首读失败，连改两项并立即刷新，重试不能抢先按默认值建行（%s）', async order => {
    api.getAssistantUserPref.mockRejectedValueOnce(new Error('offline'));
    const first = await open();
    if (order === '字号先改') first.prefs.answerSize = 'large';
    first.prefs.sendKey = 'ctrl-enter';
    if (order === '按键先改') first.prefs.motion = 'reduced';
    vi.clearAllTimers();
    vi.resetModules();
    let finish!: (data: unknown) => void;
    api.getAssistantUserPref.mockImplementation(() => new Promise(resolve => (finish = resolve)));
    const { prefs, store } = await open();
    store.sendKeySync(prefs).retry();
    await tick(900);
    expect(api.saveAssistantUserPref).not.toHaveBeenCalled();
    finish({ data: { saved: false } });
    await tick(900);
    const other = order === '字号先改' ? { answerSize: 'large' } : { motion: 'reduced' };
    expect(api.saveAssistantUserPref.mock.calls).toEqual([
      [expect.objectContaining({ writeMode: 'initial', ...other })], [patch]
    ]);
    expect(store.sendKeySync(prefs).pending).toBe(false);
  });

  it('旧缓存首次读取失败，不能先按默认值建行，重试恢复时保留其他选择', async () => {
    const { scopedPrefsKey } = await import('@/utils/scopeContext');
    storage.set(scopedPrefsKey(user, 'personal'), JSON.stringify({ toolsOpen: true, answerSize: 'large' }));
    api.getAssistantUserPref.mockRejectedValue(new Error('offline'));
    const { prefs, store } = await open();
    prefs.sendKey = 'ctrl-enter';
    await tick(810);
    expect(api.saveAssistantUserPref).not.toHaveBeenCalled();
    api.getAssistantUserPref.mockResolvedValue({ data: { saved: false } });
    store.sendKeySync(prefs).retry();
    await tick();
    expect(api.saveAssistantUserPref.mock.calls).toEqual([
      [expect.objectContaining({ writeMode: 'initial', toolsOpen: true, answerSize: 'large' })], [patch]
    ]);
  });

  it('首次初始化失败不能以缺省字段创建新行，手动重试先补齐本机存量', async () => {
    api.getAssistantUserPref.mockResolvedValue({ data: { saved: false } });
    api.saveAssistantUserPref.mockRejectedValueOnce(new Error('offline'));
    const { prefs, store } = await open();
    prefs.sendKey = 'ctrl-enter';
    await tick(810);
    expect(api.saveAssistantUserPref).toHaveBeenCalledTimes(1);
    const sync = store.sendKeySync(prefs);
    expect(sync.pending).toBe(true);
    sync.retry();
    await tick();
    expect(api.saveAssistantUserPref.mock.calls.map(([v]) => v.writeMode)).toEqual(['initial', 'initial', 'patch']);
    expect(sync.pending).toBe(false);
  });

  it('旧字号失败后改回标准，重进不能补推过期的大字号', async () => {
    const { prefs, store } = await open();
    api.saveAssistantUserPref.mockRejectedValueOnce(new Error('offline'));
    prefs.answerSize = 'large';
    await tick(810);
    prefs.answerSize = 'standard';
    await tick(810);
    store.getAgentPrefs(user);
    await tick(810);
    expect(api.saveAssistantUserPref.mock.calls.map(([v]) => v.answerSize)).toEqual(['large', 'standard']);
  });

  it('同时改两项，发送键失败不能使已保存的字号再次写回', async () => {
    const { prefs, store } = await open();
    api.saveAssistantUserPref.mockImplementation(({ sendKey }) => sendKey ? Promise.reject(new Error('offline')) : Promise.resolve());
    prefs.answerSize = 'large';
    prefs.sendKey = 'ctrl-enter';
    await tick(810);
    store.getAgentPrefs(user);
    await tick(810);
    expect(api.saveAssistantUserPref.mock.calls).toEqual([[{ writeMode: 'patch', answerSize: 'large' }], [patch]]);
  });

  it('另一项写失败不应挡住发送键的保存', async () => {
    const { prefs, store } = await open();
    api.saveAssistantUserPref.mockRejectedValueOnce(new Error('failed'));
    prefs.toolsOpen = true;
    prefs.sendKey = 'ctrl-enter';
    await tick(810);
    expect(api.saveAssistantUserPref.mock.calls).toEqual([[{ writeMode: 'patch', toolsOpen: true }], [patch]]);
    expect(store.sendKeySync(prefs).pending).toBe(false);
  });

  it('重开后先重试成功，随后返回的旧查询不能改回 Enter', async () => {
    const { prefs } = await open();
    prefs.sendKey = 'ctrl-enter';
    vi.clearAllTimers();
    vi.resetModules();
    let finish!: (data: unknown) => void;
    api.getAssistantUserPref.mockImplementation(() => new Promise(resolve => (finish = resolve)));
    const tab = await open();
    const sync = tab.store.sendKeySync(tab.prefs);
    sync.retry();
    await tick();
    expect(sync.pending).toBe(false);
    finish({ data: remote });
    await tick();
    expect(tab.prefs.sendKey).toBe('ctrl-enter');
  });

  it('保留缓存切换，回到原格才补交待保存的字号', async () => {
    const { switchScope } = await import('@/utils/scopeContext');
    switchScope('personal', { identity: user });
    const { prefs, store } = await open();
    prefs.answerSize = 'large';
    switchScope('company', { identity: user });
    await tick(810);
    expect(api.saveAssistantUserPref).not.toHaveBeenCalled();
    switchScope('personal', { identity: user });
    store.getAgentPrefs(user);
    await tick(810);
    expect(prefs.answerSize).toBe('large');
    expect(api.saveAssistantUserPref.mock.calls).toEqual([[{ writeMode: 'patch', answerSize: 'large' }]]);
  });

  it('初始化也限制旧缓存的回答偏好长度', async () => {
    const { scopedPrefsKey } = await import('@/utils/scopeContext');
    storage.set(scopedPrefsKey(user, 'personal'), JSON.stringify({ answerPreference: '好'.repeat(201) }));
    api.getAssistantUserPref.mockResolvedValue({ data: { saved: false } });
    await open();
    await tick(810);
    expect(api.saveAssistantUserPref.mock.calls[0][0].answerPreference).toHaveLength(200);
  });

  it('另一页保存了新字号，旧页单改发送键不能用本机快照抹掉字号', async () => {
    const first = await open();
    vi.resetModules();
    const second = await open();
    first.prefs.answerSize = 'large';
    await tick(810);
    second.prefs.sendKey = 'ctrl-enter';
    vi.clearAllTimers();
    vi.resetModules();
    api.getAssistantUserPref.mockRejectedValue(new Error('offline'));
    expect((await open()).prefs).toMatchObject({ sendKey: 'ctrl-enter', answerSize: 'large' });
  });

  it('旧缓存尚未读到服务器记录时不能抢先用局部更新建行', async () => {
    const { scopedPrefsKey } = await import('@/utils/scopeContext');
    storage.set(scopedPrefsKey(user, 'personal'), JSON.stringify({ motion: 'reduced', answerPreference: '保留格式' }));
    let finish!: (value: unknown) => void;
    api.getAssistantUserPref.mockImplementation(() => new Promise(resolve => (finish = resolve)));
    const { prefs } = await open();
    prefs.sendKey = 'ctrl-enter';
    await tick(900);
    expect(api.saveAssistantUserPref).not.toHaveBeenCalled();
    finish({ data: { saved: false } });
    await tick(810);
    expect(api.saveAssistantUserPref.mock.calls).toEqual([
      [expect.objectContaining({ writeMode: 'initial', answerPreference: '保留格式', motion: 'reduced' })], [patch]
    ]);
  });

  it('管理员切换到其他单位时，不用原登录单位的个人偏好读写这一格', async () => {
    vi.stubGlobal('window', { addEventListener: vi.fn(), localStorage: globalThis.localStorage });
    vi.doMock('@/store/modules/user', () => ({ useUserStore: () => ({ ...user, token: 'session' }) }));
    vi.doMock('@/utils/auth', () => ({ getToken: () => 'session' }));
    try {
      storage.set('dynamic-tenant:7', 't2');
      const store = await import('./prefsStore');
      const prefs = store.getAgentPrefs({ ...user, tenantId: 't2' });
      await tick();
      prefs.sendKey = 'ctrl-enter';
      await tick(810);
      expect(api.getAssistantUserPref).not.toHaveBeenCalled();
      expect(api.saveAssistantUserPref).not.toHaveBeenCalled();
      expect(store.sendKeySync(prefs)).toMatchObject({ pending: true, busy: false });
    } finally {
      vi.doUnmock('@/store/modules/user');
      vi.doUnmock('@/utils/auth');
    }
  });

  it('本人手动清空或退出后不再补写', async () => {
    const { resetScopeSession } = await import('@/utils/scopeContext');
    const { prefs, store } = await open();
    prefs.sendKey = 'ctrl-enter';
    storage.clear();
    store.clearPrefSync(user, 'personal');
    await tick(810);
    expect(api.saveAssistantUserPref).not.toHaveBeenCalled();
    prefs.sendKey = 'enter';
    resetScopeSession({ identity: user, storage: null });
    await tick(810);
    expect(api.saveAssistantUserPref).not.toHaveBeenCalled();
  });
});
