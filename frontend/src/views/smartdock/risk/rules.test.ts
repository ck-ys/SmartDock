// @vitest-environment jsdom
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { createApp, nextTick } from 'vue';
import ElementPlus, { ElMessage } from 'element-plus';
import Rules from './rules.vue';

const { listRules, updateRule } = vi.hoisted(() => ({ listRules: vi.fn(), updateRule: vi.fn() }));
vi.mock('@/api/smartdock/risk', () => ({ listRules, updateRule }));
vi.mock('@/components/OperationsPageHeader/index.vue', () => ({ default: { render: () => null } }));

const sample = (ruleId: number, weight: number) => ({
  ruleId,
  weight,
  enabled: '1',
  ruleScope: 'EVENT',
  eventType: `TYPE_${ruleId}`,
  windowMinutes: 60,
  thresholdL1: 5,
  thresholdL2: 15,
  thresholdL3: 30,
  thresholdL4: 50
});
const card = (i: number) => document.querySelectorAll('.rule-card')[i];
const weight = (i: number) => card(i).querySelector('input')!;
async function edit(i: number, value: string) {
  const field = weight(i);
  field.value = value;
  field.dispatchEvent(new Event('input'));
  field.dispatchEvent(new Event('change'));
  await nextTick();
}
const save = (i: number) => card(i).querySelector<HTMLButtonElement>('.rule-card__actions button')!.click();
const settle = () => new Promise((resolve) => setTimeout(resolve, 0));
let unmount: () => void;
const errorHandler = vi.fn();
let reply: (data: { code: number; msg?: string }) => void;

beforeEach(async () => {
  vi.stubGlobal('innerWidth', 390);
  vi.stubGlobal(
    'ResizeObserver',
    class {
      observe() {}
      unobserve() {}
      disconnect() {}
    }
  );
  vi.spyOn(ElMessage, 'success').mockReturnValue({ close: vi.fn() });
  vi.spyOn(ElMessage, 'error').mockReturnValue({ close: vi.fn() });
  listRules.mockImplementation(async () => ({ code: 200, data: [sample(11, 2), sample(22, 5)] }));
  updateRule.mockImplementation(
    () =>
      new Promise((resolve) => {
        reply = resolve;
      })
  );
  const app = createApp(Rules).use(ElementPlus).directive('hasPermi', {});
  app.config.errorHandler = errorHandler;
  unmount = () => app.unmount();
  app.mount(document.body.appendChild(document.createElement('div')));
  await settle();
  expect(document.querySelectorAll('.rule-card')).toHaveLength(2);
  await edit(0, '3');
  await edit(1, '6');
  expect(document.querySelectorAll('.dirty-dot')).toHaveLength(2);
});

afterEach(() => {
  unmount();
  document.body.replaceChildren();
  vi.restoreAllMocks();
  vi.clearAllMocks();
  vi.unstubAllGlobals();
});

it.each([0, 1])('保存第 %i 行不覆盖另一行', async (i) => {
  save(i);
  reply({ code: 200 });
  await settle();
  expect([weight(0).value, weight(1).value]).toEqual(['3', '6']);
  expect(card(i).querySelector('.dirty-dot')).toBeNull();
  expect(card(1 - i).querySelector('.dirty-dot')).toBeTruthy();
  expect(listRules).toHaveBeenCalledTimes(1);
  expect(ElMessage.success).toHaveBeenCalledWith('本行已保存，另有 1 行未保存');
});

it('请求发出后的输入仍是草稿，改回提交值才清除标记', async () => {
  save(0);
  await edit(0, '8');
  reply({ code: 200 });
  await settle();
  expect(weight(0).value).toBe('8');
  expect(updateRule).toHaveBeenCalledWith(sample(11, 3));
  expect(document.querySelectorAll('.dirty-dot')).toHaveLength(2);
  await edit(0, '3');
  expect(card(0).querySelector('.dirty-dot')).toBeNull();
});

it.each([0, 1])('拦截器报错后第 %i 行仍可重试，不重复提示或抛到页面', async (i) => {
  updateRule.mockRejectedValueOnce(new Error('保存失败'));
  save(i);
  await settle();
  expect(errorHandler).not.toHaveBeenCalled();
  expect(ElMessage.error).not.toHaveBeenCalled();
  expect(document.querySelectorAll('.dirty-dot')).toHaveLength(2);
  save(i);
  expect(updateRule).toHaveBeenCalledTimes(2);
  reply({ code: 200 });
  await settle();
  expect(card(i).querySelector('.dirty-dot')).toBeNull();
});

it('保存失败不更新任一行的基准值', async () => {
  save(1);
  reply({ code: 500, msg: '保存失败' });
  await settle();
  expect(ElMessage.error).toHaveBeenCalledWith('保存失败');
  expect(document.querySelectorAll('.dirty-dot')).toHaveLength(2);
  await edit(1, '5');
  expect(card(1).querySelector('.dirty-dot')).toBeNull();
});
