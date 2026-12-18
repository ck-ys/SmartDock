import { describe, expect, it } from 'vitest';
import { runtimeStatusOverview } from './runtimeStatusOverview';
import type { RuntimeVo, SandboxStatusVo } from '@/api/smartdock/assistant/runtime';

/**
 * 企业后台「运行与存储」顶部健康概览双来源（大批次 2 · B2-FE-RUNTIME · Q4-1 / Q5-1）。
 * 优先新状态接口五态；新接口失败 / 未就绪时降级用 RuntimeVo 推导；不造假状态。
 */
const hardening = [
  { key: 'sandbox-net', label: '小房间不联网', ok: false, detail: '多出 eth0', measured: true },
  { key: 'sandbox-readonly', label: '根目录只读', ok: false, detail: '根目录可写', measured: true },
  { key: 'sandbox-uid', label: '非 root', ok: true, detail: 'uid=1000', measured: true },
  { key: 'sandbox-memory', label: '内存上限', ok: true, detail: '512MiB', measured: true }
];

const rt = (over: Partial<RuntimeVo> = {}): RuntimeVo =>
  ({
    enabled: true,
    ready: true,
    status: 'READY',
    statusText: '运行正常',
    lastCheckAt: 1765970000000,
    runId: 'run-1',
    steps: [],
    hint: null,
    hintKind: null,
    hintLines: null,
    installs: [],
    docsHint: '',
    hardening,
    ...over
  }) as RuntimeVo;

const status = (state: SandboxStatusVo['state'], over: Partial<SandboxStatusVo> = {}): SandboxStatusVo => ({
  state,
  stateText: {
    NOT_CONFIGURED: '未配置沙箱服务',
    DISABLED: '未开启',
    IDLE: '可用·空闲',
    RUNNING: '运行中',
    ABNORMAL: '异常'
  }[state],
  configured: state !== 'NOT_CONFIGURED',
  enabled: state !== 'NOT_CONFIGURED' && state !== 'DISABLED',
  ready: state === 'IDLE',
  lastCheckAt: 1765970000000,
  reasonCategory: state === 'ABNORMAL' ? 'PROBE_FAILED' : 'NONE',
  reasonText: `原因：${state}`,
  ...over
});

describe('运行健康概览：新状态接口五态优先（Q4-1 / Q5-1）', () => {
  it('五态各自映射语气、标题、原因与最近检测时间；旧检测数据也赢不了新状态', () => {
    const expected: Array<[SandboxStatusVo['state'], string, string]> = [
      ['NOT_CONFIGURED', 'muted', '未配置沙箱服务'],
      ['DISABLED', 'muted', '未开启'],
      ['IDLE', 'ok', '可用·空闲'],
      ['RUNNING', 'info', '运行中'],
      ['ABNORMAL', 'bad', '异常']
    ];
    for (const [state, tone, headline] of expected) {
      const ov = runtimeStatusOverview({
        status: status(state),
        runtime: rt({ ready: true, enabled: true }),
        loading: false,
        error: false
      });
      expect(ov.source).toBe('status');
      expect(ov.state).toBe(state);
      expect(ov.tone).toBe(tone);
      expect(ov.headline).toBe(headline);
      expect(ov.summary).toBe(`原因：${state}`);
      expect(ov.lastCheckText).toMatch(/\d{4}-\d{2}-\d{2} \d{2}:\d{2}/);
      expect(ov.fallbackNote).toBe('');
    }
  });

  it('用新状态时加固计数仍来自检测结果且已知限制分离', () => {
    const ov = runtimeStatusOverview({ status: status('IDLE'), runtime: rt() });
    expect(ov.passedCount).toBe(2);
    expect(ov.knownCount).toBe(2);
    expect(ov.pendingCount).toBe(0);
    expect(ov.totalCount).toBe(4);
    expect(ov.countsText).toContain('已通过 2');
    expect(ov.countsText).toContain('已知限制 2');
  });

  it('新状态缺字段用契约兜底、非法 state 不冒充状态而走降级', () => {
    const minimal = runtimeStatusOverview({
      status: { state: 'IDLE' } as SandboxStatusVo,
      runtime: null
    });
    expect(minimal.source).toBe('status');
    expect(minimal.headline).toBe('可用·空闲');
    expect(minimal.lastCheckText).toBe('尚未检测');

    const weird = runtimeStatusOverview({
      status: { state: 'WEIRD', stateText: '乱码' } as unknown as SandboxStatusVo,
      runtime: rt()
    });
    expect(weird.source).toBe('legacy');
    expect(weird.headline).toBe('可用');
    expect(weird.fallbackNote).toContain('新状态接口暂未就绪');
  });
});

describe('运行健康概览：新接口失败 / 未就绪降级用 RuntimeVo 推导', () => {
  it('新状态为空时按检测结果给出 可用 / 未开启 / 异常 / 正在检测 / 读取失败 / 还没检测过', () => {
    const ok = runtimeStatusOverview({ status: null, runtime: rt() });
    expect(ok.source).toBe('legacy');
    expect(ok.headline).toBe('可用');
    expect(ok.tone).toBe('ok');
    expect(ok.fallbackNote).toContain('按检测结果推导');

    const disabled = runtimeStatusOverview({ status: null, runtime: rt({ enabled: false, ready: false }) });
    expect(disabled.headline).toBe('未开启');
    expect(disabled.tone).toBe('muted');

    const abnormal = runtimeStatusOverview({ status: null, runtime: rt({ ready: false, statusText: '探针失败' }) });
    expect(abnormal.headline).toBe('异常');
    expect(abnormal.tone).toBe('bad');
    expect(abnormal.summary).toContain('探针失败');

    const loading = runtimeStatusOverview({ status: null, runtime: null, loading: true });
    expect(loading.headline).toBe('正在检测');
    expect(loading.tone).toBe('info');

    const failed = runtimeStatusOverview({ status: null, runtime: null, error: true });
    expect(failed.headline).toBe('读取失败');
    expect(failed.tone).toBe('bad');

    const never = runtimeStatusOverview({ status: null, runtime: null });
    expect(never.headline).toBe('还没检测过');
  });

  it('新状态接口报错时走降级并注明来源；两路都没数据时是读取失败', () => {
    const fallback = runtimeStatusOverview({
      status: null,
      statusError: true,
      runtime: rt({ ready: true }),
      loading: false,
      error: false
    });
    expect(fallback.source).toBe('legacy');
    expect(fallback.headline).toBe('可用');
    expect(fallback.fallbackNote).toContain('新状态接口');
    expect(fallback.countsText).toContain('已通过 2');

    const bothFailed = runtimeStatusOverview({
      status: null,
      statusError: true,
      runtime: null,
      loading: false,
      error: true
    });
    expect(bothFailed.headline).toBe('读取失败');
    expect(bothFailed.tone).toBe('bad');
    expect(bothFailed.fallbackNote).toContain('新状态接口');
  });

  it('statusLoading 时新状态未返回先按旧结果展示，不伪装成新状态', () => {
    const ov = runtimeStatusOverview({
      status: null,
      statusLoading: true,
      runtime: rt({ enabled: false, ready: false }),
      loading: true
    });
    expect(ov.source).toBe('legacy');
    expect(ov.headline).toBe('未开启');
  });
});
