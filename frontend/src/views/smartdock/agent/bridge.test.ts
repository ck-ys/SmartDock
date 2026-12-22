import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import {
  expertInConversation,
  registerNewTaskRunner,
  resetExpertBridge,
  runNewTask,
  selectExpert,
  selectedExpert,
  setExpertInConversation,
  setPendingExpert,
  takePendingExpert,
  toExpertPick
} from './bridge';

/**
 * 工单 C：工作台 ↔ 专家页预填通道（内存单例）纯逻辑测试。
 * 首条消息是否带 expertId 的逻辑嵌在 AssistantWorkspace.onSend 内部，无导出，需重构才可测（见报告）。
 */

beforeEach(() => {
  resetExpertBridge();
});

afterEach(() => {
  vi.restoreAllMocks();
  resetExpertBridge();
});

describe('bridge · 专家预填通道', () => {
  it('toExpertPick 只带 id / name / color，缺色补 null', () => {
    expect(toExpertPick({ id: 7, name: '合同审阅', color: '#e5484d' })).toEqual({ id: 7, name: '合同审阅', color: '#e5484d' });
    expect(toExpertPick({ id: 8, name: '无颜色', color: null })).toEqual({ id: 8, name: '无颜色', color: null });
    expect(toExpertPick({ id: 9, name: '缺字段', color: undefined as unknown as string | null })).toEqual({
      id: 9,
      name: '缺字段',
      color: null
    });
  });

  it('setPendingExpert → takePendingExpert 只取一次（取走即清空），存入的是副本', () => {
    const pick = { id: 1, name: '甲', color: '#2f5fd0' };
    setPendingExpert(pick);
    pick.name = '被改掉';
    expect(takePendingExpert()).toEqual({ id: 1, name: '甲', color: '#2f5fd0' });
    expect(takePendingExpert()).toBeNull();
  });

  it('预填超过 5 分钟过期；刚好 5 分钟仍可取', () => {
    let now = 1_000_000;
    vi.spyOn(Date, 'now').mockImplementation(() => now);
    setPendingExpert({ id: 1, name: '甲', color: null });
    now += 5 * 60_000;
    expect(takePendingExpert()?.id).toBe(1);
    setPendingExpert({ id: 2, name: '乙', color: null });
    now += 5 * 60_000 + 1;
    expect(takePendingExpert()).toBeNull();
  });

  it('selectExpert 存副本（外部改原对象不影响已选）且传 null 清空；setExpertInConversation 切换会话标志', () => {
    const pick = { id: 3, name: '丙', color: '#000000' };
    selectExpert(pick);
    pick.name = '外部改名';
    expect(selectedExpert.value).toEqual({ id: 3, name: '丙', color: '#000000' });
    setExpertInConversation(true);
    expect(expertInConversation.value).toBe(true);
    selectExpert(null);
    expect(selectedExpert.value).toBeNull();
  });
});

describe('bridge · 新任务回调 runNewTask', () => {
  it('多个回调按注册逆序执行，第一个返回 true 就停', async () => {
    const calls: string[] = [];
    registerNewTaskRunner(async () => {
      calls.push('first');
      return true;
    });
    registerNewTaskRunner(async () => {
      calls.push('second');
      return true;
    });
    expect(await runNewTask()).toBe(true);
    expect(calls).toEqual(['second']);
  });

  it('回调返回 false 或抛错都继续试下一个，全失败返回 false', async () => {
    const runnerA = vi.fn(async () => false);
    const runnerB = vi.fn(async () => {
      throw new Error('boom');
    });
    const runnerC = vi.fn(async () => true);
    registerNewTaskRunner(runnerC);
    registerNewTaskRunner(runnerB);
    registerNewTaskRunner(runnerA);
    expect(await runNewTask()).toBe(true);
    expect(runnerA).toHaveBeenCalledTimes(1);
    expect(runnerB).toHaveBeenCalledTimes(1);
    expect(runnerC).toHaveBeenCalledTimes(1);

    resetExpertBridge();
    const failA = vi.fn(async () => false);
    const failB = vi.fn(async () => {
      throw new Error('boom');
    });
    registerNewTaskRunner(failB);
    registerNewTaskRunner(failA);
    expect(await runNewTask()).toBe(false);
    expect(failA).toHaveBeenCalledTimes(1);
    expect(failB).toHaveBeenCalledTimes(1);
  });

  it('注销函数只移除自己注册的回调', async () => {
    const keep = vi.fn(async () => false);
    const gone = vi.fn(async () => true);
    registerNewTaskRunner(keep);
    const off = registerNewTaskRunner(gone);
    off();
    expect(await runNewTask()).toBe(false);
    expect(keep).toHaveBeenCalledTimes(1);
    expect(gone).not.toHaveBeenCalled();
  });

  it('resetExpertBridge 清空预填 / 选中 / 会话标志 / 新任务回调', async () => {
    setPendingExpert({ id: 1, name: '甲', color: null });
    selectExpert({ id: 1, name: '甲', color: null });
    setExpertInConversation(true);
    const runner = vi.fn(async () => true);
    registerNewTaskRunner(runner);
    resetExpertBridge();
    expect(takePendingExpert()).toBeNull();
    expect(selectedExpert.value).toBeNull();
    expect(expertInConversation.value).toBe(false);
    expect(await runNewTask()).toBe(false);
    expect(runner).not.toHaveBeenCalled();
  });
});
