import { describe, expect, it, vi } from 'vitest';
import { SLOT_PREVIEW, TASK_SLOT, fillTaskName, pickOwnTaskName } from './demoTask';

// node 环境无 window：真 request 模块一加载就报错，这里只挡模块加载（用例都自己注入接口桩）
vi.mock('@/api/smartdock/assistant', () => ({ mentionTasks: async () => ({ data: [] }) }));

/** 接口桩：演示模块不碰网络（mentionTasks 的 body 形态 = { data: [...] }，与 Composer 同款取法） */
const apiReturning = (rows: unknown) => async () => ({ data: rows });

describe('demoTask 演示「@点名任务问」现填任务名（查漏板 G9 回修：不依赖固定任务名）', () => {
  it('占位符在每一步里都换成任务名；没有占位符的步骤原样返回', () => {
    const steps = [`@${TASK_SLOT} 这个任务现在的整体提交情况怎么样？`, '它和填表类任务比，管起来有什么不一样？'];
    const out = fillTaskName(steps, '办公用品需求填报');
    expect(out[0]).toBe('@办公用品需求填报 这个任务现在的整体提交情况怎么样？');
    expect(out[1]).toBe(steps[1]);
    expect(out).not.toBe(steps); // 返回新数组，不改剧本原件
  });

  it('一条任务名都没有（预览用）：占位符换成显示词，不留花括号', () => {
    expect(fillTaskName([`@${TASK_SLOT} 现在怎么样？`], SLOT_PREVIEW)[0]).toBe('@你的一条任务 现在怎么样？');
  });

  it('取第一条有名字的任务（与 @ 选择器同源）', async () => {
    const api = apiReturning([
      { missionId: '1', missionName: '   ', relation: 'own' },
      { missionId: '2', missionName: ' 客户回访登记 ', relation: 'own' }
    ]);
    await expect(pickOwnTaskName(api as never)).resolves.toBe('客户回访登记');
  });

  it('一条任务都没有 → null（调用方提示先建一条，不发消息）', async () => {
    await expect(pickOwnTaskName(apiReturning([]) as never)).resolves.toBeNull();
    await expect(pickOwnTaskName(apiReturning(undefined) as never)).resolves.toBeNull();
  });

  it('接口挂了 → null，不抛（点演示不该弹一堆红）', async () => {
    const boom = async () => {
      throw new Error('network');
    };
    await expect(pickOwnTaskName(boom as never)).resolves.toBeNull();
  });
});
