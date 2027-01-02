/** @vitest-environment jsdom */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick, reactive, ref, watch, type App } from 'vue';
import ElementPlus from 'element-plus';
import type { AiConfigForm, AiModelVO } from '@/api/smartdock/ai/types';
import ModelSettingsPanel from './ModelSettingsPanel.vue';

const api = vi.hoisted(() => ({
  listAvailableAiModels: vi.fn(async () => ({ data: [] })),
  listAiConfig: vi.fn(),
  probeAiModels: vi.fn(),
  addAiConfig: vi.fn(),
  message: { success: vi.fn(), error: vi.fn(), warning: vi.fn() }
}));
vi.mock('@/api/smartdock/ai', () => ({
  ...api,
  listAiApiFormats: async () => ({ data: [] }),
  listAiProviderPresets: async () => ({
    data: [
      { provider: 'A', providerName: '示例厂商 A', baseUrl: 'https://a.example.invalid', apiFormat: 'CHAT_COMPLETIONS' },
      { provider: 'B', providerName: '示例厂商 B', baseUrl: 'https://b.example.invalid', apiFormat: 'RESPONSES' }
    ]
  })
}));
vi.mock('@/components/ProviderLogo.vue', () => ({ default: { render: () => null } }));
vi.mock('@/views/smartdock/ai-config/ProviderKeysCard.vue', () => ({
  default: {
    props: ['tenantId', 'provider'],
    emits: ['loaded'],
    setup(props: { provider: string; tenantId: string }, { emit }: { emit: (event: string, rows: unknown[]) => void }) {
      watch(
        () => [props.provider, props.tenantId],
        () => emit('loaded', [{ enabled: '1' }]),
        { immediate: true, flush: 'post' }
      );
      return () => null;
    }
  }
}));
vi.mock('@/store/modules/user', () => ({ useUserStore: () => user }));
vi.mock('@/store/modules/deployment', () => ({ useDeploymentStore: () => deployment }));
vi.mock('element-plus', async (load) => ({ ...(await load<typeof import('element-plus')>()), ElMessage: api.message }));

const deployment = reactive({ loaded: true, mode: 'org', vo: { owner: false } });
const user = reactive({ userId: 'admin', permissions: ['*:*:*'] });
const tenant = ref('unit-A');
let app: App | undefined;
const rows: AiConfigForm[] = [];
const pending: ((ok: boolean) => void)[] = [];
const messages = () => Object.values(api.message).flatMap((fn) => fn.mock.calls.map(([text]) => text));
const dialog = () =>
  [...document.querySelectorAll<HTMLElement>('.el-dialog')].find((d) => d.closest<HTMLElement>('.el-overlay')?.style.display !== 'none');
const text = (node: Element) => node.textContent?.replace(/\s/g, '') || '';
const button = (name: string, root: ParentNode = document) => {
  const match = [...root.querySelectorAll('button')].find((el) => text(el).includes(name));
  if (!match) throw new Error(`找不到按钮 ${name}`);
  return match;
};
const checks = () => [...dialog()!.querySelectorAll<HTMLInputElement>('.msp-pull-row input')];
const wait = (ready: () => boolean) => vi.waitFor(() => expect(ready()).toBe(true), { interval: 10, timeout: 2000 });

beforeEach(() => {
  vi.resetAllMocks();
  deployment.mode = 'org';
  vi.stubGlobal('matchMedia', () => ({ matches: false, addEventListener() {}, removeEventListener() {} }));
  vi.stubGlobal(
    'ResizeObserver',
    class {
      observe() {}
      unobserve() {}
      disconnect() {}
    }
  );
  user.userId = 'admin';
  user.permissions = ['*:*:*'];
  tenant.value = 'unit-A';
  pending.length = rows.length = 0;
  api.listAiConfig.mockImplementation(async ({ tenantId }) => ({ rows: rows.filter((row) => row.tenantId === tenantId) }));
  api.probeAiModels.mockImplementation(async ({ provider }) => ({ data: [1, 2].map((i) => ({ modelId: `${provider}-0${i}` })) }));
  api.addAiConfig.mockImplementation(
    (payload: AiConfigForm) =>
      new Promise<void>((resolve, reject) => {
        pending.push((ok) => {
          if (!ok) return reject(new Error('示例失败'));
          rows.push({ ...payload, configId: rows.length + 1 });
          resolve();
        });
      })
  );
});
afterEach(() => {
  app?.unmount();
  app = undefined;
  document.body.replaceChildren();
  vi.unstubAllGlobals();
});

async function mount() {
  app = createApp({ render: () => h(ModelSettingsPanel, { tenantId: tenant.value }) });
  app.use(ElementPlus).mount(document.body.appendChild(document.createElement('div')));
  await wait(() => !!document.querySelector('.msp-vendor'));
}
async function open(provider = 'A') {
  button('示例厂商' + provider).click();
  await wait(() => !button('拉取模型').disabled);
  button('拉取模型').click();
  await wait(() => !!dialog()?.querySelector('.msp-pull-row'));
}
async function start() {
  await mount();
  await open();
  button('全选可添加', dialog()).click();
  await nextTick();
  button('添加所选', dialog()).click();
  await wait(() => pending.length === 1);
}
function stop() {
  const footer = dialog()!.querySelector('.el-dialog__footer')!;
  button(text(footer).includes('停止后续添加') ? '停止后续添加' : '取消', footer).click();
}
async function finish(ok = true) {
  expect(pending).toHaveLength(1);
  pending.shift()!(ok);
  await new Promise<void>((resolve) => setTimeout(resolve, 0));
}

describe('拉取模型的批量添加', () => {
  it('正常完成时固定厂商参数、冻结选择并更新当前型号', async () => {
    await start();
    const source = { provider: 'A', tenantId: 'unit-A', baseUrl: 'https://a.example.invalid', apiFormat: 'CHAT_COMPLETIONS' };
    expect(api.probeAiModels.mock.calls[0][0]).toMatchObject(source);
    expect(api.addAiConfig.mock.calls[0]).toEqual([
      expect.objectContaining({ ...source, modelName: 'A-01', enabled: '1', useType: 'CHAT' }),
      'batch'
    ]);
    expect(checks().map((c) => [c.disabled, c.checked])).toEqual([
      [true, true],
      [true, true]
    ]);
    for (const key of ['全选可添加', '取消全选']) expect(button(key, dialog()).disabled).toBe(true);
    expect([...dialog()!.querySelectorAll('.el-dialog__footer button')].map(text)).toEqual(['停止后续添加']);
    expect(text(dialog()!)).toMatch(/示例厂商A.*正在添加A-01.*已发出.*1项.*剩余1项/);
    await finish();
    expect(api.addAiConfig.mock.calls[1][0]).toMatchObject({ ...source, modelName: 'A-02' });
    expect(text(dialog()!)).toMatch(/正在添加A-02.*已发出.*2项.*剩余0项/);
    await finish();
    await wait(() => !dialog());
    expect(api.addAiConfig).toHaveBeenCalledTimes(2);
    expect(messages()).toEqual([expect.stringContaining('已添加 2 个模型')]);
  });

  it.each(['停止按钮', '关闭按钮', 'Esc', '遮罩'])('%s 在动画结束前就能阻止下一项', async (how) => {
    api.probeAiModels.mockResolvedValueOnce({ data: ['A-01', 'A-02', 'A-03'].map((modelId) => ({ modelId })) });
    await start();
    if (how === '停止按钮') stop();
    if (how === '关闭按钮') dialog()!.querySelector<HTMLButtonElement>('.el-dialog__headerbtn')!.click();
    if (how === 'Esc') document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', code: 'Escape', bubbles: true }));
    if (how === '遮罩') {
      const mask = dialog()!.closest('.el-overlay-dialog')!;
      for (const type of ['mousedown', 'mouseup', 'click']) mask.dispatchEvent(new MouseEvent(type, { bubbles: true }));
    }
    await finish();
    expect(api.addAiConfig).toHaveBeenCalledTimes(1);
    await wait(() => !dialog());
    expect(messages()).toEqual([expect.stringMatching(/示例厂商 A.*成功 1 个.*失败 0 个.*未发 2 个/)]);
  });

  it.each([
    ['B', true],
    ['B', false],
    ['A', true],
    ['A', false]
  ] as const)('停止后打开 %s，原请求成功与否为 %s，新选择保持', async (provider, ok) => {
    await start();
    stop();
    await wait(() => !dialog());
    await open(provider);
    const second = checks()[1];
    second.closest<HTMLElement>('.el-checkbox')!.click();
    await nextTick();
    expect(second.checked).toBe(true);
    await finish(ok);
    expect(api.addAiConfig).toHaveBeenCalledTimes(1);
    const probe = api.probeAiModels.mock.calls[1][0];
    expect(probe).toMatchObject({
      provider,
      tenantId: 'unit-A',
      baseUrl: `https://${provider.toLowerCase()}.example.invalid`,
      apiFormat: provider === 'A' ? 'CHAT_COMPLETIONS' : 'RESPONSES'
    });
    expect(checks().map((c) => c.checked)).toEqual([false, true]);
    expect(text(button('添加所选', dialog()))).toContain('1');
    expect(messages()).toEqual([expect.stringContaining(`示例厂商 A`)]);
    expect(messages()[0]).toContain(ok ? '成功 1 个' : '失败 1 个');
    expect(messages()[0]).toContain('未发 1 个');
  });

  it('停止后重开同厂商，旧请求仍在途时不能重新提交同一项', async () => {
    await start();
    stop();
    await wait(() => !dialog());
    await open();
    button('全选可添加', dialog()).click();
    await nextTick();
    expect.soft(checks().map((c) => [c.disabled, c.checked])).toEqual([
      [true, false],
      [false, true]
    ]);
    button('添加所选', dialog()).click();
    expect(api.addAiConfig.mock.calls.map(([d]) => d.modelName)).toEqual(['A-01', 'A-02']);
    pending.shift()!(true);
    await wait(() => api.listAiConfig.mock.calls.length === 2);
    expect(text(dialog()!)).toContain('正在添加A-02');
    await finish();
    await wait(() => !dialog());
  });

  it('列表确认失败项已入库后，不能再提交它', async () => {
    await start();
    rows.push(api.addAiConfig.mock.calls[0][0]);
    await finish(false);
    await finish();
    await wait(() => checks().every((c) => c.disabled));
    expect(checks().map((c) => c.checked)).toEqual([false, false]);
    expect(button('添加所选', dialog()).disabled).toBe(true);
  });

  it.each(['原账号', '换账号', '换回原账号'])('添加完成，列表迟到时只更新原来未切换的页面 · %s', async (mode) => {
    await start();
    let complete!: (value: { rows: AiConfigForm[] }) => void;
    api.listAiConfig.mockImplementationOnce(
      () =>
        new Promise((resolve) => {
          complete = resolve;
        })
    );
    await finish();
    await finish();
    expect(api.listAiConfig).toHaveBeenCalledTimes(2);
    if (mode !== '原账号') user.userId = 'another';
    if (mode === '换回原账号') user.userId = 'admin';
    complete({ rows });
    await new Promise<void>((resolve) => setTimeout(resolve, 0));
    expect([...document.querySelectorAll('.msp-mname')].map(text)).toEqual(mode === '原账号' ? ['A-01', 'A-02'] : []);
  });

  it('刷新列表仍在等待或读取失败时，不能把刚成功的型号再次提交', async () => {
    await start();
    let failRefresh!: (error: Error) => void;
    api.listAiConfig.mockImplementationOnce(
      () =>
        new Promise((_, reject) => {
          failRefresh = reject;
        })
    );
    stop();
    await finish();
    expect(api.addAiConfig).toHaveBeenCalledTimes(1);
    expect(api.listAiConfig).toHaveBeenCalledTimes(2);
    await wait(() => !dialog());
    await open();
    expect.soft(checks().map((c) => c.disabled)).toEqual([true, false]);
    failRefresh(new Error('列表读取失败'));
    await wait(() => messages().includes('列表读取失败'));
    button('全选可添加', dialog()).click();
    await nextTick();
    expect(checks().map((c) => c.checked)).toEqual([false, true]);
  });

  it.each([
    ['Network Error', '连接异常'],
    ['timeout of 50000ms exceeded', '请求超时']
  ])('批次汇总用中文说明 %s', async (error, reason) => {
    api.addAiConfig.mockRejectedValueOnce(new Error(error));
    await start();
    await finish();
    expect(messages()).toHaveLength(1);
    expect(messages()[0]).toContain(reason);
  });

  it('最后一项等待时停止，未选行也冻结，未发数为零', async () => {
    await mount();
    await open();
    checks()[0].click();
    await nextTick();
    button('添加所选', dialog()).click();
    await nextTick();
    expect(checks().map((c) => [c.disabled, c.checked])).toEqual([
      [true, true],
      [true, false]
    ]);
    stop();
    await finish();
    expect(messages()).toEqual([expect.stringMatching(/示例厂商 A.*成功 1 个.*失败 0 个.*未发 0 个/)]);
  });

  it('部分失败只重试失败型号', async () => {
    await start();
    await finish(false);
    await finish();
    await wait(() => checks()[1].disabled);
    expect(checks().map((c) => c.checked)).toEqual([true, false]);
    expect(checks()[0].disabled).toBe(false);
    expect(messages()[0]).toMatch(/成功 1 个.*失败 1 个.*A-01.*示例失败/);
    button('添加所选', dialog()).click();
    await finish();
    await wait(() => !dialog());
    expect(api.addAiConfig.mock.calls.map(([d]) => d.modelName)).toEqual(['A-01', 'A-02', 'A-01']);
  });

  it('只读用户不能拉取', async () => {
    user.permissions = ['smartdock:ai:list'];
    await mount();
    expect(button('拉取模型').disabled).toBe(true);
    expect(api.probeAiModels).not.toHaveBeenCalled();
  });

  it.each(['solo', 'shared'])('%s 的非负责人只读取可用模型', async (mode) => {
    deployment.mode = mode;
    app = createApp({ render: () => h(ModelSettingsPanel, { tenantId: tenant.value }) });
    app.use(ElementPlus).mount(document.body.appendChild(document.createElement('div')));
    await wait(() => !!document.querySelector('.msp-ro'));
    expect(api.listAvailableAiModels).toHaveBeenCalledTimes(1);
    expect(api.listAiConfig).not.toHaveBeenCalled();
    expect(document.querySelector('.msp-vendor')).toBeNull();
  });

  it.each(['恢复前成功', '恢复后成功', '恢复前失败', '恢复后失败'])('权限恢复后重开同一厂商，不能重复提交已发的型号 · %s', async (order) => {
    await start();
    user.permissions = ['smartdock:ai:list'];
    await wait(() => !dialog());
    const ok = order.endsWith('成功');
    if (order.startsWith('恢复前')) await finish(ok);
    user.permissions = ['*:*:*'];
    await nextTick();
    await open();
    if (order.startsWith('恢复后')) {
      expect.soft(checks()[0].disabled).toBe(true);
      await finish(ok);
    }
    expect(messages()).toEqual([]);
    button('全选可添加', dialog()).click();
    await nextTick();
    expect(checks().map((c) => c.checked)).toEqual([!ok, true]);
    button('添加所选', dialog()).click();
    await finish();
    if (!ok) await finish();
    expect(api.addAiConfig.mock.calls.map(([d]) => d.modelName)).toEqual(ok ? ['A-01', 'A-02'] : ['A-01', 'A-01', 'A-02']);
  });

  it('提交前失权不能新增，权限恢复可重新拉取', async () => {
    await mount();
    await open();
    button('全选可添加', dialog()).click();
    await nextTick();
    const submit = button('添加所选', dialog());
    user.permissions = ['smartdock:ai:list'];
    submit.click();
    expect(api.addAiConfig).not.toHaveBeenCalled();
    await wait(() => !dialog());
    user.permissions = ['smartdock:ai:add', 'smartdock:ai:edit'];
    await nextTick();
    await open();
    expect(checks().some((c) => c.checked)).toBe(false);
    button('全选可添加', dialog()).click();
    await nextTick();
    button('添加所选', dialog()).click();
    expect(api.addAiConfig).toHaveBeenCalledTimes(1);
    await finish();
    await finish();
  });

  it.each(['换单位', '换账号', '权限收回', '仅剩编辑权限', '退出设置', '换回原单位'])('%s 后，迟到的结果不再派发、提示或刷列表', async (mode) => {
    await start();
    if (mode === '换账号') user.userId = 'another';
    if (mode === '权限收回') user.permissions = ['smartdock:ai:list'];
    if (mode === '仅剩编辑权限') user.permissions = ['smartdock:ai:edit'];
    if (mode === '退出设置') {
      app!.unmount();
      app = undefined;
    }
    if (mode === '换单位' || mode === '换回原单位') {
      tenant.value = 'unit-B';
      await wait(() => api.listAiConfig.mock.calls.some(([q]) => q.tenantId === 'unit-B'));
      if (mode === '换回原单位') {
        tenant.value = 'unit-A';
        await wait(() => api.listAiConfig.mock.calls.length === 3);
      }
    }
    await nextTick();
    const calls = api.listAiConfig.mock.calls.length;
    await finish(mode !== '换账号');
    expect(api.addAiConfig).toHaveBeenCalledTimes(1);
    expect(api.addAiConfig.mock.calls[0][0]).toMatchObject({ tenantId: 'unit-A', provider: 'A', modelName: 'A-01' });
    expect(messages()).toEqual([]);
    expect(api.listAiConfig).toHaveBeenCalledTimes(calls);
    await wait(() => !dialog());
  });

  it('A 拉取结果迟到不能覆盖 B，免费项仍稳定排在前面', async () => {
    let release!: (data: { data: AiModelVO[] }) => void;
    api.probeAiModels.mockReturnValueOnce(
      new Promise((resolve) => {
        release = resolve;
      })
    );
    api.probeAiModels.mockResolvedValueOnce({ data: [{ modelId: 'B-01' }, { modelId: 'B-03', free: true }, { modelId: 'B-02', free: true }] });
    await mount();
    button('拉取模型').click();
    await wait(() => !!dialog());
    dialog()!.querySelector<HTMLButtonElement>('.el-dialog__headerbtn')!.click();
    await wait(() => !dialog());
    await open('B');
    release({ data: [{ modelId: 'A-01' }] });
    await new Promise<void>((resolve) => setTimeout(resolve, 0));
    expect([...dialog()!.querySelectorAll('.msp-pull-name')].map(text)).toEqual(['B-03', 'B-02', 'B-01']);
  });
});
