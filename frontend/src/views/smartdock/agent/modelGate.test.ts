/**
 * 没接入模型时的进门引导（平台转向 STEP 3；计划 §4.6「没配模型时聊天页空状态引导，
 * 不挡着进后台，不出现空白输入框」）。
 *
 * 现状：/assistant/status 早就下发 modelConfigured，但只有悬浮球和旧首页在用；工作台进门页
 * 不看它——新单位（provisioning 建出来就是没模型的）看到的是一个发不出去的空输入框。
 */
import { describe, expect, it } from 'vitest';
import {
  canConfigureModels,
  modelGateOf,
  noModelActions,
  NO_MODEL_STEPS,
  NO_MODEL_SUB,
  NO_MODEL_THREAD_SUB,
  NO_MODEL_TITLE,
  routeReachable
} from './modelGate';

const NOT_FOUND = '/:pathMatch(.*)*';

describe('文案', () => {
  it('会话页的说明：说清「现在不能聊」和「记录还在」，并指路接入', () => {
    expect(NO_MODEL_THREAD_SUB).toBe('接好之后才能继续对话；之前的记录照常可看。');
    expect(NO_MODEL_THREAD_SUB).not.toContain('租户');
  });
});

describe('modelGateOf · 状态怎么归类', () => {
  it('状态没读出来 = unknown（不能把「不知道」说成「没模型」）', () => {
    expect(modelGateOf(null)).toBe('unknown');
    expect(modelGateOf(undefined)).toBe('unknown');
    expect(modelGateOf({})).toBe('unknown');
  });
  it('助手开着但没配模型 = no-model（新单位的常态）', () => {
    expect(modelGateOf({ enabled: true, modelConfigured: false })).toBe('no-model');
  });
  it('enabled 在、modelConfigured 缺失或非布尔 = unknown（探测失败不能冒充「没模型」）', () => {
    expect(modelGateOf({ enabled: true })).toBe('unknown');
    expect(modelGateOf({ enabled: true, modelConfigured: null })).toBe('unknown');
  });
  it('助手被管理员整体关了 = assistant-off（那是另一回事，不是「没模型」）', () => {
    expect(modelGateOf({ enabled: false, modelConfigured: false })).toBe('assistant-off');
  });
  it('配好了 = ready', () => {
    expect(modelGateOf({ enabled: true, modelConfigured: true })).toBe('ready');
  });
});

describe('noModelActions · 引导页给谁什么按钮', () => {
  it('能进「模型设置」的人：主按钮去接入（同壳模型设置节）', () => {
    expect(noModelActions({ canConfigure: true, canEnterBackend: false })).toEqual({
      primary: 'configure',
      hint: '大约两分钟：选厂商 → 填钥匙 → 拉取或添加模型。'
    });
  });  it('成员进不了配置页、但能进企业后台：主按钮换成进后台', () => {
    expect(noModelActions({ canConfigure: false, canEnterBackend: true })).toEqual({
      primary: 'backend',
      hint: '由 owner 在「模型设置」里接入模型；接好后点「我已配好」。'
    });
  });
  it('两样都不行：没有主按钮，只留说明（不摆一个点不动的按钮）', () => {
    expect(noModelActions({ canConfigure: false, canEnterBackend: false })).toEqual({
      primary: null,
      hint: '由 owner 在「模型设置」里接入模型；接好后点「我已配好」。'
    });
  });
});

describe('canConfigureModels · 能不能自己接模型（与后端写权限同判据）', () => {
  it('超管通配 / 模型新增 / 模型编辑，任一即可', () => {
    expect(canConfigureModels(['*:*:*'])).toBe(true);
    expect(canConfigureModels(['smartdock:ai:add'])).toBe(true);
    expect(canConfigureModels(['smartdock:ai:edit'])).toBe(true);
  });
  it('只读 / 无关权限 / 空表都不行（引导页只给只读说明，不摆点了 403 的按钮）', () => {
    expect(canConfigureModels(['smartdock:ai:list'])).toBe(false);
    expect(canConfigureModels(['agentws:workspace:use'])).toBe(false);
    expect(canConfigureModels([])).toBe(false);
    expect(canConfigureModels(null)).toBe(false);
  });
});

describe('文案', () => {
  it('标题与落地页同一句话的三步', () => {
    expect(NO_MODEL_TITLE).toBe('还没接入模型');
    expect(NO_MODEL_STEPS).toEqual(['负责人建好账号', '接一个模型', '回来开始对话']);
    expect(NO_MODEL_SUB).toContain('接一个模型');
  });
});

describe('routeReachable · 这个人到不到得了这个地址（旧后台页面按菜单权限）', () => {
  it('解析出正常叶子 = 到得了', () => {
    expect(routeReachable({ matched: [{ path: '/tenant' }, { path: '/tenant/ai-config' }], name: 'Tenant' }, NOT_FOUND)).toBe(true);
  });
  it('落到 404 兜底 / 名字是 NotFound / 什么都没解析出 = 到不了', () => {
    expect(routeReachable({ matched: [{ path: NOT_FOUND }], name: 'NotFound' }, NOT_FOUND)).toBe(false);
    expect(routeReachable({ matched: [{ path: '/x' }], name: 'NotFoundX' }, NOT_FOUND)).toBe(false);
    expect(routeReachable({ matched: [] }, NOT_FOUND)).toBe(false);
    expect(routeReachable(null, NOT_FOUND)).toBe(false);
  });
});
