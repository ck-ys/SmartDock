import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import {
  deriveSandboxStatusFromLegacy,
  memberStatusView,
  normalizeSandboxStatus,
  resolveSandboxViewer,
  resolveTrialErrorMessage,
  sandboxStatusView,
  shouldPollTrialMetrics,
  trialBlockedReasonFromStatus,
  trialExitText,
  trialResultView,
  TRIAL_POLL_INTERVAL_MS
} from './sandboxRuntime';
import type { SandboxStatusVo, SandboxTrialRunVo } from '@/api/smartdock/assistant/runtime';

const HERE = path.dirname(fileURLToPath(import.meta.url));

/** 契约 §1-A 的四个新接口：状态 / 试跑 / 最近试跑 / 成员三态摘要 */
describe('沙箱五态状态归一与降级推导（§1-A）', () => {
  it('normalizeSandboxStatus 保留契约字段，非法/缺字段有安全兜底', () => {
    for (const state of ['NOT_CONFIGURED', 'DISABLED', 'IDLE', 'RUNNING', 'ABNORMAL'] as const) {
      expect(normalizeSandboxStatus({ state })?.state).toBe(state);
    }
    const raw = {
      state: 'IDLE',
      stateText: '可用·空闲',
      configured: true,
      enabled: true,
      ready: true,
      lastCheckAt: 1765970000000,
      reasonCategory: 'NONE',
      reasonText: '一切就绪'
    };
    expect(normalizeSandboxStatus(raw)).toEqual(raw);
    expect(normalizeSandboxStatus({ data: raw })).toEqual(raw);
    expect(normalizeSandboxStatus({ state: 'WEIRD' })?.state).toBe('ABNORMAL');
    expect(normalizeSandboxStatus(null)).toBeNull();
    expect(normalizeSandboxStatus('nope')).toBeNull();
  });

  it('降级推导按契约优先级：未配置 > 未开启 > 运行中 > 空闲 > 异常', () => {
    const notConfigured = deriveSandboxStatusFromLegacy(
      { enabled: false, ready: false, statusText: '未开启' },
      { configured: false, available: false, items: [] }
    );
    expect(notConfigured.state).toBe('NOT_CONFIGURED');
    expect(notConfigured.stateText).toBe('未配置沙箱服务');
    expect(notConfigured.reasonCategory).toBe('NOT_CONFIGURED');
    expect(notConfigured.configured).toBe(false);

    const disabled = deriveSandboxStatusFromLegacy(
      { enabled: false, ready: false, statusText: '没打开' },
      { configured: true, available: true, items: [] }
    );
    expect(disabled).toMatchObject({ state: 'DISABLED', stateText: '未开启', reasonCategory: 'SWITCH_OFF', enabled: false });

    const running = deriveSandboxStatusFromLegacy(
      { enabled: true, ready: true, statusText: '可用' },
      { configured: true, available: true, items: [{ sandboxId: 'trial-1', kind: 'trial' }] }
    );
    expect(running).toMatchObject({ state: 'RUNNING', stateText: '运行中', reasonCategory: 'NONE' });

    const idle = deriveSandboxStatusFromLegacy(
      { enabled: true, ready: true, statusText: '可用', lastCheckAt: 1765970000000 },
      { configured: true, available: true, items: [] }
    );
    expect(idle).toMatchObject({
      state: 'IDLE',
      stateText: '可用·空闲',
      enabled: true,
      ready: true,
      lastCheckAt: 1765970000000,
      reasonCategory: 'NONE'
    });

    const abnormal = deriveSandboxStatusFromLegacy(
      { enabled: true, ready: false, statusText: '沙箱服务探针不通' },
      { configured: true, available: true, items: [] }
    );
    expect(abnormal.state).toBe('ABNORMAL');
    expect(abnormal.stateText).toBe('异常');
    expect(abnormal.reasonCategory).toBe('PROBE_FAILED');
    expect(abnormal.reasonText).toContain('沙箱服务探针不通');
  });

  it('状态视图给出五态语气与空闲/运行解释文案，NOT_CONFIGURED 与 RUNNING 也各自可读', () => {
    const notConfigured = sandboxStatusView({ state: 'NOT_CONFIGURED' } as SandboxStatusVo);
    expect(notConfigured.state).toBe('NOT_CONFIGURED');
    expect(notConfigured.tone).toBe('muted');
    expect(notConfigured.stateText).toBe('未配置沙箱服务');
    expect(notConfigured.reasonText).toContain('沙箱服务');
    expect(notConfigured.idleExplain).toBe('');

    const idle = sandboxStatusView({
      state: 'IDLE',
      stateText: '可用·空闲',
      configured: true,
      enabled: true,
      ready: true,
      lastCheckAt: 1765970000000,
      reasonCategory: 'NONE',
      reasonText: '一切就绪'
    });
    expect(idle.state).toBe('IDLE');
    expect(idle.tone).toBe('ok');
    expect(idle.stateText).toBe('可用·空闲');
    expect(idle.idleExplain).toContain('当前没有任务在跑');
    expect(idle.idleExplain).toContain('临时创建');
    expect(idle.lastCheckText).toBeTruthy();

    const disabled = sandboxStatusView({
      state: 'DISABLED',
      stateText: '',
      configured: true,
      enabled: false,
      ready: false,
      lastCheckAt: null,
      reasonCategory: 'SWITCH_OFF',
      reasonText: ''
    });
    expect(disabled.stateText).toBe('未开启');
    expect(disabled.lastCheckText).toBe('尚未检测');

    const abnormal = sandboxStatusView({
      state: 'ABNORMAL',
      stateText: '',
      configured: true,
      enabled: true,
      ready: false,
      lastCheckAt: null,
      reasonCategory: 'PROBE_FAILED',
      reasonText: '探针超时'
    });
    expect(abnormal.tone).toBe('bad');
    expect(abnormal.reasonText).toContain('探针超时');

    const running = sandboxStatusView({ state: 'RUNNING' } as SandboxStatusVo);
    expect(running.state).toBe('RUNNING');
    expect(running.stateText).toBe('运行中');
    expect(running.tone).toBe('info');
    expect(running.idleExplain).toContain('有沙箱正在运行');
  });
});

describe('成员只读三态摘要与查看者分档（Q7-1）', () => {
  it('成员三态 READY / NOT_READY / ABNORMAL 都有标题与说明；拿不到显示「由管理员管理」', () => {
    const ready = memberStatusView({
      state: 'READY',
      canRunScripts: true,
      reasonCategory: 'NONE',
      title: '运行环境可用',
      message: '现在可以运行脚本'
    });
    expect(ready.tone).toBe('ok');
    expect(ready.stateText).toBe('可用');
    expect(ready.message).toContain('现在可以运行脚本');

    const notReady = memberStatusView({
      state: 'NOT_READY',
      canRunScripts: false,
      reasonCategory: 'DISABLED',
      title: '运行环境未开启',
      message: '这项需要运行环境；管理员开启后可以运行脚本'
    });
    expect(notReady.tone).toBe('muted');
    expect(notReady.stateText).toBe('未开启');

    const abnormal = memberStatusView({
      state: 'ABNORMAL',
      canRunScripts: false,
      reasonCategory: 'PROBE_FAILED',
      title: '运行环境异常',
      message: '请管理员查看运行检测'
    });
    expect(abnormal.tone).toBe('bad');
    expect(abnormal.stateText).toBe('异常');

    const fallback = memberStatusView(null);
    expect(fallback.title).toBe('由管理员管理');
    expect(fallback.tone).toBe('muted');
    expect(fallback.message).toContain('管理员');
  });

  it('查看者分档：edit→admin，readonly→readonly，hidden→member', () => {
    expect(resolveSandboxViewer('edit')).toBe('admin');
    expect(resolveSandboxViewer('readonly')).toBe('readonly');
    expect(resolveSandboxViewer('hidden')).toBe('member');
  });
});

describe('试跑提示与轮询（§1-A）', () => {
  const baseTrial: SandboxTrialRunVo = {
    trialId: 'trial-1',
    ok: true,
    exitCode: 0,
    timedOut: false,
    startedAt: 1765970000000,
    durationMs: 5120,
    message: '试跑通过：沙箱在 5.1 秒内跑完并已自动销毁（退出码 0）',
    error: null,
    peakCpuPercent: 12.5,
    peakMemoryUsedInMiB: 421,
    diskUsedMiB: 0.3,
    diskLimitMiB: 1024,
    route: 'sandbox',
    destroyed: true
  };

  it('非 IDLE 状态给出试跑前置拦截原因；IDLE 可试跑', () => {
    const status = (state: SandboxStatusVo['state'], extra: Partial<SandboxStatusVo> = {}): SandboxStatusVo => ({
      state,
      stateText: '',
      configured: state !== 'NOT_CONFIGURED',
      enabled: state !== 'DISABLED' && state !== 'NOT_CONFIGURED',
      ready: state === 'IDLE',
      lastCheckAt: null,
      reasonCategory: 'NONE',
      reasonText: '',
      ...extra
    });
    expect(trialBlockedReasonFromStatus(null)).toBe('');
    expect(trialBlockedReasonFromStatus(status('IDLE'))).toBe('');
    expect(trialBlockedReasonFromStatus(status('NOT_CONFIGURED'))).toContain('未配置');
    expect(trialBlockedReasonFromStatus(status('DISABLED'))).toContain('未开启');
    expect(trialBlockedReasonFromStatus(status('ABNORMAL', { reasonText: '探针失败' }))).toContain('探针失败');
    expect(trialBlockedReasonFromStatus(status('RUNNING'))).toContain('正在运行');
  });

  it('试跑结果视图区分通过 / 失败 / 超时，退出码与耗时格式可读', () => {
    const ok = trialResultView(baseTrial);
    expect(ok.tone).toBe('ok');
    expect(ok.title).toBe('试跑通过');
    expect(ok.detail).toContain('5.1 秒');
    expect(trialExitText(baseTrial)).toBe('退出码 0');
    expect(trialExitText({ ...baseTrial, exitCode: null })).toBe('无退出码');

    const failed = trialResultView({ ...baseTrial, ok: false, exitCode: 1, message: '', error: '脚本退出码 1' });
    expect(failed.tone).toBe('bad');
    expect(failed.title).toBe('试跑失败');
    expect(failed.detail).toContain('脚本退出码 1');

    const timeout = trialResultView({ ...baseTrial, ok: false, timedOut: true, error: null, message: '' });
    expect(timeout.title).toBe('试跑超时');
  });

  it('试跑错误提取兼容 Error / 字符串 / 接口对象', () => {
    expect(resolveTrialErrorMessage(new Error('试跑太频繁：请 30 秒后再试'))).toContain('30 秒');
    expect(resolveTrialErrorMessage('已有一次试跑在进行中，请稍候')).toContain('进行中');
    expect(resolveTrialErrorMessage({ msg: '沙箱服务未配置' })).toContain('沙箱服务未配置');
    expect(resolveTrialErrorMessage(null)).toBe('试跑失败，请稍后重试');
  });

  it('运行中才轮询指标（1 秒一次）；页面隐藏或失焦暂停', () => {
    expect(TRIAL_POLL_INTERVAL_MS).toBe(1000);
    expect(shouldPollTrialMetrics({ active: true, hidden: false, focused: true })).toBe(true);
    expect(shouldPollTrialMetrics({ active: false, hidden: false, focused: true })).toBe(false);
    expect(shouldPollTrialMetrics({ active: true, hidden: true, focused: true })).toBe(false);
    expect(shouldPollTrialMetrics({ active: true, hidden: false, focused: false })).toBe(false);
  });
});

describe('API 模块钉住 §1-A 新接口路径与导出', () => {
  it('新增四个封装函数、请求方法与字段在 runtime.ts 里', () => {
    const api = fs.readFileSync(path.join(HERE, '../../../../api/smartdock/assistant/runtime.ts'), 'utf8');
    expect(api).toContain("url: '/assistant/runtime/sandbox/status'");
    expect(api).toContain("url: '/assistant/runtime/sandbox/trial'");
    expect(api).toContain("url: '/assistant/runtime/sandbox/trial/recent'");
    expect(api).toContain("url: '/assistant/runtime/sandbox/member-status'");
    for (const fn of [
      'export function getSandboxStatus',
      'export function runSandboxTrial',
      'export function getSandboxTrialRecent',
      'export function getSandboxMemberStatus'
    ]) {
      expect(api).toContain(fn);
    }
    for (const field of [
      'stateText',
      'configured',
      'enabled',
      'ready',
      'lastCheckAt',
      'reasonCategory',
      'reasonText',
      'trialId',
      'exitCode',
      'timedOut',
      'durationMs',
      'peakCpuPercent',
      'peakMemoryUsedInMiB',
      'diskUsedMiB',
      'diskLimitMiB',
      'destroyed',
      'canRunScripts'
    ]) {
      expect(api).toContain(field);
    }
    // 保持现有导出不破坏
    for (const fn of ['getRuntime', 'toggleRuntime', 'checkRuntime', 'getSandboxConfig', 'saveSandboxConfig', 'getSandboxMetrics']) {
      expect(api).toContain(`export function ${fn}`);
    }
  });
});
